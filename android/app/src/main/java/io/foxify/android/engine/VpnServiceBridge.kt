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
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import java.net.InetAddress
import java.net.InetSocketAddress
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.WIFIState

/**
 * Bridges the core to Android's own networking.
 *
 * The core asks three questions here: "may I keep this socket out of the tunnel?",
 * "what does the network look like right now?" and "which app owns this connection?".
 * Each is answered from the system APIs the OS provides for exactly that purpose.
 *
 * Everything below this line is called from Go, so two rules apply to every method:
 * nothing may throw, and every string handed over must be in the one format the core
 * parses without checking. A throw or an unparsable string aborts the whole process —
 * there is no Java exception to catch and no crash dialog, only a dead app.
 */
object VpnServiceBridge {

    private var service: FoxifyVpnService? = null
    /** Last interface snapshot, so the log records changes instead of one line per ask. */
    private var lastSnapshot: String = ""
    private var monitor: InterfaceUpdateListener? = null
    private var registered: ConnectivityManager.NetworkCallback? = null
    private var monitorActive = false

    fun attach(instance: FoxifyVpnService) { service = instance }
    fun detach() { service = null }

    /** Exempts a socket from the VPN so the core can reach the real network. */
    fun protect(fd: Int): Boolean = runCatching { service?.protect(fd) ?: false }.getOrDefault(false)

