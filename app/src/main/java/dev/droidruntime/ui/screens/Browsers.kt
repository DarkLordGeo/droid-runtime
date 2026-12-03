package dev.droidruntime.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.droidruntime.*
import dev.droidruntime.data.BrowserProfile
import dev.droidruntime.engine.ProfileRuntime
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun BrowsersScreen(vm: AppViewModel, nav: Nav) {
    val profiles by vm.profiles.collectAsState()
    val runtime by vm.profileRuntime.collectAsState()
    val conn by vm.connection.collectAsState()
    val chromium = rememberInstalled(vm, Recipes.chromium)
    var creating by remember { mutableStateOf(false) }
    var configuring by remember { mutableStateOf<String?>(null) }
    var extensionsFor by remember { mutableStateOf<String?>(null) }
    PollWhileResumed(4000) { vm.refreshRuntime() }

    ScreenScaffold("Browsers", "Chromium profiles, each with its own logins and extensions", actions = {
        if (chromium) TextButton({ nav.overlay(Overlay.Extensions) }, Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.Extension, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Extensions")
        }
    }) {
        if (conn !is Connection.Ok) {
            Notice("Connect to Termux first. Browsers run inside Termux.", Tone.Warn, Icons.Outlined.LinkOff) {
                TextButton({ nav.overlay(Overlay.Setup) }) { Text("Open setup") }
            }
        }
        if (!chromium || profiles.isEmpty()) BrowserSetup(vm, onCreate = { creating = true })

        if (chromium && profiles.isNotEmpty()) {
            SectionHeader("Profiles") {
                TextButton({ creating = true }) { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("New profile") }
            }
            profiles.forEach { p ->
                ProfileCard(vm, p, runtime.firstOrNull { it.name == p.name },
                    onConfigure = { configuring = p.name }, onExtensions = { extensionsFor = p.name })
            }
            WindowSupport(vm)
        }

        if (chromium) AppCard {
            InfoRow(null, "Chromium", installedVersion(vm, Recipes.chromium).ifBlank { "Installed" }, logo = "chromium")
            Expandable("Browser engine details") {
                KeyValue("Installed", installedVersion(vm, Recipes.chromium))
                KeyValue("Source", "Termux x11-repo package (native ARM64 build)")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val busy by vm.busy.collectAsState()
                    SecondaryButton("Check installation", Icons.Outlined.Verified, enabled = "verify-chromium" !in busy) { vm.verify(Recipes.chromium) }
                }
                Spacer(Modifier.height(8.dp))
                RecipeControls(vm, Recipes.chromium)
            }
        }
    }
    if (creating) NewProfileDialog(vm, onDismiss = { creating = false })
    configuring?.let { n -> profiles.firstOrNull { it.name == n }?.let { ConfigureDialog(vm, it, runtime.firstOrNull { r -> r.name == n }) { configuring = null } } }
    extensionsFor?.let { n -> profiles.firstOrNull { it.name == n }?.let { ProfileExtensionsDialog(vm, it, nav) { extensionsFor = null } } }
}

// ---------------------------------------------------------------- guided setup

private enum class StepStatus { Done, Current, Pending, Blocked }

