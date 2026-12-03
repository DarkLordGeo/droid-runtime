package dev.droidruntime.work

import android.content.Context
import androidx.work.*
import dev.droidruntime.App
import dev.droidruntime.data.AutoJob
import dev.droidruntime.engine.AutomationRunner
import java.util.concurrent.TimeUnit

class JobWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val job = app.store.job(inputData.getString("job") ?: return Result.failure()) ?: return Result.failure()
        if (!job.enabled) return Result.success()
        val rec = AutomationRunner.run(app.bridge, app.store, job, "schedule")
        return if (rec.exitCode == 0) Result.success() else Result.failure()
    }

    companion object {
        private fun name(id: String) = "auto-$id"

        fun sync(context: Context, job: AutoJob) {
            val wm = WorkManager.getInstance(context)
            if (!job.enabled || job.intervalMin <= 0) { wm.cancelUniqueWork(name(job.id)); return }
            val req = PeriodicWorkRequestBuilder<JobWorker>(job.intervalMin.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
                .setInputData(workDataOf("job" to job.id))
                .addTag("automation")
                .addTag("job:${job.id}")
                .build()
            wm.enqueueUniquePeriodicWork(name(job.id), ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancel(context: Context, id: String) = WorkManager.getInstance(context).cancelUniqueWork(name(id))
    }
}
