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

/** Settings exposed by an extension through the DroidRuntime bridge, plus its saved reports. */
@Composable
fun ExtensionSettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val target by vm.bridgeTarget.collectAsState()
    val desc by vm.bridgeDesc.collectAsState()
    val error by vm.bridgeError.collectAsState()
    val reports by vm.reports.collectAsState()
    val busy by vm.busy.collectAsState()
    val exts by vm.extensions.collectAsState()
    val icons by vm.extensionIcons.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val openReport by vm.openReport.collectAsState()
    val node = rememberInstalled(vm, Recipes.nodejs)
    val statuses by vm.extensionStatus.collectAsState()
    val statusErrors by vm.extensionStatusError.collectAsState()
    val online by vm.online.collectAsState()
    val dir = target?.first
    val ext = exts?.firstOrNull { it.dir == dir }
    // Edited values only; untouched fields are not sent.
    val edits = remember(desc) { mutableStateMapOf<String, String>() }
    val loading = "bridge" in busy
    val saving = "bridge-save" in busy
    val now = System.currentTimeMillis()

    ScreenScaffold(ext?.name ?: "Extension settings", "Settings and reports provided by the extension", onBack = onBack) {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtensionLogo(dir?.let { icons[it] }, ext?.name.orEmpty())
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ext?.name ?: dir.orEmpty(), style = MaterialTheme.typography.titleMedium)
                    Text("Version ${desc?.version ?: ext?.version.orEmpty()}" + (target?.second?.let { " · via profile $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton({ vm.loadBridge() }, enabled = !loading && target != null) { Icon(Icons.Outlined.Refresh, "Reload settings") }
            }
            val usable = profiles.filter { dir != null && dir in it.extensions }
            if (usable.size > 1) {
                Spacer(Modifier.height(8.dp))
                Text("Profile", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    usable.forEach { p -> FilterChip(target?.second == p.name, { vm.openExtensionSettings(dir!!, p.name) }, label = { Text(p.name) }) }
                }
            }
        }
        if (!node) Notice("Reading an extension's settings needs Node.js in Termux. Install it on the Services screen.", Tone.Warn, Icons.Outlined.WarningAmber)
        if (loading) AppCard {
            LinearProgressIndicator(Modifier.fillMaxWidth()); Spacer(Modifier.height(6.dp))
            Text("Opening the profile and asking the extension for its settings…", style = MaterialTheme.typography.bodySmall)
        }
        if (dir != null && (desc?.status == true || error != null)) {
            ExtensionHealthCard(
                statuses[dir], error ?: statusErrors[dir], loading || "status-$dir" in busy, online, now,
                onRefresh = { if (desc == null) vm.loadBridge() else target?.let { vm.loadStatus(it.first, it.second) } },
                onAction = { vm.runExtensionAction(it) }, actionBusy = "bridge-action" in busy,
            )
        } else error?.let { Notice(it, Tone.Bad, Icons.Outlined.ErrorOutline) { if (target != null) TextButton({ vm.loadBridge() }) { Text("Try again") } } }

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
            PrimaryButton(if (saving) "Saving…" else "Save settings", Icons.Outlined.Save, enabled = nonSecret.isNotEmpty() && !saving,
                modifier = Modifier.fillMaxWidth()) { vm.saveBridge(nonSecret) }
            Text("Changes are validated by the extension itself, so it may adjust values to its allowed ranges.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (desc?.reports == true || reports.isNotEmpty()) {
            SectionHeader("Reports") {
                TextButton({ vm.syncReports() }, enabled = "bridge-report" !in busy && target != null) { Text("Refresh") }
            }
            AppCard {
                Text("Reports are written by the extension (one per day automatically, or on demand) and copied to this phone in Termux at ~/.drt/reports/${dir.orEmpty()}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                if ("bridge-report" in busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else SecondaryButton("Generate report now", Icons.Outlined.Summarize, enabled = target != null) { vm.generateReport() }
                if (reports.isEmpty()) Text("No reports saved yet.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                reports.forEach { r ->
                    InfoRow(Icons.Outlined.Description, if (r.kind == "daily") "Daily report · ${r.label}" else "Report · ${r.label}",
                        "${stamp(r.generatedAt)} · ${r.followed} follows" + (if (r.errors > 0) " · ${r.errors} errors" else "") + (if (r.warnings > 0) " · ${r.warnings} warnings" else ""),
                        onClick = { vm.showReport(dir!!, r.file) }) {
                        StatusPill(if (r.errors > 0) Label("Errors", Tone.Bad) else Label("OK", Tone.Good))
                    }
                }
            }
        }
    }
    openReport?.let { (file, json) -> ReportDialog(vm, file, json, now) { vm.openReport.value = null } }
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(f.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        StatusPill(if (f.isSet) Label("Saved", Tone.Good) else Label("Not set", Tone.Warn))
    }
    if (f.isSet) f.status?.let {
        Text(it.substringBefore(" (scopes"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
    }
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
