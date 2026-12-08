package com.brainiac.booklark.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.brainiac.booklark.BooklarkApp
import java.io.File

/** Puts a downloaded build of Booklark over this one, through Android's package installer. */
object Installer {
    const val CHANNEL = "updates"
    private const val VERSION = "version"
    private const val ASK = 0x5EED

    fun install(context: Context, apk: File, version: String) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // from Android 12, an app that installed itself may update itself without asking
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("booklark.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                    session.fsync(out)
                }
                val done = Intent(context, InstallReceiver::class.java).setPackage(context.packageName).putExtra(VERSION, version)
                // mutable: the installer adds what happened to it
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, done, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Android's question before installing: shown at once when Booklark is on screen, else as a notification. */
    internal fun ask(context: Context, question: Intent, version: String?, onScreen: Boolean) {
        question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (onScreen && runCatching { context.startActivity(question) }.isSuccess) return
        val manager = channel(context)
        val tap = PendingIntent.getActivity(context, ASK, question, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Booklark ${version ?: ""} is ready to install".replace("  ", " "))
            .setContentText("Tap to install it")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(ASK, n) }
    }

    fun channel(context: Context): NotificationManager {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        return manager
    }

    internal fun version(intent: Intent): String? = intent.getStringExtra(VERSION)
}

/** Hears from Android's package installer how an update went. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? BooklarkApp ?: return
        val updates = app.graph.updates
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                Installer.ask(context, question, Installer.version(intent), app.shown > 0)
                // Android shows its question; if it is turned down nothing more is heard, so it can be asked again
                updates.asked()
            }
            PackageInstaller.STATUS_SUCCESS -> updates.installed(true, null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.asked()
            else -> {
                Log.w("Installer", "the update wasn't installed: $status $message")
                updates.installed(false, message ?: "status $status")
            }
        }
    }
}