    /**
     * Starts the default-network monitor.
     *
     * Exactly one OS callback is registered at a time. The core may call this twice (a
     * reload re-creates its monitor), and registering twice used to leave the old
     * callback delivering events to a dead listener.
     */
    @Synchronized
    fun startInterfaceMonitor(listener: InterfaceUpdateListener) {
        val context = service ?: return
        monitor = listener
        if (monitorActive) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun deliver() {
                monitor?.let { refresh(cm, it) }
            }
            override fun onAvailable(network: Network) { deliver() }
            override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) { deliver() }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { deliver() }
            override fun onLost(network: Network) { deliver() }
        }
        val ok = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        if (!ok) {
            CoreController.onDebug("network monitor could not be registered; the core will use its own")
            return
        }
        registered = callback
        monitorActive = true
        // The first update must arrive before the core asks for it, or the route setup
        // starts with no default interface and no way out.
        refresh(cm, listener)
    }

    @Synchronized
    fun stopInterfaceMonitor() {
        val cm = service?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        registered?.let { runCatching { cm?.unregisterNetworkCallback(it) } }
        registered = null
        monitor = null
        monitorActive = false
    }

    /**
     * Pushes the current default network into the core.
     *
     * The interface index is the only thing that matters: the core looks the interface up
     * by index, and -1 is its explicit "no network" signal. It is therefore never sent a
     * guessed or zero index.
     */
    private fun refresh(cm: ConnectivityManager, listener: InterfaceUpdateListener) {
        try {
            // The *physical* network, never `cm.activeNetwork`: while the tunnel is up the
            // latter is the VPN network for this process, so the core would be told its
            // default interface is the TUN it just created and every "direct" socket
            // would try to leave through itself. Upstream's Android client avoids this by
            // watching the physical network separately (see UnderlyingNetwork).
            val network = UnderlyingNetwork.get(service) ?: activeNetwork(cm)
            val props = network?.let { runCatching { cm.getLinkProperties(it) }.getOrNull() }
            val name = props?.interfaceName
            val index = name?.let { runCatching { java.net.NetworkInterface.getByName(it)?.index }.getOrNull() }
            if (name == null || index == null) {
                listener.updateDefaultInterface("", -1, false, false)
                return
            }
            val caps = network.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
            val metered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
            val constrained = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED) == false
            listener.updateDefaultInterface(name, index, metered, constrained)
            listener.updateNetworkPath(
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) "wifi" else "cellular"
            )
        } catch (ex: Throwable) {
            CoreController.onDebug(
                "network monitor update failed: ${ex.javaClass.simpleName}: ${ex.message}"
            )
        }
    }

    private fun activeNetwork(cm: ConnectivityManager): Network? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.activeNetwork
        else @Suppress("DEPRECATION") cm.allNetworks.firstOrNull()

    /** The physical default network's DNS servers, for the core's own resolver display. */
    private fun physicalLinkProperties(): LinkProperties? =
        UnderlyingNetwork.linkProperties(UnderlyingNetwork.get(service))

    /**
     * Interface snapshot for the core's own resolver and route decisions.
     *
     * The address strings are the dangerous part. The core parses each one with
     * `netip.MustParsePrefix`, which panics on anything it does not like — and an IPv6
     * link-local address as Java prints it (`fe80::1%wlan0`) does not parse, because a
     * zone is not allowed in a prefix. That panic is not catchable from Kotlin: it takes
     * the process down right after the tunnel comes up, which is precisely the crash this
     * class caused. Only canonical, zone-free `address/prefix` strings are emitted here,
     * and anything that does not parse is dropped rather than risking the core.
     */
    fun interfaces(): NetworkInterfaceIterator {
        val list = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .mapNotNull { iface -> describeLocally(iface) }
        }.getOrElse {
            CoreController.onDebug("interface enumeration failed: ${it.javaClass.simpleName}")
            emptyList()
        }
        // `addresses` is a gomobile StringIterator, not a Kotlin list: it has no
        // joinToString, so the log reads it the way the core does.
        val snapshot = list.joinToString("; ") { iface ->
            val text = runCatching {
                val parts = mutableListOf<String>()
                val iterator = iface.addresses
                while (iterator.hasNext()) parts += iterator.next() ?: break
                parts.joinToString(",")
            }.getOrDefault("?")
            "${iface.name}#${iface.index} mtu=${iface.mtu} [$text]"
        }
        if (snapshot != lastSnapshot) {
            lastSnapshot = snapshot
            LogBook.net("interfaces: $snapshot")
        }
        return ListIteratorAdapter(list)
    }

    private fun describeLocally(iface: java.net.NetworkInterface): NetworkInterface? {
        val name = iface.name ?: return null
        val index = runCatching { iface.index }.getOrDefault(0)
        if (index <= 0) return null

        /*
         * An interface address is reported in two forms and the core needs both:
         *
         *  - `address`  — the interface's own address as a /32 or /128. This is what the
         *                 core binds its outbound sockets to.
         *  - `prefix`   — the *network* the address belongs to, with the host bits
         *                 cleared. This is what it installs as a route.
         *
         * They used to be the same string (`192.168.1.42/24`), which is a prefix with host
         * bits set: not a route, and not the interface address either. Routing decisions
         * were made on a network that does not exist, which is one of the reasons the
         * tunnel could come up and still not carry a packet.
         */
        val prefixes = runCatching {
            iface.interfaceAddresses.mapNotNull { known ->
                networkOf(known.address, known.networkPrefixLength.toInt())
            }
        }.getOrDefault(emptyList())
        val addresses = runCatching {
            iface.interfaceAddresses.mapNotNull { known ->
                hostOf(known.address)
            }
        }.getOrDefault(emptyList())
        if (prefixes.isEmpty() || addresses.isEmpty()) return null

        // DNS and gateway come from the default network's LinkProperties; an interface
        // listed by the JVM does not carry them.
        val link = defaultLinkProperties()

        return NetworkInterface().apply {
            this.name = name
            this.index = index
            // 1280, not 1500: shrinking a wrong MTU is harmless, advertising more than the
            // path carries is not.
            mtu = runCatching { iface.mtu }.getOrDefault(1280).coerceIn(576, 65535)
            /*
             * One list, both forms. The core binds with entries that are plain addresses
             * and installs routes from entries that carry a prefix; it cannot ask for
             * them separately, and reporting only prefixes — which is what this did —
             * left it without a single bindable address.
             */
            this.addresses = StringList(addresses + prefixes)
            flags = runCatching { (if (iface.isUp) 1 else 0) or (if (iface.isLoopback) 8 else 0) }
                .getOrDefault(1)
            type = when {
                name.startsWith("wlan") -> NetworkInterfaceType.WIFI
                name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp") ->
                    NetworkInterfaceType.CELLULAR
                name.startsWith("eth") -> NetworkInterfaceType.ETHERNET
                else -> NetworkInterfaceType.OTHER
            }
            dnsServer = StringList(
                link?.dnsServers?.mapNotNull { hostOf(it) }.orEmpty()
            )
            gateway = StringList(
                if (link?.interfaceName == name) {
                    link.routes
                        .filter { it.isDefaultRoute && it.gateway != null }
                        .mapNotNull { it.gateway?.let(::hostOf) }
                } else emptyList()
            )
            metered = defaultNetworkMetered()
        }
    }

    private fun defaultLinkProperties(): LinkProperties? = runCatching {
        // Physical network first. `activeNetwork` would be the VPN while the tunnel is up,
        // which reports the TUN's own DNS (172.19.0.2) as the "upstream" resolver the core
        // would then query through the tunnel it is bootstrapping.
        physicalLinkProperties() ?: run {
            val context = service ?: return null
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            cm.activeNetwork?.let { cm.getLinkProperties(it) }
        }
    }.getOrNull()

    private fun defaultNetworkMetered(): Boolean = runCatching {
        val context = service ?: return false
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = UnderlyingNetwork.get(service) ?: cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    /**
     * The interface's own address, without a prefix, as the core expects it.
     *
     * A zone id (Java appends `%wlan0` to scoped IPv6) is stripped: it never appears in
     * an address the core parses, and its presence means the string would be rejected.
     */
    private fun hostOf(address: InetAddress): String? {
        val raw = address.hostAddress ?: return null
        val bare = raw.substringBefore('%')
        if (bare.isEmpty() || bare.contains('%')) return null
        return bare.takeIf { isLiteral(it) }
    }

    /**
     * The network an address belongs to, host bits cleared: `192.168.1.42/24` becomes
     * `192.168.1.0/24`. This is the form a route needs.
     */
    private fun networkOf(address: InetAddress, rawPrefix: Int): String? {
        val bytes = address.address ?: return null
        val max = bytes.size * 8
        val prefix = rawPrefix.coerceIn(0, max)
        // Clear every bit after the prefix, byte by byte.
        val out = bytes.copyOf()
        for (bit in prefix until max) {
            val i = bit / 8
            out[i] = (out[i].toInt() and (0xFF shl (7 - (bit % 8))).inv()).toByte()
        }
        val base = runCatching { InetAddress.getByAddress(out) }.getOrNull() ?: return null
        val text = hostOf(base) ?: return null
        return "$text/$prefix"
    }

    /** A plain IPv4/IPv6 literal, in the canonical shape the core parses. */
    private fun isLiteral(text: String): Boolean =
        runCatching { InetAddress.getByName(text) }.isSuccess &&
            (if (text.contains(':')) text.count { it == ':' } in 2..8
             else text.count { it == '.' } == 3)

    /**
     * Renders one address as `address/prefix`, in a form `netip.ParsePrefix` accepts.
     *
     * IPv4 is written as dotted quad; IPv6 is written zone-free and compressed. A prefix
     * length outside the address family's range is clamped, never passed through.
     */
    @Suppress("unused")
    private fun prefixOf(address: InetAddress, rawPrefix: Int): String? {
        val raw = address.hostAddress ?: return null
        // Strip a zone id ("%wlan0"), which Java appends to scoped IPv6 addresses.
        val bare = raw.substringBefore('%')
        val isV6 = bare.contains(':')
        val max = if (isV6) 128 else 32
        val prefix = rawPrefix.coerceIn(0, max)
        // Reject anything that is not a plain literal: host names cannot appear here, and
        // a malformed literal must not reach the core.
        return "$bare/$prefix".takeIf { parses(it) }
    }

    /** Local copy of the parse rules, so a bad string is dropped before the core sees it. */
    private fun parses(cidr: String): Boolean {
        val parts = cidr.split("/")
        if (parts.size != 2) return false
        val address = parts[0]
        val prefix = parts[1].toIntOrNull() ?: return false
        if (address.contains('%')) return false
        val v6 = address.contains(':')
        if (prefix > (if (v6) 128 else 32)) return false
        return runCatching { InetAddress.getByName(address) }.isSuccess &&
            if (v6) address.count { it == ':' } in 2..8 else address.count { it == '.' } == 3
    }

    // connectionInfo has been deprecated since S; the core only needs the SSID/BSSID and
    // there is no public replacement, so the deprecation warning is expected here.
    fun readWIFIState(context: Context): WIFIState {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val info = runCatching { wifi?.connectionInfo }.getOrNull()
        // gomobile exposes these as getSSID()/getBSSID(), i.e. the ssid/bssid properties.
        return WIFIState(
            info?.ssid?.trim('"') ?: "",
            info?.bssid ?: ""
        )
    }

    /**
     * Which app owns a socket. Android exposes this only from Q (API 29) onwards through
     * ConnectivityManager; below that the core is told "unknown" rather than a guess.
     */
    fun connectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): ConnectionOwner {
        val owner = ConnectionOwner()
        owner.userId = -1
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return owner
        val cm = service?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return owner
        val uid = runCatching {
            cm.getConnectionOwnerUid(
                ipProtocol,
                InetSocketAddress(InetAddress.getByName(sourceAddress), sourcePort),
                InetSocketAddress(InetAddress.getByName(destinationAddress), destinationPort)
            )
        }.getOrDefault(-1)
        owner.userId = uid
        if (uid < 0) return owner
        val packages = runCatching { service?.packageManager?.getPackagesForUid(uid) }
            .getOrNull() ?: emptyArray()
        owner.setAndroidPackageNames(StringList(packages.toList()))
        owner.processPath = packages.firstOrNull() ?: ""
        return owner
    }
}

/** `StringIterator` over a Kotlin list; the core pulls values with hasNext/next. */
private class StringList(private val values: List<String>) : StringIterator {
    private var index = 0
    override fun hasNext(): Boolean = index < values.size
    override fun next(): String = values[index++]
    override fun len(): Int = values.size
}

private class ListIteratorAdapter(
    private val values: List<NetworkInterface>
) : NetworkInterfaceIterator {
    private var index = 0
    override fun hasNext(): Boolean = index < values.size
    override fun next(): NetworkInterface = values[index++]
}

/**
 * The core's interface types, from `constant.InterfaceType`: wifi, cellular, ethernet,
 * other, in that order. Getting this wrong only affects labels, never parsing.
 */
private object NetworkInterfaceType {
    const val WIFI = 0
    const val CELLULAR = 1
    const val ETHERNET = 2
    const val OTHER = 3
}
