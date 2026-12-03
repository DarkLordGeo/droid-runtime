package dev.droidruntime

import dev.droidruntime.data.AutoJob
import dev.droidruntime.data.BrowserProfile
import dev.droidruntime.data.RunRecord
import dev.droidruntime.termux.TermuxStatus

/*
 * Pure functions that turn raw runtime state into what the user sees: plain-language labels,
 * readiness, warnings and next steps. Kept free of Android/Compose types so they are unit tested.
 */

enum class Tone { Good, Warn, Bad, Neutral, Info }

data class Label(val text: String, val tone: Tone)

// ---------------------------------------------------------------- readiness

enum class SetupStep { InstallTermux, ReplacePlayTermux, GrantPermission, AllowExternalApps, OpenTermux, Connecting, InstallBaseTools, Ready }

data class Readiness(val step: SetupStep, val title: String, val message: String) {
    val ready get() = step == SetupStep.Ready
}

fun readiness(t: TermuxStatus, c: Connection, baseToolsInstalled: Boolean): Readiness = when {
    !t.installed -> Readiness(SetupStep.InstallTermux, "Termux is not installed",
        "DroidRuntime runs Linux software inside Termux. Install it from GitHub or F-Droid to continue.")
    !t.runCommandSupported -> Readiness(SetupStep.ReplacePlayTermux, "This Termux version can't be controlled",
        "The Google Play build of Termux doesn't let other apps run commands. Replace it with the GitHub or F-Droid build.")
    !t.permissionGranted -> Readiness(SetupStep.GrantPermission, "Permission needed",
        "Allow DroidRuntime to run commands in Termux.")
    c is Connection.Failed && c.message.contains("allow-external-apps") -> Readiness(SetupStep.AllowExternalApps,
        "Termux is blocking DroidRuntime", "Termux needs one setting changed so it accepts requests from DroidRuntime.")
    c is Connection.Failed -> Readiness(SetupStep.OpenTermux, "Can't reach Termux", c.message)
    c !is Connection.Ok -> Readiness(SetupStep.Connecting, "Connecting to Termux…", "Checking that Termux responds.")
    !baseToolsInstalled -> Readiness(SetupStep.InstallBaseTools, "Almost ready",
        "Install the small set of tools DroidRuntime uses (about 15 MB).")
    else -> Readiness(SetupStep.Ready, "Ready", "Termux is connected and DroidRuntime is set up.")
}

// ---------------------------------------------------------------- browser profiles

fun profileLabel(state: String?, busy: Boolean): Label = when {
    busy -> Label("Working…", Tone.Info)
    state == "running" -> Label("Running", Tone.Good)
    state == "crashed" -> Label("Stopped unexpectedly", Tone.Bad)
    else -> Label("Stopped", Tone.Neutral)
}

fun profileModeText(visible: Boolean) = if (visible) "Opens in a window" else "Runs in the background (automation)"

/** Default name for a new profile: "Main", then "Profile-2", "Profile-3", … (must pass the helper's name rule). */
fun nextProfileName(existing: Collection<String>): String {
    if ("Main" !in existing) return "Main"
    var i = 2
    while ("Profile-$i" in existing) i++
    return "Profile-$i"
}

/** First free DevTools port, starting at Chromium's conventional 9222. */
fun nextDebugPort(used: Collection<Int>): Int = (9222..9399).first { it !in used }

// ---------------------------------------------------------------- automation

enum class JobState { Running, Completed, Failed, Scheduled, Disabled, Manual }

fun jobState(job: AutoJob, last: RunRecord?, running: Boolean): JobState = when {
    running -> JobState.Running
    job.intervalMin > 0 && !job.enabled -> JobState.Disabled
    last != null && last.exitCode != 0 -> JobState.Failed
    job.intervalMin > 0 -> JobState.Scheduled
    last != null -> JobState.Completed
    else -> JobState.Manual
}

fun jobLabel(s: JobState): Label = when (s) {
    JobState.Running -> Label("Running", Tone.Info)
    JobState.Completed -> Label("Completed", Tone.Good)
    JobState.Failed -> Label("Failed", Tone.Bad)
    JobState.Scheduled -> Label("Scheduled", Tone.Good)
    JobState.Disabled -> Label("Disabled", Tone.Neutral)
    JobState.Manual -> Label("Not run yet", Tone.Neutral)
}

