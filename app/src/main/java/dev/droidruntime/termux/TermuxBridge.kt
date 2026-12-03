package dev.droidruntime.termux

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    /** Non-null when Termux itself failed to run the command (e.g. external apps not allowed). */
    val termuxError: String? = null,
) {
    val ok get() = termuxError == null && exitCode == 0
    /** Best human-readable failure explanation. */
    val message: String
        get() = termuxError ?: stderr.lines().lastOrNull { it.isNotBlank() }?.removePrefix("error: ")
            ?: "exit code $exitCode"
    fun kv(): Map<String, String> = stdout.substringBefore("\n---").lines()
        .mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }
        .toMap()
    fun afterSeparator(): String = stdout.substringAfter("---\n", "")
}

/** The rest of the app talks to Termux only through this interface. */
interface TermuxBridge {
    /** Runs a predefined DroidRuntime helper operation with validated arguments. */
    suspend fun op(name: String, vararg args: String, stdin: String? = null, timeoutMs: Long = 60_000): ExecResult

    /** Writes the helper script into Termux. Content is the app-bundled asset, never user input. */
    suspend fun deployHelper(script: String): ExecResult
}

class RunCommandBridge(private val context: Context) : TermuxBridge {

    override suspend fun op(name: String, vararg args: String, stdin: String?, timeoutMs: Long) =
        execute(TermuxConstants.DRT, arrayOf(name, *args), stdin, "DroidRuntime: $name", timeoutMs)

    override suspend fun deployHelper(script: String) = execute(
        TermuxConstants.BASH,
        arrayOf("-c", "mkdir -p \"\$HOME/.drt/bin\" && cat > \"\$HOME/.drt/bin/drt\" && chmod 700 \"\$HOME/.drt/bin/drt\" && \"\$HOME/.drt/bin/drt\" version"),
        script, "DroidRuntime: deploy helper", 30_000,
    )

    private suspend fun execute(
        path: String, args: Array<String>, stdin: String?, label: String, timeoutMs: Long,
    ): ExecResult {
        val id = nextId.incrementAndGet()
        val deferred = CompletableDeferred<ExecResult>()
        pending[id] = deferred
        try {
            val resultIntent = Intent(context, ResultReceiver::class.java).putExtra(EXTRA_ID, id)
            val pi = PendingIntent.getBroadcast(
                context, id, resultIntent,
                PendingIntent.FLAG_ONE_SHOT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            val intent = Intent(TermuxConstants.ACTION_RUN_COMMAND).apply {
                setClassName(TermuxConstants.TERMUX_PACKAGE, TermuxConstants.RUN_COMMAND_SERVICE)
                putExtra(TermuxConstants.EXTRA_COMMAND_PATH, path)
                putExtra(TermuxConstants.EXTRA_ARGUMENTS, args)
                putExtra(TermuxConstants.EXTRA_WORKDIR, TermuxConstants.HOME)
                putExtra(TermuxConstants.EXTRA_BACKGROUND, true)
                putExtra(TermuxConstants.EXTRA_COMMAND_LABEL, label)
                putExtra(TermuxConstants.EXTRA_PENDING_INTENT, pi)
                if (stdin != null) putExtra(TermuxConstants.EXTRA_STDIN, stdin)
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } catch (e: SecurityException) {
                return ExecResult(-1, "", "", "Permission denied: grant DroidRuntime the \"Run commands in Termux environment\" permission. (${e.message})")
            } catch (e: Exception) {
                return ExecResult(-1, "", "", "Could not reach Termux: ${e.message}")
            }
            return withTimeout(timeoutMs) { deferred.await() }
        } catch (e: TimeoutCancellationException) {
            return ExecResult(-1, "", "", "Timed out after ${timeoutMs / 1000}s waiting for Termux. Open Termux once, check allow-external-apps, and disable battery optimisation for Termux.")
        } finally {
            pending.remove(id)
        }
    }

    class ResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getIntExtra(EXTRA_ID, -1)
            val b: Bundle = intent.getBundleExtra(TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE) ?: Bundle()
            val err = b.getInt(TermuxConstants.RESULT_ERR, -1)
            val errmsg = b.getString(TermuxConstants.RESULT_ERRMSG)
            pending[id]?.complete(
                ExecResult(
                    exitCode = b.getInt(TermuxConstants.RESULT_EXIT_CODE, -1),
                    stdout = b.getString(TermuxConstants.RESULT_STDOUT).orEmpty(),
                    stderr = b.getString(TermuxConstants.RESULT_STDERR).orEmpty(),
                    // err == -1 is Activity.RESULT_OK in Termux's plugin result convention.
                    termuxError = if (err != -1 && !errmsg.isNullOrBlank()) errmsg.trim() else null,
                )
            )
        }
    }

    companion object {
        private const val EXTRA_ID = "drt_exec_id"
        private val nextId = AtomicInteger((System.currentTimeMillis() % 100000).toInt())
        private val pending = ConcurrentHashMap<Int, CompletableDeferred<ExecResult>>()
    }
}
