package dev.hermesvoice.platform

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.hermesvoice.app.AppGraphLoader
import dev.hermesvoice.models.ModelDownloadScheduler
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.shared.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Android application, which owns the one [AppGraphLoader] of the process. A background
 * download reaches the app's model manager through it, so the screens see its progress.
 */
interface AppGraphOwner {
    val appGraphLoader: AppGraphLoader
}

/**
 * Model downloads as WorkManager jobs: one unique job per model (`model-<id>`, kept if already
 * queued), on any network or, with Wi‑Fi only, on an unmetered one. WorkManager keeps them
 * across the app being closed or killed and the phone restarting; [ModelDownloadWorker] picks
 * up the partial file each time.
 */
internal class WorkManagerDownloadScheduler(context: Context) : ModelDownloadScheduler {
    private val work = WorkManager.getInstance(context.applicationContext)

    override fun enqueue(ids: List<String>, wifiOnly: Boolean) {
        val network = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        for (id in ids) {
            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setInputData(workDataOf(ModelDownloadWorker.KEY_ID to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .addTag(TAG)
                .build()
            work.enqueueUniqueWork(uniqueName(id), ExistingWorkPolicy.KEEP, request)
        }
    }

    override fun cancel(id: String) {
        work.cancelUniqueWork(uniqueName(id))
    }

    companion object {
        const val TAG = "model-download"
        fun uniqueName(id: String) = "model-$id"
    }
}

/**
 * Downloads one model through the app's own [dev.hermesvoice.models.ModelManager], as a
 * foreground job with a progress notification. When WorkManager stops it (the network went or
 * Wi‑Fi was lost) the partial file is kept and the job runs again later.
 */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val owner = applicationContext as? AppGraphOwner ?: return Result.failure()
        val graph = withContext(Dispatchers.Main) { owner.appGraphLoader.get() }
        val manager = graph.models
        val name = manager.spec(id)?.name ?: id
        runCatching { setForeground(foregroundInfo(name, 0)) }

        try {
            coroutineScope {
                val progress = launch {
                    manager.statuses.collect { all ->
                        val status = all[id] ?: return@collect
                        val percent = (status.progress * 100).toInt()
                        runCatching { setForeground(foregroundInfo(name, percent)) }
                    }
                }
                withContext(Dispatchers.Main) { manager.download(id) }
                progress.cancel()
            }
        } finally {
            if (isStopped) withContext(NonCancellable + Dispatchers.Main) { manager.cancel(id) }
        }

        val status = manager.statuses.value[id]
        return when {
            status?.phase == ModelPhase.installed -> Result.success()
            runAttemptCount < MAX_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(inputData.getString(KEY_ID) ?: "model", 0)

    private fun foregroundInfo(name: String, percent: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Model downloads", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hermes)
            .setContentTitle("Downloading $name")
            .setContentText("$percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY_ID = "model_id"
        private const val CHANNEL = "model_downloads"
        private const val NOTIFICATION_ID = 4210
        private const val MAX_ATTEMPTS = 5
    }
}
