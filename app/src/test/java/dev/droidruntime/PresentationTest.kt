package dev.droidruntime

import dev.droidruntime.data.AutoJob
import dev.droidruntime.data.JobType
import dev.droidruntime.data.RunRecord
import dev.droidruntime.termux.TermuxStatus
import org.junit.Assert.*
import org.junit.Test

class PresentationTest {
    private val goodTermux = TermuxStatus(installed = true, versionName = "0.118.3", versionCode = 1022, runCommandSupported = true,
        permissionGranted = true, termuxBatteryUnrestricted = true)

    // ---------------------------------------------------------------- readiness

    @Test fun `readiness walks setup steps in order`() {
        assertEquals(SetupStep.InstallTermux, readiness(TermuxStatus(), Connection.Unknown, false).step)
        assertEquals(SetupStep.ReplacePlayTermux, readiness(goodTermux.copy(runCommandSupported = false), Connection.Unknown, false).step)
        assertEquals(SetupStep.GrantPermission, readiness(goodTermux.copy(permissionGranted = false), Connection.Unknown, false).step)
        assertEquals(SetupStep.AllowExternalApps, readiness(goodTermux, Connection.Failed("Termux refused: allow-external-apps is not enabled"), false).step)
        assertEquals(SetupStep.OpenTermux, readiness(goodTermux, Connection.Failed("Timed out"), false).step)
        assertEquals(SetupStep.Connecting, readiness(goodTermux, Connection.Checking, false).step)
        assertEquals(SetupStep.InstallBaseTools, readiness(goodTermux, Connection.Ok("18"), false).step)
        val r = readiness(goodTermux, Connection.Ok("18"), true)
        assertTrue(r.ready); assertEquals("Ready", r.title)
    }

    @Test fun `readiness messages avoid internal jargon`() {
        val all = listOf(
            readiness(TermuxStatus(), Connection.Unknown, false), readiness(goodTermux.copy(runCommandSupported = false), Connection.Unknown, false),
            readiness(goodTermux.copy(permissionGranted = false), Connection.Unknown, false), readiness(goodTermux, Connection.Ok("1"), false),
        )
        for (r in all) for (word in listOf("RUN_COMMAND", "drt", "helper", "intent", "PendingIntent"))
            assertFalse("'$word' in ${r.title}: ${r.message}", (r.title + r.message).contains(word))
    }

    // ---------------------------------------------------------------- profiles

    @Test fun `default profile names are unique and valid`() {
        assertEquals("Main", nextProfileName(emptyList()))
        assertEquals("Profile-2", nextProfileName(listOf("Main")))
        assertEquals("Profile-3", nextProfileName(listOf("Main", "Profile-2")))
        assertEquals("Main", nextProfileName(listOf("Profile-2")))
        for (n in listOf("Main", "Profile-2", "Profile-99")) assertTrue(n, AppViewModel.NAME.matches(n))
    }

    @Test fun `debug ports skip used ones`() {
        assertEquals(9222, nextDebugPort(emptyList()))
        assertEquals(9224, nextDebugPort(listOf(9222, 9223)))
    }

    @Test fun `profile labels are plain language`() {
        assertEquals(Label("Running", Tone.Good), profileLabel("running", false))
        assertEquals(Tone.Bad, profileLabel("crashed", false).tone)
        assertEquals("Stopped", profileLabel("stopped", false).text)
        assertEquals("Stopped", profileLabel(null, false).text)
        assertEquals("Working…", profileLabel("running", true).text)
    }

    // ---------------------------------------------------------------- jobs

    private fun job(interval: Int = 0, enabled: Boolean = true) = AutoJob("j", "Job", JobType.Script, "echo", intervalMin = interval, enabled = enabled)
    private fun run(exit: Int?, out: String = "") = RunRecord("j", "Job", 1000, 2000, exit, out, "manual")

    @Test fun `job states cover every requested label`() {
        assertEquals(JobState.Running, jobState(job(15), run(1), running = true))
        assertEquals(JobState.Disabled, jobState(job(15, enabled = false), run(0), false))
        assertEquals(JobState.Failed, jobState(job(15), run(1), false))
        assertEquals(JobState.Scheduled, jobState(job(15), run(0), false))
        assertEquals(JobState.Scheduled, jobState(job(60), null, false))
        assertEquals(JobState.Completed, jobState(job(0), run(0), false))
        assertEquals(JobState.Failed, jobState(job(0), run(null), false))
        assertEquals(JobState.Manual, jobState(job(0), null, false))
        assertEquals(setOf("Running", "Completed", "Failed", "Scheduled", "Disabled"),
            listOf(JobState.Running, JobState.Completed, JobState.Failed, JobState.Scheduled, JobState.Disabled).map { jobLabel(it).text }.toSet())
    }

    @Test fun `run failures are explained in plain language`() {
        assertEquals("Finished successfully.", explainRun(run(0)))
        assertEquals("Stopped by you.", explainRun(run(143, "[drt] stopped by user")))
        assertTrue(explainRun(run(127, "bash: foo: command not found")).contains("isn't installed"))
        assertTrue(explainRun(run(null, "x\n[DroidRuntime] job state: lost")).contains("Android"))
        assertTrue(explainRun(run(null, "x\n[DroidRuntime] job state: timeout")).contains("9 minutes"))
        assertTrue(explainRun(run(1, "browserType.connectOverCDP: connect ECONNREFUSED")).contains("browser profile"))
        assertTrue(explainRun(run(null, "Could not start profile: port in use")).contains("couldn't be started"))
        assertEquals("Profile 'gone' no longer exists", explainRun(run(null, "Profile 'gone' no longer exists")))
        assertTrue(explainRun(run(2, "weird")).contains("exit code 2"))
    }

    @Test fun `schedules read naturally`() {
        assertEquals("Run manually", scheduleText(0))
        assertEquals("Every 15 minutes", scheduleText(15))
        assertEquals("Every hour", scheduleText(60))
        assertEquals("Every 6 hours", scheduleText(360))
        assertEquals("Every day", scheduleText(1440))
    }

    // ---------------------------------------------------------------- formatting & home

    @Test fun `relative times`() {
        val now = 10_000_000L
        assertEquals("never", relativeTime(0, now))
        assertEquals("just now", relativeTime(now - 10_000, now))
        assertEquals("5 min ago", relativeTime(now - 300_000, now))
        assertEquals("2 hours ago", relativeTime(now - 7_200_000, now))
        assertEquals("in 15 min", relativeTime(now + 900_000, now))
    }

    @Test fun `home warnings only for real problems`() {
        assertTrue(homeWarnings(goodTermux, 50_000_000_000, emptyList(), emptyList(), emptyList(), false).isEmpty())
        val w = homeWarnings(goodTermux.copy(termuxBatteryUnrestricted = false), 500_000_000, listOf("Main"), listOf("redis"), listOf("Backup"), true)
        assertEquals(6, w.size)
        assertEquals(WarningAction.OpenBrowsers, w[0].action)
        assertTrue(w[1].text.startsWith("Redis"))
        assertEquals(WarningAction.BatterySettings, w.last().action)
        // No battery nag before Termux is even usable.
        assertTrue(homeWarnings(TermuxStatus(), null, emptyList(), emptyList(), emptyList(), false).isEmpty())
    }
}
