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

import io.foxify.android.data.Account
import io.foxify.android.data.ApiException
import io.foxify.android.data.Http
import io.foxify.android.data.Store
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Firefox Accounts: the same protocol Mozilla's own VPN clients speak.
 *
 * Password stretching (PBKDF2-SHA256, 1000 rounds, PICL quickStretch) and Hawk request
 * signing are implemented here byte-for-byte; the account is a real Firefox Account, not
 * a mock. A wrong password fails with Mozilla's own error, and a session that is revoked
 * server-side stops working here too.
 */
class FxAccounts(private val store: Store) {

    private val json = Json { ignoreUnknownKeys = true }
    private var pending: Pending? = null

    private data class Pending(val sessionToken: String, val uid: String, val email: String)

    class VerificationRequired(val method: String) : Exception("Verification required: $method")

    /**
     * Signs in with email and password.
     *
     * @throws VerificationRequired when Mozilla wants a mailed code or a TOTP code; the
     * caller then collects the code and calls [verifyCode].
     */
    suspend fun login(email: String, password: String) {
        val mail = email.trim()
        require(mail.isNotEmpty() && password.isNotEmpty()) { "Email and password are required." }
        val authPw = AuthCrypto.authPw(mail, password)
        val body = json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            buildJsonObject {
                put("email", mail)
                put("authPW", authPw)
                put("verificationMethod", "email-2fa")
            }
        )
        val response = try {
            Http.postJson(loginUrl, body, userAgent = store.settings.userAgent, headers = plainHeaders)
        } catch (ex: ApiException) {
            when (ex.status) {
                401, 400 -> throw IllegalStateException("Wrong email or password.")
                403, 406 -> throw IllegalStateException(BLOCKED)
                else -> throw IllegalStateException(describe(ex))
            }
        }
        val root = json.parseToJsonElement(response).jsonObject
        val session = root.str("sessionToken")
        if (session.isEmpty()) throw IllegalStateException("Firefox Accounts returned no session.")
        pending = Pending(session, root.str("uid"), mail)
        val verified = root["verified"]?.jsonPrimitive?.content == "true"
        if (!verified) {
            val method = root.str("verificationMethod").lowercase()
            throw VerificationRequired(if (method.contains("totp")) "totp" else "email")
        }
        finish()
    }

    /** Completes a sign-in with the code Mozilla sent, or the authenticator code. */
    suspend fun verifyCode(code: String, totp: Boolean) {
        val session = pending ?: throw IllegalStateException("No sign-in is in progress.")
        require(code.trim().isNotEmpty()) { "Enter the code." }
        val credentials = AuthCrypto.hawkCredentials(session.sessionToken)
        val url = if (totp) totpUrl else verifyUrl
        val payload = if (totp) """{"code":"${code.trim()}","service":"sync"}""" else """{"code":"${code.trim()}"}"""
        val hawk = AuthCrypto.hawkHeader("POST", url, credentials.first, credentials.second, payload.toByteArray())
        try {
            Http.postJson(url, payload, userAgent = store.settings.userAgent, headers = plainHeaders + ("Authorization" to hawk))
        } catch (ex: ApiException) {
            throw IllegalStateException("The code was rejected (HTTP ${ex.status}).")
        }
        finish()
    }

    private suspend fun finish() {
        val session = pending ?: throw IllegalStateException("No sign-in is in progress.")
        val credentials = AuthCrypto.hawkCredentials(session.sessionToken)
        val tokens = try {
            tokensFromSession(session.sessionToken, credentials)
        } catch (ex: Exception) {
            throw IllegalStateException("Could not exchange the session for tokens: ${ex.message}")
        }
        destroySession(credentials)
        store.account = Account(
            email = session.email,
            accessToken = tokens.first,
            refreshToken = tokens.second,
            expiresAt = System.currentTimeMillis() / 1000 + tokens.third,
            uid = session.uid
        )
        pending = null
    }

    private suspend fun tokensFromSession(
        sessionToken: String,
        credentials: Pair<String, ByteArray>
    ): Triple<String, String, Long> {
        // Refresh-token grant straight from the session, the same path the Go client takes.
        val body = """{"client_id":"$CLIENT_ID","grant_type":"fxa-credentials","scope":"$SCOPE","access_type":"offline"}"""
        runCatching {
            val hawk = AuthCrypto.hawkHeader("POST", fallbackTokenUrl, credentials.first, credentials.second, body.toByteArray())
            val text = Http.postJson(fallbackTokenUrl, body, userAgent = store.settings.userAgent, headers = plainHeaders + ("Authorization" to hawk))
            val root = json.parseToJsonElement(text).jsonObject
            val access = root.str("access_token")
            if (access.isNotEmpty()) {
                return Triple(access, root.str("refresh_token"), root.long("expires_in").let { if (it > 0) it else 86400 })
            }
        }
        return exchangeSessionForTokens(credentials)
    }

    /** Browser-style PKCE exchange; some accounts reject the fxa-credentials grant. */
    private suspend fun exchangeSessionForTokens(
        credentials: Pair<String, ByteArray>
    ): Triple<String, String, Long> {
        val verifier = AuthCrypto.randomToken(32)
        val challenge = AuthCrypto.base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = AuthCrypto.randomToken(16)
        val authBody = """{"client_id":"$CLIENT_ID","response_type":"code","scope":"$SCOPE","state":"$state","access_type":"offline","code_challenge":"$challenge","code_challenge_method":"S256"}"""
        val hawk = AuthCrypto.hawkHeader("POST", authUrl, credentials.first, credentials.second, authBody.toByteArray())
        val text = Http.postJson(authUrl, authBody, userAgent = store.settings.userAgent, headers = plainHeaders + ("Authorization" to hawk))
        val root = json.parseToJsonElement(text).jsonObject
        val code = root.str("code")
        if (code.isEmpty() || root.str("state") != state) throw IllegalStateException("Invalid authorization response.")
        val tokenBody = """{"client_id":"$CLIENT_ID","grant_type":"authorization_code","code":"$code","code_verifier":"$verifier"}"""
        val tokenText = Http.postJson(TOKEN_URL, tokenBody, userAgent = store.settings.userAgent, headers = plainHeaders)
        val tokenRoot = json.parseToJsonElement(tokenText).jsonObject
        val access = tokenRoot.str("access_token")
        if (access.isEmpty()) throw IllegalStateException("Token response is missing the access token.")
        return Triple(access, tokenRoot.str("refresh_token"), tokenRoot.long("expires_in").let { if (it > 0) it else 86400 })
    }

    private suspend fun destroySession(credentials: Pair<String, ByteArray>) {
        runCatching {
            val hawk = AuthCrypto.hawkHeader("POST", destroyUrl, credentials.first, credentials.second, "{}".toByteArray())
            Http.postJson(destroyUrl, "{}", userAgent = store.settings.userAgent, headers = plainHeaders + ("Authorization" to hawk))
        }
    }

    /** A valid access token, refreshing with the stored refresh token when needed. */
    suspend fun accessToken(force: Boolean = false): String {
        val account = store.account
        val now = System.currentTimeMillis() / 1000
        if (!force && account.accessToken.isNotEmpty() && now < account.expiresAt - 120) return account.accessToken
        if (account.refreshToken.isEmpty()) {
            if (account.accessToken.isNotEmpty() && now < account.expiresAt) return account.accessToken
            throw IllegalStateException("Session expired. Sign in again.")
        }
        val body = """{"client_id":"$CLIENT_ID","grant_type":"refresh_token","refresh_token":"${account.refreshToken}","scope":"$SCOPE"}"""
        val text = try {
            Http.postJson(TOKEN_URL, body, userAgent = store.settings.userAgent, headers = plainHeaders)
        } catch (ex: ApiException) {
            if (ex.status in listOf(400, 401, 403)) {
                store.clearAccount()
                throw IllegalStateException("The Firefox session was revoked. Sign in again.")
            }
            throw ex
        }
        val root = json.parseToJsonElement(text).jsonObject
        val refreshed = account.copy(
            accessToken = root.str("access_token"),
            refreshToken = root.str("refresh_token").ifEmpty { account.refreshToken },
            expiresAt = now + root.long("expires_in").let { if (it > 0) it else 86400 }
        )
        store.account = refreshed
        return refreshed.accessToken
    }

    fun logout() = store.clearAccount()

    private fun describe(ex: ApiException): String = when (ex.status) {
        406, 403 -> BLOCKED
        429 -> "Too many attempts. Wait a minute and try again."
        else -> "Sign-in failed (HTTP ${ex.status})."
    }

    private fun kotlinx.serialization.json.JsonObject.str(key: String): String =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it != "null" } ?: ""

    private fun kotlinx.serialization.json.JsonObject.long(key: String): Long =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull ?: 0

    /**
     * Where the account host lives.
     *
     * Mozilla put a Fastly bot wall in front of `api.accounts.firefox.com`, and it answers
     * a plain `POST /v1/account/login` from any non-browser client with an empty HTTP 406
     * (mozilla/fxa#21904). The OAuth origin serves the same auth-server routes without that
     * wall — verified against the live service — so the client signs in there by default
     * and keeps the API origin as a fallback in case Mozilla moves the wall.
     */
    private val ACCOUNT_HOSTS = listOf(
        "https://oauth.accounts.firefox.com",
        "https://api.accounts.firefox.com"
    )

    private val loginUrl: String get() = ACCOUNT_HOSTS.first() + "/v1/account/login"
    private val verifyUrl: String get() = ACCOUNT_HOSTS.first() + "/v1/session/verify_code"
    private val totpUrl: String get() = ACCOUNT_HOSTS.first() + "/v1/session/verify/totp"
    private val authUrl: String get() = ACCOUNT_HOSTS.first() + "/v1/oauth/authorization"
    private val fallbackTokenUrl: String get() = ACCOUNT_HOSTS.first() + "/v1/oauth/token"
    private val destroyUrl: String get() = ACCOUNT_HOSTS.first() + "/v1/session/destroy"

    /**
     * Headers for the account server.
     *
     * No browser `Sec-Fetch-*`/`Origin`/`Referer` set: presenting those alongside a
     * non-browser User-Agent is itself a bot signature. `identity` encoding is explicit
     * because Fastly treats a bare `Accept-Encoding: gzip` as automation too.
     */
    private val plainHeaders: Map<String, String> = mapOf(
        "Accept-Encoding" to "identity"
    )

    private val BLOCKED: String =
        "Mozilla's security check refused this sign-in from the app (HTTP 406). " +
            "This is Mozilla's bot wall, not your password: sign in from a network it " +
            "trusts, or update Foxify for a newer sign-in path."

    companion object {
        const val CLIENT_ID = "5882386c6d801776"
        const val SCOPE = "profile https://identity.mozilla.com/apps/vpn"
        private const val TOKEN_URL = "https://oauth.accounts.firefox.com/v1/token"
    }
}

