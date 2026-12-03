package dev.droidruntime.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { current(); delay(intervalMs) }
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
