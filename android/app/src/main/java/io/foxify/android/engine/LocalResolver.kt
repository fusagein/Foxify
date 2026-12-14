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
import android.net.DnsResolver
import android.net.Network
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.Func
import io.nekohasekai.libbox.LocalDNSTransport
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.Executors

/**
 * The host's own resolver, handed to the core as `type: "local"`.
 *
 * This is the piece that made the tunnel come up and carry nothing.
 *
 * sing-box's `local` DNS server on Android cannot read `/etc/resolv.conf` — there is
 * none. When the host does not supply a platform resolver, libbox falls back to the
 * internal `local` transport whose default servers are `127.0.0.1:53` and `[::1]:53`,
 * i.e. the loopback of a phone whose DNS is hijacked into the tunnel by the app itself:
 * every lookup was sent back into the tunnel it was meant to bootstrap. The core then
 * never resolved the edge hostname, and because `proxy-out.domain_resolver` and
 * `route.default_domain_resolver` both point at `local-dns`, nothing resolved at all.
 *
 * The official Android client implements this exact interface (`bg/LocalResolver.kt`
 * in SagerNet/sing-box-for-android) with `DnsResolver.rawQuery` against the underlying
 * network. This follows that shape:
 *
 *  - the query is sent on the *default physical network* — never on the VPN network —
 *    so the answer does not depend on the tunnel that is trying to start;
 *  - API 29+ sends the whole DNS message through `DnsResolver.rawQuery` and returns the
 *    raw answer (`raw() == true`), so every record type works;
 *  - API 26–28 answers only A/AAAA through `Network.getAllByName`, which is what libbox
 *    asks for when `raw()` is false.
 *
 * One deliberate difference: the underlying network is tracked from the app's own
 * `ConnectivityManager` callbacks, because registration happens before the core's own
 * interface monitor is up. A failed lookup is returned as an error code rather than an
 * exception thrown across the Go bridge, since an exception there aborts the process.
 */
class LocalResolver(context: Context) : LocalDNSTransport {

