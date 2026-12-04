package dev.droidruntime.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.droidruntime.*
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

/**
 * Extensions overview: which are installed, whether they work, and one thing you can do with each.
 * Everything else (activity, settings, permissions, logs, removal) lives on the details screen.
 */
@Composable
fun ExtensionsScreen(vm: AppViewModel, onBack: () -> Unit, onDetails: (String) -> Unit) {
    val ctx = LocalContext.current
    val exts by vm.extensions.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val checks by vm.checks.collectAsState()
    val busy by vm.busy.collectAsState()
    val icons by vm.extensionIcons.collectAsState()
    val statuses by vm.extensionStatus.collectAsState()
    val statusErrors by vm.extensionStatusError.collectAsState()
    val baseReady = rememberInstalled(vm, Recipes.base)
    var adding by remember { mutableStateOf(false) }
    var fromDir by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshExtensions().join(); vm.refreshExtensionStatuses() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "extension"
            vm.installExtensionFile(uri, name)
        }
    }
    val installing = "ext-upload" in busy
    val main = vm.defaultProfile(profiles)

    ScreenScaffold("Extensions", onBack = onBack, actions = {
        TextButton({ adding = true }, Modifier.heightIn(min = 48.dp), enabled = vm.connected && baseReady && !installing) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Add")
        }
    }) {
        if (!baseReady) Notice("Adding extensions needs DroidRuntime's base tools. Install them in Settings → Advanced.", Tone.Warn, Icons.Outlined.WarningAmber)
        if (main == null) Notice("Set up the browser first. Extensions run inside it.", Tone.Info)
        if (installing) AppCard {
            Text("Adding extension…", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        when {
            exts == null -> AppCard { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            exts!!.isEmpty() -> EmptyState(Icons.Outlined.Extension, "No extensions yet", "Add a .zip or .crx file, for example a release from GitHub.") {
                PrimaryButton("Add extension", Icons.Outlined.Add, enabled = vm.connected && baseReady) { adding = true }
            }
        }
        exts?.forEach { e ->
            val enabled = main != null && e.dir in main.extensions
            val check = main?.let { m -> checks.filter { it.extension == e.dir && it.profile == m.name }.maxByOrNull { it.checkedAt } }
            val sum = extensionSummary(enabled, statuses[e.dir], statusErrors[e.dir], check)
            val working = main != null && ("check-${e.dir}-${main.name}" in busy || "ext-action-${e.dir}" in busy)
            AppCard(onClick = { onDetails(e.dir) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ExtensionLogo(icons[e.dir], e.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name.ifBlank { e.dir }, style = MaterialTheme.typography.titleMedium)
                        if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(12.dp))
                StatusLine(if (working) "Working on it…" else sum.label, if (working) Tone.Info else sum.tone)
                sum.reason?.takeUnless { working }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, start = 18.dp))
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(sum.actionLabel, enabled = !working && main != null) {
                        when (sum.action) {
                            ExtAction.TurnOn -> main?.let { vm.toggleExtension(it, e.dir, true) }
                            ExtAction.Check -> main?.let { vm.checkExtension(it, e.dir) }
                            ExtAction.Start -> main?.let { m -> sum.actionId?.let { vm.runExtensionActionFor(e.dir, m.name, it) } }
                            ExtAction.Open -> onDetails(e.dir)
                        }
                    }
                    if (sum.action != ExtAction.Open) TextButton({ onDetails(e.dir) }) { Text(if (statuses[e.dir] != null) "Settings" else "Details") }
                }
            }
        }
    }
    if (adding) AlertDialog({ adding = false }, title = { Text("Add an extension") }, text = {
        Text("Choose a .zip or .crx file, for example a release downloaded from GitHub. You can also add a folder that contains manifest.json.")
    }, confirmButton = {
        TextButton({ adding = false; picker.launch(arrayOf("application/zip", "application/x-chrome-extension", "application/octet-stream")) }) { Text("Choose file") }
    }, dismissButton = { TextButton({ adding = false; fromDir = true }) { Text("From a folder") } })
    if (fromDir) {
        var name by remember { mutableStateOf("") }
        var path by remember { mutableStateOf(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path + "/") }
        val valid = AppViewModel.NAME.matches(name.trim())
        AlertDialog({ fromDir = false }, title = { Text("Add from a folder") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(path, { path = it }, label = { Text("Folder containing manifest.json") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("Short name") }, singleLine = true, isError = name.isNotEmpty() && !valid,
                    supportingText = { Text("Letters, digits, - and _") })
                Text("Folders in shared storage need Termux's storage access: run termux-setup-storage in Termux once.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }, confirmButton = { TextButton({ vm.installExtensionDir(name.trim(), path); fromDir = false }, enabled = valid) { Text("Add") } },
            dismissButton = { TextButton({ fromDir = false }) { Text("Cancel") } })
    }
}
