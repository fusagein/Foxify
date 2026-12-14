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

import io.foxify.android.data.ServerRef
import io.foxify.android.data.Settings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Builds the sing-box document for Android.
 *
 * Same shape as the Windows client, with one honest difference: Android has no
 * system-wide DNS switch, so DNS is hijacked on the TUN interface itself (dns_mode
 * "hijack" + dns_address), which is the platform-sanctioned way to do it.
 *
 * The outbound is a plain HTTP/2 CONNECT to the chosen Mozilla edge, with the proxy pass
 * as a bearer token. No fingerprint games, no downgrade, no fallback to direct: if the
 * edge refuses, the tunnel fails and says so.
 */
object CoreConfig {

    fun build(
        settings: Settings,
        edge: ServerRef,
        pass: String,
        mtu: Int = DEFAULT_MTU,
        edgeIp: String? = null
    ): String {
        require(edge.host.isNotEmpty()) { "Invalid edge address." }
        require(edge.port in 1..65535) { "Invalid edge port." }
        require(pass.isNotEmpty()) { "A proxy pass is required." }

        val config = buildJsonObject {
            put("log", buildJsonObject {
                // "info" is the level that reports every outbound connection; it is how
                // the Activity log shows the tunnel doing something. Quiet would mean a
                // working tunnel and a dead-looking app.
                put("level", "info")
                put("timestamp", true)
            })

            // The core can re-read the current pass from disk. Guardian passes are
            // short-lived, so a long session needs this to survive a pass rotation.
            put("experimental", buildJsonObject {
                put("cache_file", buildJsonObject { put("enabled", false) })
            })

            put("dns", buildJsonObject {
                put("servers", buildJsonArray {
                    /*
                     * "local" is the host's resolver — the system one, which on Android
                     * has already been pointed at the tunnel's own DNS address by
                     * VpnService (`addDnsServer`). So it resolves *inside* the tunnel
                     * without the core having to talk to the TUN address itself.
                     *
                     * Two mistakes were made here before and both left the app unable to
                     * resolve anything at all:
                     *
                     *  - sending the final query to a `udp` server on 172.19.0.2 with
                     *    detour proxy-out: that address lives on the interface the core
                     *    itself owns, the outbound cannot proxy a packet addressed to the
                     *    tunnel, and every lookup died;
                     *  - pinning "local" to detour direct-out: correct for resolving the
                     *    edge, but as the *final* resolver it must be allowed to answer
                     *    for ordinary names too.
                     */
                    add(buildJsonObject {
                        put("type", "local")
                        put("tag", "local-dns")
                        put("detour", "direct-out")
                    })
                    dohServer(settings)?.let { add(it) }
                })
                // DoH when the user chose a provider (it is carried by proxy-out),
                // otherwise the system resolver, which Android already routes into the
                // tunnel for us.
                put("final", if (dohServer(settings) != null) "remote-dns" else "local-dns")
                put("disable_cache", false)
                /*
                 * With IPv6 turned off the tunnel has no IPv6 route at all, so a resolver
                 * that answers AAAA first sends the edge dial at an address the device
                 * cannot reach — the classic "tunnel comes up, nothing loads" on a network
                 * where IPv6 is broken or absent (all Iranian ISPs disable it). Telling
                 * the DNS module to answer A only makes the edge resolution match the
                 * routes the tunnel actually has.
                 */
                if (!settings.ipv6) put("strategy", "ipv4_only")
            })

            put("inbounds", buildJsonArray {
                add(buildJsonObject {
                    put("type", "tun")
                    put("tag", "tun-in")
                    put("mtu", mtu)
                    put("auto_route", false)      // VpnService owns routing, not the core
                    put("strict_route", false)
                    put("stack", "gvisor")
                    /*
                     * "hijack" is the mode where the core answers DNS itself, on the
                     * addresses below. It is only correct when the *interface* carries
                     * those same addresses, which VpnService.establish() arranges from the
                     * constants next to DEFAULT_MTU. When they differ the core listens on
                     * an address that is not on the interface and every lookup is a hang —
                     * so both halves read the same constants, and the app logs them.
                     */
                    put("dns_mode", "hijack")
                    put("endpoint_independent_nat", true)
                    put("udp_timeout", "5m")
                    putJsonArray("address") {
                        add("$TUN_V4_ADDRESS/30")
                        if (settings.ipv6) add("$TUN_V6_ADDRESS/126")
                    }
                    putJsonArray("dns_address") {
                        add(TUN_V4_DNS)
                        if (settings.ipv6) add(TUN_V6_DNS)
                    }
                })
                /*
                 * The local proxy.
                 *
                 * Two real uses, neither of them decorative: an application the user
                 * excluded from the tunnel (split tunnelling) can still be pointed here,
                 * and the in-app proof can drive one request through the core itself
                 * rather than through the device stack. Loopback only — a proxy reachable
                 * from the network would carry other people's traffic.
                 */
                add(buildJsonObject {
                    put("type", "mixed")
                    put("tag", "mixed-in")
                    put("listen", "127.0.0.1")
                    put("listen_port", settings.mixedPort)
                })
            })

            put("outbounds", buildJsonArray {
                add(buildJsonObject {
                    put("type", "direct")
                    put("tag", "direct-out")
                })
                add(buildJsonObject {
                    put("type", "http")
                    put("tag", "proxy-out")
                    // The edge is dialled by address when the app could resolve it before the
                    // tunnel existed. The TLS name stays the hostname, so SNI and the
                    // certificate check do not change. Otherwise the core resolves it, and
                    // that lookup goes through the core's own DNS path.
                    put("server", edgeIp ?: edge.host)
                    put("server_port", edge.port)
                    // Resolving the edge itself must not go through the proxy it is
                    // the server for; that would be a loop with no first packet.
                    put("domain_resolver", "local-dns")

                    /*
                     * The outbound has two personalities depending on the core build, and
                     * the difference decides whether any traffic passes at all:
                     *
                     *  - the Foxify core (the one the Windows client bundles) speaks
                     *    HTTP/2 to the edge and rotates the bearer token itself; it needs
                     *    version/disable_version_fallback/dynamic_bearer_token to do it;
                     *  - a strict 1.14.x build rejects those three fields outright, and
                     *    without them falls back to HTTP/1.1 CONNECT, which an HTTP/2-only
                     *    edge answers with 400 — a tunnel that is up and carries nothing.
                     *
                     * Asked, never assumed: [CoreCapabilities] probes the core once.
                     */
                    if (CoreCapabilities.modernHttp) {
                        put("version", 2)
                        put("disable_version_fallback", true)
                        put("dynamic_bearer_token", true)
                    }
                    put("headers", buildJsonObject {
                        put("Proxy-Authorization", "Bearer $pass")
                    })
                    put("tls", buildJsonObject {
                        put("enabled", true)
                        put("server_name", edge.host)
                        /*
                         * Fragmentation. Iranian networks (MCI/TCI) drop a TLS
                         * ClientHello that carries an SNI they do not recognise; sing-box's
                         * tls.fragment splits the handshake across several TCP segments at
                         * random positions inside the server name, and record_fragment
                         * splits the TLS records themselves. Both are honoured on this
                         * outbound: the http outbound dials through the TLS dialer built in
                         * common/tls/client.go, which wraps the connection before the
                         * handshake. Verified in both core builds (1.14.2 and the Foxify
                         * core) — both carry `fragment` and `record_fragment` in
                         * OutboundTLSOptions.
                         *
                         * Off by default: with nothing inspecting handshakes it only costs
                         * one extra segment.
                         */
                        if (settings.fragmentOnDpi) put("fragment", true)
                        if (settings.recordFragment) put("record_fragment", true)
                    })
                })
            })

            put("route", buildJsonObject {
                put("rules", buildJsonArray {
                    add(buildJsonObject {
                        put("protocol", "dns")
                        put("action", "hijack-dns")
                    })
                    add(buildJsonObject {
                        put("port", 53)
                        put("action", "hijack-dns")
                    })
                    // Android's own DNS on the tunnel address: Private DNS speaks DNS over TLS
                    // to 172.19.0.2:853, and nothing hijacks that port. Refusing it makes the
                    // system fall back to plain DNS on port 53, which the hijack above answers.
                    add(buildJsonObject {
                        put("port", 853)
                        put("action", "reject")
                    })
                    // Anything addressed to the tunnel's own subnet is refused here, before the
                    // LAN bypass below. 172.19.0.0/30 lies inside 172.16.0.0/12, so without
                    // this rule the core sent its own DNS address out of the physical
                    // interface ("dial wlan0 ... i/o timeout") instead of answering it.
                    add(buildJsonObject {
                        putJsonArray("ip_cidr") {
                            add(TUN_V4_SUBNET)
                            if (settings.ipv6) add("fdfe:dcba:9876::/126")
                        }
                        put("action", "reject")
                    })
                    if (settings.bypassLan) {
                        add(buildJsonObject {
                            putJsonArray("ip_cidr") {
                                listOf(
                                    "10.0.0.0/8", "172.16.0.0/12",
                                    "192.168.0.0/16", "169.254.0.0/16"
                                ).forEach { add(it) }
                                if (settings.ipv6) {
                                    add("fc00::/7")
                                    add("fe80::/10")
                                }
                            }
                            put("outbound", "direct-out")
                        })
                    }
                    // Google's push channel (FCM / MTalk, TCP 5228-5230) is not a web port, and
                    // Mozilla's relay answers every non-web TCP port with 502 Bad Gateway. Without
                    // this rule Android cannot receive push messages at all, through the tunnel
                    // or without it. These ports are carried directly: the traffic is TLS to
                    // Google's servers, which the phone already talks to, and the tunnel does
                    // not change what Google sees. Every other non-web port still goes to
                    // proxy-out and fails there, as Mozilla's relay requires.
                    add(buildJsonObject {
                        put("network", "tcp")
                        putJsonArray("port") { add(5228); add(5229); add(5230) }
                        put("outbound", "direct-out")
                    })
                    if (settings.blockQuic) {
                        add(buildJsonObject {
                            put("network", "udp")
                            put("port", 443)
                            put("action", "reject")
                        })
                    }
                    if (!settings.ipv6) {
                        add(buildJsonObject {
                            put("ip_version", 6)
                            put("action", "reject")
                        })
                    }
                    add(buildJsonObject {
                        put("outbound", "proxy-out")
                    })
                })
                put("final", "proxy-out")
                put("auto_detect_interface", true)
                put("default_domain_resolver", "local-dns")
            })

        }
        return config.toString()
    }

