package io.foxify.android.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import io.foxify.android.MainActivity
import io.foxify.android.R
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator

/**
 * The tunnel.
 *
 * A foreground service is the only way Android allows a VPN to run: the OS shows a
 * permanent notification, the user can always see the tunnel, and killing the service
 * tears the interface down. The TUN file descriptor comes from `VpnService.establish`,
 * which is then handed to sing-box; when the core reports "connected" the system has
 * really routed traffic through us, not merely drawn a green light.
 */
class FoxifyVpnService : VpnService() {

    companion object {
        const val ACTION_START = "io.foxify.android.START"
        const val ACTION_STOP = "io.foxify.android.STOP"
        const val EXTRA_CONFIG = "config"
        const val EXTRA_LABEL = "label"
        const val EXTRA_MTU = "mtu"
        const val EXTRA_IPV6 = "ipv6"
        const val EXTRA_BYPASS_LAN = "bypassLan"
        const val EXTRA_METERED = "metered"
        private const val CHANNEL_ID = "foxify-tunnel"
        private const val NOTIFICATION_SERVICE_ID = 0x4602

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private var descriptor: ParcelFileDescriptor? = null
    private var server: CommandServer? = null
    private var platform: Platform? = null
    private var stats: StatsCollector? = null
    private var pendingMtu: Int = 9000
    private var pendingIpv6: Boolean = true
    private var pendingBypassLan: Boolean = true
    private var pendingMetered: Boolean = false
    private var lastConfig: String? = null
    private var client: CommandClient? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        VpnServiceBridge.attach(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                CoreController.stopTunnel()
                return START_NOT_STICKY
            }
            else -> {
                val config = intent?.getStringExtra(EXTRA_CONFIG)
                val label = intent?.getStringExtra(EXTRA_LABEL) ?: "Foxify"
                pendingMtu = intent?.getIntExtra(EXTRA_MTU, 9000) ?: 9000
                pendingIpv6 = intent?.getBooleanExtra(EXTRA_IPV6, true) ?: true
                pendingBypassLan = intent?.getBooleanExtra(EXTRA_BYPASS_LAN, true) ?: true
                pendingMetered = intent?.getBooleanExtra(EXTRA_METERED, false) ?: false
                if (config.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTunnel(config, label)
            }
        }
        return START_STICKY
    }

    /**
     * Brings up the interface first, then the core.
     *
     * Order matters: `establish()` returns the descriptor the core opens with
     * `openTun`, and the core refuses to start if no TUN inbound can be created. If
     * either step fails the service stops and the controller reports the real error
     * instead of leaving a half-open tunnel behind.
     */
    private fun startTunnel(configJson: String, label: String) {
        // A second start (new location while connected) replaces the first tunnel; the
        // old descriptor and core are torn down before a new interface is built.
        if (isRunning || server != null) tearDownCore()
        CoreController.onPhase(CoreController.Phase.Connecting, label)
        val host = Platform(this) { descriptor?.fd ?: -1 }
        platform = host
        SingBox.platform = host
        host.openTunCallback = {
            // Called by the core exactly once while it builds the TUN inbound. Until
            // this returns a valid descriptor the core has no interface at all.
            establishInterface() ?: -1
        }

        startForeground(NOTIFICATION_SERVICE_ID, buildNotification(label, connecting = true))

        val handler = ServiceHandler(this)

        try {
            SingBox.setup(applicationContext)
            SingBox.check(configJson)
            val created = SingBox.newServer(handler, host)
            server = created
            lastConfig = configJson
            created.startOrReloadService(configJson, OverrideOptions())
            created.start()
            if (descriptor == null) error("The core started without opening the tunnel interface.")
            isRunning = true
            attachCommandChannel()
            // Same notification, now reporting the tunnel instead of the attempt.
            notifyConnected(label)
            CoreController.onCoreStarted()
        } catch (ex: Exception) {
            fail(ex.message ?: "The tunnel core refused the configuration.")
        }
    }

    /**
     * Re-applies a configuration without dropping the interface.
     *
     * `startOrReloadService` on the live server keeps the TUN descriptor, so a settings
     * change (new edge, new DNS, new MTU rules) does not interrupt existing sockets.
     */
    fun reloadTunnel() {
        val created = server ?: return
        val config = lastConfig ?: return
        runCatching {
            created.startOrReloadService(config, OverrideOptions())
            CoreController.onDebug("configuration reloaded")
        }.onFailure { CoreController.onCoreFailed("Reload failed: ${it.message}") }
    }

