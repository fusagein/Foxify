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

package io.foxify.android.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.foxify.android.data.Account
import io.foxify.android.data.CountryFlags
import io.foxify.android.data.Format
import io.foxify.android.data.InstalledApps
import io.foxify.android.data.LocationRow
import io.foxify.android.data.Settings
import io.foxify.android.data.blockedPackages
import io.foxify.android.engine.CoreController
import io.foxify.android.engine.EngineHost
import io.foxify.android.engine.Latency
import io.foxify.android.engine.SingBox
import io.foxify.android.engine.Tunnel
import io.foxify.android.net.FxAccounts
import io.foxify.android.net.Guardian
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the screens read, in one immutable snapshot.
 *
 * The screen never computes state from half a dozen places; it renders this document and
 * sends intents back. That is what keeps the connection state honest: if the tunnel is
 * down, this says so, because the only writer of [phase] is the service.
 */
data class UiState(
    val phase: CoreController.Phase = CoreController.Phase.Idle,
    val label: String = "Fastest available",
    val error: String = "",
    val account: Account = Account(),
    val settings: Settings = Settings(),
    val rows: List<LocationRow> = emptyList(),
    val directoryCount: Int = 0,
    val directoryLoading: Boolean = false,
    val directoryError: String = "",
    val query: String = "",
    val favouritesOnly: Boolean = false,
    val pings: Map<String, Long> = emptyMap(),
    val signingIn: Boolean = false,
    val signInError: String = "",
    val needsCode: Boolean = false,
    val codeMethod: String = "",
    val stats: CoreController.Stats = CoreController.Stats(),
    /** What the core itself proved: the exit address it reached through its own proxy. */
    val proof: String = "",
    val sessionStart: Long = 0,
    val quotaUnlimited: Boolean = false,
    val quotaLeft: Long = 0,
    val quotaMax: Long = 0,
    val usageToday: Long = 0,
    val usageWeek: Long = 0,
    val usageMonth: Long = 0,
    val usageTotal: Long = 0,
    val chart: List<Pair<String, Long>> = emptyList(),
    val logs: List<String> = emptyList(),
    val coreVersion: String = "",
    /** Where `type: local` DNS queries leave: physical interface and its resolvers. */
    val platformDns: String = "",
    val goVersion: String = "",
    val coreProtocol: String = "",
    val channel: String = "idle",
    val installed: List<InstalledApps.Entry> = emptyList(),
    val blockedPackages: Set<String> = emptySet(),
    val notice: String = ""
) {
    val signedIn: Boolean get() = account.signedIn
    val connected: Boolean get() = phase == CoreController.Phase.Connected
    val busy: Boolean
        get() = phase == CoreController.Phase.Connecting ||
            phase == CoreController.Phase.Preparing ||
            phase == CoreController.Phase.Stopping

    val filteredRows: List<LocationRow>
        get() {
            var list = rows
            if (favouritesOnly) list = list.filter { it.favourite }
            if (query.isNotBlank()) {
                val q = query.trim().lowercase()
                list = list.filter {
                    it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
                }
            }
            return list
        }

    val selectedLabel: String
        get() {
            if (settings.countryCode == "REC") return "Fastest available"
            val city = rows.firstOrNull {
                it.countryCode == settings.countryCode &&
                    it.cityCode == settings.cityCode &&
                    it.isCity == settings.cityCode.isNotEmpty()
            }
            if (city != null) return city.title
            return rows.firstOrNull { it.countryCode == settings.countryCode && !it.isCity }?.title
                ?: "Fastest available"
        }
}

class FoxifyViewModel(app: Application) : AndroidViewModel(app) {

    private val store = EngineHost.store
    private val directory = EngineHost.directory
    private val accounts = EngineHost.accounts
    private val guardian = EngineHost.guardian
    private val tunnel = EngineHost.tunnel

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Set when Android needs the user to approve VPN access; the screen launches it. */
    private val _consent = MutableStateFlow<Intent?>(null)
    val consent: StateFlow<Intent?> = _consent.asStateFlow()

