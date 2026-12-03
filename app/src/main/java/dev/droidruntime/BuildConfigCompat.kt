package dev.droidruntime

import android.content.Context

object BuildConfigCompat {
    fun versionName(ctx: Context): String = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
}