    private val app = context.applicationContext
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "foxify-local-dns").apply { isDaemon = true }
    }

    init {
        // One watcher for the whole process: the resolver and the core's interface monitor
        // both need the physical network, and two callbacks on the same ConnectivityManager
        // would disagree about which network is current.
        UnderlyingNetwork.install(app)
    }

    /** The network DNS queries leave on: the physical one, never the VPN's own. */
    private fun targetNetwork(): Network? = UnderlyingNetwork.get(app)

    /** libbox asks this before choosing between raw exchange and plain lookups. */
    override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /**
     * One full DNS message, answered by Android's resolver on the underlying network.
     *
     * The message is a packed DNS packet; the answer is a packed DNS packet. A negative
     * answer (NXDOMAIN, SERVFAIL, no route) is reported through the context's own error
     * callbacks, never by throwing: Go calls this from a thread where an exception is a
     * process abort.
     */
    override fun exchange(context: ExchangeContext, message: ByteArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            context.errnoCode(android.system.OsConstants.EINVAL)
            return
        }
        exchangeRaw(context, message)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exchangeRaw(context: ExchangeContext, message: ByteArray) {
        val target = targetNetwork()
        val signal = CancellationSignal()
        var cancelled = false
        runCatching {
            context.onCancel(object : Func {
                override fun invoke() {
                    if (!cancelled) {
                        cancelled = true
                        signal.cancel()
                    }
                }
            })
        }
        if (target == null) {
            context.errnoCode(android.system.OsConstants.ENETUNREACH)
            return
        }
        val callback = object : DnsResolver.Callback<ByteArray> {
            override fun onAnswer(answer: ByteArray, rcode: Int) {
                if (cancelled) return
                runCatching {
                    if (rcode == 0) context.rawSuccess(answer) else context.errorCode(rcode)
                }.onFailure { context.errnoCode(android.system.OsConstants.EIO) }
            }

            override fun onError(error: DnsResolver.DnsException) {
                if (cancelled) return
                runCatching {
                    val cause = error.cause
                    if (cause is android.system.ErrnoException) {
                        context.errnoCode(cause.errno)
                    } else {
                        context.errorCode(2) // SERVFAIL
                    }
                }.onFailure { context.errnoCode(android.system.OsConstants.EIO) }
            }
        }
        runCatching {
            DnsResolver.getInstance().rawQuery(
                target,
                message,
                DnsResolver.FLAG_NO_RETRY,
                executor,
                signal,
                callback
            )
        }.onFailure { error ->
            CoreController.onDebug(
                "local DNS raw query could not be sent: ${error.javaClass.simpleName}: ${error.message}"
            )
            context.errnoCode(android.system.OsConstants.EIO)
        }
    }

    /**
     * A/AAAA lookup, for API 26–28 where raw queries are unavailable.
     *
     * `network` is `"ip4"` or `"ip6"`; anything else is refused, because libbox only asks
     * for those two on old releases. Answers are newline-separated addresses, the format
     * `ExchangeContext.success` parses.
     */
    override fun lookup(context: ExchangeContext, network: String, domain: String) {
        val target = targetNetwork()
        if (target == null) {
            context.errnoCode(android.system.OsConstants.ENETUNREACH)
            return
        }
        // DNS record type numbers, as DnsResolver.TYPE_A / TYPE_AAAA define them. Written
        // as numbers because those constants only exist from API 29 and this branch also
        // runs on API 26–28.
        val family = when {
            network.endsWith("4") -> 1    // TYPE_A
            network.endsWith("6") -> 28   // TYPE_AAAA
            else -> {
                context.errnoCode(android.system.OsConstants.EINVAL)
                return
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryModern(context, target, domain, family)
            return
        }
        executor.execute {
            try {
                @Suppress("DEPRECATION")
                val answer = target.getAllByName(domain)
                runCatching { context.success(answer.mapNotNull { it.hostAddress }.joinToString("\n")) }
            } catch (_: UnknownHostException) {
                runCatching { context.errorCode(3) } // NXDOMAIN
            } catch (_: Throwable) {
                runCatching { context.errnoCode(android.system.OsConstants.EIO) }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryModern(context: ExchangeContext, target: Network, domain: String, family: Int) {
            // raw() is true on these releases, so libbox does not call this path; answer
            // it anyway rather than leave a silent gap if a future core does.
            val signal = CancellationSignal()
            val callback = object : DnsResolver.Callback<List<InetAddress>> {
                override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                    if (rcode == 0) {
                        val text = answer.mapNotNull { it.hostAddress }.joinToString("\n")
                        runCatching { context.success(text) }
                    } else {
                        runCatching { context.errorCode(rcode) }
                    }
                }

                override fun onError(error: DnsResolver.DnsException) {
                    runCatching {
                        val cause = error.cause
                        if (cause is android.system.ErrnoException) context.errnoCode(cause.errno)
                        else context.errorCode(2) // SERVFAIL
                    }
                }
            }
            runCatching {
                DnsResolver.getInstance().query(
                    target, domain, family, DnsResolver.FLAG_NO_RETRY, executor, signal, callback
                )
            }.onFailure { context.errnoCode(android.system.OsConstants.EIO) }
    }

    companion object {
        /** One resolver per process: each instance allocates its own thread pool. */
        @Volatile
        private var instance: LocalResolver? = null

        fun shared(context: Context): LocalResolver =
            instance ?: synchronized(this) {
                instance ?: LocalResolver(context.applicationContext).also { instance = it }
            }

        /** The state line the Diagnostics screen shows for `type: local`. */
        fun describe(context: Context): String = shared(context).describe()
    }

    /** Addresses of the underlying network's DNS servers, for diagnostics. */
    fun describe(): String {
        val target = targetNetwork() ?: return "no underlying network"
        val properties = UnderlyingNetwork.linkProperties(target, app)
            ?: return "no link properties"
        val servers = properties.dnsServers.mapNotNull { it.hostAddress }.joinToString(", ")
        return "iface=${properties.interfaceName ?: "?"} dns=[${servers.ifEmpty { "none" }}]"
    }
}
