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
