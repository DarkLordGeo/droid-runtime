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
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.ui.*

@Composable
fun ExtensionsScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val exts by vm.extensions.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val profileExts by vm.profileExtensions.collectAsState()
    val pkgs by vm.packages.collectAsState()
    val busy by vm.busy.collectAsState()
    var fromDir by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.refreshExtensions() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "extension"
            vm.installExtensionFile(uri, name)
        }
    }
    val uploading = "ext-upload" in busy

    ScreenScaffold("Extensions", "Unpacked Chromium extensions, loaded per profile", actions = {
        IconButton({ vm.refreshExtensions() }) { Icon(Icons.Outlined.Refresh, "Refresh") }
    }) {
        Notice("Extensions loaded here are passed to Chromium with --load-extension at start. They work in visible profiles, " +
            "and in headless profiles (new headless mode) for automation. Toolbar UI and popups only exist in visible mode.")
        if (pkgs["unzip"].isNullOrEmpty() || pkgs["jq"].isNullOrEmpty())
            Notice("Base tools (jq, unzip) are missing. Install them from Settings › Environment.", Tone.Warn, Icons.Outlined.Warning)
        GlassCard {
            Text("Install extension", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("Pick a .zip or .crx package, or point to an unpacked folder that contains manifest.json.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction(if (uploading) "Installing…" else "Package file", Icons.Outlined.FileUpload, enabled = !uploading && vm.connected) {
                    picker.launch(arrayOf("application/zip", "application/x-chrome-extension", "application/octet-stream"))
                }
                SmallAction("Unpacked folder", Icons.Outlined.FolderOpen, tonal = true, enabled = !uploading && vm.connected) { fromDir = true }
            }
            if (uploading) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        SectionLabel("Installed (${exts?.size ?: 0})")
        when {
            exts == null -> GlassCard { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            exts!!.isEmpty() -> EmptyState(Icons.Outlined.Extension, "No extensions", "Installed extensions are stored in ~/.drt/extensions.")
        }
        exts?.forEach { e ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.Extension, Palette.Accent)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name.ifBlank { e.dir }, style = MaterialTheme.typography.titleMedium)
                        Text("v${e.version} · manifest v${e.manifestVersion} · ${e.dir}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ confirmRemove = e.dir }) { Icon(Icons.Outlined.Delete, "Remove") }
                }
                if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                if (profiles.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Enabled in profiles", style = MaterialTheme.typography.labelMedium)
                    profiles.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${p.name} (${if (p.visible) "visible" else "headless"})", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Switch(e.dir in p.extensions, { vm.toggleExtension(p, e.dir, it) })
                        }
                    }
                } else Text("Create a browser profile to enable this extension.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (profiles.isNotEmpty()) SectionLabel("Installed inside profiles")
        profiles.forEach { p ->
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton({ vm.openInProfile(p, "chrome://extensions") }, enabled = p.visible) { Text("chrome://extensions") }
                }
                val list = profileExts[p.name].orEmpty()
                if (list.isEmpty()) Text("No extensions installed through Chromium itself.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.forEach { KeyValue(it.name.ifBlank { it.id.take(12) }, "v${it.version}") }
                if (!p.visible) Text("Enable visible mode to manage extensions in Chromium's own UI.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (fromDir) {
        var name by remember { mutableStateOf("") }
        var path by remember { mutableStateOf(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path + "/") }
        AlertDialog({ fromDir = false }, title = { Text("Install unpacked folder") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(path, { path = it }, label = { Text("Folder path") }, singleLine = true)
                Text("Shared-storage paths require running termux-setup-storage in Termux once.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton({ vm.installExtensionDir(name.trim(), path); fromDir = false }, enabled = AppViewModel.NAME.matches(name.trim())) { Text("Install") } },
            dismissButton = { TextButton({ fromDir = false }) { Text("Cancel") } })
    }
    confirmRemove?.let { d -> ConfirmDialog("Remove extension?", "Deletes ~/.drt/extensions/$d and disables it in all profiles.", "Remove",
        { vm.removeExtension(d) }, { confirmRemove = null }) }
}
