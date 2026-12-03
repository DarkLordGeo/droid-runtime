package dev.droidruntime.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.LogView
import dev.droidruntime.TaskState
import dev.droidruntime.data.BrowserProfile
import dev.droidruntime.engine.ProfileRuntime
import dev.droidruntime.engine.Recipe
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun BrowsersScreen(vm: AppViewModel) {
    val profiles by vm.profiles.collectAsState()
    val runtime by vm.profileRuntime.collectAsState()
    val pkgs by vm.packages.collectAsState()
    val t by vm.termux.collectAsState()
    var creating by remember { mutableStateOf(false) }
    PollWhileResumed(4000) { vm.refreshBrowsers() }
    val chromiumInstalled = pkgs["chromium"].orEmpty().isNotEmpty()

    ScreenScaffold("Browsers", "Chromium running natively inside Termux") {
        RecipeCard(vm, Recipes.chromium, Icons.Outlined.Language)
        RecipeCard(vm, Recipes.x11, Icons.Outlined.DesktopWindows,
            extra = if (!t.x11AppInstalled) "The Termux:X11 Android app is also required for visible mode." else "Termux:X11 Android app installed.")

        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Profiles (${profiles.size})")
            Spacer(Modifier.weight(1f))
            SmallAction("New profile", Icons.Outlined.Add, tonal = true) { creating = true }
        }
        if (profiles.isEmpty()) EmptyState(Icons.Outlined.Person, "No profiles yet",
            "Each profile has its own persistent user-data directory in ~/.drt/profiles.")
        profiles.forEach { p -> ProfileCard(vm, p, runtime.firstOrNull { it.name == p.name }, chromiumInstalled) }
        Notice("Headless profiles expose the Chrome DevTools Protocol on 127.0.0.1 only. Visible profiles render through Termux:X11. " +
            "Termux Chromium runs without its sandbox inside Android's app sandbox.")
    }
    if (creating) NewProfileDialog(onDismiss = { creating = false }) { n, v, u -> vm.createProfile(n, v, u); creating = false }
}

