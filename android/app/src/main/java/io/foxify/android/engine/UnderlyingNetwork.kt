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
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread

/**
 * The device's real network — the one Foxify's own traffic must leave on.
 *
 * Two places in this app need it and both were getting it wrong by asking
 * `ConnectivityManager.activeNetwork`:
 *
 *  - the core's default-interface monitor, which is told which interface its own outbound
 *    sockets should bind to. While the VPN is up, `activeNetwork` for the VPN's own app is
 *    the VPN network, so the core was told its default interface was the TUN it had just
 *    created — a route loop;
 *  - the platform DNS resolver (`LocalResolver`), which must query the physical network's
 *    resolver rather than the one it is bootstrapping.
 *
 * Android documents that `registerDefaultNetworkCallback` also reports the VPN interface
 * from Android P (it matches the default network for the process). The upstream Android
 * client works around it with `requestNetwork` before P and
 * `registerBestMatchingNetworkCallback` from S; this does the same, plus an `allNetworks`
 * fallback that filters out `TRANSPORT_VPN` for the rare device where the callback never
 * answers.
 */
object UnderlyingNetwork {

    private var manager: ConnectivityManager? = null
    private val handler by lazy {
        Handler(HandlerThread("foxify-underlying-network").apply { start() }.looper)
    }

    @Volatile
    private var current: Network? = null
    private var registered = false

    fun install(context: Context) {
        val app = context.applicationContext
        manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        watch()
    }

    @Synchronized
    private fun watch() {
        val cm = manager ?: return
        if (registered) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (isPhysical(cm, network)) current = network
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (isPhysical(cm, network)) current = network
            }

            override fun onLost(network: Network) {
                if (current == network) current = null
            }
        }
        val result = runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    cm.registerBestMatchingNetworkCallback(request, callback, handler)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                    cm.requestNetwork(request, callback, handler)
                else ->
                    @Suppress("DEPRECATION")
                    cm.registerDefaultNetworkCallback(callback, handler)
            }
        }
        registered = result.isSuccess
        current = pick(cm)
        if (!registered) {
            CoreController.onDebug("underlying network: no change callback; using the current network")
        }
    }

    /**
     * The physical default network, or null when there is none (airplane mode).
     *
     * Never returns a VPN transport: that is the interface this app created.
     */
    fun get(context: Context? = null): Network? {
        if (manager == null && context != null) install(context)
        val cm = manager ?: return null
        current?.let { if (isPhysical(cm, it)) return it }
        val picked = pick(cm)
        if (picked != null) current = picked
        return picked
    }

    fun linkProperties(network: Network?, context: Context? = null): LinkProperties? {
        val cm = manager ?: return null
        return network?.let { runCatching { cm.getLinkProperties(it) }.getOrNull() }
    }

    fun interfaceName(network: Network?): String? =
        linkProperties(network)?.interfaceName

    private fun pick(cm: ConnectivityManager): Network? {
        val all = runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks
        }.getOrDefault(emptyArray())
        // Prefer a validated network with internet access and not a VPN.
        val candidates = all.filter { isPhysical(cm, it) }
        val validated = candidates.firstOrNull { network ->
            val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: return@firstOrNull false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        return validated ?: candidates.firstOrNull()
    }

    private fun isPhysical(cm: ConnectivityManager, network: Network): Boolean {
        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: return false
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
