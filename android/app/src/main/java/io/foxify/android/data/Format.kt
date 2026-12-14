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

import java.util.Locale

/**
 * Byte and rate formatting, done the way a person reads them.
 *
 * Binary units, one decimal place where it helps and none where it does not: "812 MB",
 * "1.4 GB", "3 KB/s". No digits after the decimal for values under ten are hidden — a
 * counter that reads "0 B" is honest, and a counter that reads "0.0 B/s" is noise.
 */
object Format {

    fun bytes(value: Long): String {
        if (value <= 0) return "0 B"
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var size = value.toDouble()
        var unit = 0
        while (size >= 1024 && unit < units.lastIndex) {
            size /= 1024
            unit++
        }
        return if (unit == 0) "${size.toLong()} ${units[unit]}"
        else String.format(Locale.US, if (size >= 100) "%.0f %s" else "%.1f %s", size, units[unit])
    }

    fun rate(bytesPerSecond: Long): String =
        if (bytesPerSecond <= 0) "0 B/s" else bytes(bytesPerSecond) + "/s"

    /** "12.4 GB of 50 GB" for a quota that is not unlimited. */
    fun quota(remaining: Long, max: Long): String {
        if (max <= 0) return bytes(remaining)
        return "${bytes(remaining)} left"
    }

    /** Seconds as "3h 12m" / "4m 08s" / "12s". */
    fun duration(seconds: Long): String {
        if (seconds <= 0) return "0s"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return when {
            hours > 0 -> "${hours}h ${minutes.toString().padStart(2, '0')}m"
            minutes > 0 -> "${minutes}m ${secs.toString().padStart(2, '0')}s"
            else -> "${secs}s"
        }
    }

    /** Milliseconds as "24 ms", or an em dash when the measurement failed. */
    fun latency(ms: Long): String = if (ms <= 0) "—" else "$ms ms"

    /** "2.24.0" style version out of a longer build string. */
    fun version(raw: String): String = raw.trim().ifEmpty { "—" }
}
