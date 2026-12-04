package dev.droidruntime

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.util.Base64
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.droidruntime.data.AutoJob
import dev.droidruntime.data.BrowserProfile
import dev.droidruntime.data.JobType
import dev.droidruntime.engine.*
import dev.droidruntime.termux.ExecResult
import dev.droidruntime.termux.TermuxConstants
import dev.droidruntime.termux.TermuxDetector
import dev.droidruntime.termux.TermuxStatus
import dev.droidruntime.work.JobWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed interface Connection {
    data object Unknown : Connection
    data object Checking : Connection
    data class Ok(val helperVersion: String) : Connection
    data class Failed(val message: String) : Connection
}

data class ProcInfo(val pid: String, val rssKb: Long, val cmd: String)

data class SysInfo(
    val arch: String = "", val kernel: String = "", val cores: Int = 0,
    val termuxCpuPercent: Double? = null,
    val diskTotalKb: Long = 0, val diskAvailKb: Long = 0, val drtUsedKb: Long = 0, val pkgCount: Int = 0,
    val processes: List<ProcInfo> = emptyList(),
)

data class DeviceMem(val totalBytes: Long, val availBytes: Long, val lowMemory: Boolean)
data class DeviceStorage(val totalBytes: Long, val availBytes: Long)

enum class TaskState { Running, Success, Failed }

data class Task(
    val key: String, val title: String, val state: TaskState, val log: String = "",
    val step: Int = 0, val steps: Int = 0, val detail: String = "",
)

data class Extension(val dir: String, val name: String, val version: String, val manifestVersion: String, val description: String,
                     val permissions: List<String> = emptyList())
data class ProfileExtension(val id: String, val name: String, val version: String)
data class LogView(val title: String, val text: String, val loading: Boolean = false)

/** A failed action explained in plain language, with technical details available on demand. */
data class Problem(val title: String, val message: String, val details: String = "")

