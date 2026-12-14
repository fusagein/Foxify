/*
 * Foxify — a client for the Firefox VPN network.
 * Copyright (C) 2026 fusagein
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software Foundation,
 * either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program. If not, see <https://www.gnu.org/licenses/>.
 */

package io.foxify.android.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
       /** How many times the tunnel is asked whether it carries anything. */
        private const val PROBE_ATTEMPTS = 3
        private const val PROBE_INTERVAL = 2_500L

        const val ACTION_START = "io.foxify.android.START"
        const val ACTION_STOP = "io.foxify.android.STOP"
        const val EXTRA_CONFIG = "config"
        const val EXTRA_LABEL = "label"
        const val EXTRA_MTU = "mtu"
        const val EXTRA_IPV6 = "ipv6"
        const val EXTRA_BYPASS_LAN = "bypassLan"
        const val EXTRA_METERED = "metered"
        const val EXTRA_MIXED_PORT = "mixedPort"
        private const val CHANNEL_ID = "foxify-tunnel"
        private const val NOTIFICATION_SERVICE_ID = 0x4602

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private var descriptor: ParcelFileDescriptor? = null
    private var server: CommandServer? = null
    private var platform: Platform? = null
    /** Owns the traffic probe; cancelled whenever the tunnel goes away. */
    private var probeJob: Job = SupervisorJob()
    private val scope: CoroutineScope get() = CoroutineScope(probeJob + Dispatchers.IO)

    private var stats: StatsCollector? = null
    private var pendingMtu: Int = 9000
    private var pendingIpv6: Boolean = true
    private var pendingBypassLan: Boolean = true
    private var pendingMetered: Boolean = false
    /** The core's local proxy port, kept so the proof can drive a request through it. */
    private var pendingMixedPort: Int = 1080
    private var lastConfig: String? = null
    private var client: CommandClient? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        VpnServiceBridge.attach(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            return handleStart(intent)
        } catch (ex: Throwable) {
            // A throw here is a process kill, so nothing is allowed past this point.
            CoreController.onCoreFailed(
                "The tunnel service failed to start: " + ex.javaClass.simpleName +
                    (ex.message?.let { ": $it" } ?: "")
            )
            return START_NOT_STICKY
        }
    }

    private fun handleStart(intent: Intent?): Int {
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
                pendingMixedPort = intent?.getIntExtra(EXTRA_MIXED_PORT, 1080) ?: 1080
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
            // Nothing may propagate back into Go: it would abort the process.
            try {
                establishInterface() ?: -1
            } catch (ex: Throwable) {
                CoreController.onDebug("openTun failed: ${ex.javaClass.simpleName}: ${ex.message}")
                -1
            }
        }

        try {
            startInForeground(label, connecting = true)
        } catch (ex: Throwable) {
            // Android 12+ refuses a foreground service the user cannot see. Say so.
            fail(
                "Android would not let the tunnel run in the background " +
                    "(${ex.javaClass.simpleName}). Keep Foxify open and try again."
            )
            return
        }

        val handler = ServiceHandler(this)

        // Written before the core is touched: if it aborts, nothing else survives to
        // report it, so the record has to exist first.
        StartWatchdog.arm(this, label)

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
            runCatching { attachCommandChannel() }.onFailure {
                CoreController.onDebug("status channel setup failed: ${it.message}")
            }
            // The core is up and the interface exists: this start was not fatal.
            StartWatchdog.disarm(this)
            // Same notification, now reporting the tunnel instead of the attempt.
            notifyConnected(label)
            CoreController.onCoreStarted()
            // An interface is not proof of a working tunnel; ask, from inside it.
            verifyTraffic()
        } catch (ex: Throwable) {
            // Anything the core throws — including a native LinkageError from the bridge —
            // becomes a message on screen instead of a process death.
            fail(
                (ex.message ?: "The tunnel core refused the configuration.") +
                    " [" + ex.javaClass.simpleName + "]"
            )
        }
    }

    /**
     * Sends one real request through the tunnel and reports what came back.
     *
     * Runs a few times, not once: a fresh interface needs a moment before DNS and the
     * outbound are usable, and the first failure would otherwise be reported while the
     * next attempt would have succeeded. The last verdict wins.
     */
    private fun verifyTraffic() {
        scope.launch {
            repeat(PROBE_ATTEMPTS) { attempt ->
                delay(PROBE_INTERVAL)
                if (!isRunning) return@launch
                val result = Connectivity.probe()
                CoreController.onDebug(
                    "probe ${attempt + 1}/$PROBE_ATTEMPTS: dns=${result.dns} " +
                        "tcp=${result.tls} https=${result.https} (${result.detail})"
                )
                /*
                 * The device succeeding is not the same as the core working, so the core
                 * is asked separately: one request through its own mixed inbound. A
                 * working device probe with a failing core probe means the tunnel is fine
                 * for Foxify and broken for everything else — exactly the case that looks
                 * green and carries nothing.
                 */
                val proof = TunnelProof.run(pendingMixedPort)
                if (proof.ok) {
                    CoreController.onTunnelProven(proof.detail)
                } else {
                    CoreController.onDebug("core proxy probe failed: ${proof.detail}")
                    LogBook.probe("mixed-in probe failed: ${proof.detail}", "warn")
                }
                if (result.working && proof.ok) {
                    CoreController.onTrafficRestored()
                    return@launch
                }
                // Only the final attempt decides the state; earlier ones are warm-up.
                if (attempt == PROBE_ATTEMPTS - 1) CoreController.onNoTraffic(result.detail)
            }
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

    /**
     * Builds the VpnService interface and remembers its descriptor.
     *
     * Every step that the platform can reject is written out separately, because a throw
     * here happens on the core's thread and an uncaught one takes the whole app down —
     * which is exactly the "it crashes on Connect" report.
     */
    private fun establishInterface(): Int? {
        val existing = descriptor
        if (existing != null) return existing.fd

        val builder = Builder()
            .setSession("Foxify")
            .setMtu(pendingMtu.coerceIn(1280, 9000))
            .setBlocking(true)

        // Addresses. IPv6 is optional: when it is off there is no v6 address, no v6 DNS
        // and no ::/0 route, so v6 traffic leaves the device instead of hanging.
        safely("add v4 address") { builder.addAddress(CoreConfig.TUN_V4_ADDRESS, 30) }
        safely("add v4 dns") { builder.addDnsServer(CoreConfig.TUN_V4_DNS) }
        safely("route v4") { builder.addRoute("0.0.0.0", 0) }
        if (pendingIpv6) {
            safely("add v6 address") { builder.addAddress(CoreConfig.TUN_V6_ADDRESS, 126) }
            safely("add v6 dns") { builder.addDnsServer(CoreConfig.TUN_V6_DNS) }
            safely("route v6") { builder.addRoute("::", 0) }
        }

        // Keep local traffic local: the LAN must stay reachable while the tunnel is up.
        if (pendingBypassLan) {
            listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16")
                .forEach { excludeLanRange(builder, it) }
        }
        if (pendingMetered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            safely("set metered") { builder.setMetered(true) }
        }

        // Per-app split tunnelling. add{,Dis}allowedApplication throws for a package that
        // has been uninstalled since it was chosen, and that throw used to kill the app.
        CoreController.packageRules?.let { rules ->
            rules.allowed.forEach { pkg ->
                if (isInstalled(pkg)) safely("allow $pkg") { builder.addAllowedApplication(pkg) }
            }
            rules.disallowed.forEach { pkg ->
                if (isInstalled(pkg)) safely("disallow $pkg") { builder.addDisallowedApplication(pkg) }
            }
        }

        val tun = try {
            builder.establish()
        } catch (ex: Throwable) {
            // establish() is called from the core's Go thread: letting anything escape
            // here aborts the process instead of failing the connection politely.
            CoreController.onDebug(
                "establish failed: ${ex.javaClass.simpleName}: ${ex.message}"
            )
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
            override fun connected() = CoreController.onChannel("live on port ${SingBox.COMMAND_PORT}")
            override fun disconnected(message: String) =
                CoreController.onChannel("closed ($message)")
            override fun setDefaultLogLevel(level: Int) = Unit
            override fun clearLogs() = Unit
            override fun initializeClashMode(modes: StringIterator, current: String) = Unit
            override fun updateClashMode(mode: String) = Unit
            override fun writeGroups(groups: OutboundGroupIterator) = Unit
            override fun writeOutbounds(items: OutboundGroupItemIterator) = Unit
            override fun writeLogs(logs: LogIterator) {
                // The core's own log is the only account of what its internals are doing;
                // dropping it is what made every earlier failure invisible.
                runCatching {
                    while (logs.hasNext()) {
                        val entry = logs.next() ?: break
                        val message = entry.message ?: continue
                        CoreController.onCoreLog(levelName(entry.level), message)
                    }
                }
            }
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
        CoreController.onChannel("connecting to 127.0.0.1:${SingBox.COMMAND_PORT}")
        runCatching {
            // One status message per second, on the channel the core already listens on
            // because SetupOptions gave it a fixed port and secret.
            //
            // The commands are not implicit: the client starts one stream per entry, so a
            // client without addCommand() receives nothing at all — which is why the
            // Activity page stayed at zero and the log stayed empty even though the tunnel
            // was carrying traffic.
            val options = CommandClientOptions().apply {
                statusInterval = 1_000_000_000L
                addCommand(Libbox.CommandStatus)
                addCommand(Libbox.CommandLog)
            }
            val created = Libbox.newCommandClient(handler, options)
            created.connect()
            client = created
        }.onFailure {
            CoreController.onChannel("unavailable: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /** sing-box log levels, as the core numbers them. */
    private fun levelName(level: Int): String = when (level) {
        0 -> "TRACE"
        1 -> "DEBUG"
        2 -> "INFO"
        3 -> "WARN"
        4 -> "ERROR"
        5 -> "FATAL"
        else -> "LOG"
    }

    /** Runs a builder step, logging instead of throwing: a rejected rule is not fatal. */
    private inline fun safely(step: String, block: () -> Unit) {
        try {
            block()
        } catch (ex: Exception) {
            CoreController.onDebug("tunnel builder: $step failed (${ex.javaClass.simpleName}: ${ex.message})")
        }
    }

    private fun isInstalled(packageName: String): Boolean =
        runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)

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
        probeJob.cancel()
        probeJob = SupervisorJob()
        CoreController.onChannel("idle")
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

    /**
     * Enters the foreground with the special-use type declared.
     *
     * Android 14 accepts the type from the manifest, but being explicit here keeps the
     * call valid on 12–15 alike; an FGS started without a type that the platform expects
     * is a {@link ForegroundServiceStartNotAllowedException}, which kills the process.
     */
    private fun startInForeground(label: String, connecting: Boolean) {
        val notification = buildNotification(label, connecting)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_SERVICE_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_SERVICE_ID, notification)
        }
    }

    private fun notifyConnected(label: String) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.notify(NOTIFICATION_SERVICE_ID, buildNotification(label, connecting = false))
        }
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
