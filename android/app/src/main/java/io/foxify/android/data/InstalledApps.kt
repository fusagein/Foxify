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
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The apps on this phone, for split tunnelling.
 *
 * Only packages with a launcher icon are listed: an app with no way to be opened is noise
 * in a picker, and the list is sorted the way a person scans it (by label, alphabetically).
 */
object InstalledApps {

    data class Entry(
        val packageName: String,
        val label: String,
        val system: Boolean
    )

    suspend fun list(context: Context): List<Entry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        val seen = HashMap<String, Entry>()
        @Suppress("DEPRECATION")
        val resolved = pm.queryIntentActivities(launcher, 0)
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            if (seen.containsKey(pkg)) continue
            val app = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
            val system = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrNull() ?: pkg
            seen[pkg] = Entry(pkg, label, system)
        }
        seen.values.sortedBy { it.label.lowercase() }
    }

    /** Whether the package is still installed; a rule for a removed app is dropped. */
    fun installed(context: Context, packageName: String): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)
}
