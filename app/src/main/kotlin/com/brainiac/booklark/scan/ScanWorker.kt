package com.brainiac.booklark.scan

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
import com.brainiac.booklark.speech.VoiceModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * Makes a scan into a book in the background ([ScanMaker]), shown in the notification: first downloading what
 * recognises its language's text when that isn't here yet. When it can't be made, the scan is kept, to be opened
 * again from the library.
 */
class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph
    private val title = inputData.getString(TITLE).orEmpty()
    private val note = NOTE + (id.hashCode() and 0xFFF)
    /** The book's title, once it is known (typed in, or suggested by its first page). */
    private var named = title.trim()
    private var adding = false

    override suspend fun doWork(): Result {
        val scans = graph.scans
        val dir = File(scans.store.root, inputData.getString(DIR) ?: return Result.failure())
        val session = scans.store.load(dir) ?: return failed("The scan is gone", dir)
        adding = session.book != null
        foreground(info(WAITING, 0, 0))
        setProgress(workDataOf(PHASE to WAITING, TITLE to named, BOOK to (session.book ?: -1L)))
        val missing = scans.missing(session)
        if (missing.isNotEmpty()) {
            val wifi = inputData.getBoolean(WIFI, true)
            setProgress(workDataOf(PHASE to DOWNLOADING, TITLE to named, BOOK to (session.book ?: -1L)))
            foreground(info(DOWNLOADING, 0, 0))
            for (p in missing) scans.models.download(p, wifi)
            val states = combine(missing.map { scans.models.state(it) }) { it.toList() }
                .first { s -> s.all { it is VoiceModels.State.Ready } || s.any { it is VoiceModels.State.Failed } }
            states.filterIsInstance<VoiceModels.State.Failed>().firstOrNull()?.let {
                return failed("Text recognition couldn't be downloaded: ${it.message}", dir)
            }
        }
        var shown = 0L
        return try {
            val id = graph.scanMaker.make(dir, title) { p ->
                named = p.title.ifBlank { named }
                setProgress(workDataOf(PHASE to p.phase, PAGE to p.page, PAGES to p.pages, TITLE to named, BOOK to (session.book ?: -1L)))
                val now = SystemClock.elapsedRealtime()
                if (now - shown >= 700) {
                    shown = now
                    if (inForeground) setForegroundAsync(info(p.phase, p.page, p.pages))
                }
            }
            done(id, named, adding)
            Result.success(workDataOf(BOOK to id))
        } catch (e: CancellationException) {
            keep(dir)
            throw e
        } catch (e: ScanMaker.ScanException) {
            failed(e.message ?: "The scan couldn't be made into a book", dir)
        } catch (e: Exception) {
            failed("The scan couldn't be made into a book: ${e.message ?: e.javaClass.simpleName}", dir)
        }
    }

    /** A scan that couldn't be made goes back to being the one being scanned, so it can be tried again. */
    private fun keep(dir: File) {
        val store = graph.scans.store
        if (dir.name.startsWith("making-") && !store.draft.exists()) dir.renameTo(store.draft)
    }

    private fun failed(message: String, dir: File): Result {
        keep(dir)
        val manager = channel()
        if (manager.areNotificationsEnabled()) {
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle(if (adding) "The pages couldn't be added to ${quoted(named)}" else "${named.ifBlank { "The scan" }.let(::quoted)} couldn't be made into a book")
                .setContentText("$message. The pages are kept: scan pages again to go on.")
                .setStyle(NotificationCompat.BigTextStyle().bigText("$message. The pages are kept: scan pages again to go on."))
                .setContentIntent(open(null))
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(note + 1, n) }
        }
        return Result.failure(workDataOf(MESSAGE to message))
    }

    private var inForeground = false

    private suspend fun foreground(info: ForegroundInfo) {
        inForeground = try {
            setForeground(info)
            true
        } catch (e: IllegalStateException) {
            false
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(WAITING, 0, 0)

    private fun channel(): NotificationManager {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Scanning", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun info(phase: String, page: Int, pages: Int): ForegroundInfo {
        channel()
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(heading(named, adding))
            .setContentText(phaseText(phase, page, pages))
            .setProgress(pages.coerceAtLeast(1), page, pages == 0)
            .setContentIntent(open(null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(note, n, type) else ForegroundInfo(note, n)
    }

    /** Says the book is in the library; a tap opens it. */
    private fun done(book: Long, title: String, added: Boolean) {
        val manager = channel()
        if (!manager.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(if (added) "${quoted(title)} has its new pages" else "${quoted(title)} is in the library")
            .setContentText("Tap to read it")
            .setContentIntent(open(book))
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(note + 1, n) }
    }

    private fun open(book: Long?): PendingIntent = PendingIntent.getActivity(
        applicationContext, OPEN + (book?.toInt() ?: 0),
        Intent(applicationContext, MainActivity::class.java).apply {
            book?.let { putExtra(MainActivity.EXTRA_BOOK, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val DIR = "dir"
        const val TITLE = "title"
        const val WIFI = "wifi"
        const val PHASE = "phase"
        const val PAGE = "page"
        const val PAGES = "pages"
        const val BOOK = "book"
        const val MESSAGE = "message"
        const val WAITING = "waiting"
        const val DOWNLOADING = "downloading"
        private const val CHANNEL = "scanning"
        private const val NOTE = 7600
        private const val OPEN = 7599

        /** What is being made from a scan: the book called [title] (blank: not known yet), or pages [adding] to it. */
        fun heading(title: String, adding: Boolean): String = when {
            adding -> "Adding pages to ${quoted(title)}"
            title.isBlank() -> "Making a book from the scan"
            else -> "Making ${quoted(title)}"
        }

        private fun quoted(title: String) = if (title.isBlank() || title == "The scan") title else "“$title”"

        /** What making a book from a scan is doing, in a few words. */
        fun phaseText(phase: String, page: Int, pages: Int): String = when (phase) {
            DOWNLOADING -> "Downloading text recognition"
            ScanMaker.MAKING -> "Straightening page $page of $pages"
            ScanMaker.READING -> "Reading page $page of $pages"
            ScanMaker.WRITING -> "Putting the book together"
            else -> "Starting"
        }
    }
}
