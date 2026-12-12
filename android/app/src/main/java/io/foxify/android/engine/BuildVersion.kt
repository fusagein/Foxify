package io.foxify.android.engine

import android.content.Context
import android.content.pm.PackageManager

/** Version string handed to the core; kept out of the engine files so they stay pure. */
internal object BuildVersion {
    fun full(context: Context): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "4.1.0"
        } catch (_: PackageManager.NameNotFoundException) {
            "4.1.0"
        }
    }
}
