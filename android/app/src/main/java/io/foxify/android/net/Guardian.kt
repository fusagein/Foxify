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

package io.foxify.android.net

import io.foxify.android.data.ApiException
import io.foxify.android.data.Http
import io.foxify.android.data.Store
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Guardian is Mozilla's VPN control plane: it turns an account token into a short-lived
 * proxy pass, and reports the bandwidth allowance.
 *
 * Without a real pass the tunnel cannot start, so every failure here is surfaced to the
 * user as itself ("quota exhausted", "rate limited", "sign in again") rather than as a
 * generic "could not connect".
 */
class Guardian(private val store: Store, private val accounts: FxAccounts) {

    private val json = Json { ignoreUnknownKeys = true }

    data class ProxyPass(val token: String, val expiresAt: Long)

    data class Entitlement(
        val unlimited: Boolean,
        val quotaRemaining: Long,
        val quotaMax: Long
    )

    /** Non-null when the account may not connect, with the reason to show. */
    class Refused(message: String) : Exception(message)

    /**
     * A fresh proxy pass.
     *
     * The token is left alone unless it was actually refused: forcing a refresh on every
     * connection would rotate the account session for no reason, and a revoked session
     * must surface as "sign in again" rather than silently retrying.
     */
    suspend fun fetchPass(): ProxyPass {
        val token = accounts.accessToken()
        return try {
            pass(token)
        } catch (ex: Refused) {
            if (ex.message.orEmpty().contains("activation", true)) {
                activate(token)
                pass(token)
            } else {
                throw ex
            }
        }
    }

    private suspend fun pass(token: String): ProxyPass {
        var (status, body) = get("/api/v1/fpn/token", token)
        if (status == 451) {
            // The CDN edge in front of Guardian refuses the region for this literal path
            // before the request reaches the origin. A doubled leading slash does not
            // match the edge rule while the origin still routes it to the same handler —
            // the trick the Arman client ships (guardian/region_recovery.go). One extra
            // request, no proxy needed, so it is tried first.
            val retried = get("//api/v1/fpn/token", token)
            status = retried.first
            body = retried.second
        }
        when (status) {
            200 -> Unit
            401, 403 -> throw Refused("Mozilla rejected this session. Sign in again.")
            429 -> throw Refused("Your Firefox VPN allowance may be used up, or Guardian is rate limiting. Try again shortly.")
            451 -> throw Refused(regionBlockedMessage())
            else -> throw Refused("Could not obtain a proxy pass (HTTP $status).")
        }
        val root = json.parseToJsonElement(body).jsonObject
        val jwt = root.str("token")
        if (jwt.isEmpty()) throw Refused("Guardian returned an empty proxy pass.")
        var expires = root.long("expires_at")
        if (expires > 100_000_000_000L) expires /= 1000
        jwtExpiry(jwt)?.let { expires = it }
        return ProxyPass(jwt, expires)
    }

    /** Activates the account's VPN entitlement, required once before the first pass. */
    private suspend fun activate(token: String) {
        val (status, _) = post("/api/v1/fpn/activate", token)
        if (status !in 200..299) throw Refused("activation failed with HTTP $status")
    }

    suspend fun entitlement(): Entitlement {
        val token = runCatching { accounts.accessToken() }.getOrNull() ?: return Entitlement(false, 0, 0)
        val (status, body) = get("/api/v1/fpn/status", token)
        if (status != 200) return Entitlement(false, 0, 0)
        val root = json.parseToJsonElement(body).jsonObject
        return Entitlement(
            unlimited = root["limited_bandwidth"]?.jsonPrimitive?.content == "false",
            quotaRemaining = root.long("quota_remaining"),
            quotaMax = root.long("max_bytes")
        )
    }

    private suspend fun get(path: String, token: String): Pair<Int, String> =
        try {
            val body = Http.getText(BASE + path, bearer = token, userAgent = store.settings.userAgent)
            200 to body
        } catch (ex: ApiException) {
            ex.status to ex.body
        }

    /**
     * What to tell a user whose network Mozilla refuses.
     *
     * 451 from `vpn.mozilla.org` is not a client bug and not a wrong password: Mozilla
     * (or the CDN in front of it) declines the region the request came from. The MASQUE
     * edges are reachable from the same network — it is the token request that is
     * refused. The way out is to send only the control plane over an upstream proxy,
     * which is a setting on the Settings screen.
     */
    private fun regionBlockedMessage(): String =
        if (Http.hasUpstream)
            "Mozilla refuses this region (HTTP 451) and the upstream proxy did not get around it. " +
                "Check that the proxy is running and reachable."
        else
            "Mozilla refuses this region (HTTP 451 unavailable_in_region). The VPN servers are reachable; " +
                "it is the control plane that is blocked. Set an upstream proxy in Settings and try again."

    private suspend fun post(path: String, token: String): Pair<Int, String> =
        try {
            val body = Http.postJson(BASE + path, "", bearer = token, userAgent = store.settings.userAgent)
            200 to body
        } catch (ex: ApiException) {
            ex.status to ex.body
        }

    private fun jwtExpiry(token: String): Long? {
        val parts = token.split('.')
        if (parts.size < 2) return null
        return runCatching {
            val payload = String(java.util.Base64.getUrlDecoder().decode(parts[1]))
            json.parseToJsonElement(payload).jsonObject.long("exp").takeIf { it > 0 }
        }.getOrNull()
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it != "null" } ?: ""

    private fun JsonObject.long(key: String): Long =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull ?: 0

    private companion object {
        const val BASE = "https://vpn.mozilla.org"
    }
}