@Composable
fun RecipeCard(vm: AppViewModel, r: Recipe, icon: androidx.compose.ui.graphics.vector.ImageVector, extra: String? = null) {
    val pkgs by vm.packages.collectAsState()
    val verified by vm.verified.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val busy by vm.busy.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    // Read the collected states here so the card recomposes when packages change.
    val installed = remember(pkgs, verified) { vm.isInstalled(r) }
    val task = tasks[r.installJobId] ?: tasks["uninstall-${r.id}"]
    val running = task?.state == TaskState.Running
    GlassCard(Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (installed) (verified[r.id]?.takeIf { it.isNotBlank() } ?: r.packages.firstNotNullOfOrNull { pkgs[it]?.takeIf(String::isNotEmpty) }?.let { "package $it" } ?: "installed")
                    else "~${r.approxSizeMb} MB download",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusPill(if (running) "working" else if (installed) "installed" else "missing",
                if (running) Tone.Info else if (installed) Tone.Good else Tone.Neutral, pulse = running)
        }
        Spacer(Modifier.height(8.dp))
        Text(r.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        extra?.let { Spacer(Modifier.height(4.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!installed) SmallAction("Install", Icons.Outlined.Download, enabled = !running && vm.connected) { vm.install(r) }
            else {
                SmallAction("Verify", Icons.Outlined.Verified, tonal = true, enabled = "verify-${r.id}" !in busy) { vm.verify(r) }
                if (r.uninstallPackages.isNotEmpty()) SmallAction("Remove", Icons.Outlined.Delete, tonal = true, enabled = !running) { confirmRemove = true }
            }
        }
        task?.let { Spacer(Modifier.height(12.dp)); TaskCard(it, { vm.logView.value = LogView(it.title, it.log) }, { vm.dismissTask(it.key) }) }
    }
    if (confirmRemove) ConfirmDialog("Remove ${r.name}?", "Removes packages ${r.uninstallPackages.joinToString()} from Termux. Profiles and data in ~/.drt are kept.",
        "Remove", { vm.uninstall(r) }, { confirmRemove = false })
}

@Composable
private fun ProfileCard(vm: AppViewModel, p: BrowserProfile, rt: ProfileRuntime?, chromiumInstalled: Boolean) {
    val busy by vm.busy.collectAsState()
    val isBusy = "profile-${p.name}" in busy
    var confirmDelete by remember { mutableStateOf(false) }
    var openUrl by remember { mutableStateOf(false) }
    var editPort by remember { mutableStateOf(false) }
    val state = rt?.state ?: "stopped"
    val running = state == "running"
    val tone = when (state) { "running" -> Tone.Good; "crashed" -> Tone.Bad; else -> Tone.Neutral }
    GlassCard(Modifier.animateContentSize(), accent = if (running) Palette.Good else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(if (p.visible) Icons.Outlined.Visibility else Icons.Outlined.Code, tone.color())
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium)
                Text(if (p.visible) "Visible · Termux:X11" else "Headless · automation",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(if (isBusy) "working" else state, if (isBusy) Tone.Info else tone, pulse = isBusy)
        }
        Spacer(Modifier.height(10.dp))
        KeyValue("DevTools", "127.0.0.1:${p.port}" + if (running) (if (rt?.cdp == true) " · responding" else " · not responding") else "")
        KeyValue("Storage", rt?.let { formatKb(it.sizeKb) } ?: "—")
        if (running) KeyValue("Memory", "${formatKb(rt!!.rssKb)} · pid ${rt.pid}")
        KeyValue("Extensions", if (p.extensions.isEmpty()) "none" else p.extensions.joinToString())
        if (p.startUrl.isNotBlank()) KeyValue("Start URL", p.startUrl)
        KeyValue("Data dir", "~/.drt/profiles/${p.name}/data")
        if (state == "crashed") { Spacer(Modifier.height(6.dp)); Notice("Chromium exited unexpectedly. Check the log, then start again.", Tone.Bad, Icons.Outlined.ErrorOutline) }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Visible window", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(p.visible, { vm.updateProfile(p.copy(visible = it)) }, enabled = !running)
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) SmallAction("Stop", Icons.Outlined.Stop, enabled = !isBusy) { vm.stopProfile(p.name) }
            else SmallAction(if (state == "crashed") "Restart" else "Start", Icons.Outlined.PlayArrow, enabled = !isBusy && chromiumInstalled) { vm.startProfile(p) }
            if (running && p.visible) SmallAction("Show", Icons.AutoMirrored.Outlined.OpenInNew, tonal = true) { vm.openX11() }
            SmallAction("Open URL", Icons.Outlined.Link, tonal = true, enabled = chromiumInstalled && !isBusy) { openUrl = true }
            SmallAction("Logs", Icons.AutoMirrored.Outlined.Article, tonal = true) { vm.showBrowserLog(p.name) }
            SmallAction("Port", Icons.Outlined.SettingsEthernet, tonal = true, enabled = !running) { editPort = true }
            SmallAction("Delete", Icons.Outlined.Delete, tonal = true, enabled = !running && !isBusy) { confirmDelete = true }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete profile '${p.name}'?",
        "Permanently deletes ~/.drt/profiles/${p.name} including cookies, history, logins and extensions installed inside it. This cannot be undone.",
        "Delete", { vm.deleteProfile(p.name) }, { confirmDelete = false })
    if (openUrl) TextInputDialog("Open URL in ${p.name}", "https://", "https://example.com", { vm.openInProfile(p, it.trim()) }, { openUrl = false })
    if (editPort) TextInputDialog("Remote debugging port", p.port.toString(), "1024–65535", { s ->
        s.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { vm.updateProfile(p.copy(port = it)) } ?: vm.toast.tryEmit("Invalid port")
    }, { editPort = false })
}

@Composable
fun TextInputDialog(title: String, initial: String, hint: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(onDismiss, title = { Text(title) },
        text = { OutlinedTextField(v, { v = it }, placeholder = { Text(hint) }, singleLine = true) },
        confirmButton = { TextButton({ onOk(v); onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
private fun NewProfileDialog(onDismiss: () -> Unit, onCreate: (String, Boolean, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    val valid = AppViewModel.NAME.matches(name)
    AlertDialog(onDismiss, title = { Text("New browser profile") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, isError = name.isNotEmpty() && !valid,
                supportingText = { Text("Letters, digits, - and _") })
            OutlinedTextField(url, { url = it }, label = { Text("Start URL (optional)") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Visible window")
                    Text("Needs Termux:X11. Off = headless for automation.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(visible, { visible = it })
            }
        }
    }, confirmButton = { TextButton({ onCreate(name.trim(), visible, url.trim()) }, enabled = valid) { Text("Create") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