    private var pingJob: Job? = null
    private var statsJob: Job? = null

    init {
        refreshFromStore()
        observeCore()
        loadDirectory()
        measureVisibleLatency()
        loadInstalledApps()
        refreshQuota()
        _state.update {
            it.copy(
                coreVersion = SingBox.version,
                goVersion = SingBox.goVersion,
                coreProtocol = SingBox.protocol,
                platformDns = io.foxify.android.engine.LocalResolver.describe(getApplication())
            )
        }
    }

    // ---- store and core -----------------------------------------------------------

    private fun refreshFromStore() {
        val settings = store.settings
        // The control plane reads the upstream proxy from Http; push the stored value
        // once per read so a proxy saved in a previous session is live from launch.
        io.foxify.android.data.Http.setUpstream(settings.upstreamProxy)
        val favourites = settings.favoriteCountries.split(',').filter { it.isNotBlank() }.toSet()
        _state.update {
            it.copy(
                account = store.account,
                settings = settings,
                rows = directory.rows(favourites),
                directoryCount = directory.count,
                usageToday = store.usage.today,
                usageWeek = store.usage.week,
                usageMonth = store.usage.month,
                usageTotal = store.usage.total,
                chart = EngineHost.usage.series(),
                blockedPackages = settings.blockedPackages()
            )
        }
    }

    private fun observeCore() {
        viewModelScope.launch {
            CoreController.phase.collect { phase ->
                _state.update { current ->
                    current.copy(
                        phase = phase,
                        label = CoreController.label.value,
                        error = CoreController.error.value,
                        sessionStart = when {
                            (phase == CoreController.Phase.Connected ||
                                phase == CoreController.Phase.NoTraffic) && current.sessionStart == 0L ->
                                System.currentTimeMillis()
                            phase == CoreController.Phase.Idle -> 0L
                            else -> current.sessionStart
                        }
                    )
                }
                if (phase == CoreController.Phase.Connected ||
                    phase == CoreController.Phase.NoTraffic
                ) {
                    startStatsTicker()
                }
                if (phase == CoreController.Phase.Idle || phase == CoreController.Phase.Error) {
                    stopStatsTicker()
                }
            }
        }
        viewModelScope.launch {
            CoreController.error.collect { message -> _state.update { it.copy(error = message) } }
        }
        viewModelScope.launch {
            CoreController.channel.collect { value -> _state.update { it.copy(channel = value) } }
        }
        viewModelScope.launch {
            CoreController.label.collect { label -> _state.update { it.copy(label = label) } }
        }
        viewModelScope.launch {
            CoreController.logs.collect { logs -> _state.update { it.copy(logs = logs) } }
        }
        viewModelScope.launch {
            CoreController.proof.collect { proof -> _state.update { it.copy(proof = proof) } }
        }
    }

