package dev.droidruntime

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import dev.droidruntime.ui.DroidTheme
import dev.droidruntime.ui.LogDialog
import dev.droidruntime.ui.ProblemDialog
import dev.droidruntime.ui.screens.*

enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Outlined.Home),
    Browsers("Browsers", Icons.Outlined.Language),
    Automation("Automation", Icons.Outlined.Schedule),
    Services("Services", Icons.Outlined.Dns),
    Settings("Settings", Icons.Outlined.Settings),
}

/** Full-screen destinations opened on top of the tabs. */
enum class Overlay { None, Setup, Extensions, ExtensionSettings }

/** Navigation callbacks shared by screens. */
class Nav(val tab: (Tab) -> Unit, val overlay: (Overlay) -> Unit)

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { DroidTheme { Root(vm) } }
    }

    override fun onResume() {
        super.onResume()
        // Re-check after returning from Termux or Android settings.
        vm.refreshDetection()
        val c = vm.connection.value
        if (c !is Connection.Ok && c !is Connection.Checking) vm.connect()
    }
}

@Composable
private fun Root(vm: AppViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var overlay by rememberSaveable { mutableStateOf(Overlay.None) }
    val conn by vm.connection.collectAsState()
    var autoSetupShown by rememberSaveable { mutableStateOf(false) }
    // A first-time user lands in the guided setup instead of a screen full of disabled controls.
    LaunchedEffect(conn) {
        if (!autoSetupShown && conn is Connection.Failed) { overlay = Overlay.Setup; autoSetupShown = true }
        if (conn is Connection.Ok) autoSetupShown = true
    }
    val nav = remember { Nav({ tab = it; overlay = Overlay.None }, { overlay = it }) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.toast.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) } }
    val logView by vm.logView.collectAsState()
    val problem by vm.problem.collectAsState()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (overlay == Overlay.None) NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                }
            }
        },
    ) { pad ->
        val online by vm.online.collectAsState()
        Column(Modifier.padding(pad).consumeWindowInsets(pad)) {
        androidx.compose.animation.AnimatedVisibility(!online) { dev.droidruntime.ui.OfflineBanner() }
        Box(Modifier.weight(1f)) {
            if (overlay != Overlay.None) BackHandler { overlay = if (overlay == Overlay.ExtensionSettings) Overlay.Extensions else Overlay.None }
            AnimatedContent(overlay to tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "nav") { (o, t) ->
                when (o) {
                    Overlay.Setup -> SetupScreen(vm, onDone = { overlay = Overlay.None })
                    Overlay.Extensions -> ExtensionsScreen(vm, onBack = { overlay = Overlay.None },
                        onSettings = { dir -> vm.openExtensionSettings(dir); overlay = Overlay.ExtensionSettings })
                    Overlay.ExtensionSettings -> ExtensionSettingsScreen(vm, onBack = { overlay = Overlay.Extensions })
                    Overlay.None -> when (t) {
                        Tab.Home -> HomeScreen(vm, nav)
                        Tab.Browsers -> BrowsersScreen(vm, nav)
                        Tab.Automation -> AutomationScreen(vm)
                        Tab.Services -> ServicesScreen(vm)
                        Tab.Settings -> SettingsScreen(vm, nav)
                    }
                }
            }
        }
        }
    }
    logView?.let { LogDialog(it) { vm.closeLog() } }
    problem?.let { ProblemDialog(it) { vm.problem.value = null } }
}
