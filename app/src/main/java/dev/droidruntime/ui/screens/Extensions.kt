package dev.droidruntime.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.droidruntime.*
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

/** Extension library: install, see where each extension is used and whether it was verified, remove. */
@Composable
fun ExtensionsScreen(vm: AppViewModel, onBack: () -> Unit, onSettings: (String) -> Unit) {
    val ctx = LocalContext.current
    val exts by vm.extensions.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val checks by vm.checks.collectAsState()
    val busy by vm.busy.collectAsState()
    val icons by vm.extensionIcons.collectAsState()
    val statuses by vm.extensionStatus.collectAsState()
    LaunchedEffect(exts?.size, profiles) { vm.refreshExtensionStatuses() }
    val baseReady = rememberInstalled(vm, Recipes.base)
    var fromDir by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<Extension?>(null) }
    LaunchedEffect(Unit) { vm.refreshExtensions() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "extension"
            vm.installExtensionFile(uri, name)
        }
    }
    val installing = "ext-upload" in busy
    val now = System.currentTimeMillis()

    ScreenScaffold("Extensions", "Install once, then turn on per browser profile", onBack = onBack) {
        if (!baseReady) Notice("Installing extensions needs the base tools. Install them in Settings → Advanced.", Tone.Warn, Icons.Outlined.WarningAmber)
        AppCard {
            Text("Add an extension", style = MaterialTheme.typography.titleMedium)
            Text("Choose a .zip or .crx file (for example a release from GitHub), or a folder that contains manifest.json.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (installing) {
                LinearProgressIndicator(Modifier.fillMaxWidth()); Spacer(Modifier.height(4.dp))
                Text("Copying the extension into Termux and checking its manifest…", style = MaterialTheme.typography.bodySmall)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Choose file", Icons.Outlined.FileUpload, enabled = vm.connected && baseReady) {
                    picker.launch(arrayOf("application/zip", "application/x-chrome-extension", "application/octet-stream"))
                }
                SecondaryButton("From folder", Icons.Outlined.FolderOpen, enabled = vm.connected && baseReady) { fromDir = true }
            }
        }

        SectionHeader("Installed")
        when {
            exts == null -> AppCard { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            exts!!.isEmpty() -> EmptyState(Icons.Outlined.Extension, "No extensions yet", "Extensions you add appear here.")
        }
        exts?.forEach { e ->
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ExtensionLogo(icons[e.dir], e.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name.ifBlank { e.dir }, style = MaterialTheme.typography.titleMedium)
                        Text("Version ${e.version}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ confirmRemove = e }) { Icon(Icons.Outlined.Delete, "Remove ${e.name}") }
                }
                val lastCheck = checks.filter { it.extension == e.dir && profiles.any { p -> p.name == it.profile && e.dir in p.extensions } }.maxByOrNull { it.checkedAt }
                val lv = libraryVerdict(statuses[e.dir], lastCheck)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp).clickable { onSettings(e.dir) }, verticalAlignment = Alignment.CenterVertically) {
                    val (v, line) = lv ?: (Verdict("Not checked yet", Tone.Neutral, Icons.Outlined.HelpOutline) to "Tap Check to confirm it loads.")
                    Icon(v.icon, null, tint = v.tone.color(), modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(v.label, style = MaterialTheme.typography.titleSmall, color = v.tone.color())
                        Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    (statuses[e.dir]?.updatedAt ?: lastCheck?.checkedAt)?.let { Text(relativeTime(it, now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                TextButton({ onSettings(e.dir) }, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Settings & reports")
                }
                if (e.manifestVersion == "2") Notice("This is a Manifest V2 extension. Current Chromium no longer runs these.", Tone.Warn, Icons.Outlined.WarningAmber)
                Spacer(Modifier.height(8.dp))
                if (profiles.isEmpty()) Text("Create a browser profile to use this extension.", style = MaterialTheme.typography.bodySmall)
                profiles.forEach { p ->
                    val on = e.dir in p.extensions
                    val check = checks.firstOrNull { it.extension == e.dir && it.profile == p.name }
                    val checking = "check-${e.dir}-${p.name}" in busy
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Use in ${p.name}", style = MaterialTheme.typography.bodyLarge)
                        }
                        if (on) TextButton({ vm.checkExtension(p, e.dir) }, enabled = !checking) { Text(if (checking) "Checking…" else "Check") }
                        Switch(on, { vm.toggleExtension(p, e.dir, it) })
                    }
                }
            }
        }
        Text("The check opens the profile if needed, then confirms through Chromium's DevTools that the extension's background worker is running and its page renders.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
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
    confirmRemove?.let { e ->
        ConfirmDialog("Remove ${e.name.ifBlank { e.dir }}?", "It's removed from DroidRuntime and turned off in every profile. Data it stored inside profiles stays.",
            "Remove", { vm.removeExtension(e.dir) }, { confirmRemove = null })
    }
}
