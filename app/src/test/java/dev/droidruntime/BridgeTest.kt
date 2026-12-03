package dev.droidruntime

import dev.droidruntime.engine.Bridge
import dev.droidruntime.engine.BridgeError
import org.junit.Assert.*
import org.junit.Test

class BridgeTest {
    private val describe = """{"ok":true,"data":{"bridge":1,"name":"GitHub Network Builder","version":"1.1.0","reports":true,"sections":[
      {"title":"GitHub authentication","fields":[{"key":"token","label":"GitHub token","type":"secret","isSet":true,"status":"Signed in as @me"}]},
      {"title":"Automation","fields":[{"key":"dailyLimit","label":"Daily follow limit","type":"number","value":25,"min":1,"max":100},
        {"key":"languages","label":"Languages","type":"list","value":["rust","go"]},
        {"key":"includeStargazers","label":"Include stargazers","type":"bool","value":true},
        {"key":"weird","label":"Unknown","type":"color","value":"#fff"}]}]}}"""

    @Test fun `description parses sections, fields and secret status`() {
        val d = Bridge.parseDescription(Bridge.unwrap(describe))
        assertEquals("GitHub Network Builder", d.name)
        assertTrue(d.reports)
        assertEquals(listOf("GitHub authentication", "Automation"), d.sections.map { it.title })
        val token = d.sections[0].fields.single()
        assertEquals("secret", token.type); assertTrue(token.isSet); assertEquals("Signed in as @me", token.status)
        assertEquals("", token.text) // a secret's value is never shown
        val auto = d.sections[1].fields
        assertEquals(listOf("dailyLimit", "languages", "includeStargazers"), auto.map { it.key }) // unknown type dropped
        assertEquals("25", auto[0].text)
        assertEquals("rust, go", auto[1].text)
    }

    @Test fun `extension errors surface as messages`() {
        val e = assertThrows(BridgeError::class.java) { Bridge.unwrap("""{"ok":false,"error":"That doesn't look like a GitHub token."}""") }
        assertEquals("That doesn't look like a GitHub token.", e.message)
        assertThrows(BridgeError::class.java) { Bridge.unwrap("not json") }
        assertThrows(BridgeError::class.java) { Bridge.parseDescription(org.json.JSONObject("""{"bridge":2}""")) }
    }

    @Test fun `set message converts types and validates ranges`() {
        val fields = Bridge.parseDescription(Bridge.unwrap(describe)).sections.flatMap { it.fields }
        val ok = Bridge.buildSet(fields, mapOf("dailyLimit" to "10", "languages" to "rust, , kotlin", "includeStargazers" to "false", "token" to " ghp_abc ")).getOrThrow()
        assertEquals("drt.set", ok.getString("type"))
        val v = ok.getJSONObject("values")
        assertEquals(10.0, v.getDouble("dailyLimit"), 0.0)
        assertEquals(2, v.getJSONArray("languages").length())
        assertFalse(v.getBoolean("includeStargazers"))
        assertEquals("ghp_abc", v.getString("token"))
        assertTrue(Bridge.buildSet(fields, mapOf("dailyLimit" to "500")).isFailure)
        assertTrue(Bridge.buildSet(fields, mapOf("dailyLimit" to "many")).isFailure)
        // A blank secret means "leave unchanged", not "clear".
        assertFalse(Bridge.buildSet(fields, mapOf("token" to "  ")).getOrThrow().getJSONObject("values").has("token"))
    }

    @Test fun `report list parsing`() {
        val r = Bridge.parseReportList("report|a.json|daily|2026-12-02|1764720000000|12|0|3\nreport|bad\njunk")
        assertEquals(1, r.size)
        assertEquals("daily", r[0].kind); assertEquals(12, r[0].followed); assertEquals(3, r[0].warnings)
    }

    @Test fun `status parses health, activity and safe actions`() {
        val st = Bridge.parseStatus(Bridge.unwrap("""{"ok":true,"data":{"health":"error","headline":"Stopped after an error","detail":"boom","updatedAt":5,"needsNetwork":true,
          "activity":[{"ts":4,"result":"ok","text":"Followed @a"},{"ts":3,"result":"fail","text":"Discovery failed"}],
          "actions":[{"id":"start","label":"Start","primary":true},{"id":"rm -rf","label":"bad"}]}}"""))
        assertEquals("error", st.health); assertEquals("boom", st.detail); assertTrue(st.needsNetwork)
        assertEquals(listOf("ok", "fail"), st.activity.map { it.result })
        assertEquals(listOf("start"), st.actions.map { it.id }) // ids are validated
        assertEquals("idle", Bridge.parseStatus(org.json.JSONObject("""{"health":"weird"}""")).health)
    }
}