/** QuickStretch, HKDF and Hawk, ported from Mozilla's own client code. */
object AuthCrypto {

    private const val PICL = "identity.mozilla.com/picl/v1/"

    fun authPw(email: String, password: String): String {
        val salt = (PICL + "quickStretch:" + email).toByteArray()
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, 1000, 256)
        val stretched = factory.generateSecret(spec).encoded
        val authPw = hkdf(stretched, ByteArray(1), PICL + "authPW", 32)
        return authPw.joinToString("") { "%02x".format(it) }
    }

    fun hawkCredentials(sessionToken: String): Pair<String, ByteArray> {
        val raw = hexToBytes(sessionToken.trim())
        val expanded = hkdf(raw, ByteArray(32), PICL + "sessionToken", 64)
        val id = expanded.copyOfRange(0, 32).joinToString("") { "%02x".format(it) }
        return id to expanded.copyOfRange(32, 64)
    }

    fun hawkHeader(method: String, rawUrl: String, id: String, key: ByteArray, body: ByteArray?): String {
        val uri = java.net.URI(rawUrl)
        val ts = System.currentTimeMillis() / 1000
        val nonce = base64Url(SecureRandom().generateSeed(6)).trimEnd('=')
        var payloadHash = ""
        if (body != null && body.isNotEmpty()) {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update("hawk.1.payload\napplication/json\n".toByteArray())
            digest.update(body)
            digest.update("\n".toByteArray())
            payloadHash = Base64.getEncoder().encodeToString(digest.digest())
        }
        val path = uri.rawPath + if (uri.rawQuery != null) "?" + uri.rawQuery else ""
        val port = if (uri.port == -1) "443" else uri.port.toString()
        val normalized = "hawk.1.header\n$ts\n$nonce\n${method.uppercase()}\n$path\n${uri.host}\n$port\n$payloadHash\n\n"
        val mac = hmac(key, normalized.toByteArray())
        var header = """Hawk id="$id", ts="$ts", nonce="$nonce", mac="${Base64.getEncoder().encodeToString(mac)}""""
        if (payloadHash.isNotEmpty()) header += """, hash="$payloadHash""""
        return header
    }

    fun randomToken(bytes: Int): String = base64Url(SecureRandom().generateSeed(bytes))

    fun base64Url(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray {
        val prk = hmac(salt, ikm)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var counter = 1
        var offset = 0
        while (offset < length) {
            val buffer = previous + info.toByteArray() + byteArrayOf(counter.toByte())
            previous = hmac(prk, buffer)
            val take = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, take)
            offset += take
            counter++
        }
        return out
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i ->
            ((Character.digit(hex[i * 2], 16) shl 4) + Character.digit(hex[i * 2 + 1], 16)).toByte()
        }
}