    private fun dohServer(settings: Settings): JsonObject? {
        val url = when (settings.dnsProvider) {
            "cloudflare" -> "https://1.1.1.1/dns-query"
            "quad9" -> "https://9.9.9.9/dns-query"
            "custom" -> settings.customDoh.trim()
            // "mozilla" (older builds stored it) and "system" both mean the platform
            // resolver: no DoH server.
            else -> return null
        }
        if (!url.startsWith("https://")) return null
        val host = url.removePrefix("https://").substringBefore('/').substringBefore(':')
        if (host.isEmpty()) return null
        return buildJsonObject {
            put("type", "https")
            put("tag", "remote-dns")
            put("server", host)
            put("path", "/dns-query")
            if (host.any { it.isLetter() }) put("domain_resolver", "local-dns")
            put("detour", "proxy-out")
        }
    }

    /** Must match the addresses VpnService.establish() is given, or the core rejects TUN. */
    val DEFAULT_MTU = 9000

    /*
     * The tunnel's addresses, in one place.
     *
     * FoxifyVpnService builds the interface from these, and this file describes the same
     * numbers to the core. If they ever drift apart the symptom is not an error: the core
     * answers DNS on an address nothing routes to, the interface is up, the icon is green,
     * and not one name resolves.
     */
    const val TUN_V4_ADDRESS = "172.19.0.1"
    const val TUN_V4_DNS = "172.19.0.2"
    const val TUN_V4_SUBNET = "172.19.0.0/30"
    const val TUN_V6_ADDRESS = "fdfe:dcba:9876::1"
    const val TUN_V6_DNS = "fdfe:dcba:9876::2"

    /**
     * The document as the log shows it, with the pass removed.
     *
     * The bearer token is a live credential; it must never reach the log, the clipboard or
     * a shared file. Everything else is exactly what the core was handed — which is the
     * only way to tell a rejected field from a rejected server.
     */
    fun redacted(document: String): String =
        document.replace(Regex("Bearer [A-Za-z0-9._~+/-]+=*"), "Bearer <redacted>")
}