@Composable
private fun BrowserSetup(vm: AppViewModel, onCreate: () -> Unit) {
    val conn by vm.connection.collectAsState()
    val sys by vm.sys.collectAsState()
    val storage by vm.storage.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val runtime by vm.profileRuntime.collectAsState()
    val chromium = rememberInstalled(vm, Recipes.chromium)
    val online by vm.online.collectAsState()
    val verifiedMap by vm.verified.collectAsState()
    // Only a real `chromium --version` run counts as verified, not the package being present.
    val version = verifiedMap["chromium"].orEmpty().takeIf { it.isNotBlank() && !it.startsWith("verification failed") }.orEmpty()
    val verifyFailed = verifiedMap["chromium"].orEmpty().startsWith("verification failed")
    val task = recipeTask(vm, Recipes.chromium)
    LaunchedEffect(conn) { if (conn is Connection.Ok && vm.sys.value == null) vm.refreshSys() }
    LaunchedEffect(chromium) { if (chromium && verifiedMap["chromium"] == null) vm.verify(Recipes.chromium) }

    val arch = sys?.arch.orEmpty()
    val archOk = arch.isEmpty() || arch in Recipes.chromium.archs
    val freeMb = (storage?.availBytes ?: Long.MAX_VALUE) / 1_048_576
    val storageOk = freeMb > Recipes.chromium.approxSizeMb + 300
    val prereqOk = conn is Connection.Ok && archOk && storageOk && (online || chromium)
    val first = profiles.firstOrNull()
    val firstRunning = first != null && runtime.any { it.name == first.name && it.state == "running" }

    AppCard {
        InfoRow(null, "Set up your browser", "About 5 minutes on Wi-Fi. You can leave this screen; progress continues in Termux.", logo = "chromium")
        Spacer(Modifier.height(12.dp))

        SetupStepRow(1, "Check requirements", when { prereqOk -> StepStatus.Done; conn !is Connection.Ok -> StepStatus.Current; else -> StepStatus.Blocked },
            when {
                conn !is Connection.Ok -> "Waiting for the Termux connection."
                !archOk -> "Chromium isn't available for this device's processor ($arch)."
                !online && !chromium -> "No internet connection. Chromium is downloaded, so connect to Wi-Fi or mobile data."
                !storageOk -> "Needs about ${Recipes.chromium.approxSizeMb + 300} MB free; $freeMb MB available. Free up space and come back."
                else -> "Termux connected · ${arch.ifEmpty { "processor" }} supported · ${freeMb / 1024} GB free"
            })
        SetupStepRow(2, "Install Chromium", when { chromium -> StepStatus.Done; task?.state == TaskState.Failed -> StepStatus.Blocked; prereqOk -> StepStatus.Current; else -> StepStatus.Pending },
            when {
                chromium -> "Installed."
                task?.state == TaskState.Running -> "Downloading and installing. This is the long step."
                task?.state == TaskState.Failed -> "Installation failed: ${task.detail}. Tap Install to retry; it resumes where it stopped."
                else -> "Downloads the native Termux build of Chromium (~${Recipes.chromium.approxSizeMb} MB)."
            }) {
            if (prereqOk && !chromium) RecipeControls(vm, Recipes.chromium, installLabel = "Install Chromium", showRemove = false)
        }
        SetupStepRow(3, "Verify installation",
            when { chromium && version.isNotBlank() -> StepStatus.Done; chromium && verifyFailed -> StepStatus.Blocked; chromium -> StepStatus.Current; else -> StepStatus.Pending },
            when {
                chromium && version.isNotBlank() -> "Verified: $version"
                verifyFailed -> "Chromium is installed but didn't run. Tap Install Chromium again to repair it, or check again."
                chromium -> "Checking that Chromium runs…"
                else -> "Runs Chromium once to confirm it works."
            }) {
            if (chromium && version.isBlank()) SecondaryButton("Check again", Icons.Outlined.Verified) { vm.verify(Recipes.chromium) }
        }
        SetupStepRow(4, "Create your first profile", if (first != null) StepStatus.Done else if (chromium) StepStatus.Current else StepStatus.Pending,
            if (first != null) "Profile \"${first.name}\" is ready." else "A profile keeps its own logins, history and extensions.") {
            if (chromium && first == null) PrimaryButton("Create profile", Icons.Outlined.Add, onClick = onCreate)
        }
        SetupStepRow(5, "Open the browser", if (firstRunning) StepStatus.Done else if (first != null) StepStatus.Current else StepStatus.Pending,
            if (firstRunning) "Running." else "Starts Chromium with your profile.", last = true) {
            if (first != null && !firstRunning) PrimaryButton("Open ${first.name}", Icons.Outlined.OpenInBrowser) { vm.startProfile(first) }
        }
    }
}

