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

package io.foxify.android.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The smallest HTTP surface the client needs, on top of the platform's own stack.
 *
 * Control-plane traffic never uses the tunnel: these requests are made before the
 * tunnel exists (sign-in, directory) or on its behalf, and Java's HttpURLConnection
 * opens plain sockets that the VpnService deliberately protects.
 *
 * What changed for Iran: the control plane answers an Iranian IP with HTTP 451
 * (`unavailable_in_region`) while the VPN edges themselves are reachable. So each
 * request may carry an optional *upstream proxy* the user already runs (v2rayN, a
 * sing-box mixed port, another machine). Only the control plane uses it — the tunnel
 * never does. The proxy is applied through `URL.openConnection(proxy)`, so TLS, SNI
 * and certificate verification stay exactly as they are; nothing is hand-rolled.
 *
 * A `java.net.Proxy` of type HTTP makes Java issue `CONNECT host:port` through the
 * proxy; a SOCKS proxy makes Java do the SOCKS handshake. Java resolves the request
 * hostname before dialing a SOCKS proxy, which is fine here: the hosts involved are
 * Firefox Accounts and vpn.mozilla.org, both reachable through DNS from Iran — it is
 * the HTTP layer, not DNS, that Mozilla blocks. If a future host is also DNS-blocked,
 * supplying it as an IP in the URL sidesteps the local resolver.
 */
object Http {

    private const val TIMEOUT_MS = 30_000

    /** host:port + protocol for an upstream proxy, resolved only when a request runs. */
    data class Upstream(val host: String, val port: Int, val socks: Boolean)

    /**
     * The user's upstream proxy, or null for direct requests.
     *
     * Stored as text rather than a [Proxy] because building a `Proxy` needs a resolved
     * address, and resolving on the thread that saved the setting would be a network call
     * on the main thread. The address is turned into a `Proxy` inside the IO-dispatched
     * request instead.
     */
    private val upstreamProxy = AtomicReference<Upstream?>(null)

    /** True when an upstream proxy is configured and valid. */
    val hasUpstream: Boolean get() = upstreamProxy.get() != null

    /**
     * Replaces the upstream proxy from settings text.
     *
     * Accepted forms: `http://host:port`, `socks5://host:port`, or bare `host:port`
     * (treated as `http://`). Empty text clears it. Invalid text leaves the previous
     * value untouched and returns false, so a half-typed address never turns every
     * request into an error that names neither the field nor the typo.
     */
    fun setUpstream(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            upstreamProxy.set(null)
            return true
        }
        val parsed = parse(trimmed) ?: return false
        upstreamProxy.set(parsed)
        return true
    }

    /** `host:port` (with optional scheme) -> [Upstream], or null when malformed. */
    fun parse(text: String): Upstream? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        val socks = when {
            lower.startsWith("socks5://") -> true
            lower.startsWith("http://") -> false
            lower.startsWith("https://") -> false
            lower.contains("://") -> return null
            else -> false // bare host:port is an HTTP proxy
        }
        val authority = if (trimmed.contains("://")) {
            trimmed.substringAfter("://").substringBefore('/')
        } else {
            trimmed.substringBefore('/')
        }
        if (authority.isEmpty() || authority.contains('@')) return null
        val colon = authority.lastIndexOf(':')
        if (colon <= 0 || colon == authority.length - 1) return null
        val host = authority.substring(0, colon).trim('[', ']')
        val port = authority.substring(colon + 1).toIntOrNull() ?: return null
        if (port !in 1..65535 || host.isEmpty() || host.any { it.isWhitespace() }) return null
        return Upstream(host, port, socks)
    }

    /** Turns a parsed upstream into a [Proxy] with a resolved address, on a worker thread. */
    private fun toProxy(upstream: Upstream): Proxy? {
        val address = runCatching { InetSocketAddress(upstream.host, upstream.port) }.getOrNull()
            ?: return null
        if (address.isUnresolved) return null
        return Proxy(if (upstream.socks) Proxy.Type.SOCKS else Proxy.Type.HTTP, address)
    }

    /** True when the text is empty or a syntactically valid proxy address. */
    fun validUpstream(text: String): Boolean = text.isBlank() || parse(text) != null

    suspend fun getText(
        url: String,
        bearer: String = "",
        userAgent: String = DEFAULT_UA,
        viaProxy: Proxy? = null
    ): String = withContext(Dispatchers.IO) {
        val (status, body) = request("GET", url, null, bearer, userAgent, proxy = viaProxy)
        if (status !in 200..299) throw ApiException(status, body)
        body
    }

    suspend fun postJson(
        url: String,
        body: String,
        bearer: String = "",
        userAgent: String = DEFAULT_UA,
        headers: Map<String, String> = emptyMap(),
        viaProxy: Proxy? = null
    ): String = withContext(Dispatchers.IO) {
        val (status, text) = request("POST", url, body, bearer, userAgent, headers, viaProxy)
        if (status !in 200..299) throw ApiException(status, text)
        text
    }

    private fun request(
        method: String,
        url: String,
        payload: String?,
        bearer: String,
        userAgent: String,
        extra: Map<String, String> = emptyMap(),
        proxy: Proxy? = null
    ): Pair<Int, String> {
        val chosen = (proxy ?: upstreamProxy.get()?.let(::toProxy))
        val connection = (if (chosen != null) URL(url).openConnection(chosen) else URL(url).openConnection())
            as HttpURLConnection
        connection.apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            if (bearer.isNotEmpty()) setRequestProperty("Authorization", "Bearer $bearer")
            for ((key, value) in extra) setRequestProperty(key, value)
            if (payload != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (payload != null) connection.outputStream.use { it.write(payload.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return status to text
        } catch (io: IOException) {
            val reason = io.message ?: "Network unavailable"
            throw ApiException(0, if (chosen != null) "$reason (via upstream proxy)" else reason)
        } finally {
            connection.disconnect()
        }
    }

    const val DEFAULT_UA = "MozillaVPN/2.24.0 (sys:android)"
}

class ApiException(val status: Int, val body: String) :
    Exception("HTTP $status" + if (body.isBlank()) "" else ": ${body.take(240)}")
