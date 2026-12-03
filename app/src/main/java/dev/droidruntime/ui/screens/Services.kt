package dev.droidruntime.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.droidruntime.*
import dev.droidruntime.engine.Recipe
import dev.droidruntime.engine.Recipes
import dev.droidruntime.ui.*

@Composable
fun ServicesScreen(vm: AppViewModel) {
    PollWhileResumed(5000) { vm.refreshRuntime() }
    ScreenScaffold("Services", "Programming languages and background servers") {
        SectionHeader("Languages")
        Recipes.services.filter { !it.isDaemon }.forEach { ServiceCard(vm, it) }
        SectionHeader("Servers")
        Recipes.services.filter { it.isDaemon }.forEach { ServiceCard(vm, it) }
        Text("Servers keep running while Termux is alive and are only reachable from this phone (127.0.0.1).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ServiceCard(vm: AppViewModel, r: Recipe) {
    val ctx = LocalContext.current
    val svcs by vm.services.collectAsState()
    val busy by vm.busy.collectAsState()
    val installed = rememberInstalled(vm, r)
    val version = installedVersion(vm, r)
    val task = recipeTask(vm, r)
    val s = svcs.firstOrNull { it.id == r.id }
    val isBusy = "svc-${r.id}" in busy
    val label = when {
        task?.state == TaskState.Running -> Label("Installing…", Tone.Info)
        !installed -> Label("Not installed", Tone.Neutral)
        !r.isDaemon -> Label("Ready", Tone.Good)
        isBusy -> Label("Working…", Tone.Info)
        s?.state == "running" -> Label("Running", Tone.Good)
        s?.state == "crashed" -> Label("Stopped unexpectedly", Tone.Bad)
        else -> Label("Stopped", Tone.Neutral)
    }
    val icon = when (r.id) { "nodejs" -> Icons.Outlined.Javascript; "python" -> Icons.Outlined.Code; "postgresql" -> Icons.Outlined.Storage; "redis" -> Icons.Outlined.Memory; else -> Icons.Outlined.Dns }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, label.tone.color())
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleMedium)
                Text(if (installed && version.isNotBlank()) version.take(48) else r.description,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(label, pulse = label.tone == Tone.Info)
        }
        if (installed && r.isDaemon && s?.state == "running") {
            Spacer(Modifier.height(8.dp))
            Text("Available at ${serviceAddress(r.id)}" + if (s.rssKb > 0) " · using ${formatKb(s.rssKb)} memory" else "",
                style = MaterialTheme.typography.bodyMedium)
        }
        if (installed && !r.isDaemon) {
            Spacer(Modifier.height(4.dp))
            Text(if (r.id == "nodejs") "Use node and npm in Termux or in automation scripts." else "Use python and pip in Termux or in automation scripts.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s?.state == "crashed") { Spacer(Modifier.height(8.dp)); Notice("It stopped unexpectedly. Start it again, and check the log if it keeps stopping.", Tone.Bad, Icons.Outlined.ErrorOutline) }
        Spacer(Modifier.height(12.dp))
        if (!installed || task != null) RecipeControls(vm, r, showRemove = false)
        if (installed && task?.state != TaskState.Running) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r.isDaemon) {
                if (s?.state == "running") {
                    SecondaryButton("Stop", Icons.Outlined.Stop, enabled = !isBusy) { vm.serviceAction(r, "stop") }
                    SecondaryButton("Restart", Icons.Outlined.RestartAlt, enabled = !isBusy) { vm.serviceAction(r, "restart") }
                    if (r.id == "nginx") TextButton({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "http://127.0.0.1:8080".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("Open") }
                } else PrimaryButton("Start", Icons.Outlined.PlayArrow, enabled = !isBusy) { vm.serviceAction(r, "start") }
            }
            Spacer(Modifier.weight(1f))
            var menu by remember { mutableStateOf(false) }
            var confirm by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More actions for ${r.name}") }
                DropdownMenu(menu, { menu = false }) {
                    if (r.isDaemon) DropdownMenuItem({ Text("View log") }, { menu = false; vm.showServiceLog(r) }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Article, null) })
                    DropdownMenuItem({ Text("Check installation") }, { menu = false; vm.verify(r) }, leadingIcon = { Icon(Icons.Outlined.Verified, null) })
                    DropdownMenuItem({ Text("Remove", color = MaterialTheme.colorScheme.error) }, { menu = false; confirm = true },
                        enabled = s?.state != "running", leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) })
                }
            }
            if (confirm) ConfirmDialog("Remove ${r.name}?", "This uninstalls ${r.name} from Termux." + if (r.id == "postgresql") " Database files in \$PREFIX/var/lib/postgresql are kept." else "",
                "Remove", { vm.uninstall(r) }, { confirm = false })
        }
    }
}