class AppViewModel(app: android.app.Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<App>()
    private val bridge get() = ctx.bridge
    val store get() = ctx.store

    val termux = MutableStateFlow(TermuxStatus())
    val connection = MutableStateFlow<Connection>(Connection.Unknown)
    val sys = MutableStateFlow<SysInfo?>(null)
    val mem = MutableStateFlow<DeviceMem?>(null)
    val storage = MutableStateFlow<DeviceStorage?>(null)
    /** Termux package name -> installed version ("" when missing). */
    val packages = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Recipe id -> verification output. */
    val verified = MutableStateFlow<Map<String, String>>(emptyMap())
    val tasks = MutableStateFlow<Map<String, Task>>(emptyMap())
    val profileRuntime = MutableStateFlow<List<ProfileRuntime>>(emptyList())
    val services = MutableStateFlow<List<ServiceRuntime>>(emptyList())
    val extensions = MutableStateFlow<List<Extension>?>(null)
    val profileExtensions = MutableStateFlow<Map<String, List<ProfileExtension>>>(emptyMap())
    /** Extension dir -> its own icon from the manifest; null when it has none. */
    val extensionIcons = MutableStateFlow<Map<String, androidx.compose.ui.graphics.ImageBitmap?>>(emptyMap())
    val logView = MutableStateFlow<LogView?>(null)
    val problem = MutableStateFlow<Problem?>(null)
    val toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val busy = MutableStateFlow<Set<String>>(emptySet())

    val profiles = store.profiles.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val jobs = store.jobs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val history = store.history.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val checks = store.checks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Job id -> next run time reported by WorkManager (only for enabled schedules). */
    val nextRuns: StateFlow<Map<String, Long>> = androidx.work.WorkManager.getInstance(app)
        .getWorkInfosByTagFlow("automation")
        .map { infos ->
            infos.filter { it.state == androidx.work.WorkInfo.State.ENQUEUED }.mapNotNull { info ->
                val id = info.tags.firstOrNull { it.startsWith("job:") }?.removePrefix("job:") ?: return@mapNotNull null
                id to info.nextScheduleTimeMillis
            }.toMap()
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val connected get() = connection.value is Connection.Ok

    /** True when Android reports a validated internet connection. Termux shares the phone's network. */
    val online = MutableStateFlow(true)
    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) {
            online.value = c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        override fun onLost(n: android.net.Network) { online.value = false }
    }

    /** Stops an action that needs the internet, with an explanation instead of a confusing failure. */
    private fun requireOnline(what: String): Boolean {
        if (online.value) return true
        problem.value = Problem("No internet connection", "$what needs the internet. Connect to Wi-Fi or mobile data and try again.")
        return false
    }

    override fun onCleared() {
        runCatching { ctx.getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
    }

    init {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        online.value = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        runCatching { cm.registerDefaultNetworkCallback(netCallback) }
        refreshDetection(); connect()
        // Re-register schedules so WorkManager carries the current job tags (used for "next run").
        viewModelScope.launch { store.jobs.first().forEach { JobWorker.sync(ctx, it) } }
    }

    // ------------------------------------------------------------------ setup / connection

    fun refreshDetection() {
        termux.value = TermuxDetector.detect(ctx)
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        mem.value = DeviceMem(mi.totalMem, mi.availMem, mi.lowMemory)
        val st = StatFs(Environment.getDataDirectory().path)
        storage.value = DeviceStorage(st.totalBytes, st.availableBytes)
    }

    /** Verifies RUN_COMMAND works and the helper script is current, deploying it when needed. */
    fun connect() = viewModelScope.launch {
        refreshDetection()
        val t = termux.value
        if (!t.installed || !t.runCommandSupported || !t.permissionGranted) {
            connection.value = Connection.Failed(
                when {
                    !t.installed -> "Termux is not installed"
                    !t.runCommandSupported -> "This Termux build has no RUN_COMMAND support (Google Play build). Install Termux from GitHub or F-Droid."
                    else -> "DroidRuntime does not have the Termux RUN_COMMAND permission yet"
                }
            ); return@launch
        }
        connection.value = Connection.Checking
        var v = bridge.op("version", timeoutMs = 20_000)
        val expected = Regex("DRT_VERSION=(\\d+)").find(ctx.helperScript)?.groupValues?.get(1)
        if (v.termuxError != null) { connection.value = Connection.Failed(explain(v)); return@launch }
        if (!v.ok || v.kv()["drt"] != expected) {
            v = bridge.deployHelper(ctx.helperScript)
            if (!v.ok) { connection.value = Connection.Failed("Helper deployment failed: ${explain(v)}"); return@launch }
        }
        connection.value = Connection.Ok(v.kv()["drt"].orEmpty())
        refreshPackages()
        resumeRunningInstalls()
    }

    private fun explain(r: ExecResult): String {
        val m = r.message
        return when {
            m.contains("allow-external-apps", true) ->
                "Termux refused the command: allow-external-apps is not enabled in ~/.termux/termux.properties."
            m.contains("No such file", true) && m.contains("bash") ->
                "Termux is not bootstrapped yet. Open Termux once and wait for installation to finish."
            else -> m
        }
    }

    // ------------------------------------------------------------------ data refresh

    fun refreshPackages() = viewModelScope.launch {
        if (!connected) return@launch
        val r = bridge.op("pkgs", *Recipes.trackedPackages.toTypedArray())
        if (r.ok) packages.value = r.kv()
        val pw = bridge.op("verify", "playwright")
        verified.update { it + ("playwright" to (if (pw.ok) pw.stdout.trim() else "")) }
    }

    fun isInstalled(recipe: Recipe): Boolean =
        if (recipe.id == "playwright") verified.value["playwright"].orEmpty().isNotBlank()
        else recipe.packages.all { packages.value[it].orEmpty().isNotEmpty() }

    fun refreshSys() = viewModelScope.launch {
        refreshDetection()
        if (!connected) return@launch
        val r = bridge.op("info", timeoutMs = 20_000)
        if (!r.ok) return@launch
        val kv = r.kv()
        val cores = kv["cores"]?.toIntOrNull() ?: 0
        val ticks = kv["cpu_ticks_per_s"]?.toDoubleOrNull()
        val procs = r.afterSeparator().lines().filter { it.startsWith("proc|") }.map {
            val f = it.split('|', limit = 4); ProcInfo(f[1], f[2].toLongOrNull() ?: 0, f[3].trim())
        }
        sys.value = SysInfo(
            arch = kv["arch"].orEmpty(), kernel = kv["kernel"].orEmpty(), cores = cores,
            // ticks are USER_HZ (100/s) over a 1 s window, normalised by core count.
            termuxCpuPercent = if (ticks != null && cores > 0) ticks / cores else null,
            diskTotalKb = kv["disk_total_kb"]?.toLongOrNull() ?: 0, diskAvailKb = kv["disk_avail_kb"]?.toLongOrNull() ?: 0,
            drtUsedKb = kv["drt_used_kb"]?.toLongOrNull() ?: 0, pkgCount = kv["pkgs"]?.toIntOrNull() ?: 0,
            processes = procs,
        )
    }

    /** Browser profiles and daemons in a single RUN_COMMAND call, to keep polling cheap. */
    fun refreshRuntime() = viewModelScope.launch {
        if (!connected) return@launch
        val r = bridge.op("status")
        if (!r.ok) return@launch
        profileRuntime.value = parseProfiles(r)
        services.value = parseServices(r)
    }

    fun refreshBrowsers() = refreshRuntime()
    fun refreshServices() = refreshRuntime()

    fun verify(recipe: Recipe) = action("verify-${recipe.id}") {
        val r = opList(recipe.verify)
        verified.update { it + (recipe.id to if (r.ok) r.stdout.trim().lines().first().take(60) else "verification failed: ${r.message}") }
        if (!r.ok) toast.tryEmit("${recipe.name}: ${r.message}")
    }

    private suspend fun opList(cmd: List<String>) = bridge.op(cmd[0], *cmd.drop(1).toTypedArray())

    // ------------------------------------------------------------------ install engine

    fun install(recipe: Recipe) = viewModelScope.launch {
        if (!connected) { toast.tryEmit("Connect to Termux first"); return@launch }
        if (!requireOnline("Installing ${recipe.name}")) return@launch
        val arch = sys.value?.arch ?: bridge.op("info").kv()["arch"].orEmpty()
        if (arch.isNotEmpty() && arch !in recipe.archs) {
            setTask(Task(recipe.installJobId, "Install ${recipe.name}", TaskState.Failed,
                detail = "${recipe.name} is not available for $arch (supported: ${recipe.archs.joinToString()})")); return@launch
        }
        val missing = recipe.dependsOn.map(Recipes::byId).filter { !isInstalled(it) && it.id != recipe.id }
        val needMb = recipe.approxSizeMb + missing.sumOf { it.approxSizeMb }
        storage.value?.let { if (it.availBytes / 1_048_576 < needMb + 300) {
            setTask(Task(recipe.installJobId, "Install ${recipe.name}", TaskState.Failed,
                detail = "Not enough storage: ~$needMb MB needed plus 300 MB headroom, ${it.availBytes / 1_048_576} MB free")); return@launch
        } }
        // Base tools (jq, unzip, procps) are required by the helper itself, so they are installed first when missing.
        val chain = (missing.filter { it.installOp == null } + recipe).let { list ->
            if (recipe.id != "base" && !isInstalled(Recipes.base)) listOf(Recipes.base) + list else list
        }.distinctBy { it.id }
        for (r in chain) if (!runInstall(r)) return@launch
        refreshPackages()
    }

    private suspend fun runInstall(recipe: Recipe): Boolean {
        val key = recipe.installJobId
        setTask(Task(key, "Install ${recipe.name}", TaskState.Running, detail = "Starting…"))
        val start = if (recipe.installOp != null) bridge.op(recipe.installOp, key)
        else bridge.op("install", key, recipe.repos.joinToString(",").ifEmpty { "-" }, *recipe.packages.toTypedArray())
        if (!start.ok && !start.message.contains("already running")) {
            setTask(Task(key, "Install ${recipe.name}", TaskState.Failed, detail = explain(start))); return false
        }
        return followInstall(recipe)
    }

    private suspend fun followInstall(recipe: Recipe): Boolean {
        val key = recipe.installJobId
        val title = "Install ${recipe.name}"
        val s = bridge.awaitJob(key, 90 * 60_000L, 2000) { st ->
            val step = Regex("""\[drt] step (\d+)/(\d+): ([^\n]*)""").findAll(st.log).lastOrNull()
            val unpacked = Regex("^Setting up ", RegexOption.MULTILINE).findAll(st.log).count()
            val dl = Regex("""^Get:\d+ """, RegexOption.MULTILINE).findAll(st.log).count()
            // The log tail may no longer contain the step line, so keep the last one seen.
            val prev = tasks.value[key]
            setTask(Task(key, title, TaskState.Running, st.log,
                step = step?.groupValues?.get(1)?.toInt() ?: prev?.step ?: 0, steps = step?.groupValues?.get(2)?.toInt() ?: prev?.steps ?: 0,
                detail = (step?.groupValues?.get(3) ?: prev?.detail?.substringBefore("  ·  ")?.takeIf { prev.steps > 0 } ?: "Working…") + if (dl + unpacked > 0) "  ·  $dl downloaded, $unpacked configured" else ""))
        }
        val ok = s.state == "done" && s.exit == 0
        val reason = when {
            ok -> "Installed and verified"
            s.state == "timeout" -> "Still running after 90 minutes. Check the log."
            s.state == "lost" -> "The install process disappeared (Termux was probably killed by Android). Retry to resume; installs are idempotent."
            s.exit == 28 -> "Insufficient storage"
            s.exit == 10 -> "Package lists could not be downloaded (network or mirror problem)"
            s.exit == 12 -> "Package installation failed, see log"
            s.exit == 14 -> "Upgrading existing Termux packages failed, see log"
            s.exit == 15 -> "Some packages could not be configured, see log"
            else -> "Failed with exit code ${s.exit}"
        }
        setTask(Task(key, title, if (ok) TaskState.Success else TaskState.Failed, s.log, detail = reason))
        if (ok) refreshPackages().join()
        if (ok) verify(recipe)
        return ok
    }

    private fun resumeRunningInstalls() = viewModelScope.launch {
        for (r in Recipes.all) {
            if (tasks.value[r.installJobId]?.state == TaskState.Running) continue
            val s = bridge.jobStatus(r.installJobId, 200) ?: continue
            if (s.running) launch { followInstall(r) }
        }
    }

    fun uninstall(recipe: Recipe) = viewModelScope.launch {
        val key = "uninstall-${recipe.id}"
        if (recipe.uninstallPackages.isEmpty()) {
            setTask(Task(key, "Remove ${recipe.name}", TaskState.Failed, detail = "Nothing to remove for this recipe")); return@launch
        }
        setTask(Task(key, "Remove ${recipe.name}", TaskState.Running, detail = "Removing packages…"))
        val st = bridge.op("uninstall", key, *recipe.uninstallPackages.toTypedArray())
        if (!st.ok) { setTask(Task(key, "Remove ${recipe.name}", TaskState.Failed, detail = st.message)); return@launch }
        val s = bridge.awaitJob(key, 10 * 60_000L) { setTask(Task(key, "Remove ${recipe.name}", TaskState.Running, it.log, detail = "Removing…")) }
        val ok = s.state == "done" && s.exit == 0
        setTask(Task(key, "Remove ${recipe.name}", if (ok) TaskState.Success else TaskState.Failed, s.log,
            detail = if (ok) "Removed" else "Failed (${s.state} ${s.exit ?: ""})"))
        verified.update { it - recipe.id }
        refreshPackages()
    }

    private fun setTask(t: Task) = tasks.update { it + (t.key to t) }
    fun dismissTask(key: String) = tasks.update { it - key }

    // ------------------------------------------------------------------ browsers

    /** Creates a profile with sensible defaults; [name] null picks "Main", "Profile-2", … */
    fun createProfile(name: String? = null, visible: Boolean? = null, startUrl: String = "", openAfter: Boolean = false) = action("create-profile") {
        val existing = profiles.value.map { it.name }
        val n = name?.trim()?.ifEmpty { null } ?: nextProfileName(existing)
        if (!NAME.matches(n)) { toast.tryEmit("Names can use letters, digits, - and _ (up to 40 characters)"); return@action }
        if (n in existing) { toast.tryEmit("A profile named \"$n\" already exists"); return@action }
        if (startUrl.isNotBlank() && !URL.matches(startUrl.trim())) { toast.tryEmit("The start page must begin with http:// or https://"); return@action }
        val r = bridge.op("profile-create", n)
        if (!r.ok) { toast.tryEmit("Couldn't create the profile: ${explain(r)}"); return@action }
        val p = BrowserProfile(n, nextDebugPort(profiles.value.map { it.port }),
            visible ?: (termux.value.x11AppInstalled && isInstalled(Recipes.x11)), startUrl = startUrl.trim())
        store.updateProfiles { it + p }
        toast.tryEmit("Profile \"$n\" created")
        refreshRuntime().join()
        if (openAfter) startProfile(p).join()
    }

    fun updateProfile(p: BrowserProfile) = viewModelScope.launch { store.updateProfiles { l -> l.map { if (it.name == p.name) p else it } } }

    fun deleteProfile(name: String) = action("profile-$name") {
        val r = bridge.op("profile-delete", name)
        if (!r.ok) { toast.tryEmit(r.message); return@action }
        store.updateProfiles { l -> l.filterNot { it.name == name } }
        toast.tryEmit("Profile \"$name\" deleted")
        store.updateJobs { l -> l.map { if (it.profile == name) it.copy(enabled = false) else it } }
        refreshBrowsers()
    }

    /** Last start failure per profile, shown on the Browser card with a retry (and kept for diagnostics). */
    val startFailures = MutableStateFlow<Map<String, Problem>>(emptyMap())
    /** Why the one-tap browser setup stopped, in plain words; null when it hasn't failed. */
    val browserSetupError = MutableStateFlow<String?>(null)

    /** The browser the Browser card controls: the first window-mode profile, else the first one. */
    fun defaultProfile(list: List<BrowserProfile> = profiles.value): BrowserProfile? = list.firstOrNull { it.visible } ?: list.firstOrNull()

    /**
     * One tap from nothing to a running browser: install the browser and window support, verify,
     * create the profile, start it. Every step is the existing install/profile code; this only
     * chains them and records where it stopped.
     */
    fun setUpBrowser() = action("browser-setup") {
        browserSetupError.value = null
        if (!isInstalled(Recipes.chromium)) {
            install(Recipes.chromium).join()
            if (!isInstalled(Recipes.chromium)) {
                browserSetupError.value = tasks.value[Recipes.chromium.installJobId]?.detail?.let { setupFailureText(it) }
                    ?: if (!online.value) "You're offline. Connect to the internet and try again." else null
                return@action
            }
        }
        if (termux.value.x11AppInstalled && !isInstalled(Recipes.x11)) {
            install(Recipes.x11).join()
            if (!isInstalled(Recipes.x11)) {
                browserSetupError.value = tasks.value[Recipes.x11.installJobId]?.detail?.let { setupFailureText(it) } ?: "Window support couldn't be added."
                return@action
            }
        }
        if (profiles.value.isEmpty()) createProfile().join()
        defaultProfile()?.let { startProfile(it, showWindow = false, dialog = false).join() }
    }

    private fun setupFailureText(detail: String) = when {
        detail.contains("storage", true) -> "There isn't enough free storage. Free up about 1.5 GB and try again."
        detail.contains("network", true) || detail.contains("could not be downloaded", true) -> "The download failed. Check your internet connection and try again."
        detail.contains("disappeared", true) -> "Android stopped the setup in the background. Try again; it continues where it stopped."
        detail.contains("not available for", true) -> "This phone's processor isn't supported by the browser."
        else -> "Setup stopped: $detail"
    }

    /** Shows a running window-mode browser and makes sure touch input is set up. */
    fun openBrowser(p: BrowserProfile) {
        if (!p.visible) { toast.tryEmit("This browser runs in the background for automation, so there's no window to show."); return }
        openX11(); applyX11Prefs()
    }

    /**
     * [showWindow] false keeps the user in DroidRuntime (the Browser card shows Starting → Ready);
     * [dialog] false reports failure only through [startFailures].
     */
    fun startProfile(p: BrowserProfile, url: String? = null, showWindow: Boolean = true, dialog: Boolean = true) = action("profile-${p.name}") {
        if (p.visible && (!termux.value.x11AppInstalled || !isInstalled(Recipes.x11))) {
            val prob = Problem("Couldn't open \"${p.name}\"", "Showing the browser on screen needs the Termux:X11 app and window support.")
            startFailures.update { it + (p.name to prob) }
            if (dialog) toast.tryEmit(prob.message)
            return@action
        }
        val r = bridge.op("browser-start", p.name, if (p.visible) "x11" else "headless", p.port.toString(),
            p.extensions.joinToString(",").ifEmpty { "-" }, (url ?: p.startUrl).ifBlank { "-" },
            *(if (p.visible) arrayOf(x11Geometry()) else emptyArray()), timeoutMs = 60_000)
        if (!r.ok) {
            val prob = Problem("Couldn't open \"${p.name}\"", explainStart(r), "${r.stdout}\n${r.stderr}".trim())
            startFailures.update { it + (p.name to prob) }
            if (dialog) problem.value = prob
        } else {
            startFailures.update { it - p.name }
            store.updateProfiles { l -> l.map { if (it.name == p.name) it.copy(lastStartedAt = System.currentTimeMillis()) else it } }
            if (showWindow) {
                if (r.stdout.contains("cdp=ok")) toast.tryEmit("\"${p.name}\" is running")
                else toast.tryEmit("\"${p.name}\" started; still waiting for it to respond")
                if (p.visible) { openX11(); applyX11Prefs() }
            }
        }
        refreshRuntime()
    }

    private fun explainStart(r: ExecResult): String {
        val all = r.message + "\n" + r.stdout
        return when {
            all.contains("already in use") -> "Something else on the phone is already using what the browser needs. Stop other browsers, or change the port under Advanced."
            all.contains("already running") -> "This profile is already running."
            all.contains("not installed") && all.contains("extension") -> "One of this profile's extensions was removed. Open Extensions and turn it off."
            all.contains("Chromium is not installed") -> "The browser isn't installed yet. Set it up on the Browser screen."
            all.contains("cdp=dead") -> "The browser closed right after starting. Try again; if it keeps happening, the technical details show why."
            else -> explain(r)
        }
    }

    fun stopProfile(name: String) = action("profile-$name") {
        val r = bridge.op("browser-stop", name, timeoutMs = 30_000)
        toast.tryEmit(if (r.ok) "\"$name\" stopped" else "Couldn't stop \"$name\": ${r.message}")
        refreshBrowsers()
    }

    fun openInProfile(p: BrowserProfile, url: String) = action("profile-${p.name}") {
        val running = profileRuntime.value.firstOrNull { it.name == p.name }?.state == "running"
        if (!running) { startProfile(p, url).join(); return@action }
        val r = bridge.op("browser-open", p.name, url)
        if (!r.ok) toast.tryEmit(r.message) else if (p.visible) openX11()
    }

    /** Termux:X11 runs at the native display resolution; leave room for its extra-keys bar. */
    private fun x11Geometry(): String {
        val dm = ctx.resources.displayMetrics
        val scale = (Math.round(dm.density * 0.7f * 4) / 4f).coerceIn(1f, 3f)
        // --window-size is in device-independent pixels, so divide the physical size by the scale.
        val w = (dm.widthPixels / scale).toInt().coerceIn(320, 9999)
        val h = ((dm.heightPixels - 110 * dm.density) / scale).toInt().coerceIn(320, 9999)
        return "${w}x${h}@${"%.2f".format(java.util.Locale.US, scale)}"
    }

    fun showBrowserLog(name: String) = showLog("Chromium log · $name") { bridge.op("browser-log", name) }

    /**
     * Puts Termux:X11 into direct-touch mode with a browser control bar. Its preference tool only
     * works while the Termux:X11 activity is alive, so this runs right after opening it.
     */
    private fun applyX11Prefs() = viewModelScope.launch {
        kotlinx.coroutines.delay(1500)
        val r = bridge.op("x11-prefs", timeoutMs = 40_000)
        if (!r.ok) toast.tryEmit("Couldn't set up touch input in Termux:X11: ${r.message}")
    }

    fun openX11() {
        val i = Intent().setClassName(TermuxConstants.TERMUX_X11_PACKAGE, "com.termux.x11.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure { toast.tryEmit("Termux:X11 app is not installed") }
    }

    // ------------------------------------------------------------------ extensions

    fun refreshExtensions() = viewModelScope.launch {
        if (!connected) return@launch
        val r = bridge.op("ext-list")
        if (r.ok) extensions.value = r.stdout.lines().filter { it.startsWith("ext|") }.map {
            val f = it.split('|'); Extension(f[1], f[2], f[3], f[4], f.getOrElse(5) { "" },
                f.getOrElse(6) { "" }.split(',').filter { p -> p.isNotBlank() })
        } else toast.tryEmit(r.message)
        extensions.value?.filter { it.dir !in extensionIcons.value }?.forEach { e ->
            val ir = bridge.op("ext-icon", e.dir)
            val bmp = if (ir.ok) runCatching {
                val bytes = Base64.decode(ir.stdout.trim(), Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull() else null
            extensionIcons.update { it + (e.dir to bmp) }
        }
        val map = mutableMapOf<String, List<ProfileExtension>>()
        for (p in profiles.value) {
            val pr = bridge.op("ext-profile", p.name)
            if (pr.ok) map[p.name] = pr.stdout.lines().filter { it.startsWith("pext|") }.map {
                val f = it.split('|'); ProfileExtension(f[1], f[2], f[3])
            }
        }
        profileExtensions.value = map
    }

    /** Uploads a .zip/.crx picked through the Storage Access Framework into Termux via chunked stdin. */
    fun installExtensionFile(uri: Uri, displayName: String) = action("ext-upload") {
        val name = displayName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "-").trim('-').take(40).ifEmpty { "extension" }
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (bytes == null) { toast.tryEmit("Could not read file"); return@action }
        if (bytes.size > 25 * 1024 * 1024) { toast.tryEmit("Extension larger than 25 MB is not supported"); return@action }
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        var r = bridge.op("ext-upload", "begin", name)
        var i = 0
        while (r.ok && i < b64.length) {
            r = bridge.op("ext-upload", "chunk", name, stdin = b64.substring(i, minOf(b64.length, i + 384_000)))
            i += 384_000
        }
        if (r.ok) r = bridge.op("ext-upload", "finish", name, timeoutMs = 60_000)
        if (r.ok) {
            // A running profile keeps the old copy until Chromium restarts.
            val stale = profiles.value.filter { name in it.extensions && profileRuntime.value.any { rt -> rt.name == it.name && rt.state == "running" } }
            toast.tryEmit(r.stdout.trim().lines().last() + if (stale.isNotEmpty()) ". Restart ${stale.joinToString { "\"${it.name}\"" }} to load it." else "")
            extensionIcons.update { it - name }
        } else toast.tryEmit("Install failed: ${r.message}")
        refreshExtensions()
    }

    fun installExtensionDir(name: String, path: String) = action("ext-upload") {
        if (!NAME.matches(name)) { toast.tryEmit("Invalid extension name"); return@action }
        val r = bridge.op("ext-install-dir", name, path.trim())
        toast.tryEmit(if (r.ok) r.stdout.trim() else "Install failed: ${r.message}")
        refreshExtensions()
    }

    fun removeExtension(dir: String) = action("ext-$dir") {
        val r = bridge.op("ext-remove", dir)
        extensionIcons.update { it - dir }
        if (!r.ok) toast.tryEmit(r.message)
        store.updateProfiles { l -> l.map { it.copy(extensions = it.extensions - dir) } }
        refreshExtensions()
    }

    /** Starts the profile if needed, then verifies the extension really loaded and stores the result. */
    fun checkExtension(profile: BrowserProfile, dir: String) = action("check-$dir-${profile.name}") {
        if (dir !in profile.extensions) { toast.tryEmit("Turn the extension on for \"${profile.name}\" first"); return@action }
        val running = profileRuntime.value.firstOrNull { it.name == profile.name }?.state == "running"
        if (!running) {
            startProfile(profile, dialog = false).join()
            refreshRuntime().join()
            if (profileRuntime.value.firstOrNull { it.name == profile.name }?.state != "running") {
                record(dir, profile, false, "The browser couldn't be started", startFailures.value[profile.name]?.let { it.message + "\n\n" + it.details }.orEmpty()); return@action
            }
        }
        var restarted = false
        var r = bridge.op("ext-check", profile.name, dir, timeoutMs = 30_000)
        // A service worker may take a moment to register right after startup.
        if (r.ok && r.kv()["targets"] == "0") { kotlinx.coroutines.delay(3000); r = bridge.op("ext-check", profile.name, dir, timeoutMs = 30_000) }
        // Enabled while the profile was already running: Chromium only loads extensions at startup.
        if (r.ok && running && r.kv()["loaded"] != "yes" && r.kv()["targets"] == "0" && r.kv()["worker"] != "yes") {
            bridge.op("browser-stop", profile.name, timeoutMs = 30_000)
            startProfile(profiles.value.first { it.name == profile.name }).join()
            restarted = true
            kotlinx.coroutines.delay(3000)
            r = bridge.op("ext-check", profile.name, dir, timeoutMs = 30_000)
        }
        if (!r.ok) { record(dir, profile, false, "Check couldn't run: ${r.message}", r.stderr); return@action }
        val kv = r.kv()
        val worker = kv["worker"] == "yes"
        val page = kv["page"].orEmpty()
        val title = kv["page_title"].orEmpty()
        val pageOk = page.isEmpty() || (title.isNotBlank() && !title.startsWith("chrome-extension://"))
        val targets = kv["targets"]?.toIntOrNull() ?: 0
        val loaded = kv["loaded"] == "yes" || worker || targets > 0 || (page.isNotEmpty() && pageOk)
        val parts = buildList {
            if (kv["loaded"] == "yes") add("loaded in Chromium")
            if (worker) add("background worker running")
            if (page.isNotEmpty()) add(if (pageOk) "page \"$page\" opened (\"$title\")" else "page \"$page\" did not render")
        }
        val passed = loaded && pageOk
        val summary = (if (passed) "Loaded and working: " else if (loaded) "Loaded with problems: " else "Not loaded: ") + parts.joinToString(", ") +
            if (restarted) " (profile restarted to load it)" else ""
        record(dir, profile, passed, summary, "Extension ID ${kv["id"]}\n${kv["name"]} ${kv["version"]}\n\n" + r.afterSeparator().ifBlank { "(no DevTools targets)" })
    }

    private suspend fun record(dir: String, p: BrowserProfile, passed: Boolean, summary: String, details: String) {
        store.addCheck(dev.droidruntime.data.ExtensionCheck(dir, p.name, System.currentTimeMillis(), passed, summary, details))
        toast.tryEmit(if (passed) "Extension check passed" else "Extension check failed")
    }

    // ------------------------------------------------------------------ extension bridge

    /** Extension being configured and the profile it is reached through. */
    val bridgeTarget = MutableStateFlow<Pair<String, String>?>(null)
    val bridgeDesc = MutableStateFlow<BridgeDescription?>(null)
    val bridgeError = MutableStateFlow<String?>(null)
    val reports = MutableStateFlow<List<ReportSummary>>(emptyList())
    val openReport = MutableStateFlow<Pair<String, String>?>(null) // file name to JSON

    /** True when the details screen can't show live status/settings because the browser isn't running. */
    val detailsNeedBrowser = MutableStateFlow(false)

    /**
     * Opens an extension's details. Read-only: it talks to the extension only if its browser is
     * already running, and never starts or restarts Chromium (see [loadBridge] mayRestart).
     */
    fun openExtensionSettings(dir: String, profile: String? = null) {
        val p = profile ?: profiles.value.firstOrNull { dir in it.extensions }?.name ?: defaultProfile()?.name
        bridgeDesc.value = null; reports.value = emptyList(); bridgeError.value = null; detailsNeedBrowser.value = false
        bridgeTarget.value = p?.let { dir to it }
        loadExtensionId(dir)
        val enabled = p != null && profiles.value.any { it.name == p && dir in it.extensions }
        if (enabled) loadBridge() else viewModelScope.launch { listReports(dir) }
    }

    /** Starts the profile when needed; returns false (with an explanation set) if it can't run. */
    private suspend fun ensureProfileRunning(name: String): Boolean {
        // Always re-read: the cached state may be stale if the browser was closed elsewhere.
        refreshRuntime().join()
        if (profileRuntime.value.firstOrNull { it.name == name }?.state == "running") return true
        val p = profiles.value.firstOrNull { it.name == name } ?: return false
        startProfile(p).join()
        refreshRuntime().join() // startProfile's own refresh isn't awaited
        return profileRuntime.value.firstOrNull { it.name == name }?.state == "running"
    }

    /** [mayRestart] false = read-only background refresh: never start or restart a browser. */
    private suspend fun callExtension(dir: String, profile: String, message: org.json.JSONObject, mayRestart: Boolean = true): Any? {
        if (!mayRestart) {
            val r = bridge.op("ext-call", profile, dir, stdin = message.toString(), timeoutMs = 60_000)
            if (r.stdout.isNotBlank()) return Bridge.unwrap(r.stdout)
            throw BridgeError(explain(r))
        }
        if (!ensureProfileRunning(profile)) throw BridgeError("The browser profile \"$profile\" couldn't be started.")
        var r = bridge.op("ext-call", profile, dir, stdin = message.toString(), timeoutMs = 90_000)
        // The browser can exit between the check and the call; start it once more and retry.
        if (r.stdout.isBlank() && r.message.contains("not running") && ensureProfileRunning(profile))
            r = bridge.op("ext-call", profile, dir, stdin = message.toString(), timeoutMs = 90_000)
        // Chromium loads extensions (and new versions of them) only at startup. If the worker is
        // missing or predates the bridge, restart the profile once and ask again.
        val stale = r.stdout.contains("background worker is not running") || r.stdout.contains("doesn't offer DroidRuntime settings")
        if (stale) {
            toast.tryEmit("Restarting \"$profile\" to load the extension…")
            bridge.op("browser-stop", profile, timeoutMs = 30_000)
            if (ensureProfileRunning(profile)) r = bridge.op("ext-call", profile, dir, stdin = message.toString(), timeoutMs = 90_000)
        }
        if (r.stdout.isNotBlank()) return Bridge.unwrap(r.stdout)
        throw BridgeError(explain(r))
    }

    /**
     * Loads the extension's settings and status. [mayRestart] false (default) is read-only and never
     * starts or restarts the browser; true is only used for the explicit "Reload extension" button.
     */
    fun loadBridge(mayRestart: Boolean = false) = action("bridge") {
        val (dir, profile) = bridgeTarget.value ?: return@action
        bridgeError.value = null; detailsNeedBrowser.value = false
        if (!mayRestart) {
            refreshRuntime().join()
            if (profileRuntime.value.none { it.name == profile && it.state == "running" }) { detailsNeedBrowser.value = true; listReports(dir); return@action }
        }
        try {
            bridgeDesc.value = Bridge.parseDescription(callExtension(dir, profile, org.json.JSONObject().put("type", "drt.describe"), mayRestart))
            if (bridgeDesc.value?.status == true) loadStatus(dir, profile, mayRestart).join()
        } catch (e: BridgeError) {
            val m = e.message.orEmpty()
            when {
                // No settings bridge (or not loaded yet without a restart): not an error, just nothing to configure.
                !mayRestart && UNSUPPORTED.any { m.contains(it) } -> bridgeDesc.value = null
                else -> bridgeError.value = m
            }
        }
        listReports(dir)
    }

    fun saveBridge(edits: Map<String, String>) = action("bridge-save") {
        val (dir, profile) = bridgeTarget.value ?: return@action
        val fields = bridgeDesc.value?.sections?.flatMap { it.fields } ?: return@action
        // Secrets are usually checked with an online service (e.g. GitHub verifies the token).
        if (edits.keys.any { k -> fields.firstOrNull { it.key == k }?.type == "secret" } && !requireOnline("Checking the ${fields.first { it.type == "secret" }.label.lowercase()}")) return@action
        val msg = Bridge.buildSet(fields, edits).getOrElse { toast.tryEmit(it.message ?: "Invalid value"); return@action }
        applyBridge(dir, profile, msg)
    }

    fun clearSecret(key: String) = action("bridge-save") {
        val (dir, profile) = bridgeTarget.value ?: return@action
        applyBridge(dir, profile, org.json.JSONObject().put("type", "drt.set").put("values", org.json.JSONObject().put(key, org.json.JSONObject.NULL)))
    }

    private suspend fun applyBridge(dir: String, profile: String, msg: org.json.JSONObject) {
        try {
            val data = callExtension(dir, profile, msg) as? org.json.JSONObject
            data?.optJSONObject("description")?.let { bridgeDesc.value = Bridge.parseDescription(it) }
            toast.tryEmit(data?.optString("message").orEmpty().ifBlank { "Saved" })
            if (bridgeDesc.value?.status == true) loadStatus(dir, profile).join()
        } catch (e: BridgeError) {
            problem.value = Problem("The extension didn't accept the change", e.message ?: "Unknown error")
        }
    }

    /** Extension dir -> last status it reported (shown as the health widget). */
    val extensionStatus = MutableStateFlow<Map<String, BridgeStatus>>(emptyMap())
    val extensionStatusError = MutableStateFlow<Map<String, String>>(emptyMap())

    fun loadStatus(dir: String, profile: String, mayRestart: Boolean = false) = action("status-$dir") {
        try {
            val st = Bridge.parseStatus(callExtension(dir, profile, org.json.JSONObject().put("type", "drt.status"), mayRestart))
            extensionStatus.update { it + (dir to st) }
            extensionStatusError.update { it - dir }
        } catch (e: BridgeError) {
            val m = e.message.orEmpty()
            // Extensions without a background worker or without the bridge simply don't report
            // status; that's not a failure, so fall back to the load check instead.
            val unsupported = UNSUPPORTED.any { m.contains(it) }
            extensionStatus.update { it - dir }
            extensionStatusError.update { if (unsupported || !mayRestart) it - dir else it + (dir to m.ifBlank { "Unknown error" }) }
        }
    }

    fun runExtensionAction(id: String) { bridgeTarget.value?.let { (dir, profile) -> runExtensionActionFor(dir, profile, id) } }

    /** Runs one of the extension's own actions (e.g. Start daily run) from the list or details screen. */
    fun runExtensionActionFor(dir: String, profile: String, id: String) = action("ext-action-$dir") {
        val label = extensionStatus.value[dir]?.actions?.firstOrNull { it.id == id }?.label ?: "This action"
        if ((id == "start" || id == "discover") && !requireOnline("\"$label\"")) return@action
        try {
            val data = callExtension(dir, profile, org.json.JSONObject().put("type", "drt.action").put("id", id)) as? org.json.JSONObject
            toast.tryEmit(data?.optString("message").orEmpty().ifBlank { "Done" })
        } catch (e: BridgeError) { problem.value = Problem("The extension couldn't do that", e.message ?: "") }
        loadStatus(dir, profile).join()
    }

    /** Refreshes the status of extensions in profiles that are already running (never starts a browser). */
    fun refreshExtensionStatuses() = viewModelScope.launch {
        refreshRuntime().join()
        val running = profileRuntime.value.filter { it.state == "running" }.map { it.name }.toSet()
        for (e in extensions.value.orEmpty()) {
            val p = profiles.value.firstOrNull { e.dir in it.extensions && it.name in running } ?: continue
            loadStatus(e.dir, p.name, mayRestart = false).join()
        }
    }

    fun generateReport() = action("bridge-report") {
        val (dir, profile) = bridgeTarget.value ?: return@action
        try {
            callExtension(dir, profile, org.json.JSONObject().put("type", "drt.report"))
            syncReportsNow(dir, profile)
            toast.tryEmit("Report generated and saved on this phone")
        } catch (e: BridgeError) { problem.value = Problem("Couldn't generate a report", e.message ?: "") }
    }

    fun syncReports() = action("bridge-report") {
        val (dir, profile) = bridgeTarget.value ?: return@action
        if (!ensureProfileRunning(profile)) { toast.tryEmit("The browser profile couldn't be started"); return@action }
        syncReportsNow(dir, profile)
    }

    private suspend fun syncReportsNow(dir: String, profile: String) {
        val r = bridge.op("report-sync", profile, dir, timeoutMs = 120_000)
        if (!r.ok) toast.tryEmit("Couldn't copy reports: ${r.message}")
        else r.kv()["new"]?.toIntOrNull()?.takeIf { it > 0 }?.let { toast.tryEmit("$it new report${if (it == 1) "" else "s"} saved") }
        listReports(dir)
    }

    private suspend fun listReports(dir: String) {
        val r = bridge.op("report-list", dir)
        if (r.ok) reports.value = Bridge.parseReportList(r.stdout)
    }

    fun showReport(dir: String, file: String) = action("report-read") {
        val r = bridge.op("report-read", dir, file)
        if (r.ok) openReport.value = file to r.stdout else toast.tryEmit("Couldn't open the report: ${r.message}")
    }

    /** Writes a saved report to a document the user picked (Storage Access Framework). */
    fun exportReport(uri: Uri, json: String) = viewModelScope.launch {
        val ok = runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } != null }.getOrDefault(false)
        toast.tryEmit(if (ok) "Report exported" else "Couldn't write the file")
    }

    /** Chromium's id for an installed extension, for the details screen. */
    val extensionIds = MutableStateFlow<Map<String, String>>(emptyMap())
    fun loadExtensionId(dir: String) = viewModelScope.launch {
        if (dir in extensionIds.value) return@launch
        val r = bridge.op("ext-id", dir)
        if (r.ok) extensionIds.update { it + (dir to r.stdout.trim()) }
    }

    fun toggleExtension(profile: BrowserProfile, dir: String, enabled: Boolean) = viewModelScope.launch {
        store.updateProfiles { l -> l.map { if (it.name == profile.name) it.copy(extensions = if (enabled) (it.extensions + dir).distinct() else it.extensions - dir) else it } }
        if (profileRuntime.value.any { it.name == profile.name && it.state == "running" })
            toast.tryEmit("Restart \"${profile.name}\" to apply this change")
    }

    // ------------------------------------------------------------------ services

    fun serviceAction(recipe: Recipe, action: String) = action("svc-${recipe.id}") {
        val cmd = when (action) { "start" -> recipe.start; "stop" -> recipe.stop; else -> null }
        if (action == "restart") {
            recipe.stop?.let { opList(it) }
            val r = opList(recipe.start!!)
            if (!r.ok) problem.value = Problem("${recipe.name} didn't restart", "The service didn't stay running. Check its log for the reason.", (r.stdout + "\n" + r.stderr).trim())
            else toast.tryEmit("${recipe.name} restarted")
        } else if (cmd != null) {
            val r = opList(cmd)
            if (!r.ok) problem.value = Problem("${recipe.name} didn't $action", if (action == "start") "The service didn't stay running. Check its log for the reason." else r.message, (r.stdout + "\n" + r.stderr).trim())
            else toast.tryEmit("${recipe.name} ${if (action == "start") "is running" else "stopped"}")
        }
        refreshServices()
    }

    fun showServiceLog(recipe: Recipe) = showLog("${recipe.name} log") { bridge.op("svc", "logs", recipe.id) }

    // ------------------------------------------------------------------ automation

    val runningJobs = MutableStateFlow<Map<String, String>>(emptyMap())
    private val runningHandles = mutableMapOf<String, Job>()

    fun saveJob(job: AutoJob) = viewModelScope.launch {
        if (job.name.isBlank() || job.content.isBlank()) { toast.tryEmit("Name and script are required"); return@launch }
        if (job.type == JobType.Playwright && profiles.value.none { it.name == job.profile }) { toast.tryEmit("Choose a browser profile"); return@launch }
        val isNew = jobs.value.none { it.id == job.id }
        store.updateJobs { l -> if (l.any { it.id == job.id }) l.map { if (it.id == job.id) job else it } else l + job }
        JobWorker.sync(ctx, job)
        toast.tryEmit(when {
            job.intervalMin > 0 && !job.enabled -> "\"${job.name}\" saved; its schedule is off"
            job.intervalMin > 0 -> "\"${job.name}\" scheduled: ${scheduleText(job.intervalMin).lowercase()}"
            isNew -> "\"${job.name}\" created"
            else -> "\"${job.name}\" saved"
        })
    }

    fun setJobEnabled(job: AutoJob, enabled: Boolean) = saveJob(job.copy(enabled = enabled))

    fun deleteJob(job: AutoJob) = viewModelScope.launch {
        store.updateJobs { l -> l.filterNot { it.id == job.id } }
        JobWorker.cancel(ctx, job.id)
        toast.tryEmit("\"${job.name}\" deleted")
    }

    fun runJob(job: AutoJob) {
        if (runningHandles[job.id]?.isActive == true) return
        runningHandles[job.id] = viewModelScope.launch {
            runningJobs.update { it + (job.id to "Starting…") }
            val rec = AutomationRunner.run(bridge, store, job, "manual") { s -> runningJobs.update { it + (job.id to s.log) } }
            runningJobs.update { it - job.id }
            toast.tryEmit("${job.name}: " + if (rec.exitCode == 0) "completed" else "failed. ${explainRun(rec)}")
        }
    }

    fun stopJob(job: AutoJob) = viewModelScope.launch {
        bridge.op("job-stop", "auto-${job.id}")
    }

    // ------------------------------------------------------------------ helpers

    fun showLog(title: String, fetch: suspend () -> ExecResult) = viewModelScope.launch {
        logView.value = LogView(title, "", loading = true)
        val r = fetch()
        logView.value = LogView(title, if (r.ok) r.stdout.ifBlank { "(empty log)" } else "Could not read log: ${r.message}")
    }

    fun closeLog() { logView.value = null }

    private fun action(key: String, block: suspend () -> Unit) = viewModelScope.launch {
        if (key in busy.value) return@launch
        busy.update { it + key }
        try { block() } finally { busy.update { it - key } }
    }

    companion object {
        val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$")
        val URL = Regex("^(https?://|chrome://|about:)\\S{0,2000}$")
        private val UNSUPPORTED = listOf("background worker is not running", "doesn't offer DroidRuntime settings", "no response", "Unknown message")
    }
}