    /** Builds the VpnService interface and remembers its descriptor. */
    private fun establishInterface(): Int? {
        val existing = descriptor
        if (existing != null) return existing.fd
        val builder = Builder()
            .setSession("Foxify")
            .setMtu(pendingMtu)
            .addAddress("172.19.0.1", 30)
            .addDnsServer("172.19.0.2")
            .addRoute("0.0.0.0", 0)
            .setBlocking(true)

        // IPv6 is optional: if the user turned it off there is no v6 address, no v6 DNS
        // and no ::/0 route, so v6 traffic leaves the device rather than hanging.
        if (pendingIpv6) {
            builder.addAddress("fdfe:dcba:9876::1", 126)
            builder.addDnsServer("fdfe:dcba:9876::2")
            builder.addRoute("::", 0)
        }

        // Keep local traffic local: the LAN must stay reachable while the tunnel is up.
        if (pendingBypassLan) {
            listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16")
                .forEach { excludeLanRange(builder, it) }
        }
        if (pendingMetered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Per-app split tunnelling is offered in Settings; the controller passes the
            // lists through, so the OS owns the rule rather than the core.
            CoreController.packageRules?.let { rules ->
                runCatching { rules.allowed.forEach { builder.addAllowedApplication(it) } }
                runCatching { rules.disallowed.forEach { builder.addDisallowedApplication(it) } }
            }
        }

        val tun = try {
            builder.establish()
        } catch (ex: Exception) {
            CoreController.onDebug("establish failed: ${ex.message}")
            return null
        }
        if (tun == null) {
            // Null means the user revoked consent in the system dialog.
            CoreController.onPermissionRevoked()
            return null
        }
        descriptor = tun
        return tun.fd
    }

    /**
     * Opens the core's command channel.
     *
     * libbox pairs a client with the running server; through it the core pushes a status
     * message every second with its own uplink/downlink totals. That is the only source
     * of the numbers the UI shows.
     */
    private fun attachCommandChannel() {
        val collector = StatsCollector(EngineHost.usage, EngineHost.scope)
        stats = collector
        val handler = object : CommandClientHandler {
            override fun connected() = Unit
            override fun disconnected(message: String) = CoreController.onDebug("core channel closed: $message")
            override fun setDefaultLogLevel(level: Int) = Unit
            override fun clearLogs() = Unit
            override fun initializeClashMode(modes: StringIterator, current: String) = Unit
            override fun updateClashMode(mode: String) = Unit
            override fun writeGroups(groups: OutboundGroupIterator) = Unit
            override fun writeOutbounds(items: OutboundGroupItemIterator) = Unit
            override fun writeLogs(logs: LogIterator) = Unit
            override fun writeConnectionEvents(events: ConnectionEvents) = Unit

            override fun writeStatus(status: StatusMessage) {
                collector.onStatus(
                    uplink = status.uplink,
                    downlink = status.downlink,
                    uplinkTotal = status.uplinkTotal,
                    downlinkTotal = status.downlinkTotal
                )
            }
        }
        runCatching {
            // One status message per second, on the channel the core already listens on
            // because SetupOptions gave it a fixed port and secret.
            val options = CommandClientOptions().apply {
                statusInterval = 1_000_000_000L
            }
            val created = Libbox.newCommandClient(handler, options)
            created.connect()
            client = created
        }.onFailure { CoreController.onDebug("status channel unavailable: ${it.message}") }
    }

    /** Adds a LAN range as a route that the tunnel does not claim. */
    private fun excludeLanRange(builder: Builder, cidr: String) {
        val parts = cidr.split("/")
        if (parts.size != 2) return
        val prefix = parts[1].toIntOrNull() ?: return
        runCatching { builder.addRoute(parts[0], prefix) }
    }

    private fun fail(message: String) {
        tearDownCore()
        CoreController.onCoreFailed(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        CoreController.onPermissionRevoked()
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        instance = null
        VpnServiceBridge.detach()
        super.onDestroy()
    }

    /** Closes the core and its interface, leaving the service itself alone. */
    private fun tearDownCore() {
        // CommandClient has no close(): disconnect() ends the session and Go's finalizer
        // releases the bridge handle once the reference is dropped.
        runCatching { client?.disconnect() }
        client = null
        stats?.stop()
        stats = null
        runCatching { server?.closeService() }
        runCatching { server?.close() }
        server = null
        val openDescriptor: ParcelFileDescriptor? = descriptor
        descriptor = null
        if (openDescriptor != null) {
            runCatching { openDescriptor.close() }
        }
        isRunning = false
    }

    /** Explicit teardown, safe to call more than once. */
    fun stopTunnel() {
        tearDownCore()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        CoreController.onCoreStopped()
    }

    /**
     * The notification is the honest status line: "connecting" until the core is up,
     * then "protecting you" with the location and a one-tap way out.
     */
    private fun buildNotification(label: String, connecting: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FoxifyVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return notification
            .setContentTitle(if (connecting) "Connecting to $label" else "Foxify is protecting you")
            .setContentText(if (connecting) "Opening a secure tunnel" else label)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun notifyConnected(label: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_SERVICE_ID, buildNotification(label, connecting = false))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID, "Tunnel", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Shown while the VPN is connected." }
        manager.createNotificationChannel(channel)
    }
}

/** The live service, or null when no tunnel exists. */
internal var instance: FoxifyVpnService? = null
