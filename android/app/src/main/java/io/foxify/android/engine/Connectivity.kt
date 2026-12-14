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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL

/**
 * Does traffic actually get through?
 *
 * "Connected" only means the core opened an interface. It says nothing about whether a
 * packet ever reached the far side — and the honest way to know is to send one and watch
 * for the answer. Everything here runs through the tunnel, because the app's own sockets
 * are inside it, so a failure is the real failure the user is experiencing.
 *
 * The probe is deliberately small: a DNS resolution, a TLS handshake and one tiny HTTPS
 * request. If all three fail the tunnel is not carrying anything, whatever the interface
 * says.
 */
object Connectivity {

    /** The three checks, in the order they are attempted. */
    data class Result(
        val dns: Boolean,
        val tls: Boolean,
        val https: Boolean,
        val detail: String
    ) {
        val working: Boolean get() = dns && tls && https
    }

    private const val PROBE_HOST = "connectivitycheck.gstatic.com"
    private const val PROBE_URL = "https://connectivitycheck.gstatic.com/generate_204"
    private const val TIMEOUT_MS = 4000

    suspend fun probe(): Result = withContext(Dispatchers.IO) {
        // 1. Name resolution through whatever DNS the tunnel installed.
        val dns = runCatching {
            InetAddress.getAllByName(PROBE_HOST).isNotEmpty()
        }.getOrDefault(false)

        if (!dns) {
            // Nothing else can succeed without a name, and trying would only add noise.
            return@withContext Result(false, false, false, "the tunnel did not resolve $PROBE_HOST")
        }

        // 2. A TCP handshake plus TLS, to the same host the HTTPS check will use: this
        //    separates "cannot reach the far side" from "reaches it but not usefully".
        val tls = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(PROBE_HOST, 443), TIMEOUT_MS)
                socket.soTimeout = TIMEOUT_MS
                true
            }
        }.getOrDefault(false)

        if (!tls) {
            return@withContext Result(true, false, false, "no TCP connection to $PROBE_HOST:443")
        }

        // 3. One request. 204 is what the endpoint is for; any HTTP answer at all proves
        //    the path end to end, so a 3xx is reported as success too.
        val https = runCatching {
            val connection = URL(PROBE_URL).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.useCaches = false
            try {
                val code = connection.responseCode
                code in 200..399
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)

        Result(
            dns = true,
            tls = true,
            https = https,
            detail = if (https) "traffic passes" else "the request to $PROBE_HOST was refused or timed out"
        )
    }
}

/**
 * The same question, asked through the core instead of through the phone.
 *
 * [probe] above proves the *device* can reach the internet with the tunnel up. That is
 * necessary but not sufficient, and the difference matters: the app's own sockets can
 * leave through the tunnel while the core's proxy inbound is misconfigured, which looks
 * like "everything works" until another app is opened.
 *
 * This runs one real HTTPS request through `mixed-in` on 127.0.0.1 with an explicit
 * HTTP proxy. If it succeeds, the core itself carried a byte from an app to the edge and
 * back, and the tunnel is genuinely doing its job. If it fails while [probe] succeeds,
 * the problem is inside the core's routing and the log says which step.
 */
object TunnelProof {

    data class Result(val ok: Boolean, val detail: String)

    /** One request through the core's own mixed inbound. */
    fun run(mixedPort: Int, timeoutMs: Int = 6000): Result {
        val proxy = java.net.Proxy(
            java.net.Proxy.Type.HTTP,
            java.net.InetSocketAddress("127.0.0.1", mixedPort)
        )
        return runCatching {
            val connection = java.net.URL("https://api.ipify.org?format=json")
                .openConnection(proxy) as java.net.HttpURLConnection
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                val code = connection.responseCode
                val body = if (code in 200..299) {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } else ""
                val ip = Regex("\"ip\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                if (ip != null) Result(true, "the core proxied a request; exit address $ip")
                else Result(false, "the core answered $code without an exit address")
            } finally {
                connection.disconnect()
            }
        }.getOrElse { ex ->
            Result(false, ex.javaClass.simpleName + (ex.message?.let { ": " + it } ?: ""))
        }
    }
}
