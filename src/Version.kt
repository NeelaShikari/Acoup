package acoup

import android.content.Context

@Suppress("DEPRECATION")
internal val Context.appVersion: String
    get() = packageManager.getPackageInfo(packageName, 0).versionName ?: "Unknown"
