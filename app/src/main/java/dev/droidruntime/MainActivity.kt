package dev.droidruntime

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.droidruntime.ui.DroidTheme
import dev.droidruntime.ui.LogDialog
import dev.droidruntime.ui.Palette
import dev.droidruntime.ui.screens.*

enum class Tab(val label: String, val icon: ImageVector) {
    Dashboard("Home", Icons.Outlined.SpaceDashboard),
    Browsers("Browsers", Icons.Outlined.Language),
    Extensions("Extensions", Icons.Outlined.Extension),
    Services("Services", Icons.Outlined.Dns),
    Automation("Automate", Icons.Outlined.Schedule),
    Settings("Settings", Icons.Outlined.Settings),
}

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
        val c = vm.connection.value
        vm.refreshDetection()
        if (c !is Connection.Ok && c !is Connection.Checking) vm.connect()
    }

    @Composable
    private fun Root(vm: AppViewModel) {
        var tab by rememberSaveable { mutableStateOf(Tab.Dashboard) }
        val conn by vm.connection.collectAsState()
        var showSetup by rememberSaveable { mutableStateOf<Boolean?>(null) }
        // Open the wizard automatically on first connection failure.
        LaunchedEffect(conn) {
            if (showSetup == null && conn is Connection.Failed) showSetup = true
            if (showSetup == null && conn is Connection.Ok) showSetup = false
        }
        val logView by vm.logView.collectAsState()
        LaunchedEffect(Unit) { vm.toast.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() } }

        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF111A33), Palette.Bg, Palette.Bg))
            )
        ) {
            if (showSetup == true) {
                BackHandler { showSetup = false }
                Box(Modifier.fillMaxSize().safeDrawingPadding()) { SetupScreen(vm) { showSetup = false } }
            } else Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    NavigationBar(containerColor = Color(0xF20D1220), tonalElevation = 0.dp) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t, onClick = { tab = t },
                                icon = { Icon(t.icon, t.label) },
                                label = { Text(t.label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Clip) },
                            )
                        }
                    }
                },
            ) { pad ->
                AnimatedContent(tab, Modifier.padding(pad), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") {
                    when (it) {
                        Tab.Dashboard -> DashboardScreen(vm) { showSetup = true }
                        Tab.Browsers -> BrowsersScreen(vm)
                        Tab.Extensions -> ExtensionsScreen(vm)
                        Tab.Services -> ServicesScreen(vm)
                        Tab.Automation -> AutomationScreen(vm)
                        Tab.Settings -> SettingsScreen(vm) { showSetup = true }
                    }
                }
            }
            logView?.let { LogDialog(it) { vm.closeLog() } }
        }
    }
}
