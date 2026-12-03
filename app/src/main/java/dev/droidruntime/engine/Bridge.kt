package dev.droidruntime.engine

import org.json.JSONArray
import org.json.JSONObject

/*
 * DroidRuntime extension bridge (version 1). An extension opts in by defining
 * globalThis.droidRuntimeBridge(message) in its service worker and answering:
 *   drt.describe -> { bridge: 1, name, version, sections: [{ title, fields: [BridgeField] }], reports }
 *   drt.set { values } -> { message, description }
 *   drt.report / drt.reports -> report objects with at least id, kind, period.label, totals
 * Secrets are write-only: describe reports isSet/status, never the value.
 */

data class BridgeField(
    val key: String, val label: String, val type: String, val value: Any?,
    val min: Double?, val max: Double?, val help: String?, val status: String?, val isSet: Boolean,
) {
    /** Current value as text for an editor. */
    val text: String get() = when (value) {
        null, JSONObject.NULL -> ""
        is JSONArray -> List(value.length()) { value.get(it).toString() }.joinToString(", ")
        is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
        else -> value.toString()
    }
}

data class BridgeSection(val title: String, val fields: List<BridgeField>)
data class BridgeDescription(val name: String, val version: String, val sections: List<BridgeSection>, val reports: Boolean,
                             val status: Boolean = false)

data class BridgeActivity(val ts: Long, val result: String, val text: String)
data class BridgeAction(val id: String, val label: String, val primary: Boolean)

/** Health reported by the extension itself (`drt.status`). */
data class BridgeStatus(
    val health: String, val headline: String, val detail: String?, val updatedAt: Long, val needsNetwork: Boolean,
    val activity: List<BridgeActivity>, val actions: List<BridgeAction>,
)

data class ReportSummary(val file: String, val kind: String, val label: String, val generatedAt: Long,
                         val followed: Int, val errors: Int, val warnings: Int)

class BridgeError(message: String) : Exception(message)

object Bridge {
    /** Unwraps `{ ok, data, error }` from the extension, throwing its error message. */
    fun unwrap(json: String): Any? {
        val o = runCatching { JSONObject(json.trim()) }.getOrElse { throw BridgeError("Unexpected reply from the extension") }
        if (!o.optBoolean("ok")) throw BridgeError(o.optString("error").ifBlank { "The extension reported an error" })
        return o.opt("data")
    }

    fun parseDescription(data: Any?): BridgeDescription {
        val o = data as? JSONObject ?: throw BridgeError("The extension didn't describe its settings")
        if (o.optInt("bridge") != 1) throw BridgeError("Unsupported bridge version ${o.opt("bridge")}")
        val sections = o.optJSONArray("sections") ?: JSONArray()
        return BridgeDescription(
            o.optString("name"), o.optString("version"),
            List(sections.length()) { i ->
                val s = sections.getJSONObject(i)
                val fields = s.optJSONArray("fields") ?: JSONArray()
                BridgeSection(s.optString("title"), List(fields.length()) { j -> field(fields.getJSONObject(j)) }
                    .filter { it.type in setOf("secret", "number", "text", "list", "bool") })
            },
            o.optBoolean("reports"),
            o.optBoolean("status"),
        )
    }

    private fun field(f: JSONObject) = BridgeField(
        f.getString("key"), f.optString("label", f.getString("key")), f.optString("type"),
        f.opt("value"), f.optDouble("min").takeUnless { it.isNaN() }, f.optDouble("max").takeUnless { it.isNaN() },
        f.optString("help").ifBlank { null }, f.optString("status").ifBlank { null }, f.optBoolean("isSet"),
    )

    /**
     * Builds the `drt.set` message from edited text values, converting each to its declared
     * type and rejecting values outside the declared range. Returns an error message or the JSON.
     */
    fun buildSet(fields: List<BridgeField>, edits: Map<String, String>): Result<JSONObject> {
        val values = JSONObject()
        for ((key, raw) in edits) {
            val f = fields.firstOrNull { it.key == key } ?: continue
            when (f.type) {
                "number" -> {
                    val n = raw.trim().toDoubleOrNull() ?: return Result.failure(BridgeError("${f.label}: enter a number"))
                    if (f.min != null && n < f.min || f.max != null && n > f.max)
                        return Result.failure(BridgeError("${f.label}: must be between ${f.min?.let(::fmt)} and ${f.max?.let(::fmt)}"))
                    values.put(key, n)
                }
                "bool" -> values.put(key, raw == "true")
                "list" -> values.put(key, JSONArray(raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }))
                "secret" -> if (raw.isNotBlank()) values.put(key, raw.trim())
                else -> values.put(key, raw)
            }
        }
        return Result.success(JSONObject().put("type", "drt.set").put("values", values))
    }

    private fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()

    fun parseStatus(data: Any?): BridgeStatus {
        val o = data as? JSONObject ?: throw BridgeError("The extension didn't report its status")
        val act = o.optJSONArray("activity") ?: JSONArray()
        val acts = o.optJSONArray("actions") ?: JSONArray()
        return BridgeStatus(
            o.optString("health").takeIf { it in setOf("ok", "warning", "error", "idle") } ?: "idle",
            o.optString("headline"), o.optString("detail").ifBlank { null }.takeUnless { o.isNull("detail") },
            o.optLong("updatedAt"), o.optBoolean("needsNetwork"),
            List(act.length()) { act.getJSONObject(it).let { a -> BridgeActivity(a.optLong("ts"), a.optString("result"), a.optString("text")) } },
            List(acts.length()) { acts.getJSONObject(it).let { a -> BridgeAction(a.getString("id"), a.optString("label", a.getString("id")), a.optBoolean("primary")) } }
                .filter { Regex("^[a-z][a-z0-9_-]{0,30}$").matches(it.id) },
        )
    }

    fun parseReportList(stdout: String): List<ReportSummary> = stdout.lines().filter { it.startsWith("report|") }.mapNotNull {
        val f = it.split('|')
        if (f.size < 8) null else ReportSummary(f[1], f[2], f[3], f[4].toLongOrNull() ?: 0,
            f[5].toIntOrNull() ?: 0, f[6].toIntOrNull() ?: 0, f[7].toIntOrNull() ?: 0)
    }
}
