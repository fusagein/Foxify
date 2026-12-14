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

import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.SystemProxyStatus

/**
 * The core's callbacks into the app.
 *
 * Every one of these is entered from Go, so an exception is not a failed call: it is a
 * dead process with no trace. Each body therefore does its work inside a guard and
 * reports what it did — a callback that cannot do its job says so instead of throwing.
 *
 * Three do real work: stop, reload and debug messages. The system proxy does not exist on
 * a phone and the SSH agent is not something Foxify offers, and both say so rather than
 * pretending to succeed.
 */
class ServiceHandler(private val service: FoxifyVpnService) : CommandServerHandler {

    override fun serviceStop() {
        runCatching { CoreController.stopTunnel() }
            .onFailure { CoreController.onDebug("stop callback failed: ${it.message}") }
    }

    override fun serviceReload() {
        runCatching { service.reloadTunnel() }
            .onFailure { CoreController.onDebug("reload callback failed: ${it.message}") }
    }

    override fun setSystemProxyEnabled(enabled: Boolean) {
        // Android has no system-wide proxy for an app to switch on; a VPN owns routes.
        CoreController.onDebug("core asked for the system proxy; Android has none, ignoring")
    }

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
        // gomobile generates `getEnabled`/`setEnabled`, so the Kotlin property is `enabled`.
        available = false
        enabled = false
    }

    override fun connectSSHAgent(): Int {
        // -1 is the interface's "no agent" answer, not descriptor zero.
        return -1
    }

    override fun writeDebugMessage(message: String) {
        runCatching { CoreController.onDebug(message) }
    }

    override fun triggerNativeCrash() {
        // The core's crash-reporting self test. Foxify never asks for one.
    }
}