fun scheduleText(intervalMin: Int): String = when {
    intervalMin <= 0 -> "Run manually"
    intervalMin % 1440 == 0 -> if (intervalMin == 1440) "Every day" else "Every ${intervalMin / 1440} days"
    intervalMin % 60 == 0 -> if (intervalMin == 60) "Every hour" else "Every ${intervalMin / 60} hours"
    else -> "Every $intervalMin minutes"
}

/** Plain-language explanation of a finished run; technical output stays in the log. */
fun explainRun(r: RunRecord): String {
    val out = r.output
    return when {
        r.exitCode == 0 -> "Finished successfully."
        out.startsWith("Profile '") -> out.lineSequence().first()
        out.startsWith("Could not start profile") -> "The browser profile couldn't be started. Open it from Browsers to see why."
        out.startsWith("Could not start job") -> "The job couldn't be started in Termux. Check that DroidRuntime is connected."
        out.contains("job state: timeout") -> "The job was still running after 9 minutes and was stopped."
        out.contains("job state: lost") -> "The job stopped unexpectedly, probably because Android closed Termux in the background."
        r.exitCode == 143 -> "Stopped by you."
        r.exitCode == 127 || out.contains("command not found") -> "A command in the script isn't installed in Termux."
        out.contains("connectOverCDP") || out.contains("ECONNREFUSED") -> "Couldn't connect to the browser profile. Make sure it's running."
        out.contains("TimeoutError") -> "A page step took too long (timed out)."
        out.contains("Playwright is not installed") -> "Browser automation isn't installed yet. Install it on the Automation screen."
        r.exitCode == null -> "The job didn't report a result."
        else -> "The script failed (exit code ${r.exitCode}). See the log for details."
    }
}

// ---------------------------------------------------------------- formatting

fun relativeTime(then: Long, now: Long): String {
    if (then <= 0) return "never"
    val d = (now - then) / 1000
    return when {
        d < -60 -> "in " + duration(-d)
        d < 45 -> "just now"
        else -> duration(d) + " ago"
    }
}

private fun duration(s: Long): String = when {
    s < 90 -> "1 min"
    s < 3600 -> "${(s + 30) / 60} min"
    s < 5400 -> "1 hour"
    s < 86400 -> "${(s + 1800) / 3600} hours"
    s < 172800 -> "1 day"
    else -> "${s / 86400} days"
}

// ---------------------------------------------------------------- home

data class Warning(val text: String, val tone: Tone, val action: WarningAction? = null)
enum class WarningAction { OpenSetup, OpenBrowsers, OpenServices, OpenAutomation, BatterySettings }

fun homeWarnings(
    t: TermuxStatus,
    storageFreeBytes: Long?,
    crashedProfiles: List<String>,
    crashedServices: List<String>,
    failedJobs: List<String>,
    lowMemory: Boolean,
): List<Warning> = buildList {
    crashedProfiles.forEach { add(Warning("Browser profile \"$it\" stopped unexpectedly.", Tone.Bad, WarningAction.OpenBrowsers)) }
    crashedServices.forEach { add(Warning("${serviceName(it)} stopped unexpectedly.", Tone.Bad, WarningAction.OpenServices)) }
    failedJobs.forEach { add(Warning("Job \"$it\" failed on its last run.", Tone.Bad, WarningAction.OpenAutomation)) }
    if (storageFreeBytes != null && storageFreeBytes < 1_000_000_000)
        add(Warning("Less than 1 GB of storage left. Installs may fail.", Tone.Warn))
    if (lowMemory) add(Warning("The device is low on memory. Android may close background apps, including Termux.", Tone.Warn))
    if (t.installed && t.runCommandSupported && !t.termuxBatteryUnrestricted)
        add(Warning("Termux may be stopped in the background. Allow it to run without battery restrictions.", Tone.Warn, WarningAction.BatterySettings))
}

fun serviceName(id: String) = when (id) {
    "postgresql" -> "PostgreSQL"; "redis" -> "Redis"; "nginx" -> "Nginx"; "nodejs" -> "Node.js"; "python" -> "Python"
    else -> id
}

/** How to reach a running daemon, shown on the Services screen. */
fun serviceAddress(id: String): String? = when (id) {
    "postgresql" -> "127.0.0.1:5432"
    "redis" -> "127.0.0.1:6379"
    "nginx" -> "http://127.0.0.1:8080"
    else -> null
}
