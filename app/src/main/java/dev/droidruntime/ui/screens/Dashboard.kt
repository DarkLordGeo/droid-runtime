package dev.droidruntime.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.Connection
import dev.droidruntime.LogView
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun DashboardScreen(vm: AppViewModel, openSetup: () -> Unit) {
    val conn by vm.connection.collectAsState()
    val t by vm.termux.collectAsState()
    val sys by vm.sys.collectAsState()
    val mem by vm.mem.collectAsState()
    val storage by vm.storage.collectAsState()
    val pkgs by vm.packages.collectAsState()
    val svcs by vm.services.collectAsState()
    val browsers by vm.profileRuntime.collectAsState()
    val tasks by vm.tasks.collectAsState()
    PollWhileResumed(6000) { vm.refreshSys(); vm.refreshServices(); vm.refreshBrowsers() }

    ScreenScaffold("DroidRuntime", "Linux application manager for Termux", actions = {
        IconButton({ vm.connect(); vm.refreshSys() }) { Icon(Icons.Outlined.Refresh, "Refresh") }
    }) {
        // Connection hero
        val (tone, label) = when (conn) {
            is Connection.Ok -> Tone.Good to "Connected"
            Connection.Checking -> Tone.Info to "Connecting"
            is Connection.Failed -> Tone.Bad to "Not connected"
            Connection.Unknown -> Tone.Neutral to "Unknown"
        }
        GlassCard(accent = tone.color()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Outlined.Terminal, tone.color())
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Termux", style = MaterialTheme.typography.titleMedium)
                    Text(if (t.installed) "v${t.versionName}" else "not installed", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(label, tone, pulse = conn is Connection.Checking)
            }
            Spacer(Modifier.height(12.dp))
            when (val c = conn) {
                is Connection.Ok -> {
                    KeyValue("Linux environment", sys?.let { "${it.arch} · ${it.pkgCount} packages · kernel ${it.kernel.substringBefore('-')}" } ?: "reading…")
                    KeyValue("Helper", "drt v${c.helperVersion} (~/.drt)")
                    KeyValue("Termux:X11 app", if (t.x11AppInstalled) "installed" else "not installed")
                }
                is Connection.Failed -> {
                    Text(c.message, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(10.dp))
                    SmallAction("Open setup", Icons.Outlined.Build) { openSetup() }
                }
                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        // Running tasks
        tasks.values.filter { it.state == dev.droidruntime.TaskState.Running }.forEach {
            TaskCard(it, onLog = { vm.logView.value = LogView(it.title, it.log) }, onDismiss = {})
        }

        SectionLabel("Device")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val cpu = sys?.termuxCpuPercent
            Metric("Termux CPU", cpu?.let { "%.1f%%".format(it) } ?: "—",
                sub = sys?.let { "${it.cores} cores · Termux processes only" } ?: "needs connection",
                progress = cpu?.let { (it / 100).toFloat() }, modifier = Modifier.weight(1f))
            val m = mem
            Metric("Memory", m?.let { formatBytes(it.totalBytes - it.availBytes) } ?: "—",
                sub = m?.let { "of ${formatBytes(it.totalBytes)}" + if (it.lowMemory) " · LOW" else "" },
                progress = m?.let { 1f - it.availBytes.toFloat() / it.totalBytes },
                tone = if (m?.lowMemory == true) Tone.Bad else Tone.Info, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val s = storage
            Metric("Storage free", s?.let { formatBytes(it.availBytes) } ?: "—",
                sub = s?.let { "of ${formatBytes(it.totalBytes)}" + (sys?.let { x -> " · DroidRuntime ${formatKb(x.drtUsedKb)}" } ?: "") },
                progress = s?.let { 1f - it.availBytes.toFloat() / it.totalBytes },
                tone = if ((s?.availBytes ?: Long.MAX_VALUE) < 1_000_000_000) Tone.Warn else Tone.Info, modifier = Modifier.weight(1f))
            Metric("Processes", sys?.processes?.size?.toString() ?: "—", sub = "running in Termux", modifier = Modifier.weight(1f))
        }

        SectionLabel("Applications")
        GlassCard {
            Recipes.all.filter { it.id != "base" }.forEach { r ->
                val v = if (r.id == "playwright") vm.verified.collectAsState().value["playwright"].orEmpty()
                        else r.packages.mapNotNull { pkgs[it] }.firstOrNull().orEmpty()
                val running = svcs.firstOrNull { it.id == r.id }?.state == "running"
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    when {
                        running -> StatusPill("running", Tone.Good)
                        v.isNotEmpty() -> StatusPill(v.removePrefix("playwright-core ").take(18), Tone.Info)
                        else -> StatusPill("not installed", Tone.Neutral)
                    }
                }
            }
        }

        SectionLabel("Active")
        GlassCard {
            val activeBrowsers = browsers.filter { it.state == "running" }
            val activeSvcs = svcs.filter { it.state == "running" }
            val crashed = browsers.filter { it.state == "crashed" }.map { "Chromium · ${it.name}" } + svcs.filter { it.state == "crashed" }.map { it.id }
            if (activeBrowsers.isEmpty() && activeSvcs.isEmpty() && crashed.isEmpty())
                Text("No browsers or services running", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            activeBrowsers.forEach { KeyValue("Chromium · ${it.name}", "pid ${it.pid} · ${it.mode} · ${formatKb(it.rssKb)}") }
            activeSvcs.forEach { KeyValue(it.id, "pid ${it.pid} · ${formatKb(it.rssKb)}") }
            crashed.forEach { Text("$it exited unexpectedly", color = Palette.Bad, style = MaterialTheme.typography.bodySmall) }
        }

        sys?.processes?.takeIf { it.isNotEmpty() }?.let { procs ->
            SectionLabel("Termux processes")
            GlassCard {
                procs.sortedByDescending { it.rssKb }.take(12).forEach {
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(it.pid, style = Mono, modifier = Modifier.width(56.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatKb(it.rssKb), style = Mono, modifier = Modifier.width(64.dp))
                        Text(it.cmd, style = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Notice("CPU shows only Termux-owned processes: Android 8+ blocks apps from reading system-wide CPU counters. Memory and storage come from Android APIs.")
    }
}
