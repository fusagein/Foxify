package io.foxify.android.engine

import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Real TCP handshakes to the edges, measured in parallel.
 *
 * This is a heuristic for ranking, not proof that a tunnel works: the tunnel still has to
 * authenticate and pass traffic before the UI says "protected".
 */
object Latency {

    suspend fun measure(targets: List<Pair<String, Int>>, timeoutMs: Int = 1500): List<Long> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                targets.map { (host, port) ->
                    async { handshake(host, port, timeoutMs) }
                }.awaitAll()
            }
        }

    fun handshake(host: String, port: Int, timeoutMs: Int = 1500): Long = runCatching {
        Socket().use { socket ->
            val started = System.nanoTime()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            (System.nanoTime() - started) / 1_000_000
        }
    }.getOrDefault(-1)
}
