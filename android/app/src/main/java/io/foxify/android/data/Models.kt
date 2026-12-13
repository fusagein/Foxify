package io.foxify.android.data

import kotlinx.serialization.Serializable

/** Everything the client persists, in one document. */
@Serializable
data class Settings(
    val countryCode: String = "REC",
    val cityCode: String = "",
    val dnsProvider: String = "mozilla",       // mozilla | cloudflare | quad9 | custom
    val customDoh: String = "",
    val mtu: Int = 9000,
    val ipv6: Boolean = true,
    val bypassLan: Boolean = true,
    val blockQuic: Boolean = false,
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
