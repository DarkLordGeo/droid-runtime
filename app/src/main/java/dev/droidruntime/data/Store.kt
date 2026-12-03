package dev.droidruntime.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

data class BrowserProfile(
    val name: String,
    val port: Int,
    val visible: Boolean = false,
    val extensions: List<String> = emptyList(),
    val startUrl: String = "",
    /** Epoch millis of the last successful start, 0 if never started from this app. */
    val lastStartedAt: Long = 0,
)

enum class JobType { Script, Playwright }

data class AutoJob(
    val id: String,
    val name: String,
    val type: JobType,
    val content: String,
    val profile: String = "",
    /** 0 = manual only; otherwise repeat interval in minutes (WorkManager minimum is 15). */
    val intervalMin: Int = 0,
    val enabled: Boolean = true,
)

/** Result of an in-app extension check (see `drt ext-check`). */
data class ExtensionCheck(
    val extension: String,
    val profile: String,
    val checkedAt: Long,
    val passed: Boolean,
    val summary: String,
    val details: String,
)

data class RunRecord(
    val jobId: String,
    val jobName: String,
    val startedAt: Long,
    val endedAt: Long,
    val exitCode: Int?,
    val output: String,
    val trigger: String,
)

private val Context.ds by preferencesDataStore("droidruntime")

class Store(private val context: Context) {
    private val kProfiles = stringPreferencesKey("profiles")
    private val kJobs = stringPreferencesKey("jobs")
    private val kHistory = stringPreferencesKey("history")
    private val kChecks = stringPreferencesKey("ext_checks")

    val profiles: Flow<List<BrowserProfile>> = context.ds.data.map { p -> parse(p[kProfiles]) { it.toProfile() } }
    val jobs: Flow<List<AutoJob>> = context.ds.data.map { p -> parse(p[kJobs]) { it.toJob() } }
    val history: Flow<List<RunRecord>> = context.ds.data.map { p -> parse(p[kHistory]) { it.toRun() } }
    val checks: Flow<List<ExtensionCheck>> = context.ds.data.map { p -> parse(p[kChecks]) { it.toCheck() } }

    suspend fun updateProfiles(f: (List<BrowserProfile>) -> List<BrowserProfile>) = context.ds.edit { p ->
        p[kProfiles] = JSONArray(f(parse(p[kProfiles]) { it.toProfile() }).map { it.json() }).toString()
    }
    suspend fun updateJobs(f: (List<AutoJob>) -> List<AutoJob>) = context.ds.edit { p ->
        p[kJobs] = JSONArray(f(parse(p[kJobs]) { it.toJob() }).map { it.json() }).toString()
    }
    suspend fun addRun(r: RunRecord) = context.ds.edit { p ->
        val list = listOf(r) + parse(p[kHistory]) { it.toRun() }
        p[kHistory] = JSONArray(list.take(60).map { it.json() }).toString()
    }
    /** Keeps the latest check per extension/profile pair. */
    suspend fun addCheck(c: ExtensionCheck) = context.ds.edit { p ->
        val list = listOf(c) + parse(p[kChecks]) { it.toCheck() }.filterNot { it.extension == c.extension && it.profile == c.profile }
        p[kChecks] = JSONArray(list.take(100).map { it.json() }).toString()
    }
    suspend fun job(id: String) = jobs.first().firstOrNull { it.id == id }
    suspend fun profile(name: String) = profiles.first().firstOrNull { it.name == name }

    private fun <T> parse(s: String?, f: (JSONObject) -> T): List<T> = runCatching {
        val a = JSONArray(s ?: "[]"); List(a.length()) { f(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun BrowserProfile.json() = JSONObject().put("name", name).put("port", port).put("visible", visible)
        .put("extensions", JSONArray(extensions)).put("startUrl", startUrl).put("lastStartedAt", lastStartedAt)
    private fun JSONObject.toProfile() = BrowserProfile(
        getString("name"), getInt("port"), optBoolean("visible"),
        optJSONArray("extensions")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
        optString("startUrl"), optLong("lastStartedAt"),
    )
    private fun AutoJob.json() = JSONObject().put("id", id).put("name", name).put("type", type.name).put("content", content)
        .put("profile", profile).put("intervalMin", intervalMin).put("enabled", enabled)
    private fun JSONObject.toJob() = AutoJob(getString("id"), getString("name"), JobType.valueOf(getString("type")),
        getString("content"), optString("profile"), optInt("intervalMin"), optBoolean("enabled", true))
    private fun ExtensionCheck.json() = JSONObject().put("extension", extension).put("profile", profile).put("checkedAt", checkedAt)
        .put("passed", passed).put("summary", summary).put("details", details)
    private fun JSONObject.toCheck() = ExtensionCheck(getString("extension"), getString("profile"), getLong("checkedAt"),
        getBoolean("passed"), optString("summary"), optString("details"))
    private fun RunRecord.json() = JSONObject().put("jobId", jobId).put("jobName", jobName).put("startedAt", startedAt)
        .put("endedAt", endedAt).put("exitCode", exitCode ?: JSONObject.NULL).put("output", output).put("trigger", trigger)
    private fun JSONObject.toRun() = RunRecord(getString("jobId"), getString("jobName"), getLong("startedAt"),
        getLong("endedAt"), if (isNull("exitCode")) null else getInt("exitCode"), optString("output"), optString("trigger"))
}
