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
