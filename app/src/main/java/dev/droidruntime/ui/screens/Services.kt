package dev.droidruntime.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.droidruntime.AppViewModel
import dev.droidruntime.engine.Category
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun ServicesScreen(vm: AppViewModel) {
    val svcs by vm.services.collectAsState()
    val busy by vm.busy.collectAsState()
    val pkgs by vm.packages.collectAsState()
    PollWhileResumed(5000) { vm.refreshServices() }
    ScreenScaffold("Services", "Runtimes and daemons from Termux packages") {
        SectionLabel("Runtimes")
        Recipes.services.filter { it.category == Category.Runtime }.forEach { r ->
            RecipeCard(vm, r, if (r.id == "nodejs") Icons.Outlined.Javascript else Icons.Outlined.Code)
        }
        SectionLabel("Daemons")
        Recipes.services.filter { it.isDaemon }.forEach { r ->
            val s = svcs.firstOrNull { it.id == r.id }
            val installed = remember(pkgs) { vm.isInstalled(r) }
            val isBusy = "svc-${r.id}" in busy
            RecipeCard(vm, r, when (r.id) { "postgresql" -> Icons.Outlined.Storage; "redis" -> Icons.Outlined.Memory; else -> Icons.Outlined.Dns })
            if (installed) GlassCard(accent = if (s?.state == "running") Palette.Good else null) {
                val tone = when (s?.state) { "running" -> Tone.Good; "crashed" -> Tone.Bad; else -> Tone.Neutral }
                androidx.compose.foundation.layout.Row {
                    Text("${r.name} daemon", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    StatusPill(if (isBusy) "working" else s?.state ?: "unknown", if (isBusy) Tone.Info else tone, pulse = isBusy)
                }
                Spacer(Modifier.height(6.dp))
                if (s?.state == "running") KeyValue("Process", "pid ${s.pid} · ${formatKb(s.rssKb)} RSS")
                if (s?.state == "crashed") Notice("Pid file exists but the process is gone. Start it again and check the log.", Tone.Bad)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s?.state == "running") {
                        SmallAction("Stop", Icons.Outlined.Stop, enabled = !isBusy) { vm.serviceAction(r, "stop") }
                        SmallAction("Restart", Icons.Outlined.RestartAlt, tonal = true, enabled = !isBusy) { vm.serviceAction(r, "restart") }
                    } else SmallAction("Start", Icons.Outlined.PlayArrow, enabled = !isBusy) { vm.serviceAction(r, "start") }
                    SmallAction("Logs", Icons.AutoMirrored.Outlined.Article, tonal = true) { vm.showServiceLog(r) }
                }
            }
        }
        Notice("Daemons keep running while Termux is alive. Android can still stop Termux in the background; enable Termux's wake lock for long-running services.")
    }
}
