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
        val (status, body) = get("/api/v1/fpn/token", token)
        when (status) {
            200 -> Unit
            401, 403 -> throw Refused("Mozilla rejected this session. Sign in again.")
            429 -> throw Refused("Your Firefox VPN allowance may be used up, or Guardian is rate limiting. Try again shortly.")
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
