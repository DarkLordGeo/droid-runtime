package dev.droidruntime.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.LogView
import dev.droidruntime.data.AutoJob
import dev.droidruntime.data.JobType
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*
import java.text.SimpleDateFormat
import java.util.*

private fun fmt(t: Long): String = SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(t))

private const val PW_SAMPLE = """await page.goto('https://example.com');
console.log('title:', await page.title());"""

@Composable
fun AutomationScreen(vm: AppViewModel) {
    val jobs by vm.jobs.collectAsState()
    val history by vm.history.collectAsState()
    val running by vm.runningJobs.collectAsState()
    var editing by remember { mutableStateOf<AutoJob?>(null) }
    var confirmDelete by remember { mutableStateOf<AutoJob?>(null) }

    ScreenScaffold("Automation", "Scripts and Playwright jobs, on demand or scheduled", actions = {
        SmallAction("New job", Icons.Outlined.Add, tonal = true) {
            editing = AutoJob(UUID.randomUUID().toString().take(8), "", JobType.Script, "")
        }
    }) {
        RecipeCard(vm, Recipes.playwright, Icons.Outlined.SmartToy)
        if (jobs.isEmpty()) EmptyState(Icons.Outlined.Schedule, "No jobs", "Create a shell script or Playwright job. Jobs run inside Termux.")
        jobs.forEach { j ->
            val live = running[j.id]
            GlassCard(accent = if (live != null) Palette.Primary else null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(if (j.type == JobType.Playwright) Icons.Outlined.SmartToy else Icons.Outlined.Terminal)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(j.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            (if (j.type == JobType.Playwright) "Playwright · profile ${j.profile}" else "Shell script") + " · " +
                                (if (j.intervalMin > 0) "every ${j.intervalMin} min" else "manual"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (j.intervalMin > 0) Switch(j.enabled, { vm.setJobEnabled(j, it) })
                }
                if (live != null) {
                    Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(live.trimEnd().lines().takeLast(3).joinToString("\n"), style = Mono, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (live == null) SmallAction("Run now", Icons.Outlined.PlayArrow, enabled = vm.connected) { vm.runJob(j) }
                    else SmallAction("Stop", Icons.Outlined.Stop) { vm.stopJob(j) }
                    SmallAction("Edit", Icons.Outlined.Edit, tonal = true) { editing = j }
                    SmallAction("Delete", Icons.Outlined.Delete, tonal = true) { confirmDelete = j }
                }
            }
        }
        SectionLabel("History")
        if (history.isEmpty()) Text("No runs yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp))
        history.take(30).forEach { h ->
            val ok = h.exitCode == 0
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.jobName, style = MaterialTheme.typography.titleSmall)
                        Text("${fmt(h.startedAt)} · ${(h.endedAt - h.startedAt) / 1000}s · ${h.trigger}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill(if (ok) "exit 0" else "exit ${h.exitCode ?: "?"}", if (ok) Tone.Good else Tone.Bad)
                    IconButton({ vm.logView.value = LogView("${h.jobName} · ${fmt(h.startedAt)}", h.output) }) {
                        Icon(Icons.AutoMirrored.Outlined.Article, "Output")
                    }
                }
            }
        }
        Notice("Schedules use WorkManager (minimum 15 minutes). Android may delay runs under Doze and battery saver, and nothing runs while Termux is " +
            "force-stopped, so 24/7 execution is not guaranteed. For start-at-boot, install Termux:Boot and place scripts in ~/.termux/boot.")
    }
    editing?.let { JobEditor(vm, it, onDismiss = { editing = null }) }
    confirmDelete?.let { j -> ConfirmDialog("Delete job '${j.name}'?", "Its schedule is cancelled. Run history is kept.", "Delete",
        { vm.deleteJob(j) }, { confirmDelete = null }) }
}

@Composable
private fun JobEditor(vm: AppViewModel, initial: AutoJob, onDismiss: () -> Unit) {
    val profiles by vm.profiles.collectAsState()
    var j by remember { mutableStateOf(initial) }
    AlertDialog(onDismiss, title = { Text(if (initial.name.isEmpty()) "New job" else "Edit job") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(j.name, { j = j.copy(name = it) }, label = { Text("Name") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(j.type == JobType.Script, { j = j.copy(type = JobType.Script) }, label = { Text("Shell script") })
                FilterChip(j.type == JobType.Playwright, {
                    j = j.copy(type = JobType.Playwright, content = j.content.ifBlank { PW_SAMPLE }, profile = j.profile.ifBlank { profiles.firstOrNull()?.name.orEmpty() })
                }, label = { Text("Playwright") })
            }
            if (j.type == JobType.Playwright) {
                Text("Profile (started headless if not running)", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profiles.forEach { p -> FilterChip(j.profile == p.name, { j = j.copy(profile = p.name) }, label = { Text(p.name) }) }
                }
                if (profiles.isEmpty()) Text("Create a browser profile first.", color = Palette.Warn, style = MaterialTheme.typography.bodySmall)
                Text("Code runs inside an async function with `page`, `context` and `browser` defined.", style = MaterialTheme.typography.bodySmall)
            } else Text("Runs with bash inside Termux as your Termux user. Only you author this script; it is shown here exactly as executed.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(j.content, { j = j.copy(content = it) }, label = { Text(if (j.type == JobType.Script) "Script" else "Playwright code") },
                textStyle = Mono, minLines = 5, maxLines = 12)
            Text("Schedule", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Manual", 15 to "15m", 60 to "1h", 360 to "6h", 1440 to "24h").forEach { (m, l) ->
                    FilterChip(j.intervalMin == m, { j = j.copy(intervalMin = m) }, label = { Text(l) })
                }
            }
        }
    }, confirmButton = { TextButton({ vm.saveJob(j); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
