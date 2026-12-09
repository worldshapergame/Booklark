package com.brainiac.booklark.speech

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.voices.ModelDownloadException
import com.brainiac.booklark.voices.ModelPack
import kotlinx.coroutines.CancellationException

/**
 * Downloads a voice model ([VoiceModels.download]) with its progress in a notification, which has a button to stop it.
 * A download that stops for want of a connection is tried again later and goes on from where it got to. Once it is
 * all there, how fast it speaks on this phone is measured.
 */
class ModelWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph

    override suspend fun doWork(): Result {
        val models = graph.models
        val pack = models.pack(inputData.getString(PACK))
            ?: return Result.failure(workDataOf(MESSAGE to "This model isn't one Booklark knows how to download"))
        val dir = models.dir(pack)
        val have = models.downloader.present(pack, dir)
        // room for what is still to come, and some to spare
        models.root.mkdirs()
        val free = models.root.usableSpace
        // (what is fetched packed needs room for itself too while it is unpacked)
        val need = (pack.size - have).coerceAtLeast(0) + (pack.files.filter { it.gzip > 0 }.maxOfOrNull { it.gzip } ?: 0)
        if (!models.installed(pack) && free < need + SPARE) {
            return Result.failure(workDataOf(MESSAGE to "Not enough space: ${pack.name} needs ${size(need + SPARE)} free, and the phone has ${size(free)}"))
        }
        foreground(info(pack, have, pack.download))
        var shown = 0L
        try {
            models.downloader.fetch(pack, dir) { done, total ->
                val now = SystemClock.elapsedRealtime()
                if (now - shown >= 750 || done == total) {
                    shown = now
                    setProgressAsync(workDataOf(PHASE to FETCHING, DONE to done, TOTAL to total))
                    if (inForeground) setForegroundAsync(info(pack, done, total))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelDownloadException) {
            return if (!e.lasting && runAttemptCount < TRIES) Result.retry() else Result.failure(workDataOf(MESSAGE to e.message))
        }
        models.changed(pack)
        if (!models.speaks(pack)) return Result.success()
        // how fast it is here, so it is used only where it keeps up with the listener
        setProgress(workDataOf(PHASE to TIMING))
        if (inForeground) foreground(info(pack, pack.download, pack.download, timing = true))
        runCatching { graph.time(pack) }
        return Result.success()
    }

    private var inForeground = false

    /**
     * Shows the download in a notification, which keeps it going. Android 12 and later may refuse when the app isn't
     * in use (a retry after the connection came back): then it goes on without, for as long as Android lets it, and
     * picks up from there next time.
     */
    private suspend fun foreground(info: ForegroundInfo) {
        inForeground = try {
            setForeground(info)
            true
        } catch (e: IllegalStateException) {
            false
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val pack = graph.models.pack(inputData.getString(PACK))
        return info(pack, 0, pack?.size ?: 0)
    }

    private fun info(pack: ModelPack?, done: Long, total: Long, timing: Boolean = false): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Voice and model downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val name = pack?.name ?: "Voices"
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (timing) "Trying $name on this phone" else "Downloading $name")
            .setContentText(if (timing) "Measuring how fast it speaks here" else "${size(done)} of ${size(total)}")
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, timing || total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .apply {
                if (!timing) addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            }
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTE, n)
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(applicationContext, bytes)

    companion object {
        const val PACK = "pack"
        const val PHASE = "phase"
        const val FETCHING = "fetching"
        const val TIMING = "timing"
        const val DONE = "done"
        const val TOTAL = "total"
        const val MESSAGE = "message"
        private const val CHANNEL = "models"
        private const val NOTE = 7301
        private const val TRIES = 6
        private const val SPARE = 50L shl 20
    }
}
