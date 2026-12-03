package dev.droidruntime

import dev.droidruntime.engine.parseProfiles
import dev.droidruntime.engine.parseServices
import dev.droidruntime.termux.ExecResult
import org.junit.Assert.*
import org.junit.Test

class ParsersTest {
    private val status = ExecResult(0, """
        profile|main|running|123|x11|9222|1048576|4336|yes
        profile|bot|crashed|99||9223|0|12|no
        profile|broken|line
        svc|postgresql|running|19491|92160
        svc|redis|stopped||0
        svc|nginx|crashed|5
    """.trimIndent(), "")

    @Test fun `profiles parse all fields`() {
        val p = parseProfiles(status)
        assertEquals(listOf("main", "bot"), p.map { it.name })
        with(p[0]) {
            assertEquals("running", state); assertEquals("123", pid); assertEquals("x11", mode)
            assertEquals("9222", port); assertEquals(1048576L, rssKb); assertEquals(4336L, sizeKb); assertTrue(cdp)
        }
        assertEquals("crashed", p[1].state); assertFalse(p[1].cdp)
    }

    @Test fun `services skip malformed lines`() {
        val s = parseServices(status)
        assertEquals(listOf("postgresql", "redis"), s.map { it.id })
        assertEquals(92160L, s[0].rssKb)
        assertEquals("", s[1].pid)
    }

    @Test fun `empty output parses to empty lists`() {
        assertTrue(parseProfiles(ExecResult(0, "", "")).isEmpty())
        assertTrue(parseServices(ExecResult(0, "", "")).isEmpty())
    }
}
