package dev.droidruntime

import dev.droidruntime.termux.ExecResult
import org.junit.Assert.*
import org.junit.Test

class ExecResultTest {
    private val info = ExecResult(0, "drt=16\narch=aarch64\nself=12\n---\nproc|1|200|bash -l\nproc|2|9|a=b\n", "")

    @Test fun `kv reads only the header before the separator`() {
        val kv = info.kv()
        assertEquals("16", kv["drt"])
        assertEquals("aarch64", kv["arch"])
        assertFalse("key from body leaked into header", kv.containsKey("proc|2|9|a"))
    }

    @Test fun `kv keeps values containing equals signs`() {
        assertEquals("a=b", ExecResult(0, "k=a=b\n", "").kv()["k"])
    }

    @Test fun `afterSeparator returns the body`() {
        assertTrue(info.afterSeparator().startsWith("proc|1|200|bash -l"))
        assertEquals("", ExecResult(0, "no separator", "").afterSeparator())
    }

    @Test fun `ok requires exit 0 and no Termux error`() {
        assertTrue(ExecResult(0, "", "").ok)
        assertFalse(ExecResult(1, "", "").ok)
        assertFalse(ExecResult(0, "", "", termuxError = "allow-external-apps").ok)
    }

    @Test fun `message prefers Termux error, then last stderr line without prefix`() {
        assertEquals("x", ExecResult(0, "", "boom", termuxError = "x").message)
        assertEquals("invalid name: 'a;b'", ExecResult(2, "", "warn\nerror: invalid name: 'a;b'\n").message)
        assertEquals("exit code 7", ExecResult(7, "", "").message)
    }
}
