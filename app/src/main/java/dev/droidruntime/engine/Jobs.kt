package dev.droidruntime.engine

import dev.droidruntime.data.AutoJob
import dev.droidruntime.data.JobType
import dev.droidruntime.data.RunRecord
import dev.droidruntime.data.Store
import dev.droidruntime.termux.ExecResult
import dev.droidruntime.termux.TermuxBridge
import kotlinx.coroutines.delay

data class JobState(val state: String, val exit: Int?, val log: String, val pid: String) {
    val running get() = state == "running"
}

suspend fun TermuxBridge.jobStatus(id: String, bytes: Int = 12000): JobState? {
    val r = op("job-status", id, bytes.toString(), timeoutMs = 20_000)
    if (!r.ok) return null
    val kv = r.kv()
    return JobState(kv["state"] ?: "none", kv["exit"]?.toIntOrNull(), r.afterSeparator(), kv["pid"].orEmpty())
}

/** Polls a detached helper job until it finishes. */
suspend fun TermuxBridge.awaitJob(
    id: String, timeoutMs: Long, intervalMs: Long = 1500, onUpdate: suspend (JobState) -> Unit = {},
): JobState {
    val deadline = System.currentTimeMillis() + timeoutMs
    var last: JobState? = null
    while (System.currentTimeMillis() < deadline) {
        val s = jobStatus(id)
        if (s != null) { last = s; onUpdate(s); if (!s.running) return s }
        delay(intervalMs)
    }
    return (last ?: JobState("timeout", null, "", "")).copy(state = "timeout")
}

/** Parses `browser-status` output. */
data class ProfileRuntime(val name: String, val state: String, val pid: String, val mode: String, val port: String,
                          val rssKb: Long, val sizeKb: Long, val cdp: Boolean)

fun parseProfiles(r: ExecResult) = r.stdout.lines().filter { it.startsWith("profile|") }.mapNotNull {
    val f = it.split('|')
    if (f.size < 9) return@mapNotNull null
    ProfileRuntime(f[1], f[2], f[3], f[4], f[5], f[6].toLongOrNull() ?: 0, f[7].toLongOrNull() ?: 0, f[8] == "yes")
}

data class ServiceRuntime(val id: String, val state: String, val pid: String, val rssKb: Long)

/** Parses `svc-status` lines: svc|id|state|pid|rss_kb */
fun parseServices(r: ExecResult) = r.stdout.lines().filter { it.startsWith("svc|") }.mapNotNull {
    val f = it.split('|'); if (f.size < 5) null else ServiceRuntime(f[1], f[2], f[3], f[4].toLongOrNull() ?: 0)
}

/** Shared by the UI and the WorkManager worker. */
object AutomationRunner {
    const val TIMEOUT_MS = 9 * 60_000L

    suspend fun run(bridge: TermuxBridge, store: Store, job: AutoJob, trigger: String,
                    onUpdate: suspend (JobState) -> Unit = {}): RunRecord {
        val started = System.currentTimeMillis()
        val jobId = "auto-${job.id}"
        fun fail(msg: String) = RunRecord(job.id, job.name, started, System.currentTimeMillis(), null, msg, trigger)
        val startResult = when (job.type) {
            JobType.Script -> bridge.op("job-start", jobId, stdin = job.content)
            JobType.Playwright -> {
                val profile = store.profile(job.profile) ?: return fail("Profile '${job.profile}' no longer exists").also { store.addRun(it) }
                val running = parseProfiles(bridge.op("browser-status")).firstOrNull { it.name == profile.name }?.state == "running"
                if (!running) {
                    val s = bridge.op("browser-start", profile.name, "headless", profile.port.toString(),
                        profile.extensions.joinToString(",").ifEmpty { "-" }, "-", timeoutMs = 45_000)
                    if (!s.ok) return fail("Could not start profile: ${s.message}\n${s.stdout}").also { store.addRun(it) }
                }
                bridge.op("pw-run", jobId, profile.port.toString(), stdin = job.content)
            }
        }
        if (!startResult.ok) return fail("Could not start job: ${startResult.message}").also { store.addRun(it) }
        val s = bridge.awaitJob(jobId, TIMEOUT_MS, onUpdate = onUpdate)
        if (s.state == "timeout") bridge.op("job-stop", jobId)
        val rec = RunRecord(job.id, job.name, started, System.currentTimeMillis(),
            if (s.state == "done") s.exit else null,
            s.log.takeLast(8000) + if (s.state != "done") "\n[DroidRuntime] job state: ${s.state}" else "", trigger)
        store.addRun(rec)
        return rec
    }
}
