package dev.droidruntime

import dev.droidruntime.engine.Recipes
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Checks the app against the helper script it ships: every operation the Kotlin code sends
 * must exist in drt.sh, and recipe data must pass the helper's own validation rules.
 */
class ContractTest {
    private val script = File("src/main/assets/drt.sh").readText()
    private val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.map { it.readText() }.joinToString("\n")

    /** Operation names from the dispatch `case` at the end of the script. */
    private val ops: Set<String> = Regex("""^\s{2}([a-z_][a-z-]*)\)""", RegexOption.MULTILINE)
        .findAll(script.substringAfter("# ---------------------------------------------------------------- dispatch"))
        .map { it.groupValues[1] }.toSet()

    private val pkgRule = Regex("^[a-z0-9][a-z0-9+.-]*$")

    @Test fun `dispatch table was found`() {
        assertTrue("ops: $ops", ops.containsAll(listOf("version", "install", "browser-start", "status", "pw-run")))
    }

    @Test fun `every op called from Kotlin exists in the helper`() {
        val called = Regex("""\.op\(\s*"([a-z-]+)"""").findAll(sources).map { it.groupValues[1] }.toSet()
        assertTrue("found no op calls", called.size > 10)
        val missing = called - ops
        assertTrue("ops missing from drt.sh: $missing", missing.isEmpty())
    }

    @Test fun `recipe commands reference real ops`() {
        for (r in Recipes.all) {
            for (cmd in listOfNotNull(r.verify, r.start, r.stop)) assertTrue("${r.id}: ${cmd[0]}", cmd[0] in ops)
            r.installOp?.let { assertTrue("${r.id}: $it", it in ops) }
        }
    }

    @Test fun `recipe ids are unique and dependencies exist`() {
        val ids = Recipes.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (r in Recipes.all) for (d in r.dependsOn) assertTrue("${r.id} -> $d", d in ids)
    }

    @Test fun `recipe packages, repos and job ids pass helper validation`() {
        val nameRule = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$")
        for (r in Recipes.all) {
            (r.packages + r.repos + r.uninstallPackages).forEach { assertTrue("${r.id}: '$it'", pkgRule.matches(it)) }
            assertTrue(r.installJobId, nameRule.matches(r.installJobId))
            assertTrue(r.archs.isNotEmpty())
        }
    }

    @Test fun `daemon recipes have status keys the helper reports`() {
        for (r in Recipes.all.filter { it.isDaemon }) {
            assertNotNull(r.statusKey); assertNotNull(r.stop)
            assertTrue("svc_status must list ${r.statusKey}", script.contains("for s in postgresql redis nginx") && r.statusKey in listOf("postgresql", "redis", "nginx"))
        }
    }

    @Test fun `app name and url rules agree with the helper`() {
        assertTrue(script.contains("""name_ok() { [[ "${'$'}1" =~ ^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$ ]]"""))
        for (good in listOf("main", "a", "Work_2", "x".repeat(40))) assertTrue(good, AppViewModel.NAME.matches(good))
        for (bad in listOf("", "a;b", "-rf", "a b", "../x", "x".repeat(41), "\$(id)")) assertFalse(bad, AppViewModel.NAME.matches(bad))
        for (good in listOf("https://example.com", "http://127.0.0.1:8080/x?y=1", "chrome://extensions", "about:blank")) assertTrue(good, AppViewModel.URL.matches(good))
        for (bad in listOf("javascript:alert(1)", "file:///etc/passwd", "https://a b", "ftp://x")) assertFalse(bad, AppViewModel.URL.matches(bad))
    }

    @Test fun `helper version is declared`() {
        assertNotNull(Regex("DRT_VERSION=(\\d+)").find(script))
    }
}
