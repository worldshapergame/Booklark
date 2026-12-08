package com.brainiac.booklark.enhance

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.MainActivity
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.enhance.Enhancement.Copy
import com.brainiac.booklark.enhance.Enhancement.Phase
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.vision.Upscaler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Makes a copy of a book with all its pictures enhanced, in the background with a notification: a PDF with its
 * pictures replaced (its text, links and contents as they were), or a comic as a CBZ of its pages. The pictures
 * enhanced while reading are used as they are. The copy is saved where audiobooks go (Downloads, or the folder chosen)
 * and added to the library beside the book.
 */
class EnhanceCopyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph
    private val enhancement get() = graph.enhancement
    private val bookId = inputData.getLong(BOOK, -1)
    private val kind = runCatching { Upscaler.Kind.valueOf(inputData.getString(KIND).orEmpty()) }.getOrDefault(Upscaler.Kind.FAITHFUL)
    private val note = NOTE + (bookId.toInt() and 0xFFF)
    private var title = ""
    private var format = CopyPlan.Kind.PDF
    private var shown = 0L
    private var lastPhase: Phase? = null

    private class CopyException(message: String) : Exception(message)

    override suspend fun doWork(): Result {
        val book = graph.library.book(bookId) ?: return Result.failure()
        title = book.title
        var made: File? = null
        val mu = runCatching { MuBook.open(graph.storage, book) }.getOrElse { return failed(book, "The book couldn't be opened") }
        val pictures = enhancement.open(book, mu, kind)
        return try {
            format = enhancement.copyKind(book, mu) ?: throw CopyException("Copies can be made of PDFs, scans and comics")
            report(Phase.WAITING)
            foreground(info(Phase.ENHANCING, 0f))
            val maker = CopyMaker(mu, pictures, graph.storage.scratch)
            val copy = maker.make(format, graph.storage.book(book.openName)) { share -> report(Phase.ENHANCING, share) }
            made = copy.file
            if (maker.skipped > 0) Log.w(Enhancement.TAG, "${maker.skipped} pages kept as they were in the copy of ${book.id}")
            report(Phase.SAVING)
            foreground(info(Phase.SAVING, 1f))
            val named = CopyPlan.copyTitle(book.title)
            val name = ScanMaker.fileName(named) + "." + copy.file.extension
            val saved = graph.audiobooks.place.save(copy.file, name)
            val id = graph.importer.importFile(copy.file, name, book.folderId)
                ?: if (saved == null) throw CopyException("The copy couldn't be saved") else null
            if (id != null) {
                book.language?.let { graph.library.setLanguage(id, it) }
                graph.library.book(id)?.let { b -> if (b.title != named) graph.library.update(b.copy(title = named)) }
            }
            enhancement.report(Copy(book.id, kind, format, Phase.DONE, 1f, name = name, place = saved?.place, made = id))
            done(book, name, saved?.place, id)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CopyException) {
            failed(book, e.message.orEmpty())
        } catch (e: CopyMaker.NothingToEnhance) {
            failed(book, e.message.orEmpty())
        } catch (e: CopyMaker.NotMade) {
            Log.w(Enhancement.TAG, "the enhanced copy of ${book.id} wasn't made", e)
            failed(book, e.message.orEmpty())
        } catch (e: LinkageError) {
            Log.w(Enhancement.TAG, "no upscaling library", e)
            failed(book, "Pictures can't be enhanced on this phone")
        } catch (e: OutOfMemoryError) {
            failed(book, "The book is too large to copy on this phone")
        } catch (e: Exception) {
            Log.w(Enhancement.TAG, "the enhanced copy of ${book.id} wasn't made", e)
            failed(book, "The copy couldn't be made: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            made?.delete()
            withContext(NonCancellable) {
                runCatching { pictures.close() }
                mu.close()
            }
        }
    }

    // ---- telling how it goes ----

    private fun report(phase: Phase, share: Float = 0f) {
        enhancement.report(Copy(bookId, kind, format, phase, share))
        val now = SystemClock.elapsedRealtime()
        if (now - shown >= 1000 || phase != lastPhase) {
            shown = now
            lastPhase = phase
            setForegroundAsync(info(phase, share))
            setProgressAsync(workDataOf(SHARE to share))
        }
    }

    private fun failed(book: BookEntity, message: String): Result {
        enhancement.report(Copy(book.id, kind, format, Phase.FAILED, problem = message))
        val manager = channel()
        if (manager.areNotificationsEnabled()) {
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle("The enhanced copy of “${book.title}” wasn't made")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(open(book.id))
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(note + 1, n) }
        }
        return Result.failure(workDataOf(MESSAGE to message))
    }

    private fun done(book: BookEntity, name: String, place: String?, copy: Long?) {
        val manager = channel()
        if (!manager.areNotificationsEnabled()) return
        val text = listOfNotNull(place?.let { "Saved in $it" }, copy?.let { "added to your library" }).joinToString(", ").replaceFirstChar { it.uppercase() }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("“$name” is made")
            .setContentText(if (copy != null) "$text. Tap to read it" else text)
            .setContentIntent(open(copy ?: book.id))
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(note + 1, n) }
    }

    private suspend fun foreground(info: ForegroundInfo) {
        runCatching { setForeground(info) }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(Phase.WAITING, 0f)

    private fun channel(): NotificationManager {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Enhanced copies", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun info(phase: Phase, share: Float): ForegroundInfo {
        channel()
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle(if (title.isBlank()) "Making an enhanced copy" else "Making an enhanced copy of “$title”")
            .setContentText(phaseText(phase, share))
            .setProgress(100, (share * 100).toInt(), phase != Phase.ENHANCING)
            .setContentIntent(open(bookId))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(note, n, type) else ForegroundInfo(note, n)
    }

    private fun open(book: Long): PendingIntent = PendingIntent.getActivity(
        applicationContext, OPEN + (book.toInt() and 0xFFF),
        Intent(applicationContext, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_BOOK, book)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val BOOK = "book"
        const val KIND = "kind"
        const val SHARE = "share"
        const val MESSAGE = "message"
        private const val CHANNEL = "enhanced-copies"
        // apart from the other jobs' notifications, whatever the book's number
        private const val NOTE = 20000
        private const val OPEN = 24200

        /** What making a copy is doing, in a few words. */
        fun phaseText(phase: Phase, share: Float): String = when (phase) {
            Phase.WAITING -> "Starting"
            Phase.ENHANCING -> "${(share * 100).toInt()}% of its pages done"
            Phase.SAVING -> "Saving it"
            Phase.DONE -> "Made"
            Phase.FAILED -> "Stopped"
        }
    }
}