@Composable
private fun SetupStepRow(n: Int, title: String, status: StepStatus, body: String, last: Boolean = false, content: @Composable ColumnScope.() -> Unit = {}) {
    val tone = when (status) { StepStatus.Done -> Tone.Good; StepStatus.Current -> Tone.Info; StepStatus.Blocked -> Tone.Bad; StepStatus.Pending -> Tone.Neutral }
    Row(Modifier.fillMaxWidth().padding(bottom = if (last) 0.dp else 12.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(tone.color().copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            if (status == StepStatus.Done) Icon(Icons.Outlined.Check, "Done", tint = tone.color(), modifier = Modifier.size(16.dp))
            else Text("$n", color = tone.color(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = if (status == StepStatus.Pending) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (status == StepStatus.Current || status == StepStatus.Blocked) { Spacer(Modifier.height(8.dp)); content() }
        }
    }
}

/** Optional: visible windows need the Termux:X11 app plus its Termux package. */
@Composable
private fun WindowSupport(vm: AppViewModel) {
    val ctx = LocalContext.current
    val t by vm.termux.collectAsState()
    val pkg = rememberInstalled(vm, Recipes.x11)
    if (t.x11AppInstalled && pkg) {
        AppCard {
            Expandable("Using the browser window") {
                Text("Touch works like any phone browser: tap links and fields, swipe to scroll, use two fingers to zoom.",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                listOf(
                    "◀  ▶" to "Back and forward",
                    "⟳" to "Reload the page",
                    "URL" to "Jump to the address bar",
                    "+Tab" to "Open a new tab",
                    "⇥" to "Tab key (next field)",
                    "⌨" to "Show or hide the keyboard (Android Back does the same)",
                    "Exit" to "Return to DroidRuntime. The browser keeps running; tap Show to go back.",
                ).forEach { (k, v) -> KeyValue(k, v) }
            }
        }
        return
    }
    AppCard {
        InfoRow(null, "Window mode", "Lets profiles open in a real browser window. Without it, profiles run in the background for automation.", logo = "x11")
        Spacer(Modifier.height(8.dp))
        if (!t.x11AppInstalled) {
            Text("1. Install the Termux:X11 app.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Get Termux:X11", Icons.Outlined.Download) {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "https://github.com/termux/termux-x11/releases/tag/nightly".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (!pkg) {
            Text("${if (t.x11AppInstalled) "" else "2. "}Add window support to Termux.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            RecipeControls(vm, Recipes.x11, installLabel = "Add window support", showRemove = false)
        }
    }
}

// ---------------------------------------------------------------- profile card

@Composable
private fun ProfileCard(vm: AppViewModel, p: BrowserProfile, rt: ProfileRuntime?, onConfigure: () -> Unit, onExtensions: () -> Unit) {
    val busy by vm.busy.collectAsState()
    val isBusy = "profile-${p.name}" in busy
    val running = rt?.state == "running"
    val label = profileLabel(rt?.state, isBusy)
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var openUrl by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()

    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(if (p.visible) Icons.Outlined.Web else Icons.Outlined.SmartToy, label.tone.color())
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium)
                Text(profileModeText(p.visible), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(label, pulse = isBusy)
        }
        Spacer(Modifier.height(10.dp))
        val facts = buildList {
            add(if (p.extensions.isEmpty()) "No extensions" else "${p.extensions.size} extension${if (p.extensions.size == 1) "" else "s"}")
            rt?.sizeKb?.takeIf { it > 0 }?.let { add("${formatKb(it)} stored") }
            add(when { p.lastStartedAt > 0 -> "Opened ${relativeTime(p.lastStartedAt, now)}"; running -> "Open now"; else -> "Never opened" })
            if (running && rt != null && rt.rssKb > 0) add("using ${formatKb(rt.rssKb)} memory")
        }
        Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (rt?.state == "crashed") { Spacer(Modifier.height(8.dp)); Notice("Chromium closed unexpectedly. Open it again; if it keeps closing, check the log.", Tone.Bad, Icons.Outlined.ErrorOutline) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                running && p.visible -> PrimaryButton("Show", Icons.Outlined.OpenInBrowser, enabled = !isBusy) { vm.openX11() }
                running -> PrimaryButton("Open page", Icons.Outlined.Link, enabled = !isBusy) { openUrl = true }
                else -> PrimaryButton("Open", Icons.Outlined.PlayArrow, enabled = !isBusy) { vm.startProfile(p) }
            }
            if (running) SecondaryButton("Stop", Icons.Outlined.Stop, enabled = !isBusy) { vm.stopProfile(p.name) }
            else SecondaryButton("Extensions", Icons.Outlined.Extension) { onExtensions() }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More actions for ${p.name}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Configure") }, { menu = false; onConfigure() }, leadingIcon = { Icon(Icons.Outlined.Tune, null) })
                    DropdownMenuItem({ Text("Extensions") }, { menu = false; onExtensions() }, leadingIcon = { Icon(Icons.Outlined.Extension, null) })
                    if (running && p.visible) DropdownMenuItem({ Text("Open page…") }, { menu = false; openUrl = true }, leadingIcon = { Icon(Icons.Outlined.Link, null) })
                    DropdownMenuItem({ Text("View log") }, { menu = false; vm.showBrowserLog(p.name) }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Article, null) })
                    DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, { menu = false; confirmDelete = true },
                        enabled = !running, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) })
                }
            }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete \"${p.name}\"?",
        "This permanently deletes the profile's logins, cookies, history and settings. It can't be undone.",
        "Delete", { vm.deleteProfile(p.name) }, { confirmDelete = false })
    if (openUrl) UrlDialog(p.name, vm.online.collectAsState().value, onOpen = { vm.openInProfile(p, it) }, onDismiss = { openUrl = false })
}

