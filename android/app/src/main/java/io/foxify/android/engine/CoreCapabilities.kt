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

/**
 * What this core build can do, asked instead of assumed.
 *
 * sing-box's `http` outbound grew a second personality: strict builds accept only
 * `server`, `server_port`, `headers`, `tls`, and speak HTTP/1.1 CONNECT; the Foxify core
 * accepts `version`, `disable_version_fallback` and `dynamic_bearer_token` as well and
 * speaks HTTP/2 to the edge with a bearer token it rotates itself.
 *
 * The two are mutually exclusive, and both ways of guessing fail silently:
 *
 *  - sending the fields to a strict build → the document is rejected outright
 *    (`json: unknown field "version"`);
 *  - omitting them on the Foxify build → it resolves to HTTP/1.1, the edge answers the
 *    CONNECT with 400, and the tunnel sits there "protected" carrying nothing.
 *
 * So the capability is measured by handing the core two tiny documents and seeing which
 * one it accepts. That is cheap, deterministic, and it is the same call the app makes
 * before every connection anyway.
 */
object CoreCapabilities {

    /**
     * A minimal document with the HTTP/2 + dynamic bearer fields.
     *
     * Only the outbound matters here: `Libbox.checkConfig` builds nothing and touches no
     * network, it decodes and validates the document.
     */
    private fun modernDocument(): String = """
        {
          "log": {"disabled": true},
          "outbounds": [
            {"type": "direct", "tag": "direct-out"},
            {
              "type": "http",
              "tag": "proxy-out",
              "server": "example.com",
              "server_port": 443,
              "version": 2,
              "disable_version_fallback": true,
              "dynamic_bearer_token": true,
              "headers": {"Proxy-Authorization": "Bearer probe"},
              "tls": {"enabled": true, "server_name": "example.com"}
            }
          ]
        }
    """.trimIndent()

    /** The same outbound as the strict (1.14.x) builds understand it. */
    private fun classicDocument(): String = """
        {
          "log": {"disabled": true},
          "outbounds": [
            {"type": "direct", "tag": "direct-out"},
            {
              "type": "http",
              "tag": "proxy-out",
              "server": "example.com",
              "server_port": 443,
              "headers": {"Proxy-Authorization": "Bearer probe"},
              "tls": {"enabled": true, "server_name": "example.com"}
            }
          ]
        }
    """.trimIndent()

    /** Cached result: the answer cannot change while the process lives. */
    private var cached: String? = null

    /**
     * A short label for Diagnostics, and the switch the config builder uses.
     *
     * "http/2 + rotating bearer" means the Foxify core; "http/1.1 CONNECT" means a strict
     * build. Both are honest outcomes; what is not acceptable is not knowing.
     */
    fun http2BearerSupported(): String {
        cached?.let { return it }
        val modern = runCatching { SingBox.check(modernDocument()) }.isSuccess
        val result = when {
            modern -> "http/2 + rotating bearer"
            runCatching { SingBox.check(classicDocument()) }.isSuccess -> "http/1.1 CONNECT only"
            else -> "nothing accepted — the core rejected both document shapes"
        }
        cached = result
        return result
    }

    /** True when the core is the Foxify build (HTTP/2 + dynamic bearer token). */
    val modernHttp: Boolean
        get() = http2BearerSupported().startsWith("http/2")
}
