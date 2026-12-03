package dev.droidruntime.ui.screens

import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.Connection
import dev.droidruntime.TaskState
import dev.droidruntime.engine.Recipes
import dev.droidruntime.termux.TermuxConstants
import dev.droidruntime.ui.*

private enum class StepState { Done, Todo, Blocked }

@Composable
fun SetupScreen(vm: AppViewModel, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val t by vm.termux.collectAsState()
    val conn by vm.connection.collectAsState()
    val pkgs by vm.packages.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val clip = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.connect() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    PollWhileResumed(3000) { vm.refreshDetection() }

    val connected = conn is Connection.Ok
    val baseInstalled = Recipes.base.packages.all { pkgs[it].orEmpty().isNotEmpty() }

    fun openTermux() = runCatching {
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(TermuxConstants.TERMUX_PACKAGE)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun openUrl(u: String) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    ScreenScaffold("Setup", "Connect DroidRuntime to Termux. Each step is checked live.") {
        Step(1, "Install official Termux",
            when { !t.installed -> StepState.Todo; !t.versionCompatible -> StepState.Blocked; else -> StepState.Done },
            when {
                !t.installed -> "Termux is not installed. Install the GitHub or F-Droid build (not Google Play)."
                !t.runCommandSupported -> "Installed Termux ${t.versionName} is the Google Play build, which does not include RunCommandService. Uninstall it (this deletes its data) and install the GitHub/F-Droid build."
                !t.versionCompatible -> "Termux ${t.versionName} is too old. Version 0.109 or newer is required."
                else -> "Termux ${t.versionName} with RUN_COMMAND support detected."
            }) {
            if (!t.versionCompatible) SmallAction("Get Termux", Icons.Outlined.Download) { openUrl("https://github.com/termux/termux-app/releases/latest") }
        }
        Step(2, "Open Termux once", if (connected) StepState.Done else StepState.Todo,
            "Termux downloads its Linux bootstrap on first launch. Open it and wait until you see the prompt.") {
            SmallAction("Open Termux", Icons.AutoMirrored.Outlined.OpenInNew, enabled = t.installed, tonal = true) { openTermux() }
        }
        Step(3, "Grant command permission", if (t.permissionGranted) StepState.Done else StepState.Todo,
            "Android permission \"Run commands in Termux environment\" (com.termux.permission.RUN_COMMAND) lets DroidRuntime send predefined operations to Termux.") {
            if (!t.permissionGranted) SmallAction("Grant permission", Icons.Outlined.Key, enabled = t.runCommandSupported) {
                permLauncher.launch(TermuxConstants.PERMISSION_RUN_COMMAND)
            }
        }
        val externalBlocked = conn is Connection.Failed && (conn as Connection.Failed).message.contains("allow-external-apps")
        Step(4, "Allow external apps in Termux",
            if (connected) StepState.Done else if (externalBlocked) StepState.Blocked else StepState.Todo,
            "Termux ignores other apps until allow-external-apps=true is set. Copy the command below, paste it into Termux and press Enter.") {
            Text(TermuxConstants.PROPERTIES_COMMAND, style = Mono, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.35f)).padding(10.dp))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Copy", Icons.Outlined.ContentCopy, tonal = true) { scope.launch { clip.setClipEntry(android.content.ClipData.newPlainText("DroidRuntime", TermuxConstants.PROPERTIES_COMMAND).toClipEntry()) } }
                SmallAction("Open Termux", Icons.AutoMirrored.Outlined.OpenInNew, tonal = true) { openTermux() }
            }
        }
        Step(5, "Test connection",
            when (conn) { is Connection.Ok -> StepState.Done; is Connection.Failed -> StepState.Blocked; else -> StepState.Todo },
            when (val c = conn) {
                is Connection.Ok -> "Connected. Helper script v${c.helperVersion} deployed to ~/.drt/bin/drt."
                is Connection.Failed -> c.message
                Connection.Checking -> "Waiting for Termux…"
                Connection.Unknown -> "Sends a version request through RUN_COMMAND and deploys the helper script."
            }) {
            SmallAction(if (conn is Connection.Checking) "Testing…" else "Test now", Icons.Outlined.Cable, enabled = conn !is Connection.Checking) { vm.connect() }
        }
        val baseTask = tasks[Recipes.base.installJobId]
        Step(6, "Install base tools", if (baseInstalled) StepState.Done else StepState.Todo,
            "Installs jq, unzip, procps and curl (about 15 MB) using pkg.") {
            if (!baseInstalled) SmallAction(if (baseTask?.state == TaskState.Running) "Installing…" else "Install",
                Icons.Outlined.Download, enabled = connected && baseTask?.state != TaskState.Running) { vm.install(Recipes.base) }
        }
        baseTask?.let { TaskCard(it, onLog = { vm.logView.value = dev.droidruntime.LogView(it.title, it.log) }, onDismiss = { vm.dismissTask(it.key) }) }

        SectionLabel("Recommended")
        GlassCard {
            Text("Background reliability", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "Android may stop Termux in the background. Set Termux battery usage to \"Unrestricted\" " +
                    "(currently: ${if (t.termuxBatteryUnrestricted) "unrestricted" else "optimised"}) and, in Termux, run termux-wake-lock for long jobs.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Termux app settings", tonal = true) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:com.termux".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                if (android.os.Build.VERSION.SDK_INT >= 33) SmallAction("Notifications", tonal = true) {
                    notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        Button(onDone, Modifier.fillMaxWidth().height(52.dp), enabled = connected, shape = RoundedCornerShape(16.dp)) {
            Text(if (connected) "Continue to DroidRuntime" else "Complete the steps above")
        }
        if (!connected) TextButton(onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("Skip for now") }
    }
}

@Composable
private fun Step(n: Int, title: String, state: StepState, body: String, actions: @Composable ColumnScope.() -> Unit = {}) {
    val tone = when (state) { StepState.Done -> Tone.Good; StepState.Todo -> Tone.Info; StepState.Blocked -> Tone.Bad }
    GlassCard(accent = if (state == StepState.Blocked) Palette.Bad else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(tone.color().copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                if (state == StepState.Done) Icon(Icons.Outlined.Check, null, tint = tone.color(), modifier = Modifier.size(18.dp))
                else Text("$n", color = tone.color(), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state != StepState.Done) { Spacer(Modifier.height(10.dp)); actions() }
    }
}
