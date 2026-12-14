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
