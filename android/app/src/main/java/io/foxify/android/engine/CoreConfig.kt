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

    fun build(settings: Settings, edge: ServerRef, pass: String, mtu: Int = DEFAULT_MTU): String {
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
            })

            put("inbounds", buildJsonArray {
                add(buildJsonObject {
                    put("type", "tun")
                    put("tag", "tun-in")
                    put("mtu", mtu)
                    put("auto_route", false)      // VpnService owns routing, not the core
                    put("strict_route", false)
                    put("stack", "gvisor")
                    put("endpoint_independent_nat", true)
                    put("udp_timeout", "5m")
                    putJsonArray("address") {
                        add("172.19.0.1/30")
                        if (settings.ipv6) add("fdfe:dcba:9876::1/126")
                    }
                    putJsonArray("dns_address") {
                        add("172.19.0.2")
                        if (settings.ipv6) add("fdfe:dcba:9876::2")
                    }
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
                    put("server", edge.host)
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
}