@Composable
private fun UrlDialog(profile: String, online: Boolean, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    val full = if (url.isNotBlank() && !url.contains("://") && !url.startsWith("about:")) "https://${url.trim()}" else url.trim()
    val valid = AppViewModel.URL.matches(full)
    AlertDialog(onDismiss, title = { Text("Open a page in $profile") },
        text = { Column {
            OutlinedTextField(url, { url = it }, label = { Text("Address") }, placeholder = { Text("example.com") }, singleLine = true,
                isError = url.isNotBlank() && !valid, supportingText = { if (url.isNotBlank() && !valid) Text("Enter a web address like example.com") })
            if (!online) Text("You're offline: web pages won't load until you reconnect (chrome:// pages still work).",
                style = MaterialTheme.typography.bodySmall, color = Tone.Warn.color())
        } },
        confirmButton = { TextButton({ onOpen(full); onDismiss() }, enabled = valid) { Text("Open") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

// ---------------------------------------------------------------- create / configure

@Composable
private fun ModeChoice(visible: Boolean, windowAvailable: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        listOf(true to "Window", false to "Background").forEach { (v, title) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(MaterialTheme.shapes.small)
                    .selectable(visible == v, enabled = v == false || windowAvailable, role = Role.RadioButton) { onChange(v) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(visible == v, null, enabled = v == false || windowAvailable)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.bodyLarge)
                    Text(if (v) (if (windowAvailable) "A normal browser window you can use" else "Needs window support (see Browsers)") else "No window; for automation jobs and remote control",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun NewProfileDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val profiles by vm.profiles.collectAsState()
    val t by vm.termux.collectAsState()
    val windowAvailable = t.x11AppInstalled && rememberInstalled(vm, Recipes.x11)
    var name by remember { mutableStateOf(nextProfileName(profiles.map { it.name })) }
    var visible by remember { mutableStateOf(windowAvailable) }
    val valid = AppViewModel.NAME.matches(name.trim()) && profiles.none { it.name == name.trim() }
    AlertDialog(onDismiss, title = { Text("New browser profile") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, isError = !valid,
                supportingText = { Text(if (valid) "You can keep this name" else if (profiles.any { it.name == name.trim() }) "That name is taken" else "Letters, digits, - and _ only") })
            ModeChoice(visible, windowAvailable) { visible = it }
        }
    }, confirmButton = {
        TextButton({ vm.createProfile(name.trim(), visible, openAfter = true); onDismiss() }, enabled = valid) { Text("Create and open") }
    }, dismissButton = {
        Row {
            TextButton(onDismiss) { Text("Cancel") }
            TextButton({ vm.createProfile(name.trim(), visible); onDismiss() }, enabled = valid) { Text("Create") }
        }
    })
}

@Composable
private fun ConfigureDialog(vm: AppViewModel, p: BrowserProfile, rt: ProfileRuntime?, onDismiss: () -> Unit) {
    val t by vm.termux.collectAsState()
    val windowAvailable = t.x11AppInstalled && rememberInstalled(vm, Recipes.x11)
    val running = rt?.state == "running"
    var visible by remember { mutableStateOf(p.visible) }
    var startUrl by remember { mutableStateOf(p.startUrl) }
    var port by remember { mutableStateOf(p.port.toString()) }
    val urlOk = startUrl.isBlank() || AppViewModel.URL.matches(startUrl.trim())
    val portOk = port.toIntOrNull()?.let { it in 1024..65535 } == true
    AlertDialog(onDismiss, title = { Text("Configure ${p.name}") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) Notice("Stop the profile to change these settings.", Tone.Info)
            Text("Opens as", style = MaterialTheme.typography.labelLarge)
            ModeChoice(visible, windowAvailable || p.visible) { if (!running) visible = it }
            OutlinedTextField(startUrl, { startUrl = it }, label = { Text("Start page (optional)") }, placeholder = { Text("https://…") },
                singleLine = true, enabled = !running, isError = !urlOk, supportingText = { if (!urlOk) Text("Must start with http:// or https://") })
            Expandable("Advanced") {
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Remote debugging port") }, singleLine = true,
                    enabled = !running, isError = !portOk,
                    supportingText = { Text("Chrome DevTools Protocol on 127.0.0.1. Playwright jobs connect here.") })
                KeyValue("Data folder", "~/.drt/profiles/${p.name}/data")
                rt?.takeIf { running }?.let { KeyValue("Process", "pid ${it.pid} · DevTools ${if (it.cdp) "responding" else "not responding"}") }
                TextButton({ vm.showBrowserLog(p.name) }) { Text("View Chromium log") }
            }
        }
    }, confirmButton = {
        TextButton({ vm.updateProfile(p.copy(visible = visible, startUrl = startUrl.trim(), port = port.toInt())); vm.toast.tryEmit("Saved"); onDismiss() },
            enabled = !running && urlOk && portOk) { Text("Save") }
    }, dismissButton = { TextButton(onDismiss) { Text("Close") } })
}

// ---------------------------------------------------------------- per-profile extensions

@Composable
private fun ProfileExtensionsDialog(vm: AppViewModel, p: BrowserProfile, nav: Nav, onDismiss: () -> Unit) {
    val exts by vm.extensions.collectAsState()
    val checks by vm.checks.collectAsState()
    val icons by vm.extensionIcons.collectAsState()
    val busy by vm.busy.collectAsState()
    val runtime by vm.profileRuntime.collectAsState()
    val running = runtime.any { it.name == p.name && it.state == "running" }
    LaunchedEffect(Unit) { vm.refreshExtensions() }
    val now = System.currentTimeMillis()
    AlertDialog(onDismiss, title = { Text("Extensions · ${p.name}") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (running) Notice("Changes apply the next time \"${p.name}\" opens.", Tone.Info)
            when {
                exts == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 16.dp))
                exts!!.isEmpty() -> Text("No extensions installed yet. Add one from the extension library.", style = MaterialTheme.typography.bodyMedium)
            }
            exts?.forEach { e ->
                val on = e.dir in p.extensions
                val check = checks.firstOrNull { it.extension == e.dir && it.profile == p.name }
                val checking = "check-${e.dir}-${p.name}" in busy
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ExtensionLogo(icons[e.dir], e.name, 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.name.ifBlank { e.dir }, style = MaterialTheme.typography.bodyLarge)
                            Text("Version ${e.version}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(on, { vm.toggleExtension(p, e.dir, it) })
                    }
                    if (on) {
                        when {
                            checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp))
                                Text("Checking…", style = MaterialTheme.typography.bodySmall)
                            }
                            check != null -> CheckResult(vm, check, now)
                        }
                        TextButton({ vm.checkExtension(p, e.dir) }, enabled = !checking) {
                            Text(if (check == null) "Check that it works" else "Check again")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Done") } },
        dismissButton = { TextButton({ onDismiss(); nav.overlay(Overlay.Extensions) }) { Text("Add or remove…") } })
}

@Composable
fun CheckResult(vm: AppViewModel, c: dev.droidruntime.data.ExtensionCheck, now: Long) {
    Column(Modifier.padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusPill(if (c.passed) Label("Working", Tone.Good) else Label("Problem", Tone.Bad))
            Spacer(Modifier.width(8.dp))
            Text("Checked ${relativeTime(c.checkedAt, now)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(c.summary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        if (c.details.isNotBlank()) TextButton({ vm.logView.value = LogView("Extension check · ${c.extension} in ${c.profile}", c.summary + "\n\n" + c.details) }) {
            Text("Details")
        }
    }
}
