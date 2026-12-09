package com.brainiac.booklark.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.MainActivity
import kotlinx.coroutines.flow.first

/** Moves the library's books to another place ([LibraryPlaces.moveAll]), with how far it has got in a notification. */
class PlaceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph

    override suspend fun doWork(): Result {
        val to = runCatching { LibraryPlace.valueOf(inputData.getString(TO) ?: "") }.getOrNull() ?: return Result.failure()
        runCatching { setForeground(info(to, 0, 0)) }
        var shown = 0L
        val failed = graph.libraryPlaces.moveAll(graph.library.library.first(), to) { done, total ->
            val now = SystemClock.elapsedRealtime()
            if (now - shown >= 750 || done == total) {
                shown = now
                setProgress(workDataOf(DONE to done, TOTAL to total))
                runCatching { setForeground(info(to, done, total)) }
            }
        }
        val manager = channel()
        if (manager.areNotificationsEnabled()) {
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle(if (failed == 0) "Your books are in ${to.label}" else "Most of your books are in ${to.label}")
                .setContentText(if (failed == 0) "Booklark finds them there" else "$failed couldn't be moved and stay where they were")
                .setContentIntent(open())
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(NOTE + 1, n) }
        }
        return Result.success(workDataOf(FAILED to failed))
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        info(runCatching { LibraryPlace.valueOf(inputData.getString(TO) ?: "") }.getOrDefault(LibraryPlace.INSIDE), 0, 0)

    private fun channel(): NotificationManager {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Moving books", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun info(to: LibraryPlace, done: Int, total: Int): ForegroundInfo {
        channel()
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("Moving your books to ${to.label}")
            .setContentText(if (total > 0) "$done of $total" else "Starting")
            .setProgress(total.coerceAtLeast(1), done, total == 0)
            .setContentIntent(open())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
        // moving the app's own files on the phone: what Android and Play's declaration call data sync
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTE, n)
    }

    private fun open(): PendingIntent = PendingIntent.getActivity(
        applicationContext, NOTE,
        Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val WORK = "library-place"
        const val TO = "to"
        const val DONE = "done"
        const val TOTAL = "total"
        const val FAILED = "failed"
        private const val CHANNEL = "library-place"
        private const val NOTE = 9700
    }
}
