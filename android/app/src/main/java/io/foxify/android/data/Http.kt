package io.foxify.android.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The smallest HTTP surface the client needs, on top of the platform's own stack.
 *
 * Control-plane traffic never uses the tunnel: these requests are made before the
 * tunnel exists (sign-in, directory) or on its behalf, and Java's HttpURLConnection
 * opens plain sockets that the VpnService deliberately protects.
 */
object Http {

    private const val TIMEOUT_MS = 30_000

    suspend fun getText(url: String, bearer: String = "", userAgent: String = DEFAULT_UA): String =
        withContext(Dispatchers.IO) {
            val (status, body) = request("GET", url, null, bearer, userAgent)
            if (status !in 200..299) throw ApiException(status, body)
            body
        }

    suspend fun postJson(
        url: String,
        body: String,
        bearer: String = "",
        userAgent: String = DEFAULT_UA,
        headers: Map<String, String> = emptyMap()
    ): String = withContext(Dispatchers.IO) {
        val (status, text) = request("POST", url, body, bearer, userAgent, headers)
        if (status !in 200..299) throw ApiException(status, text)
        text
    }

    private fun request(
        method: String,
        url: String,
        payload: String?,
        bearer: String,
        userAgent: String,
        extra: Map<String, String> = emptyMap()
    ): Pair<Int, String> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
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
            throw ApiException(0, io.message ?: "Network unavailable")
        } finally {
            connection.disconnect()
        }
    }

    const val DEFAULT_UA = "MozillaVPN/2.24.0 (sys:android)"
}

class ApiException(val status: Int, val body: String) :
    Exception("HTTP $status" + if (body.isBlank()) "" else ": ${body.take(240)}")
