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

import kotlinx.serialization.Serializable

/** Everything the client persists, in one document. */
@Serializable
data class Settings(
    val countryCode: String = "REC",
    val cityCode: String = "",
    /**
     * Where names are resolved while the tunnel is up.
     *
     * Default is Cloudflare over DoH, carried through the tunnel (the DoH connection is
     * dialed by proxy-out, so the resolver sees the exit's address, not the device's).
     * `system` sends lookups to the phone's own resolver on the physical network: fine
     * for bootstrapping the edge, but in a country whose ISP resolver is filtered it
     * returns poisoned addresses and the tunnel then dials those. That is why it is no
     * longer the default.
     */
    val dnsProvider: String = "cloudflare",    // system | cloudflare | quad9 | custom
    val customDoh: String = "",
    val mtu: Int = 9000,
    val ipv6: Boolean = true,
    val bypassLan: Boolean = true,
    val blockQuic: Boolean = false,
    /**
     * Split the TLS ClientHello to the edge across several TCP segments.
     *
     * Iranian ISPs (MCI/TCI) drop a ClientHello carrying an unknown SNI, and the
     * measurement from net4people/bbs#489 is that fragmentation defeats it. sing-box's
     * `tls.fragment` splits at random positions inside the SNI; the Windows client has
     * had this switch for a while and the Android one never did.
     */
    val fragmentOnDpi: Boolean = false,
    /** Also split TLS records themselves (`tls.record_fragment`). */
    val recordFragment: Boolean = false,
    /**
     * Optional upstream proxy for the control plane only: `http://host:port` or
     * `socks5://host:port`, empty for direct.
     *
     * Mozilla answers an Iranian IP on `vpn.mozilla.org` with HTTP 451
     * (`unavailable_in_region`) while the MASQUE edges are reachable directly. The
     * control plane (Firefox Accounts + Guardian token) is the only part that has to
     * cross that block, so it is the only part that uses this proxy. The tunnel itself
     * never goes through it.
     */
    val upstreamProxy: String = "",
    val autoReconnect: Boolean = true,
    val connectOnLaunch: Boolean = false,
    val splitTunnelBypass: Boolean = true,
    val meteredConnections: Boolean = false,
    val favoriteCountries: String = "",
    val splitBlocked: String = "",
    val userAgent: String = "MozillaVPN/2.24.0 (sys:android)",
    /** Local proxy port (127.0.0.1). Used by excluded apps and by the in-app proof. */
    val mixedPort: Int = 1080
)

@Serializable
data class Account(
    val email: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAt: Long = 0,
    val uid: String = "",
    val unlimited: Boolean = false,
    val quotaLeft: Long = 0,
    val quotaMax: Long = 0
) {
    val signedIn: Boolean get() = accessToken.isNotEmpty() || refreshToken.isNotEmpty()
}

@Serializable
data class Usage(
    val dayEpoch: Long = 0,
    val today: Long = 0,
    val week: Long = 0,
    val month: Long = 0,
    val total: Long = 0,
    val history: Map<Long, Long> = emptyMap()
)

@Serializable
data class ServerRef(
    val host: String,
    val port: Int,
    val countryCode: String,
    val countryName: String,
    val cityCode: String,
    val cityName: String
)

data class Country(
    val code: String,
    val name: String,
    val cities: List<City>
)

data class City(
    val code: String,
    val name: String,
    val servers: List<Edge>
)

data class Edge(
    val host: String,
    val port: Int,
    val quarantined: Boolean,
    val connectHost: String,
    val connectPort: Int
)

/** A row in the Locations list: either a country, a city, or the recommended entry. */
data class LocationRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val flag: String,
    val countryCode: String,
    val cityCode: String,
    val isAuto: Boolean,
    val isCity: Boolean,
    val pingMs: Long = -1,
    val favourite: Boolean = false
)

/** Packages the user excluded from the tunnel. */
fun Settings.blockedPackages(): Set<String> =
    splitBlocked.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

fun Settings.withBlockedPackages(packages: Set<String>): Settings =
    copy(splitBlocked = packages.sorted().joinToString(","))

/** One month of byte counters, in the core's own long values. */
data class Traffic(
    val upPerSecond: Long = 0,
    val downPerSecond: Long = 0,
    val upTotal: Long = 0,
    val downTotal: Long = 0
)
