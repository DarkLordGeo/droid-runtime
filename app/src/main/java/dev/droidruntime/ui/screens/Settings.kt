package dev.droidruntime.ui.screens

import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.BuildConfigCompat
import dev.droidruntime.Connection
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun SettingsScreen(vm: AppViewModel, openSetup: () -> Unit) {
    val ctx = LocalContext.current
    val t by vm.termux.collectAsState()
    val conn by vm.connection.collectAsState()
    val sys by vm.sys.collectAsState()
    fun open(i: Intent) = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    ScreenScaffold("Settings", "Termux integration, environment and reliability") {
        GlassCard {
            Text("Termux integration", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            KeyValue("Termux", if (t.installed) "${t.versionName} (code ${t.versionCode})" else "not installed")
            KeyValue("RUN_COMMAND", if (t.runCommandSupported) "supported" else "not available in this build")
            KeyValue("Permission", if (t.permissionGranted) "granted" else "not granted")
            KeyValue("Connection", when (val c = conn) { is Connection.Ok -> "ok · helper v${c.helperVersion}"; is Connection.Failed -> c.message; else -> "…" })
            KeyValue("Architecture", sys?.arch ?: "—")
            KeyValue("Termux:X11 app", if (t.x11AppInstalled) "installed" else "not installed")
            KeyValue("Termux:Boot app", if (t.bootAppInstalled) "installed" else "not installed")
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Setup wizard", Icons.Outlined.Build) { openSetup() }
                SmallAction("Reconnect", Icons.Outlined.Cable, tonal = true) { vm.connect() }
            }
        }
        SectionLabel("Environment")
        RecipeCard(vm, Recipes.base, Icons.Outlined.Handyman)
        SectionLabel("Reliability")
        GlassCard {
            Text("Battery and background limits", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text("Termux battery: ${if (t.termuxBatteryUnrestricted) "unrestricted" else "optimised (Android may kill background work)"}",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            Text("Android 12+ can also kill \"phantom\" child processes of Termux. If browsers or services die in the background, " +
                "disable the phantom process limit via ADB: adb shell device_config put activity_manager max_phantom_processes 2147483647",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Termux app info", tonal = true) { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:com.termux".toUri())) }
                SmallAction("Battery optimisation", tonal = true) { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
        }
        GlassCard {
            Text("Start on boot", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text("Install the Termux:Boot app (same source as Termux), open it once, then put scripts in ~/.termux/boot/. " +
                "Example: termux-wake-lock; ~/.drt/bin/drt svc start nginx", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            SmallAction("Get Termux:Boot", Icons.Outlined.Download, tonal = true) {
                open(Intent(Intent.ACTION_VIEW, "https://github.com/termux/termux-boot/releases/latest".toUri()))
            }
        }
        SectionLabel("About")
        GlassCard {
            KeyValue("DroidRuntime", BuildConfigCompat.versionName(ctx))
            KeyValue("Data", "~/.drt in Termux home")
            KeyValue("Security", "Only predefined helper operations with validated arguments are sent to Termux.")
        }
    }
}
