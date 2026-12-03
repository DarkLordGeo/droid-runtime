package dev.droidruntime.termux

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat

data class TermuxStatus(
    val installed: Boolean = false,
    val versionName: String = "",
    val versionCode: Long = 0,
    /** False for the Google Play build of Termux, which does not ship RunCommandService. */
    val runCommandSupported: Boolean = false,
    val permissionGranted: Boolean = false,
    val x11AppInstalled: Boolean = false,
    val bootAppInstalled: Boolean = false,
    val termuxBatteryUnrestricted: Boolean = false,
) {
    val versionCompatible get() = runCommandSupported && versionCode >= TermuxConstants.MIN_VERSION_CODE
}

object TermuxDetector {
    fun detect(context: Context): TermuxStatus {
        val pm = context.packageManager
        val info = runCatching { pm.getPackageInfo(TermuxConstants.TERMUX_PACKAGE, 0) }.getOrNull()
        val supported = info != null && runCatching {
            pm.getPermissionInfo(TermuxConstants.PERMISSION_RUN_COMMAND, 0); true
        }.getOrDefault(false)
        val power = context.getSystemService(PowerManager::class.java)
        return TermuxStatus(
            installed = info != null,
            versionName = info?.versionName.orEmpty(),
            versionCode = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 0,
            runCommandSupported = supported,
            permissionGranted = ContextCompat.checkSelfPermission(context, TermuxConstants.PERMISSION_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED,
            x11AppInstalled = installed(pm, TermuxConstants.TERMUX_X11_PACKAGE),
            bootAppInstalled = installed(pm, TermuxConstants.TERMUX_BOOT_PACKAGE),
            termuxBatteryUnrestricted = info != null && power.isIgnoringBatteryOptimizations(TermuxConstants.TERMUX_PACKAGE),
        )
    }

    private fun installed(pm: PackageManager, pkg: String) =
        runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
}
