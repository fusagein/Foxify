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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Mozilla's Remote Settings VPN edge directory.
 *
 * The same endpoint the Windows client uses. Records are grouped by country code; each
 * country carries cities, each city carries servers, and each server may carry protocol
 * entries (the ones named "connect" are the MASQUE/HTTP-3 edges Foxify dials).
 */
class ServerDirectory(private val store: Store) {

    private val json = Json { ignoreUnknownKeys = true }
    private var countries: List<Country> = emptyList()

    val all: List<Country> get() = countries

    val count: Int get() = countries.size

    init {
        store.readDirectoryCache()?.let { cached ->
            parse(cached)?.let { countries = it }
        }
    }

    /** Downloads and caches the directory; returns the number of countries on success. */
    suspend fun refresh(): Result<Int> = runCatching {
        val body = Http.getText(URL)
        val parsed = parse(body) ?: error("The server directory is empty")
        countries = parsed
        store.writeDirectoryCache(body)
        parsed.size
    }

    /**
     * The rows the location list shows. Mozilla's own REC record is hidden here because the
     * "Fastest available" row already covers it, and a country whose only city has the same
     * name gets one row, not two. Rows carry no extra captions.
     */
    fun rows(favourites: Set<String>): List<LocationRow> {
        val rows = mutableListOf<LocationRow>()
        rows += LocationRow(
            id = "auto",
            title = "Fastest available",
            subtitle = "",
            flag = "",
            countryCode = "REC",
            cityCode = "",
            isAuto = true,
            isCity = false,
            favourite = true
        )
        for (country in countries) {
            if (country.code == "REC") continue
            val live = country.cities.sumOf { city -> city.servers.count { !it.quarantined } }
            if (live == 0) continue
            rows += LocationRow(
                id = country.code,
                title = country.name,
                subtitle = "",
                flag = CountryFlags.emoji(country.code),
                countryCode = country.code,
                cityCode = "",
                isAuto = false,
                isCity = false,
                favourite = favourites.contains(country.code)
            )
            for (city in country.cities) {
                if (city.name.equals(country.name, ignoreCase = true)) continue
                val cityLive = city.servers.count { !it.quarantined }
                if (cityLive == 0) continue
                rows += LocationRow(
                    id = "${country.code}/${city.code}",
                    title = city.name,
                    subtitle = "",
                    flag = CountryFlags.emoji(country.code),
                    countryCode = country.code,
                    cityCode = city.code,
                    isAuto = false,
                    isCity = true,
                    favourite = favourites.contains(country.code)
                )
            }
        }
        return rows.distinctBy { it.id }
    }

    /** Every usable edge for a selection, in the directory's own order. */
    fun candidates(countryCode: String, cityCode: String): List<ServerRef> {
        val out = mutableListOf<ServerRef>()
        for (country in countries) {
            if (!country.code.equals(countryCode, true) && countryCode != "REC") continue
            for (city in country.cities) {
                if (cityCode.isNotEmpty() && !city.code.equals(cityCode, true)) continue
                for (edge in city.servers) {
                    if (edge.quarantined || edge.connectHost.isEmpty()) continue
                    out += ServerRef(
                        host = edge.connectHost,
                        port = edge.connectPort,
                        countryCode = country.code,
                        countryName = country.name,
                        cityCode = city.code,
                        cityName = city.name
                    )
                }
            }
        }
        return out
    }

    private fun parse(raw: String): List<Country>? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val data = root["data"] as? JsonArray ?: return null
        val byCode = LinkedHashMap<String, Country>()
        val seen = HashSet<String>()
        for (record in data) {
            val body = record.jsonObject.let { it["country"] as? JsonObject ?: it }
            var code = body.str("code").uppercase()
            var name = body.str("name")
            if (name == "Recomended") name = "Recommended"
            if (name == "CatchAll Anycast") continue
            if (code.isEmpty() || name.isEmpty()) continue
            val existing = byCode[code]
            val country = existing ?: Country(code, name, mutableListOf())
            if (existing == null) byCode[code] = country
            val cities = (body["cities"] as? JsonArray) ?: continue
            for (cityEl in cities) {
                val cityJson = cityEl.jsonObject
                val cityCode = cityJson.str("code").uppercase()
                if (cityCode.isEmpty()) continue
                val cityName = cityJson.str("name").ifEmpty { name }
                val city = (country.cities as MutableList<City>).firstOrNull { it.code == cityCode }
                    ?: City(cityCode, cityName, mutableListOf()).also {
                        (country.cities as MutableList<City>).add(it)
                    }
                val servers = (cityJson["servers"] as? JsonArray) ?: continue
                for (serverEl in servers) {
                    val server = serverEl.jsonObject
                    val host = server.str("hostname")
                    val port = server.int("port")
                    if (host.isEmpty() || port == 0) continue
                    var connectHost = host
                    var connectPort = port
                    var connectSeen = false
                    (server["protocols"] as? JsonArray)?.forEach { protoEl ->
                        val proto = protoEl.jsonObject
                        if (proto.str("name") != "connect") return@forEach
                        connectSeen = true
                        connectHost = proto.str("host").ifEmpty { host }
                        connectPort = proto.int("port").let { if (it == 0) port else it }
                    }
                    if (!connectSeen && (server["protocols"] as? JsonArray) != null) continue
                    if (!seen.add("$code|$cityCode|$connectHost:$connectPort")) continue
                    (city.servers as MutableList<Edge>).add(
                        Edge(
                            host = host,
                            port = port,
                            quarantined = server["quarantined"]?.jsonPrimitive?.content == "true",
                            connectHost = connectHost,
                            connectPort = connectPort
                        )
                    )
                }
            }
        }
        byCode.values.filter { it.cities.isNotEmpty() }
            .sortedWith(compareBy({ if (it.code == "REC") 0 else 1 }, { it.name }))
    }.getOrNull()

    private fun JsonObject.str(key: String): String =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it != "null" } ?: ""

    private fun JsonObject.int(key: String): Int =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: 0

    companion object {
        const val URL =
            "https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/vpn-serverlist/records"
    }
}

/** ISO country code to the flag emoji; the same mapping the Windows client draws. */
object CountryFlags {
    fun emoji(code: String): String {
        val normalized = if (code.length == 3) Iso3.toIso2(code) else code
        if (normalized.length != 2 || normalized.any { !it.isLetter() }) return ""
        val up = normalized.uppercase()
        val first = 0x1F1E6 + (up[0] - 'A')
        val second = 0x1F1E6 + (up[1] - 'A')
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }
}

/** Older cached directories used three-letter codes; map the common ones. */
object Iso3 {
    private val map = mapOf(
        "USA" to "US", "DEU" to "DE", "NLD" to "NL", "FRA" to "FR", "GBR" to "GB",
        "JPN" to "JP", "CAN" to "CA", "SWE" to "SE", "AUS" to "AU", "CHE" to "CH",
        "ITA" to "IT", "ESP" to "ES", "POL" to "PL", "BRA" to "BR", "IND" to "IN",
        "SGP" to "SG", "KOR" to "KR", "MEX" to "MX", "ZAF" to "ZA", "TUR" to "TR"
    )

    fun toIso2(code: String): String = map[code.uppercase()] ?: ""
}
