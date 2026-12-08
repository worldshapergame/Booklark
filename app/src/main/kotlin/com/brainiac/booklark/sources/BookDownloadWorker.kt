package com.brainiac.booklark.sources

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.sources.BookLinks
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Downloads a book from a catalogue (or a web page) into the library, with its progress in a notification that can
 * stop it. A download cut off goes on from where it got to when tried again. The book's author and language are
 * taken from the catalogue where the file itself doesn't say.
 */
class BookDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph
    private val title = inputData.getString(TITLE) ?: "Book"

    override suspend fun doWork(): Result {
        val url = inputData.getString(URL) ?: return Result.failure()
        val format = inputData.getString(FORMAT)?.let { f -> runCatching { BookFormat.valueOf(f) }.getOrNull() }
        val folder = inputData.getLong(FOLDER, -1).takeIf { it >= 0 }
        val authors = inputData.getString(AUTHORS)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        val language = inputData.getString(LANGUAGE)
        val headers = inputData.getStringArray(HEADERS)?.toList().orEmpty().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
        val login = graph.catalogs.get(inputData.getString(CATALOG))?.let { graph.catalogs.login(it) }
        val cookies = if (inputData.getBoolean(BROWSER, false)) WebCookies.browser() else null
        val part = File(applicationContext.cacheDir, "downloads/$id.part")
        setProgress(workDataOf(TITLE to title))
        foreground(info(0, -1))
        var shown = 0L
        val got = try {
            BookDownloader(graph.catalogs.client).fetch(url, part, headers, login, cookies) { done, total ->
                val now = SystemClock.elapsedRealtime()
                if (now - shown >= 750 || done == total) {
                    shown = now
                    setProgressAsync(workDataOf(TITLE to title, DONE to done, TOTAL to total))
                    if (inForeground) setForegroundAsync(info(done, total))
                }
            }
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: BookDownloader.Refused) {
            if (!e.lasting && runAttemptCount < TRIES) return Result.retry()
            part.delete()
            return Result.failure(workDataOf(TITLE to title, MESSAGE to e.message))
        }
        val kind = format ?: BookLinks.formatOf(got.type, got.url)
        val name = BookLinks.fileName(got.url, kind, got.disposition, title)
        val book = try {
            DownloadedBooks.add(graph.importer, graph.library, part, name, title, authors, language, folder)
        } catch (e: BookDownloader.Refused) {
            return Result.failure(workDataOf(TITLE to title, MESSAGE to e.message))
        } finally {
            part.delete()
        }
        return Result.success(workDataOf(TITLE to title, BOOK to book))
    }

    private var inForeground = false

    /** Shows the download in a notification, which keeps it going (Android may refuse while the app isn't in use). */
    private suspend fun foreground(info: ForegroundInfo) {
        inForeground = try { setForeground(info); true } catch (e: IllegalStateException) { false }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(0, -1)

    private fun info(done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Book downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $title")
            .setContentText(if (total > 0) "${size(done)} of ${size(total)}" else if (done > 0) size(done) else "Starting")
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTE + (id.hashCode() and 0xff), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTE + (id.hashCode() and 0xff), n)
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(applicationContext, bytes)

    companion object {
        const val URL = "url"
        const val TITLE = "title"
        const val AUTHORS = "authors"
        const val LANGUAGE = "language"
        const val FORMAT = "format"
        const val FOLDER = "folder"
        const val CATALOG = "catalog"
        const val HEADERS = "headers"
        const val BROWSER = "browser"
        const val DONE = "done"
        const val TOTAL = "total"
        const val BOOK = "book"
        const val MESSAGE = "message"
        private const val CHANNEL = "book-downloads"
        private const val NOTE = 7400
        private const val TRIES = 5

        fun input(r: DownloadRequest): Data = workDataOf(
            URL to r.url, TITLE to r.title, AUTHORS to r.authors.joinToString("\n"), LANGUAGE to r.language,
            FORMAT to r.format?.name, FOLDER to (r.folder ?: -1L), CATALOG to r.catalog,
            HEADERS to r.headers.flatMap { listOf(it.key, it.value) }.toTypedArray(), BROWSER to r.browser,
        )
    }
}
