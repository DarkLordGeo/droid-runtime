package dev.droidruntime.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.droidruntime.*
import dev.droidruntime.data.AutoJob
import dev.droidruntime.data.JobType
import dev.droidruntime.data.RunRecord
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*
import java.text.SimpleDateFormat
import java.util.*

private fun fmt(t: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(t))

private data class Template(val title: String, val type: JobType, val name: String, val content: String)

private val templates = listOf(
    Template("Check a website", JobType.Script, "Website check",
        "curl -fsS -o /dev/null -w 'HTTP %{http_code} in %{time_total}s\\n' https://example.com"),
    Template("Update packages", JobType.Script, "Update Termux packages", "pkg update -y && pkg upgrade -y"),
    Template("Page title (browser)", JobType.Playwright, "Read page title",
        "await page.goto('https://example.com');\nconsole.log('title:', await page.title());"),
    Template("Screenshot (browser)", JobType.Playwright, "Screenshot",
        "await page.goto('https://example.com');\nawait page.screenshot({ path: process.env.HOME + '/screenshot.png' });\nconsole.log('saved ~/screenshot.png');"),
)

@Composable
fun AutomationScreen(vm: AppViewModel) {
    val jobs by vm.jobs.collectAsState()
    val history by vm.history.collectAsState()
    val running by vm.runningJobs.collectAsState()
    val nextRuns by vm.nextRuns.collectAsState()
    val playwright = rememberInstalled(vm, Recipes.playwright)
    var editing by remember { mutableStateOf<AutoJob?>(null) }
    var historyFor by remember { mutableStateOf<AutoJob?>(null) }
    val now = System.currentTimeMillis()
    val newJob = { editing = AutoJob(UUID.randomUUID().toString().take(8), "", JobType.Script, "") }

    ScreenScaffold("Automation", "Scripts and browser tasks, on demand or on a schedule", actions = {
        FilledTonalButton(newJob, Modifier.heightIn(min = 48.dp)) { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New job") }
    }) {
        if (!vm.online.collectAsState().value && jobs.isNotEmpty())
            Notice("You're offline. Jobs that use the internet (web pages, downloads, APIs) will fail until you reconnect; scheduled runs still start.",
                Tone.Warn, Icons.Outlined.WifiOff)
        if (jobs.isEmpty()) EmptyState(Icons.Outlined.Schedule, "No jobs yet",
            "Run a shell script or a browser task now, or schedule it to repeat.") { PrimaryButton("Create a job", Icons.Outlined.Add, onClick = newJob) }

        val hasBrowserJobs = jobs.any { it.type == JobType.Playwright }
        if (hasBrowserJobs && !playwright) AppCard {
            InfoRow(null, logo = "playwright", title = "Browser automation isn't installed", subtitle = "Browser jobs need Playwright (about 15 MB). It drives your Chromium profiles.")
            Spacer(Modifier.height(8.dp)); RecipeControls(vm, Recipes.playwright, installLabel = "Install", showRemove = false)
        }

        jobs.forEach { j ->
            val last = history.firstOrNull { it.jobId == j.id }
            val state = jobState(j, last, j.id in running)
            val label = jobLabel(state)
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandLogo(if (j.type == JobType.Playwright) "playwright" else "termux")
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(j.name, style = MaterialTheme.typography.titleMedium)
                        Text((if (j.type == JobType.Playwright) "Browser task · ${j.profile}" else "Shell script") + " · " + scheduleText(j.intervalMin),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill(label, pulse = state == JobState.Running)
                }
                Spacer(Modifier.height(10.dp))
                when {
                    state == JobState.Running -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth()); Spacer(Modifier.height(6.dp))
                        LogText(running[j.id].orEmpty().lines().takeLast(3).joinToString("\n"), maxLines = 3)
                    }
                    last != null -> Column {
                        Text("Last run ${relativeTime(last.startedAt, now)}: ${explainRun(last)}", style = MaterialTheme.typography.bodyMedium,
                            color = if (last.exitCode == 0) MaterialTheme.colorScheme.onSurfaceVariant else Tone.Bad.color())
                    }
                    else -> Text("Hasn't run yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (j.intervalMin > 0) {
                    val next = nextRuns[j.id]?.takeIf { it > 0 }
                    Text(
                        if (!j.enabled) "Schedule is off." else next?.let { "Next run: ${relativeTime(it, now)} (Android may delay it)" } ?: "Next run: waiting for Android to schedule it",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state == JobState.Running) SecondaryButton("Stop", Icons.Outlined.Stop) { vm.stopJob(j) }
                    else PrimaryButton("Run now", Icons.Outlined.PlayArrow, enabled = vm.connected) { vm.runJob(j) }
                    SecondaryButton("Edit", Icons.Outlined.Edit) { editing = j }
                    Spacer(Modifier.weight(1f))
                    if (j.intervalMin > 0) Switch(j.enabled, { vm.setJobEnabled(j, it) })
                }
                if (history.any { it.jobId == j.id }) TextButton({ historyFor = j }) { Text("History and logs") }
            }
        }
        if (jobs.isNotEmpty()) Text(
            "Schedules repeat at most every 15 minutes. Android may delay them while the phone is idle or in battery saver, so exact timing isn't guaranteed.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    editing?.let { JobEditor(vm, it, playwright) { editing = null } }
    historyFor?.let { j -> HistoryDialog(vm, j, history.filter { it.jobId == j.id }) { historyFor = null } }
}

@Composable
private fun HistoryDialog(vm: AppViewModel, job: AutoJob, runs: List<RunRecord>, onDismiss: () -> Unit) {
    AlertDialog(onDismiss, title = { Text(job.name) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            runs.take(20).forEach { r ->
                val ok = r.exitCode == 0
                InfoRow(null, "${fmt(r.startedAt)} · ${if (r.trigger == "schedule") "scheduled" else "manual"} · ${(r.endedAt - r.startedAt) / 1000}s", explainRun(r),
                    onClick = { vm.logView.value = LogView("${r.jobName} · ${fmt(r.startedAt)}", r.output.ifBlank { "(no output)" }) }) {
                    StatusPill(jobLabel(if (ok) JobState.Completed else JobState.Failed))
                }
            }
            Text("Tap a run to see its full output.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } })
}

@Composable
private fun JobEditor(vm: AppViewModel, initial: AutoJob, playwrightInstalled: Boolean, onDismiss: () -> Unit) {
    val profiles by vm.profiles.collectAsState()
    var j by remember { mutableStateOf(initial) }
    var confirmDelete by remember { mutableStateOf(false) }
    val isNew = initial.name.isEmpty()
    val valid = j.name.isNotBlank() && j.content.isNotBlank() && (j.type == JobType.Script || profiles.any { it.name == j.profile })
    AlertDialog(onDismiss, title = { Text(if (isNew) "New job" else "Edit job") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isNew) {
                Text("Start from a template", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    templates.forEach { t ->
                        AssistChip({ j = j.copy(name = t.name, type = t.type, content = t.content,
                            profile = if (t.type == JobType.Playwright) j.profile.ifBlank { profiles.firstOrNull()?.name.orEmpty() } else j.profile) },
                            label = { Text(t.title) })
                    }
                }
            }
            OutlinedTextField(j.name, { j = j.copy(name = it) }, label = { Text("Name") }, singleLine = true)
            Text("What it runs", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(j.type == JobType.Script, { j = j.copy(type = JobType.Script) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Shell script") }
                SegmentedButton(j.type == JobType.Playwright, {
                    j = j.copy(type = JobType.Playwright, profile = j.profile.ifBlank { profiles.firstOrNull()?.name.orEmpty() })
                }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Browser task") }
            }
            if (j.type == JobType.Playwright) {
                if (!playwrightInstalled) Notice("Browser tasks need Playwright. You can install it from the job list after saving.", Tone.Warn, Icons.Outlined.WarningAmber)
                if (profiles.isEmpty()) Notice("Create a browser profile first.", Tone.Warn, Icons.Outlined.WarningAmber)
                else {
                    Text("Browser profile (opened in the background if it isn't running)", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        profiles.forEach { p -> FilterChip(j.profile == p.name, { j = j.copy(profile = p.name) }, label = { Text(p.name) }) }
                    }
                }
            }
            OutlinedTextField(j.content, { j = j.copy(content = it) }, textStyle = Mono, minLines = 4, maxLines = 12,
                label = { Text(if (j.type == JobType.Script) "Script (bash)" else "Playwright code") },
                supportingText = { Text(if (j.type == JobType.Script) "Runs in Termux exactly as written." else "`page`, `context` and `browser` are ready to use.") })
            Text("Schedule", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 15, 60, 360, 1440).forEach { m ->
                    FilterChip(j.intervalMin == m, { j = j.copy(intervalMin = m, enabled = true) }, label = { Text(scheduleText(m)) })
                }
            }
            if (!isNew) TextButton({ confirmDelete = true }) { Text("Delete job", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton({ vm.saveJob(j); onDismiss() }, enabled = valid) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
    if (confirmDelete) ConfirmDialog("Delete \"${j.name}\"?", "The job and its schedule are removed. Past run history stays visible on Home.",
        "Delete", { vm.deleteJob(initial); onDismiss() }, { confirmDelete = false })
}
