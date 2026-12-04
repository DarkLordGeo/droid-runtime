package dev.droidruntime.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.droidruntime.*
import dev.droidruntime.engine.BridgeField
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.launch

private fun stamp(t: Long) = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(t))

/**
 * Extension details: status and actions first, then recent activity, settings, reports, where
 * it's turned on, permissions, and an Advanced section for IDs, logs and removal.
 */
@Composable
fun ExtensionSettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val target by vm.bridgeTarget.collectAsState()
    val desc by vm.bridgeDesc.collectAsState()
    val error by vm.bridgeError.collectAsState()
    val needBrowser by vm.detailsNeedBrowser.collectAsState()
    val reports by vm.reports.collectAsState()
    val busy by vm.busy.collectAsState()
    val exts by vm.extensions.collectAsState()
    val icons by vm.extensionIcons.collectAsState()
    val ids by vm.extensionIds.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val runtime by vm.profileRuntime.collectAsState()
    val checks by vm.checks.collectAsState()
    val openReport by vm.openReport.collectAsState()
    val statuses by vm.extensionStatus.collectAsState()
    val statusErrors by vm.extensionStatusError.collectAsState()
    val online by vm.online.collectAsState()
    val dir = target?.first
    val ext = exts?.firstOrNull { it.dir == dir }
    val profile = profiles.firstOrNull { it.name == target?.second }
    val edits = remember(desc) { mutableStateMapOf<String, String>() }
    val loading = "bridge" in busy
    val saving = "bridge-save" in busy
    var confirmRemove by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    if (dir == null) { ScreenScaffold("Extension", onBack = onBack) { Text("This extension isn't available.") }; return }

    val enabled = profile != null && dir in profile.extensions
    val check = checks.filter { it.extension == dir && it.profile == profile?.name }.maxByOrNull { it.checkedAt }
    val status = statuses[dir]
    val sum = extensionSummary(enabled, status, statusErrors[dir] ?: error, check)
    val acting = "ext-action-$dir" in busy || (profile != null && "check-$dir-${profile.name}" in busy)

    ScreenScaffold(ext?.name ?: dir, onBack = onBack) {
        // ---- header: what it is and how it's doing
        Row(verticalAlignment = Alignment.Top) {
            ExtensionLogo(icons[dir], ext?.name.orEmpty(), 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                if (!ext?.description.isNullOrBlank()) Text(ext!!.description, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AppCard {
            StatusLine(if (acting) "Working on it…" else sum.label, if (acting) Tone.Info else sum.tone, emphasized = true)
            val line = when {
                needBrowser -> "Start the browser to see live status and settings."
                status != null -> if (status.headline.equals(sum.label, true)) status.detail else status.headline
                else -> sum.reason
            }
            line?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
            status?.detail?.takeIf { line == status.headline }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            if (status?.needsNetwork == true && !online) Text("You're offline, so it can't reach the internet right now. It continues when you reconnect.",
                style = MaterialTheme.typography.bodySmall, color = Tone.Warn.color(), modifier = Modifier.padding(top = 6.dp))
            if (loading) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    needBrowser && profile != null -> PrimaryButton("Start browser", enabled = "profile-${profile.name}" !in busy) {
                        vm.startProfile(profile, showWindow = false, dialog = false); vm.toast.tryEmit("Starting the browser…")
                    }
                    !enabled && profile != null -> PrimaryButton("Turn on") { vm.toggleExtension(profile, dir, true) }
                    status != null -> status.actions.sortedByDescending { it.primary }.forEachIndexed { i, a ->
                        if (i == 0) PrimaryButton(a.label, enabled = !acting) { vm.runExtensionAction(a.id) }
                        else SecondaryButton(a.label, enabled = !acting) { vm.runExtensionAction(a.id) }
                    }
                    profile != null -> SecondaryButton(if (check == null) "Check that it works" else "Check again", enabled = !acting) { vm.checkExtension(profile, dir) }
                }
            }
            status?.updatedAt?.takeIf { it > 0 }?.let {
                Text("Updated ${relativeTime(it, now)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (needBrowser) LaunchedEffect(runtime) {
            // As soon as the browser is up, load live status and settings (read-only).
            if (runtime.any { it.name == profile?.name && it.state == "running" && it.cdp }) vm.loadBridge()
        }
        if (needBrowser) PollWhileResumed(2000) { vm.refreshRuntime() }

        // ---- recent activity
        status?.let { st ->
            SectionHeader("Recent activity")
            AppCard {
                if (st.activity.isEmpty()) Text("Nothing done yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val ok = st.activity.count { it.result == "ok" }; val fail = st.activity.count { it.result == "fail" }
                    Text("$ok succeeded · $fail failed", style = MaterialTheme.typography.labelLarge,
                        color = if (fail > 0) Tone.Bad.color() else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                var all by remember { mutableStateOf(false) }
                (if (all) st.activity else st.activity.take(5)).forEach { a ->
                    val (icon, tone) = when (a.result) { "ok" -> Icons.Outlined.CheckCircle to Tone.Good; "fail" -> Icons.Outlined.Cancel to Tone.Bad; else -> Icons.Outlined.Info to Tone.Info }
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                        Icon(icon, a.result, tint = tone.color(), modifier = Modifier.size(18.dp).padding(top = 1.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(a.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 3)
                        Spacer(Modifier.width(8.dp))
                        Text(relativeTime(a.ts, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (st.activity.size > 5) TextButton({ all = !all }) { Text(if (all) "Show less" else "Show all ${st.activity.size}") }
            }
        }

        // ---- configuration
        desc?.sections?.forEach { section ->
            SectionHeader(section.title)
            AppCard {
                section.fields.forEachIndexed { i, f ->
                    if (i > 0) Spacer(Modifier.height(10.dp))
                    FieldEditor(vm, f, edits, saving)
                }
            }
        }
        if (desc != null) {
            val nonSecret = edits.filterKeys { k -> desc!!.sections.flatMap { it.fields }.firstOrNull { it.key == k }?.type != "secret" }
            if (nonSecret.isNotEmpty() || saving) PrimaryButton(if (saving) "Saving…" else "Save changes", Icons.Outlined.Save, enabled = !saving,
                modifier = Modifier.fillMaxWidth()) { vm.saveBridge(nonSecret) }
        }

        // ---- reports
        if (desc?.reports == true || reports.isNotEmpty()) {
            SectionHeader("Reports") {
                if ("bridge-report" in busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else if (desc?.reports == true) TextButton({ vm.generateReport() }) { Text("New report") }
            }
            AppCard {
                if (reports.isEmpty()) Text("No reports yet. One is saved each day automatically.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                reports.take(10).forEach { r ->
                    InfoRow(Icons.Outlined.Description, if (r.kind == "daily") r.label else "${r.label} (on demand)",
                        "${r.followed} follows" + (if (r.errors > 0) " · ${r.errors} errors" else ""), onClick = { vm.showReport(dir, r.file) })
                }
                if (reports.isNotEmpty() && desc?.reports == true) TextButton({ vm.syncReports() }, enabled = "bridge-report" !in busy) { Text("Check for new reports") }
            }
        }

        // ---- where it's on
        SectionHeader("Use in browser")
        AppCard {
            if (profiles.isEmpty()) Text("Set up the browser first.", style = MaterialTheme.typography.bodyMedium)
            profiles.forEach { p ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (profiles.size == 1) "Turned on" else p.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(dir in p.extensions, { vm.toggleExtension(p, dir, it) })
                }
            }
            if (profiles.any { p -> runtime.any { it.name == p.name && it.state == "running" } })
                Text("Changes take effect the next time the browser starts.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // ---- permissions
        SectionHeader("Permissions")
        AppCard {
            val perms = ext?.permissions.orEmpty().map(::permissionText).distinct()
            if (perms.isEmpty()) Text("No special permissions.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            perms.forEach { Row(Modifier.padding(vertical = 3.dp)) {
                Icon(Icons.Outlined.Shield, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp)); Text(it, style = MaterialTheme.typography.bodyMedium)
            } }
        }

        // ---- advanced
        Disclosure("Advanced") {
            AppCard {
                KeyValue("Version", ext?.version.orEmpty())
                KeyValue("Manifest", "V${ext?.manifestVersion.orEmpty()}")
                ids[dir]?.let { KeyValue("Extension ID", it) }
                KeyValue("Folder", "~/.drt/extensions/$dir")
                profile?.let { KeyValue("Profile", it.name) }
                if (ext?.manifestVersion == "2") Text("Manifest V2 extensions no longer run in current Chromium.", style = MaterialTheme.typography.bodySmall, color = Tone.Warn.color())
                check?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("Last check · ${relativeTime(it.checkedAt, now)}", style = MaterialTheme.typography.labelLarge)
                    Text(it.summary, style = MaterialTheme.typography.bodySmall)
                }
                (statusErrors[dir] ?: error)?.let { Text("Last error: $it", style = MaterialTheme.typography.bodySmall, color = Tone.Bad.color()) }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    check?.takeIf { it.details.isNotBlank() }?.let { c ->
                        SecondaryButton("Check details") { vm.logView.value = LogView("Extension check · ${c.extension}", c.summary + "\n\n" + c.details) }
                    }
                    profile?.let { SecondaryButton("Browser log") { vm.showBrowserLog(it.name) } }
                    if (enabled) SecondaryButton("Reload extension", enabled = !loading) { vm.loadBridge(mayRestart = true) }
                }
                if (enabled) Text("Reload restarts the browser so it picks up a changed or stuck extension.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                TextButton({ confirmRemove = true }) { Text("Remove extension", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    openReport?.let { (file, json) -> ReportDialog(vm, file, json, now) { vm.openReport.value = null } }
    if (confirmRemove) ConfirmDialog("Remove ${ext?.name ?: dir}?", "It's removed from DroidRuntime and turned off in every profile. Data it stored inside the browser stays.",
        "Remove", { vm.removeExtension(dir); onBack() }, { confirmRemove = false })
}

@Composable
private fun FieldEditor(vm: AppViewModel, f: BridgeField, edits: MutableMap<String, String>, saving: Boolean) {
    when (f.type) {
        "secret" -> SecretEditor(vm, f, saving)
        "bool" -> Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f.label, style = MaterialTheme.typography.bodyLarge)
                f.help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            val checked = (edits[f.key] ?: f.text) == "true"
            Switch(checked, { edits[f.key] = it.toString() })
        }
        else -> {
            val v = edits[f.key] ?: f.text
            val range = if (f.min != null || f.max != null) "Allowed: ${f.min?.let { fmtN(it) } ?: "…"}–${f.max?.let { fmtN(it) } ?: "…"}" else null
            OutlinedTextField(v, { edits[f.key] = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(f.label) },
                keyboardOptions = KeyboardOptions(keyboardType = if (f.type == "number") KeyboardType.Number else KeyboardType.Text),
                supportingText = (listOfNotNull(range, f.help).joinToString(" · ")).takeIf { it.isNotBlank() }?.let { t -> { Text(t) } })
        }
    }
}

private fun fmtN(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()

@Composable
private fun ReportDialog(vm: AppViewModel, file: String, json: String, now: Long, onDismiss: () -> Unit) {
    val o = remember(json) { runCatching { JSONObject(json) }.getOrNull() }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportReport(uri, json)
    }
    AlertDialog(onDismiss, title = { Text(o?.optJSONObject("period")?.optString("label")?.let { "Report · $it" } ?: file) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (o == null) LogText(json)
            else {
                val t = o.optJSONObject("totals") ?: JSONObject()
                val a = o.optJSONObject("account") ?: JSONObject()
                val auto = o.optJSONObject("automation") ?: JSONObject()
                KeyValue("Generated", "${stamp(o.optLong("generatedAt"))} (${relativeTime(o.optLong("generatedAt"), now)})")
                KeyValue("Type", if (o.optString("kind") == "daily") "Daily (automatic)" else "On demand")
                KeyValue("Account", if (a.optBoolean("signedIn")) "@${a.optString("login")}" else "Not signed in")
                KeyValue("Automation", (if (auto.optBoolean("running")) "Running" else "Paused") + " · ${auto.optInt("followedToday")}/${auto.optInt("dailyLimit")} today")
                if (!auto.isNull("lastError")) KeyValue("Last error", auto.optString("lastError"))
                Spacer(Modifier.height(8.dp))
                Text("Totals", style = MaterialTheme.typography.titleSmall)
                KeyValue("Followed in period", t.optInt("followedInPeriod").toString())
                KeyValue("Last 7 days", t.optInt("followedLast7Days").toString())
                KeyValue("All time", t.optInt("followedAllTime").toString())
                KeyValue("Queued", t.optInt("queued").toString())
                KeyValue("Repos known", t.optInt("reposKnown").toString())
                KeyValue("Discovery runs", t.optInt("discoveryRuns").toString())
                KeyValue("Problems", "${t.optInt("errors")} errors, ${t.optInt("warnings")} warnings")
                val follows = o.optJSONArray("follows")
                if (follows != null && follows.length() > 0) {
                    Spacer(Modifier.height(8.dp)); Text("Follows", style = MaterialTheme.typography.titleSmall)
                    for (i in 0 until minOf(follows.length(), 50)) {
                        val f = follows.getJSONObject(i)
                        KeyValue("@${f.optString("login")}", "score ${f.optInt("score")} · ${f.optString("source")} · ${stamp(f.optLong("at"))}")
                    }
                }
                val problems = o.optJSONArray("problems")
                if (problems != null && problems.length() > 0) {
                    Spacer(Modifier.height(8.dp)); Text("Problems", style = MaterialTheme.typography.titleSmall)
                    for (i in 0 until minOf(problems.length(), 30)) {
                        val p = problems.getJSONObject(i)
                        Text("${p.optString("level").uppercase()} · ${stamp(p.optLong("ts"))}: ${p.optString("msg")}", style = MaterialTheme.typography.bodySmall,
                            color = (if (p.optString("level") == "error") Tone.Bad else Tone.Warn).color())
                    }
                }
                Spacer(Modifier.height(8.dp))
                Expandable("Raw JSON") { LogText(o.toString(2)) }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } },
        dismissButton = { TextButton({ exporter.launch(file) }) { Text("Export…") } })
}

/**
 * Paste-and-done: one button reads the clipboard and sends the value straight to the extension,
 * which checks it (e.g. with GitHub). Typing is only a fallback.
 */
@Composable
private fun SecretEditor(vm: AppViewModel, f: BridgeField, saving: Boolean) {
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = rememberCoroutineScope()
    var typing by remember(f) { mutableStateOf(false) }
    var value by remember(f) { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    Text(f.label, style = MaterialTheme.typography.titleSmall)
    Text(if (f.isSet) f.status?.substringBefore(" (scopes") ?: "Saved" else "Not set yet",
        style = MaterialTheme.typography.bodyMedium, color = if (f.isSet) MaterialTheme.colorScheme.onSurface else Tone.Warn.color(),
        modifier = Modifier.padding(top = 2.dp))
    Spacer(Modifier.height(10.dp))
    if (saving) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Checking…", style = MaterialTheme.typography.bodySmall); return }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton(if (f.isSet) "Paste new ${f.label.lowercase()}" else "Paste ${f.label.lowercase()}", Icons.Outlined.ContentPaste) {
            scope.launch {
                val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
                if (text.isNullOrBlank()) note = "The clipboard is empty. Copy the ${f.label.lowercase()} first."
                else { note = null; vm.saveBridge(mapOf(f.key to text)) }
            }
        }
        if (f.isSet) TextButton({ confirm = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Tone.Warn.color(), modifier = Modifier.padding(top = 4.dp)) }
    if (!vm.online.collectAsState().value) Text("Offline: it can't be checked until you're back online.", style = MaterialTheme.typography.bodySmall,
        color = Tone.Warn.color(), modifier = Modifier.padding(top = 4.dp))
    if (!typing) TextButton({ typing = true }) { Text("Type it instead") }
    else {
        OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(f.label) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        Row {
            TextButton({ vm.saveBridge(mapOf(f.key to value)); value = ""; typing = false }, enabled = value.isNotBlank()) { Text("Save") }
            TextButton({ value = ""; typing = false }) { Text("Cancel") }
        }
    }
    f.help?.let { Expandable("What ${f.label.lowercase()} do I need?") { Text(it, style = MaterialTheme.typography.bodySmall) } }
    if (confirm) ConfirmDialog("Remove ${f.label.lowercase()}?", "The extension forgets it and stops anything that needs it.",
        "Remove", { vm.clearSecret(f.key) }, { confirm = false })
}
