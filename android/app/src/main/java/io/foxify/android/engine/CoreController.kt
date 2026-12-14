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

import android.content.Context
import android.content.Intent
import android.net.VpnService
import io.foxify.android.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide tunnel controller.
 *
 * The UI never touches the service: it calls [start], watches one state flow, and cancels
 * with [stop]. Everything published here is either set by the OS (VPN permission), by the
 * core (connection state, counters) or by the user (the location they picked) — no field
 * is invented for the screen.
 */
object CoreController {

    enum class Phase { Idle, Preparing, Connecting, Connected, NoTraffic, Stopping, Error }

    data class Stats(
        val uplink: Long = 0,
        val downlink: Long = 0,
        val uplinkTotal: Long = 0,
        val downlinkTotal: Long = 0
    )

    data class PackageRules(val allowed: List<String>, val disallowed: List<String>)

    private val _phase = MutableStateFlow(Phase.Idle)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _label = MutableStateFlow("Fastest available")
    val label: StateFlow<String> = _label.asStateFlow()

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private val _error = MutableStateFlow("")
    val error: StateFlow<String> = _error.asStateFlow()

    /** How many lines the Diagnostics list keeps. */
    private const val LOG_LIMIT = 600

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    /** What the core's own command channel is doing: off, connecting, live, or why not. */
    private val _channel = MutableStateFlow("idle")
    val channel: StateFlow<String> = _channel.asStateFlow()

    fun onChannel(state: String) {
        _channel.value = state
        _logs.value = (_logs.value + "command channel: $state").takeLast(LOG_LIMIT)
        LogBook.app("command channel: $state")
    }

    @Volatile
    var packageRules: PackageRules? = null

    private var pendingConfig: String? = null
    private var pendingSettings: Settings? = null

    val running: Boolean get() = FoxifyVpnService.isRunning

    // ---- events from the service -------------------------------------------------

    fun onPhase(phase: Phase, label: String? = null) {
        if (label != null) _label.value = label
        _phase.value = phase
        if (phase == Phase.Connecting) _error.value = ""
    }

    fun onCoreStarted() {
        _phase.value = Phase.Connected
        _error.value = ""
        LogBook.app("tunnel interface is up; the core accepted the document")
    }

    /**
     * The tunnel is up but the probe found nothing coming back.
     *
     * This is a distinct state, not an error: the interface exists, the core accepted the
     * configuration, and yet no packet survives the round trip. Collapsing it into
     * "Connected" is what made the app look decorative while carrying nothing.
     */
    fun onNoTraffic(detail: String) {
        _phase.value = Phase.NoTraffic
        _error.value = "The tunnel is up but no traffic passes: $detail"
        _logs.value = (_logs.value + "probe failed: $detail").takeLast(LOG_LIMIT)
        LogBook.probe("no traffic: $detail", "warn")
    }

    /** Called when a later probe succeeds, so the state can recover on its own. */
    /**
     * The core carried a request of its own, proved through its mixed inbound.
     *
     * Kept next to the exit address because it is the other half of the same question —
     * "is this tunnel real?" — and the Diagnostics page shows both.
     */
    fun onTunnelProven(detail: String) {
        _proof.value = detail
        LogBook.probe(detail)
    }

    private val _proof = MutableStateFlow("")
    val proof: StateFlow<String> = _proof.asStateFlow()

    fun onTrafficRestored() {
        if (_phase.value == Phase.NoTraffic) {
            _phase.value = Phase.Connected
            _error.value = ""
        }
    }

    fun onCoreStopped() {
        if (_phase.value != Phase.Error && _phase.value != Phase.NoTraffic) _phase.value = Phase.Idle
        _stats.value = Stats()
        _proof.value = ""
    }

    fun onCoreFailed(message: String) {
        _phase.value = Phase.Error
        _error.value = message
        _logs.value = (_logs.value + message).takeLast(LOG_LIMIT)
        LogBook.app(message, "error")
    }

    fun onPermissionRevoked() {
        _phase.value = Phase.Error
        _error.value = "Android revoked VPN permission. Tap connect to grant it again."
    }

    fun onDebug(message: String) {
        _logs.value = (_logs.value + message).takeLast(LOG_LIMIT)
        LogBook.app(message)
    }

    /**
     * A line from the core's own logger.
     *
     * Kept in the same list as our own messages, in order, because the useful question
     * after a failure is "what did the core say just before it stopped" — not "what did
     * the app say".
     */
    fun onCoreLog(level: String, message: String) {
        // A status message arrives once a second; it would push the interesting lines out.
        if (message.startsWith("status:") || message.startsWith("uplink")) return
        _logs.value = (_logs.value + "$level $message").takeLast(LOG_LIMIT)
        LogBook.core(level, message)
    }

    fun updateStats(stats: Stats) {
        _stats.value = stats
    }

    fun clearStats() {
        _stats.value = Stats()
    }

    fun setLabel(label: String) {
        _label.value = label
    }

    // ---- user actions -------------------------------------------------------------

