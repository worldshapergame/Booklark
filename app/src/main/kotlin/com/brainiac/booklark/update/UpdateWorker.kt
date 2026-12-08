package com.brainiac.booklark.update

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build as Android
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.brainiac.booklark.BooklarkApp

/**
 * Every few hours: looks for a newer build on GitHub, downloads it (in a notification, so it isn't cut short), and
 * installs it if Booklark isn't in use; else it is installed once Booklark is left.
 */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val updates = (applicationContext as BooklarkApp).graph.updates
        if (!updates.enabled || !updates.hasToken.value || !updates.auto.value) return Result.success()
        updates.check(Updates.Download.ALLOWED) { build ->
            runCatching { setForeground(info("Downloading Booklark ${build.versionName}")) }
        }
        updates.installIfIdle()
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info("Looking for a new version of Booklark")

    private fun info(text: String): ForegroundInfo {
        Installer.channel(applicationContext)
        val n = NotificationCompat.Builder(applicationContext, Installer.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(text)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Android.VERSION.SDK_INT >= 29) ForegroundInfo(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTE, n)
    }

    private companion object {
        const val NOTE = 0x5EEE
    }
}
