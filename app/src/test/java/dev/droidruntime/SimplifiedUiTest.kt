package dev.droidruntime

import dev.droidruntime.data.ExtensionCheck
import dev.droidruntime.engine.BridgeAction
import dev.droidruntime.engine.BridgeStatus
import org.junit.Assert.*
import org.junit.Test

class SimplifiedUiTest {
    private fun hero(
        connected: Boolean = true, online: Boolean = true, chromium: Boolean = true, windowApp: Boolean = true, windowPkg: Boolean = true,
        hasProfile: Boolean = true, state: String? = "stopped", responding: Boolean = false, starting: Boolean = false,
        setupRunning: Boolean = false, setupStep: String? = null, setupError: String? = null, startError: String? = null,
    ) = browserHero(connected, online, chromium, windowApp, windowPkg, hasProfile, state, responding, starting, setupRunning, setupStep, setupError, startError)

    @Test fun `browser card walks from nothing to ready`() {
        assertEquals(BrowserPhase.NotConnected, hero(connected = false).phase)
        assertEquals("Set up browser", hero(chromium = false, hasProfile = false).action)
        assertNull("no setup button offline", hero(chromium = false, online = false).action)
        assertEquals(BrowserPhase.SettingUp, hero(chromium = false, setupRunning = true).phase)
        assertNull(hero(setupRunning = true).action)
        assertEquals(BrowserPhase.SetupFailed, hero(chromium = false, setupError = "No space").phase)
        assertEquals("Finish setup", hero(hasProfile = false).action)
        assertEquals("Finish setup", hero(windowPkg = false).action) // window support still to add
        assertEquals(BrowserPhase.NeedsWindowApp, hero(windowApp = false).phase)
        assertEquals("Start browser", hero().action)
        assertEquals(BrowserPhase.Starting, hero(starting = true).phase)
        assertEquals(BrowserPhase.Starting, hero(state = "running", responding = false).phase) // waiting for DevTools
        assertEquals("Open browser", hero(state = "running", responding = true).action)
        assertEquals(BrowserPhase.StartFailed, hero(startError = "Port busy").phase)
        assertEquals("Restart browser", hero(state = "crashed").action)
    }

    @Test fun `browser card never mentions internals`() {
        val all = listOf(hero(connected = false), hero(chromium = false), hero(hasProfile = false), hero(windowApp = false), hero(),
            hero(starting = true), hero(state = "running", responding = true), hero(state = "crashed"))
        for (h in all) for (w in listOf("profile", "DevTools", "port", "Chromium", "process", "Termux:X11 server"))
            assertFalse("'$w' in ${h.title}: ${h.message}", (h.title + " " + h.message).contains(w, ignoreCase = w != "Chromium"))
    }

    @Test fun `setup steps in everyday words`() {
        assertEquals("Downloading and installing the browser", setupStepText("installing chromium  ·  120 downloaded, 4 configured"))
        assertEquals("Checking for updates", setupStepText("updating package lists"))
        assertNull(setupStepText("something unexpected"))
        assertNull(setupStepText(null))
    }

    private val now = 1_000L
    private fun st(health: String, actions: List<BridgeAction> = emptyList(), headline: String = "h", detail: String? = null) =
        BridgeStatus(health, headline, detail, now, true, emptyList(), actions)

    @Test fun `extension card shows one status and one action`() {
        assertEquals(ExtSummary("Off", Tone.Neutral, null, ExtAction.TurnOn, "Turn on"), extensionSummary(false, st("ok"), null, null))
        val paused = extensionSummary(true, st("idle", listOf(BridgeAction("start", "Start daily run", true), BridgeAction("discover", "Run discovery", false))), null, null)
        assertEquals("Paused", paused.label); assertNull(paused.reason); assertEquals(ExtAction.Start, paused.action); assertEquals("start", paused.actionId)
        val token = extensionSummary(true, st("warning", headline = "Needs a GitHub token"), null, null)
        assertEquals("Needs attention", token.label); assertEquals("Needs a GitHub token", token.reason); assertEquals(ExtAction.Open, token.action)
        assertEquals("Not working", extensionSummary(true, st("error", detail = "401"), null, null).label)
        assertEquals("Working", extensionSummary(true, st("ok"), null, null).label)
        assertEquals("Not checked", extensionSummary(true, null, null, null).label)
        assertEquals(ExtAction.Check, extensionSummary(true, null, null, null).action)
        val ok = ExtensionCheck("d", "main", now, true, "Loaded and working: loaded in Chromium", "")
        assertEquals(ExtAction.Open, extensionSummary(true, null, null, ok).action)
        val bad = ExtensionCheck("d", "main", now, false, "Not loaded: no background worker", "")
        val s = extensionSummary(true, null, null, bad)
        assertEquals("Not working", s.label); assertEquals("No background worker", s.reason); assertEquals("Check again", s.actionLabel)
        assertEquals("Not working", extensionSummary(true, null, "the browser profile is not responding", null).label)
    }

    @Test fun `status labels are the agreed set`() {
        val labels = listOf(st("ok"), st("idle"), st("warning"), st("error")).map { extensionSummary(true, it, null, null).label } +
            extensionSummary(true, null, null, null).label + extensionSummary(false, null, null, null).label
        assertEquals(setOf("Working", "Paused", "Needs attention", "Not working", "Not checked", "Off"), labels.toSet())
    }

    @Test fun `permissions in plain words`() {
        assertEquals("Run on a schedule", permissionText("alarms"))
        assertEquals("Access api.github.com", permissionText("https://api.github.com/*"))
        assertEquals("Access example.com", permissionText("https://*.example.com/*"))
        assertEquals("Read and change data on all websites", permissionText("<all_urls>"))
        assertEquals("someNewPermission", permissionText("someNewPermission"))
    }
}
