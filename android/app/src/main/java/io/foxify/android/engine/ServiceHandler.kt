package io.foxify.android.engine

import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.SystemProxyStatus

/**
 * The core's callbacks into the app.
 *
 * Three of these do real work: stop, reload and debug messages. The others exist because
 * the interface has them; each one answers honestly rather than pretending to succeed —
 * notably the system proxy, which a phone does not have, and the SSH agent, which is
 * reported as unavailable instead of as descriptor zero.
 */
class ServiceHandler(private val service: FoxifyVpnService) : CommandServerHandler {

    override fun serviceStop() {
        CoreController.stopTunnel()
    }

    override fun serviceReload() {
        service.reloadTunnel()
    }

    override fun setSystemProxyEnabled(enabled: Boolean) = Unit

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
        // gomobile generates `getEnabled`/`setEnabled`, so the Kotlin property is `enabled`.
        available = false
        enabled = false
    }

    override fun connectSSHAgent(): Int = -1

    override fun writeDebugMessage(message: String) {
        CoreController.onDebug(message)
    }

    override fun triggerNativeCrash() = Unit
}
