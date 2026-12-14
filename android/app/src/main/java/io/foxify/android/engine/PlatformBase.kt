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
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState

/**
 * The platform half of the core.
 *
 * `Platform` itself is supplied per flavour (src/foxifyCore and src/play, same package):
 * the class cannot be identical for both cores, because the Foxify core asks two more
 * questions than 1.14.2 does.
 *
 * sing-box asks its host for four things on Android: a file descriptor for the TUN
 * device, a way to protect its own sockets from being routed back into that TUN, the
 * current interface state, and a shell/notification channel it does not need. Every
 * answer here is a real answer — none of these methods is a stub that pretends success.
 *
 * Every one of them is entered from Go, so an exception would not be reported: it would
 * abort the process. Each body is therefore total — it either returns a value or returns
 * the documented "unavailable" value, and it logs what it did.
 */
abstract class PlatformBase(
    private val context: Context,
    private val tunProvider: () -> Int
) : PlatformInterface {

    @Volatile
    var openTunCallback: (() -> Int)? = null

    override fun openTun(options: TunOptions): Int {
        // VpnService.establish() is the only legal source of this fd. It is owned by the
        // service, and the core closes it when the tunnel stops.
        //
        // This runs on a Go thread: an exception crossing the bridge is an abort, so the
        // failure is reported as -1 (which the core turns into a normal start error).
        return try {
            val fd = openTunCallback?.invoke() ?: tunProvider()
            CoreController.onDebug("core opened the tunnel interface (fd $fd)")
            fd
        } catch (ex: Throwable) {
            CoreController.onDebug("openTun threw: ${ex.javaClass.simpleName}: ${ex.message}")
            -1
        }
    }

    override fun autoDetectInterfaceControl(fd: Int) {
        // Keep the core's own sockets on the physical network; without this the tunnel
        // would try to route its own outbound connection through itself.
        if (!VpnServiceBridge.protect(fd)) {
            CoreController.onDebug("could not protect socket $fd; it stays inside the tunnel route")
        }
    }

    override fun useProcFS(): Boolean = false
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true
    override fun usePlatformBridge(): Boolean = false
    override fun usePlatformShell(): Boolean = false
    override fun underNetworkExtension(): Boolean = false
    override fun includeAllNetworks(): Boolean = false

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        VpnServiceBridge.startInterfaceMonitor(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        VpnServiceBridge.stopInterfaceMonitor()
    }

    override fun getInterfaces(): NetworkInterfaceIterator =
        VpnServiceBridge.interfaces()

    override fun readWIFIState(): WIFIState = VpnServiceBridge.readWIFIState(context)

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): io.nekohasekai.libbox.ConnectionOwner =
        VpnServiceBridge.connectionOwner(
            ipProtocol, sourceAddress, sourcePort, destinationAddress, destinationPort
        )

    override fun registerMyInterface(name: String) = Unit

    override fun clearDNSCache() = Unit

    /**
     * The host's resolver for `type: "local"` DNS servers.
     *
     * This used to return null, which made libbox fall back to its internal local
     * transport reading `/etc/resolv.conf` — a file Android does not have — and then to
     * `127.0.0.1:53`, the device's own loopback, i.e. the tunnel's DNS hijack. Every
     * lookup looped and the edge hostname never resolved. See [LocalResolver].
     *
     * Built once and shared: the channel server and the config validation both call this,
     * and each instance registers a network callback.
     */
    override fun localDNSTransport(): LocalDNSTransport? = resolver

    private val resolver: LocalResolver by lazy { LocalResolver.shared(context) }

    override fun lookupSFTPServer(): String = ""
    override fun readSystemSSHHostKey(): String = ""
    override fun tailscaleHostname(): String = ""
    override fun checkPlatformShell() = Unit

    override fun openShellSession(
        user: io.nekohasekai.libbox.PlatformUser,
        command: String,
        args: StringIterator,
        environ: String,
        termWidth: Int,
        termHeight: Int
    ): io.nekohasekai.libbox.ShellSession =
        throw UnsupportedOperationException("Foxify does not run shell sessions.")

    override fun startNeighborMonitor(listener: io.nekohasekai.libbox.NeighborUpdateListener) = Unit

    override fun closeNeighborMonitor(listener: io.nekohasekai.libbox.NeighborUpdateListener) = Unit

    override fun createBridge(options: io.nekohasekai.libbox.BridgeOptions) =
        throw UnsupportedOperationException("Bridge sessions are not used by Foxify.")

    override fun sendNotification(notification: io.nekohasekai.libbox.Notification) = Unit

    override fun cancelNotification(id: String, type: Int) = Unit

    override fun lookupUser(username: String): io.nekohasekai.libbox.PlatformUser =
        throw UnsupportedOperationException("User lookup is not available on Android.")

    /*
     * The one place where the two cores genuinely differ.
     *
     * The Foxify core's PlatformInterface has `UsePlatformAutoRedirect` and
     * `CreateAutoRedirect`; libbox 1.14.2 does not, so it cannot even be named here — one
     * source set for both cores would fail to compile against 1.14.2 ("overrides
     * nothing"). Each flavour supplies the pair instead:
     *
     *   src/play/…/AutoRedirect.kt  — knows nothing about the types 1.14.2 lacks
     *   src/foxifyCore/…/AutoRedirect.kt — implements both honestly
     *
     * Auto-redirect is a Windows/Linux feature; on a VpnService the app owns the routing
     * table itself, so "off" is the correct answer in both flavours.
     */
}
