package io.foxify.android.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json

/**
 * Local persistence.
 *
 * Settings and the account live in private preferences; the cached server directory is a
 * file because it is a few hundred kilobytes. Nothing here is encrypted because nothing
 * here is a secret beyond the account tokens, and those are protected by the app sandbox
 * and excluded from cloud backup.
 */
class Store(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("foxify", Context.MODE_PRIVATE)
    private val directoryFile = context.filesDir.resolve("serverlist.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    var settings: Settings
        get() = decode(prefs.getString(KEY_SETTINGS, null)) ?: Settings()
        set(value) = prefs.edit().putString(KEY_SETTINGS, json.encodeToString(Settings.serializer(), value)).apply()

    var account: Account
        get() = decode(prefs.getString(KEY_ACCOUNT, null)) ?: Account()
        set(value) = prefs.edit().putString(KEY_ACCOUNT, json.encodeToString(Account.serializer(), value)).apply()

    var usage: Usage
        get() = decode(prefs.getString(KEY_USAGE, null)) ?: Usage()
        set(value) = prefs.edit().putString(KEY_USAGE, json.encodeToString(Usage.serializer(), value)).apply()

    fun clearAccount() = prefs.edit().remove(KEY_ACCOUNT).apply()

    /** Cached Mozilla directory, so a cold start with no network still lists locations. */
    fun readDirectoryCache(): String? =
        if (directoryFile.exists()) runCatching { directoryFile.readText() }.getOrNull() else null

    fun writeDirectoryCache(payload: String) {
        runCatching { directoryFile.writeText(payload) }
    }

    private inline fun <reified T> decode(raw: String?): T? =
        if (raw.isNullOrBlank()) null else runCatching { json.decodeFromString<T>(raw) }.getOrNull()

    private companion object {
        const val KEY_SETTINGS = "settings"
        const val KEY_ACCOUNT = "account"
        const val KEY_USAGE = "usage"
    }
}
