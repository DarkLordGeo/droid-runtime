package dev.droidruntime.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.droidruntime.*
import dev.droidruntime.engine.Recipe
import dev.droidruntime.ui.*
import kotlinx.coroutines.delay

/** Runs [block] periodically only while the screen is visible, so Termux is not polled in the background. */
@Composable
fun PollWhileResumed(intervalMs: Long, block: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(block)
    val interval by rememberUpdatedState(intervalMs)
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { current(); delay(interval) }
        }
    }
}

/** Install state of a recipe, read from collected flows so callers recompose when it changes. */
@Composable
fun rememberInstalled(vm: AppViewModel, r: Recipe): Boolean {
    val pkgs by vm.packages.collectAsState()
    val verified by vm.verified.collectAsState()
    return remember(pkgs, verified) { vm.isInstalled(r) }
}

@Composable
fun installedVersion(vm: AppViewModel, r: Recipe): String {
    val pkgs by vm.packages.collectAsState()
    val verified by vm.verified.collectAsState()
    return verified[r.id]?.takeIf { it.isNotBlank() && !it.startsWith("verification failed") }
        ?: r.packages.firstNotNullOfOrNull { pkgs[it]?.takeIf(String::isNotEmpty) }.orEmpty()
}

/** Running or finished install/remove task for a recipe, if any. */
@Composable
fun recipeTask(vm: AppViewModel, r: Recipe): Task? {
    val tasks by vm.tasks.collectAsState()
    return tasks[r.installJobId] ?: tasks["uninstall-${r.id}"]
}

/**
 * Install / remove controls for a recipe with inline progress. Shows what will be downloaded before
 * installing and the verified version afterwards.
 */
@Composable
fun RecipeControls(vm: AppViewModel, r: Recipe, installLabel: String = "Install", showRemove: Boolean = true) {
    val installed = rememberInstalled(vm, r)
    val task = recipeTask(vm, r)
    val running = task?.state == TaskState.Running
    val conn by vm.connection.collectAsState()
    val online by vm.online.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    task?.let {
        TaskProgress(it, onLog = { vm.logView.value = LogView(it.title, it.log) },
            onDismiss = { vm.dismissTask(it.key) })
        Spacer(Modifier.height(8.dp))
    }
    if (!running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!installed) {
            if (online) PrimaryButton("$installLabel (~${r.approxSizeMb} MB)", Icons.Outlined.Download, enabled = conn is Connection.Ok) { vm.install(r) }
            else PrimaryButton("Needs internet to install", Icons.Outlined.WifiOff, enabled = false) {}
        }
        else if (showRemove && r.uninstallPackages.isNotEmpty()) TextButton({ confirmRemove = true }) { Text("Remove…") }
    }
    if (confirmRemove) ConfirmDialog("Remove ${r.name}?", "This uninstalls ${r.name} from Termux. Your browser profiles, extensions and jobs are kept.",
        "Remove", { vm.uninstall(r) }, { confirmRemove = false })
}

/** A tappable section title that reveals its content below (no card around it). */
@Composable
fun Disclosure(title: String, subtitle: String? = null, initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { open = !open }.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.animation.AnimatedVisibility(open) { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
    }
}

/** Small coloured dot + label: the one status indicator used on cards. */
@Composable
fun StatusLine(label: String, tone: Tone, emphasized: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tone.color()))
        Spacer(Modifier.width(8.dp))
        Text(label, style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge, color = tone.color())
    }
}