    /** Reads the core's counters twice a second and republishes them. */
    private fun startStatsTicker() {
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            while (true) {
                val stats = CoreController.stats.value
                _state.update {
                    it.copy(stats = stats)
                }
                delay(500)
            }
        }
    }

    private fun stopStatsTicker() {
        statsJob?.cancel()
        statsJob = null
        _state.update {
            it.copy(
                stats = CoreController.Stats(),
                sessionStart = 0,
                usageToday = store.usage.today,
                usageWeek = store.usage.week,
                usageMonth = store.usage.month,
                usageTotal = store.usage.total,
                chart = EngineHost.usage.series()
            )
        }
    }

    // ---- connection ---------------------------------------------------------------

    fun toggleConnection() {
        if (_state.value.busy) return
        // The tunnel is up in both states; only its usefulness differs.
        if (_state.value.phase == CoreController.Phase.Connected ||
            _state.value.phase == CoreController.Phase.NoTraffic
        ) {
            CoreController.stop()
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(error = "") }
            when (val outcome = tunnel.connect()) {
                is Tunnel.Outcome.Started -> Unit
                is Tunnel.Outcome.NeedsPermission -> _consent.value = outcome.intent
                is Tunnel.Outcome.Failed -> _state.update { it.copy(error = outcome.message) }
                Tunnel.Outcome.NeedsSignIn -> _state.update {
                    it.copy(error = "Sign in to your Firefox Account first.", notice = "go-account")
                }
            }
        }
    }

    fun permissionResolved(granted: Boolean) {
        _consent.value = null
        if (granted) {
            tunnel.continueAfterConsent()
        } else {
            _state.update { it.copy(error = "VPN permission was declined, so the tunnel cannot start.") }
        }
    }

    /** Re-applies settings to a live tunnel, on the new edge. */
    fun applySettings(settings: Settings) {
        store.settings = settings
        io.foxify.android.data.Http.setUpstream(settings.upstreamProxy)
        _state.update { it.copy(settings = settings) }
        if (CoreController.phase.value != CoreController.Phase.Connected) return
        viewModelScope.launch {
            val target = tunnel.resolve(settings.countryCode, settings.cityCode).getOrNull() ?: return@launch
            val config = runCatching { tunnel.configFor(target) }.getOrNull() ?: return@launch
            CoreController.start(getApplication(), config, target.label, settings)
        }
    }

    fun selectLocation(row: LocationRow) {
        val settings = store.settings.copy(
            countryCode = row.countryCode,
            cityCode = row.cityCode
        )
        store.settings = settings
        _state.update { it.copy(settings = settings) }
        if (row.isAuto) {
            _state.update { it.copy(notice = "") }
        }
        if (CoreController.phase.value == CoreController.Phase.Connected) applySettings(settings)
    }

    fun toggleFavourite(code: String) {
        val current = store.settings.favoriteCountries.split(',').filter { it.isNotBlank() }.toMutableSet()
        if (!current.add(code)) current.remove(code)
        val settings = store.settings.copy(favoriteCountries = current.joinToString(","))
        store.settings = settings
        _state.update {
            it.copy(
                settings = settings,
                rows = directory.rows(current)
            )
        }
    }

    fun setQuery(text: String) = _state.update { it.copy(query = text) }

    fun setFavouritesOnly(value: Boolean) = _state.update { it.copy(favouritesOnly = value) }

    fun clearError() = _state.update { it.copy(error = "") }

    fun setNotice(value: String) = _state.update { it.copy(notice = value) }

    // ---- directory ----------------------------------------------------------------

    fun loadDirectory() {
        if (_state.value.directoryLoading) return
        _state.update { it.copy(directoryLoading = true, directoryError = "") }
        viewModelScope.launch {
            val result = directory.refresh()
            result.fold(
                onSuccess = {
                    val favourites = store.settings.favoriteCountries
                        .split(',').filter { it.isNotBlank() }.toSet()
                    _state.update { current ->
                        current.copy(
                            directoryLoading = false,
                            rows = directory.rows(favourites),
                            directoryCount = directory.count,
                            directoryError = ""
                        )
                    }
                    measureVisibleLatency()
                },
                onFailure = { failure ->
                    _state.update { current ->
                        current.copy(
                            directoryLoading = false,
                            directoryCount = directory.count,
                            rows = directory.rows(
                                store.settings.favoriteCountries.split(',').filter { it.isNotBlank() }.toSet()
                            ),
                            directoryError = if (directory.count == 0)
                                "Could not reach Mozilla's server list: ${failure.message}"
                            else ""
                        )
                    }
                }
            )
        }
    }

    /** Times the first few countries so the list can show a real number per row. */
    fun measureVisibleLatency() {
        pingJob?.cancel()
        pingJob = viewModelScope.launch {
            val countries = directory.all.take(12)
            for (country in countries) {
                val city = country.cities.firstOrNull() ?: continue
                val edge = city.servers.firstOrNull { !it.quarantined } ?: continue
                val ms = Latency.handshake(edge.connectHost, edge.connectPort, 1200)
                if (ms > 0) {
                    _state.update { it.copy(pings = it.pings + (country.code to ms)) }
                }
                delay(60)
            }
        }
    }

    // ---- account ------------------------------------------------------------------

    fun signIn(email: String, password: String) {
        if (_state.value.signingIn) return
        _state.update { it.copy(signingIn = true, signInError = "", needsCode = false) }
        viewModelScope.launch {
            try {
                accounts.login(email, password)
                afterSignIn()
            } catch (ex: FxAccounts.VerificationRequired) {
                _state.update {
                    it.copy(
                        signingIn = false,
                        needsCode = true,
                        codeMethod = ex.method,
                        signInError = if (ex.method == "totp")
                            "Enter the 6-digit code from your authenticator."
                        else "Mozilla emailed you a code. Enter it below."
                    )
                }
            } catch (ex: Exception) {
                _state.update { it.copy(signingIn = false, signInError = cleanMessage(ex)) }
            }
        }
    }

    fun verifyCode(code: String) {
        if (_state.value.signingIn) return
        _state.update { it.copy(signingIn = true, signInError = "") }
        viewModelScope.launch {
            try {
                accounts.verifyCode(code, _state.value.codeMethod == "totp")
                afterSignIn()
            } catch (ex: Exception) {
                _state.update { it.copy(signingIn = false, signInError = cleanMessage(ex)) }
            }
        }
    }

    private suspend fun afterSignIn() {
        _state.update { it.copy(signingIn = false, needsCode = false, signInError = "", account = store.account) }
        refreshQuota()
        loadDirectory()
    }

    fun signOut() {
        if (CoreController.phase.value == CoreController.Phase.Connected) CoreController.stop()
        accounts.logout()
        _state.update {
            it.copy(account = Account(), quotaLeft = 0, quotaMax = 0, quotaUnlimited = false)
        }
    }

    fun cancelCode() = _state.update { it.copy(needsCode = false, signInError = "") }

    fun refreshQuota() {
        if (!store.account.signedIn) return
        viewModelScope.launch {
            val entitlement = runCatching { guardian.entitlement() }.getOrNull()
            if (entitlement == null) return@launch
            val account = store.account.copy(
                unlimited = entitlement.unlimited,
                quotaLeft = entitlement.quotaRemaining,
                quotaMax = entitlement.quotaMax
            )
            store.account = account
            _state.update {
                it.copy(
                    account = account,
                    quotaUnlimited = entitlement.unlimited,
                    quotaLeft = entitlement.quotaRemaining,
                    quotaMax = entitlement.quotaMax
                )
            }
        }
    }

    // ---- settings -----------------------------------------------------------------

    fun updateSettings(transform: (Settings) -> Settings) {
        val next = transform(store.settings)
        store.settings = next
        _state.update { it.copy(settings = next) }
    }

    fun updateSetting(transform: (Settings) -> Settings) {
        updateSettings(transform)
        if (CoreController.phase.value == CoreController.Phase.Connected) applySettings(store.settings)
    }

    fun loadInstalledApps() {
        viewModelScope.launch {
            val apps = InstalledApps.list(getApplication())
            _state.update { it.copy(installed = apps) }
        }
    }

    fun toggleBlockedApp(packageName: String) {
        if (!store.settings.splitTunnelBypass) return
        val blocked = _state.value.blockedPackages.toMutableSet()
        if (!blocked.add(packageName)) blocked.remove(packageName)
        val settings = store.settings.copy(splitBlocked = blocked.sorted().joinToString(","))
        store.settings = settings
        _state.update { it.copy(settings = settings, blockedPackages = blocked) }
        CoreController.packageRules = CoreController.PackageRules(emptyList(), blocked.toList())
        if (CoreController.phase.value == CoreController.Phase.Connected) applySettings(settings)
    }

    fun copyLogs(): String = _state.value.logs.joinToString("\n")

    fun flag(code: String): String = CountryFlags.emoji(code)

    fun formatBytes(value: Long): String = Format.bytes(value)

    private fun cleanMessage(ex: Throwable): String {
        val raw = ex.message ?: return "Sign-in failed."
        return raw.replace(Regex("\\s+"), " ").trim()
    }
}
