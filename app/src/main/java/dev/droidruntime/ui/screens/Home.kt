package dev.droidruntime.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.droidruntime.*
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun HomeScreen(vm: AppViewModel, nav: Nav) {
    val ctx = LocalContext.current
    val conn by vm.connection.collectAsState()
    val t by vm.termux.collectAsState()
    val storage by vm.storage.collectAsState()
    val mem by vm.mem.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val runtime by vm.profileRuntime.collectAsState()
    val services by vm.services.collectAsState()
    val jobs by vm.jobs.collectAsState()
    val history by vm.history.collectAsState()
    val runningJobs by vm.runningJobs.collectAsState()
    val nextRuns by vm.nextRuns.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val baseReady = rememberInstalled(vm, Recipes.base)
    val chromiumInstalled = rememberInstalled(vm, Recipes.chromium)
    val chromiumVersion = installedVersion(vm, Recipes.chromium)
    PollWhileResumed(8000) { vm.refreshDetection(); vm.refreshRuntime() }

    val ready = readiness(t, conn, baseReady)
    val now = System.currentTimeMillis()
    val lastRun = history.groupBy { it.jobId }.mapValues { it.value.maxBy { r -> r.startedAt } }

    ScreenScaffold("DroidRuntime", "Linux apps and browsers on your phone") {
        // 1. Is DroidRuntime ready?
        AppCard {
            val tone = when { ready.ready -> Tone.Good; ready.step == SetupStep.Connecting -> Tone.Info; else -> Tone.Warn }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(if (ready.ready) Icons.Outlined.CheckCircle else Icons.Outlined.Build, tone.color())
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ready.title, style = MaterialTheme.typography.titleMedium)
                    Text(ready.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!ready.ready && ready.step != SetupStep.Connecting) {
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Continue setup", Icons.AutoMirrored.Outlined.ArrowForward, modifier = Modifier.fillMaxWidth()) { nav.overlay(Overlay.Setup) }
            }
            if (ready.step == SetupStep.Connecting) { Spacer(Modifier.height(12.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        // Next step, when there is an obvious one.
        if (ready.ready) when {
            !chromiumInstalled -> NextStep("Set up a browser", "Install Chromium and create your first browser profile. It takes a few minutes.",
                "Set up browser") { nav.tab(Tab.Browsers) }
            profiles.isEmpty() -> NextStep("Finish setting up your browser", "One more tap and your browser is ready.",
                "Open Browser") { nav.tab(Tab.Browsers) }
            else -> {}
        }

        // Things that need attention.
        val warnings = homeWarnings(
            t, storage?.availBytes,
            runtime.filter { it.state == "crashed" }.map { it.name },
            services.filter { it.state == "crashed" }.map { it.id },
            jobs.filter { j -> jobState(j, lastRun[j.id], j.id in runningJobs) == JobState.Failed && j.intervalMin > 0 }.map { it.name },
            mem?.lowMemory == true,
        )
        warnings.forEach { w ->
            Notice(w.text, w.tone, if (w.tone == Tone.Bad) Icons.Outlined.ErrorOutline else Icons.Outlined.WarningAmber, action = w.action?.let { a ->
                {
                    TextButton({
                        when (a) {
                            WarningAction.OpenSetup -> nav.overlay(Overlay.Setup)
                            WarningAction.OpenBrowsers -> nav.tab(Tab.Browsers)
                            WarningAction.OpenServices -> nav.tab(Tab.Services)
                            WarningAction.OpenAutomation -> nav.tab(Tab.Automation)
                            WarningAction.BatterySettings -> runCatching {
                                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:com.termux".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    }) { Text(if (a == WarningAction.BatterySettings) "Open Termux settings" else "Show") }
                }
            })
        }

        // 2. What is running?
        SectionHeader("Running now")
        AppCard {
            val runningProfiles = profiles.filter { p -> runtime.any { it.name == p.name && it.state == "running" } }
            val runningServices = services.filter { it.state == "running" }
            val activeTasks = tasks.values.filter { it.state == TaskState.Running }
            val jobsNow = jobs.filter { it.id in runningJobs }
            if (runningProfiles.isEmpty() && runningServices.isEmpty() && activeTasks.isEmpty() && jobsNow.isEmpty())
                Text("Nothing is running right now.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            activeTasks.forEach { InfoRow(Icons.Outlined.Downloading, it.title, it.detail.ifBlank { "Working…" }) { StatusPill(Label("In progress", Tone.Info), pulse = true) } }
            runningProfiles.forEach { p ->
                InfoRow(null, if (p == vm.defaultProfile(profiles)) "Browser" else "Browser · ${p.name}", profileModeText(p.visible), logo = "chromium") {
                    if (p.visible) TextButton({ vm.openBrowser(p) }) { Text("Show") } else StatusPill(Label("Running", Tone.Good))
                }
            }
            runningServices.forEach { s -> InfoRow(null, serviceName(s.id), serviceAddress(s.id), logo = s.id) { StatusPill(Label("Running", Tone.Good)) } }
            jobsNow.forEach { j -> InfoRow(Icons.Outlined.Schedule, j.name, "Automation job") { StatusPill(Label("Running", Tone.Info), pulse = true) } }
        }

        // 3. What can I do next?
        if (ready.ready) {
            SectionHeader("Quick actions")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val main = vm.defaultProfile(profiles)
                if (chromiumInstalled && main != null) {
                    val rt = runtime.firstOrNull { it.name == main.name }
                    val ready = rt?.state == "running" && rt.cdp
                    FilledTonalButton({
                        // Ready: show it. Otherwise start it and let the Browser screen show Starting → Ready.
                        if (ready) vm.openBrowser(main) else { nav.tab(Tab.Browsers); if (rt?.state != "running") vm.startProfile(main, showWindow = false, dialog = false) }
                    }, Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.OpenInBrowser, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(if (ready) "Open browser" else "Start browser")
                    }
                }
                FilledTonalButton({ nav.tab(Tab.Automation) }, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("New job")
                }
                FilledTonalButton({ nav.tab(Tab.Services) }, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Dns, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Services")
                }
            }
        }

        SectionHeader("Overview")
        AppCard {
            InfoRow(Icons.Outlined.Language, "Browser", logo = "chromium", subtitle = if (chromiumInstalled) "Chromium ${chromiumVersion.substringAfter("Chromium ").substringBefore(' ')} · ${profiles.size} profile${if (profiles.size == 1) "" else "s"}" else "Not installed",
                onClick = { nav.tab(Tab.Browsers) })
            val scheduled = jobs.filter { it.enabled && it.intervalMin > 0 }
            val next = scheduled.mapNotNull { nextRuns[it.id] }.filter { it > 0 }.minOrNull()
            InfoRow(Icons.Outlined.Schedule, "Automation",
                if (jobs.isEmpty()) "No jobs yet" else "${jobs.size} job${if (jobs.size == 1) "" else "s"}, ${scheduled.size} scheduled" +
                    (next?.let { " · next ${relativeTime(it, now)}" } ?: ""),
                onClick = { nav.tab(Tab.Automation) })
            val installedServices = Recipes.services.filter { vm.isInstalled(it) }
            InfoRow(Icons.Outlined.Dns, "Services",
                if (installedServices.isEmpty()) "None installed" else installedServices.joinToString { it.name } +
                    " · ${services.count { it.state == "running" }} running",
                onClick = { nav.tab(Tab.Services) })
        }

        // Recent activity: job runs and browser starts, newest first.
        val activity = buildList {
            // One line per job (its latest run), with a count of other runs today, so a frequent schedule doesn't flood the list.
            history.groupBy { it.jobId }.values.forEach { runs ->
                val latest = runs.maxBy { it.startedAt }
                val more = runs.count { it !== latest && now - it.startedAt < 86_400_000 }
                add(Triple(latest.startedAt, "${latest.jobName}: ${jobLabel(if (latest.exitCode == 0) JobState.Completed else JobState.Failed).text.lowercase()}" +
                    if (more > 0) " (+$more earlier today)" else "", if (latest.exitCode == 0) Tone.Good else Tone.Bad))
            }
            profiles.filter { it.lastStartedAt > 0 }.forEach { add(Triple(it.lastStartedAt, "Opened browser \"${it.name}\"", Tone.Info)) }
        }.sortedByDescending { it.first }.take(6)
        if (activity.isNotEmpty()) {
            SectionHeader("Recent activity")
            AppCard {
                activity.forEach { (time, text, tone) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Circle, null, tint = tone.color(), modifier = Modifier.size(10.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(relativeTime(time, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        AppCard { Expandable("Diagnostics") { Diagnostics(vm) } }
    }
}

@Composable
private fun NextStep(title: String, body: String, button: String, onClick: () -> Unit) {
    AppCard {
        Text("Next step", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        PrimaryButton(button, Icons.AutoMirrored.Outlined.ArrowForward, onClick = onClick)
    }
}

/** Technical metrics, only sampled while this section is open. */
@Composable
private fun Diagnostics(vm: AppViewModel) {
    val sys by vm.sys.collectAsState()
    val mem by vm.mem.collectAsState()
    val storage by vm.storage.collectAsState()
    val conn by vm.connection.collectAsState()
    val t by vm.termux.collectAsState()
    PollWhileResumed(8000) { vm.refreshSys() }
    val s = sys
    KeyValue("Termux", if (t.installed) "${t.versionName} · ${if (conn is Connection.Ok) "connected" else "not connected"}" else "not installed")
    KeyValue("Helper", (conn as? Connection.Ok)?.let { "drt v${it.helperVersion} (~/.drt)" } ?: "—")
    KeyValue("Architecture", s?.arch ?: "—")
    KeyValue("Termux CPU", s?.termuxCpuPercent?.let { "%.1f%% of %d cores (Termux processes only)".format(it, s.cores) } ?: "sampling…")
    mem?.let { KeyValue("Device memory", "${formatBytes(it.totalBytes - it.availBytes)} used of ${formatBytes(it.totalBytes)}") }
    storage?.let { KeyValue("Storage free", "${formatBytes(it.availBytes)} of ${formatBytes(it.totalBytes)}") }
    s?.let { KeyValue("DroidRuntime data", formatKb(it.drtUsedKb)); KeyValue("Packages", "${it.pkgCount}") }
    s?.processes?.takeIf { it.isNotEmpty() }?.let { procs ->
        Spacer(Modifier.height(8.dp))
        Text("Termux processes", style = MaterialTheme.typography.labelMedium)
        LogText(procs.sortedByDescending { it.rssKb }.take(12).joinToString("\n") { "%-6s %8s  %s".format(it.pid, formatKb(it.rssKb), it.cmd) })
    }
    Spacer(Modifier.height(4.dp))
    Text("Android doesn't let apps read device-wide CPU usage, so only Termux's own processes are measured.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
