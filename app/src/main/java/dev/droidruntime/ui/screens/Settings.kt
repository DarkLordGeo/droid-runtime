package dev.droidruntime.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.droidruntime.*
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun SettingsScreen(vm: AppViewModel, nav: Nav) {
    val ctx = LocalContext.current
    val t by vm.termux.collectAsState()
    val conn by vm.connection.collectAsState()
    val ready = readiness(t, conn, rememberInstalled(vm, Recipes.base))
    fun open(i: Intent) = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    ScreenScaffold("Settings") {
        SectionHeader("Termux connection")
        AppCard {
            InfoRow(Icons.Outlined.Terminal, "Termux ${t.versionName}".trim(), ready.title) {
                StatusPill(if (ready.ready) Label("Connected", Tone.Good) else if (ready.step == SetupStep.Connecting) Label("Connecting", Tone.Info) else Label("Needs setup", Tone.Warn))
            }
            if (!ready.ready) Text(ready.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(if (ready.ready) "Run setup again" else "Open setup", Icons.Outlined.Build) { nav.overlay(Overlay.Setup) }
                SecondaryButton("Reconnect", Icons.Outlined.Sync) { vm.connect() }
            }
        }

        SectionHeader("Running in the background")
        AppCard {
            InfoRow(Icons.Outlined.BatteryChargingFull, "Termux battery use",
                if (t.termuxBatteryUnrestricted) "Unrestricted: Android won't stop it to save battery." else "Restricted: Android may stop browsers, servers and jobs in the background.") {
                StatusPill(if (t.termuxBatteryUnrestricted) Label("OK", Tone.Good) else Label("Restricted", Tone.Warn))
            }
            if (!t.termuxBatteryUnrestricted) TextButton({ open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:com.termux".toUri())) }) {
                Text("Open Termux settings → Battery → Unrestricted")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            InfoRow(Icons.Outlined.PowerSettingsNew, "Start after reboot",
                if (t.bootAppInstalled) "Termux:Boot is installed. Scripts in ~/.termux/boot run when the phone starts."
                else "Install Termux:Boot to start servers automatically when the phone starts.")
            if (!t.bootAppInstalled) TextButton({ open(Intent(Intent.ACTION_VIEW, "https://github.com/termux/termux-boot/releases/latest".toUri())) }) { Text("Get Termux:Boot") }
        }

        AppCard {
            Expandable("Advanced") {
                KeyValue("Termux", if (t.installed) "${t.versionName} (code ${t.versionCode})" else "not installed")
                KeyValue("RUN_COMMAND", if (t.runCommandSupported) "supported" else "not available in this build")
                KeyValue("Permission", if (t.permissionGranted) "granted" else "not granted")
                KeyValue("Helper", (conn as? Connection.Ok)?.let { "drt v${it.helperVersion} in ~/.drt" } ?: (conn as? Connection.Failed)?.message ?: "—")
                KeyValue("Termux:X11 app", if (t.x11AppInstalled) "installed" else "not installed")
                Spacer(Modifier.height(8.dp))
                Text("Base tools (jq, unzip, procps, curl)", style = MaterialTheme.typography.titleSmall)
                Text(if (rememberInstalled(vm, Recipes.base)) "Installed" else "Needed for extensions and status checks.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                RecipeControls(vm, Recipes.base, showRemove = false)
                Spacer(Modifier.height(8.dp))
                Text("If Termux processes still die in the background, Android 12+'s process limit may be the cause. From a computer:\n" +
                    "adb shell device_config put activity_manager max_phantom_processes 2147483647",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        SectionHeader("About")
        AppCard {
            KeyValue("DroidRuntime", BuildConfigCompat.versionName(ctx))
            KeyValue("Safety", "DroidRuntime only runs its own predefined operations in Termux, plus scripts you write in Automation.")
        }
    }
}