    /**
     * Starts the tunnel.
     *
     * @return null when the service was started, or the intent Android needs the user to
     * approve first. The caller launches it and then calls [connectAfterConsent]; the
     * prepared configuration is kept in memory for exactly that purpose.
     */
    fun start(context: Context, configJson: String, label: String, settings: Settings): Intent? {
        _label.value = label
        _error.value = ""
        if (FoxifyVpnService.isRunning) {
            _phase.value = Phase.Connecting
            startService(context, configJson, label, settings)
            return null
        }
        val permission = try {
            VpnService.prepare(context)
        } catch (ex: Exception) {
            onCoreFailed("This device does not allow VPN services: ${ex.message}")
            return null
        }
        if (permission != null) {
            pendingConfig = configJson
            pendingSettings = settings
            _phase.value = Phase.Preparing
            return permission
        }
        _phase.value = Phase.Connecting
        startService(context, configJson, label, settings)
        return null
    }

    /** Continues the connection the user just approved in the system dialog. */
    fun connectAfterConsent(context: Context) {
        val config = pendingConfig ?: return
        val settings = pendingSettings
        pendingConfig = null
        pendingSettings = null
        if (settings == null) return
        _phase.value = Phase.Connecting
        startService(context, config, _label.value, settings)
    }

    fun hasPendingConsent(): Boolean = pendingConfig != null

    fun stop() {
        if (!FoxifyVpnService.isRunning) {
            _phase.value = Phase.Idle
            return
        }
        _phase.value = Phase.Stopping
        val service = instance
        if (service != null) {
            service.stopTunnel()
        } else {
            _phase.value = Phase.Idle
        }
    }

    fun stopTunnel() = stop()

    private fun startService(context: Context, configJson: String, label: String, settings: Settings) {
        val intent = Intent(context, FoxifyVpnService::class.java).apply {
            action = FoxifyVpnService.ACTION_START
            putExtra(FoxifyVpnService.EXTRA_CONFIG, configJson)
            putExtra(FoxifyVpnService.EXTRA_LABEL, label)
            putExtra(FoxifyVpnService.EXTRA_MTU, settings.mtu)
            putExtra(FoxifyVpnService.EXTRA_IPV6, settings.ipv6)
            putExtra(FoxifyVpnService.EXTRA_BYPASS_LAN, settings.bypassLan)
            putExtra(FoxifyVpnService.EXTRA_METERED, settings.meteredConnections)
            putExtra(FoxifyVpnService.EXTRA_MIXED_PORT, settings.mixedPort)
        }
        try {
            context.startForegroundService(intent)
        } catch (ex: Exception) {
            // ForegroundServiceStartNotAllowedException on 12+: the app is not visible,
            // so the platform refuses. Better to say so than to leave a dead "Connecting".
            onCoreFailed(
                "Android refused to start the tunnel service: ${ex.javaClass.simpleName}: ${ex.message}"
            )
        }
    }
}

/**
 * Every line Foxify and its core produce, with the time and the order it happened.
 *
 * Why this exists: the list above is what the Diagnostics page draws, and it used to be
 * the only record. When the tunnel came up and carried nothing, the interesting lines —
 * what the core said while it was parsing the document and dialling the edge — were
 * already gone by the time anyone looked. Here nothing is sampled away: the ring holds
 * [LogBook.CAPACITY] lines and every one of them carries a wall-clock time and a source, and
 * the whole ring can be written to a file or shared without a debugger.
 */
object LogBook {

    /** How many lines the book keeps; a ring in memory, well under a megabyte. */
    const val CAPACITY = 2000

    enum class Source { APP, CORE, NETWORK, PROBE }

    data class Line(
        val at: Long,
        val source: Source,
        val level: String,
        val message: String
    ) {
        /** `21:04:31.282  CORE   INFO  outbound/http[proxy-out]: connected` */
        fun render(): String {
            val stamp = java.time.format.DateTimeFormatter
                .ofPattern("HH:mm:ss.SSS")
                .withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(at))
            val src = source.name.padEnd(7)
            val lvl = level.uppercase().padEnd(5)
            return "$stamp  $src $lvl $message"
        }
    }

    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines: StateFlow<List<Line>> = _lines.asStateFlow()

    fun record(source: Source, level: String, message: String) {
        if (message.isBlank()) return
        val line = Line(System.currentTimeMillis(), source, level, message)
        _lines.update { current -> (current + line).takeLast(CAPACITY) }
    }

    fun app(message: String, level: String = "info") = record(Source.APP, level, message)
    fun core(level: String, message: String) = record(Source.CORE, level, message)
    fun net(message: String, level: String = "info") = record(Source.NETWORK, level, message)
    fun probe(message: String, level: String = "info") = record(Source.PROBE, level, message)

    fun clear() {
        _lines.value = emptyList()
    }

    /** Everything, oldest first, as the text a user can paste or share. */
    fun dump(): String {
        val header = StringBuilder()
        header.appendLine("# Foxify Android log")
        header.appendLine("# built  " + BuildVersion.fullOrUnknown())
        header.appendLine("# device " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL +
            " / Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")")
        header.appendLine("# core   " + SingBox.version + " / " + SingBox.protocol)
        header.appendLine("# lines  " + _lines.value.size)
        header.appendLine()
        _lines.value.forEach { header.appendLine(it.render()) }
        return header.toString()
    }
}
