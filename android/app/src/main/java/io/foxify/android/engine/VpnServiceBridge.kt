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
 */
object VpnServiceBridge {

    private var service: FoxifyVpnService? = null
    private var monitor: InterfaceUpdateListener? = null
    private var registered: ConnectivityManager.NetworkCallback? = null

    fun attach(instance: FoxifyVpnService) { service = instance }
    fun detach() { service = null }

    /** Exempts a socket from the VPN so the core can reach the real network. */
    fun protect(fd: Int): Boolean = service?.protect(fd) ?: false

    fun startInterfaceMonitor(listener: InterfaceUpdateListener) {
        val context = service ?: return
        monitor = listener
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun refresh() {
                val network = activeNetwork(cm) ?: return
                val described = describe(cm, network) ?: return
                val caps = cm.getNetworkCapabilities(network)
                listener.updateDefaultInterface(
                    described.name,
                    described.index,
                    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
                    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true
                )
                listener.updateNetworkPath(
                    if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) "wifi" else "cellular"
                )
            }
            override fun onAvailable(network: Network) = refresh()
            override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) = refresh()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
        }
        registered = callback
        runCatching { cm.registerDefaultNetworkCallback(callback) }
    }

    fun stopInterfaceMonitor() {
        val cm = service?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        registered?.let { runCatching { cm?.unregisterNetworkCallback(it) } }
        registered = null
        monitor = null
    }

    private fun activeNetwork(cm: ConnectivityManager): Network? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.activeNetwork
        else @Suppress("DEPRECATION") cm.allNetworks.firstOrNull()

    private fun describe(cm: ConnectivityManager, network: Network): NetworkInterface? {
        val props = cm.getLinkProperties(network) ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        val name = props.interfaceName ?: return null
        val node = NetworkInterface()
        node.name = name
        node.index = runCatching {
            java.net.NetworkInterface.getByName(name)?.index ?: 0
        }.getOrDefault(0)
        node.mtu = if (props.mtu > 0) props.mtu else 1500
        node.addresses = StringList(props.linkAddresses.map {
            "${it.address.hostAddress}/${it.prefixLength}"
        })
        node.dnsServer = StringList(props.dnsServers.mapNotNull { it.hostAddress })
        node.gateway = StringList(
            listOfNotNull(props.routes.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress)
        )
        node.metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        node.type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkInterfaceType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkInterfaceType.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkInterfaceType.ETHERNET
            else -> NetworkInterfaceType.OTHER
        }
        node.flags = flagsFor(name)
        return node
    }

    private fun flagsFor(name: String): Int = runCatching {
        java.net.NetworkInterface.getByName(name)?.let { iface ->
            (if (iface.isUp) 1 else 0) or (if (iface.isLoopback) 8 else 0)
        } ?: 0
    }.getOrDefault(0)

    /** Interface snapshot for the core's own resolver and route decisions. */
    fun interfaces(): NetworkInterfaceIterator {
        val list = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .map { iface ->
                    NetworkInterface().apply {
                        name = iface.name
                        index = iface.index
                        mtu = runCatching { iface.mtu }.getOrDefault(1500)
                        addresses = StringList(
                            iface.interfaceAddresses.map {
                                "${it.address.hostAddress}/${it.networkPrefixLength}"
                            }
                        )
                        flags = (if (iface.isUp) 1 else 0)
                        dnsServer = StringList(emptyList())
                        gateway = StringList(emptyList())
                        metered = false
                        type = NetworkInterfaceType.OTHER
                    }
                }
        }.getOrDefault(emptyList())
        return ListIteratorAdapter(list)
    }

    // connectionInfo has been deprecated since S; the core only needs the SSID/BSSID and
    // there is no public replacement, so the deprecation is silenced once, here.
    fun readWIFIState(context: Context): WIFIState {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return runCatching {
            val info = wifi?.connectionInfo
            // gomobile exposes these as getSSID()/getBSSID(), i.e. the ssid/bssid properties.
            WIFIState(info?.ssid?.trim('"') ?: "", info?.bssid ?: "")
        }.getOrDefault(WIFIState("", ""))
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
        val packages = service?.packageManager?.getPackagesForUid(uid) ?: emptyArray()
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

/** Kept as constants so the interface-type mapping reads like the core's own enum. */
private object NetworkInterfaceType {
    const val WIFI = 1
    const val CELLULAR = 2
    const val ETHERNET = 3
    const val OTHER = 0
}
