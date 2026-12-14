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

import android.content.Context
import android.content.pm.PackageManager

/** Version string handed to the core; kept out of the engine files so they stay pure. */
internal object BuildVersion {

    /** Last value seen, so the log header can print it outside a Context. */
    @Volatile
    private var remembered: String = "4.1.0"

    fun fullOrUnknown(): String = remembered

    fun full(context: Context): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            (info.versionName ?: "4.1.0").also { remembered = it }
        } catch (_: PackageManager.NameNotFoundException) {
            "4.1.0"
        }
    }
}
