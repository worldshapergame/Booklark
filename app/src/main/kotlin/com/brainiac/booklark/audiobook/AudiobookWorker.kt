package com.brainiac.booklark.audiobook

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
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.MainActivity
import com.brainiac.booklark.core.audiobook.AudiobookText
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.Translations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Makes an audiobook ([AudiobookMaker]) in the background, one at a time, with its progress in a notification that
 * has a button to stop it. When it is done, another notification opens the list of audiobooks.
 */
class AudiobookWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph
    private val title = inputData.getString(TITLE) ?: "Audiobook"
    private val video = inputData.getBoolean(VIDEO, false)
    private val note = NOTE + (id.hashCode() and 0xFFF)

    override suspend fun doWork(): Result {
        val books = graph.audiobooks
        val book = graph.library.book(inputData.getLong(BOOK, -1)) ?: return failed("The book is no longer in the library")
        val part = inputData.getString(PART)
        val target = inputData.getString(TARGET)
        val bilingual = inputData.getBoolean(BILINGUAL, false)
        val translation = target?.let { Translations.Choice(it, if (bilingual) Translator.Layout.SIDE_BY_SIDE else Translator.Layout.TRANSLATED) }
        val firstChapter = inputData.getInt(FIRST_CHAPTER, -1)
        val lastChapter = inputData.getInt(LAST_CHAPTER, -1)
        val chapters = if (firstChapter >= 0 && lastChapter >= firstChapter) firstChapter..lastChapter else null
        foreground(info(waiting = true))
        setProgress(workDataOf(WAITING to true))
        return Audiobooks.one.withLock {
            books.dir.mkdirs()
            if (books.dir.usableSpace < SPACE) return@withLock failed("Not enough space: making an audiobook needs at least 200 MB free")
            val label = target?.let { languageLabel(it, bilingual, knownLanguageTag(book.language)) }
            val name = Audiobooks.fileName(listOfNotNull(book.title, part, label).joinToString(" "), video)
            val file = File(books.dir, name)
            val part0 = File(books.dir, "$name.part")
            setProgress(workDataOf(WAITING to false, PROGRESS to 0f))
            foreground(info())
            var shown = 0L
            try {
                val made = graph.audiobookMaker.make(
                    book, inputData.getInt(FROM, 0), inputData.getInt(UNTIL, Int.MAX_VALUE), video, part, part0,
                    translation = translation, chapters = chapters, chapterCount = inputData.getInt(CHAPTER_COUNT, 0), pages = inputData.getInt(PAGES, 0), wifiOnly = graph.settings.modelsWifiOnly.first(),
                ) { p ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - shown >= 1000) {
                        shown = now
                        setProgress(workDataOf(WAITING to false, PROGRESS to p.fraction, HEARD to p.heardMs, CHAPTER to p.chapter, STAGE to p.stage))
                        if (inForeground) setForegroundAsync(info(p))
                    }
                }
                if (!part0.renameTo(file)) throw AudiobookException("The audiobook couldn't be put in its place")
                val size = file.length()
                setProgress(workDataOf(WAITING to false, PROGRESS to 1f, SAVING to true))
                if (inForeground) setForegroundAsync(info(saving = true))
                // to Downloads, or the folder chosen; kept inside Booklark when neither will have it
                val saved = books.place.save(file, name)
                if (saved != null) file.delete()
                val a = Audiobook(
                    name = name, book = book.id, title = book.title, author = book.author, part = part, video = video,
                    durationMs = made.durationMs, chapters = made.chapters, voice = made.voice, credit = made.credit,
                    language = made.language, made = System.currentTimeMillis(), size = size,
                    uri = saved?.uri?.toString(), place = saved?.place,
                )
                File(books.dir, name + Audiobooks.NOTE).writeText(a.toJson())
                books.changed()
                done(a)
                Result.success()
            } catch (e: CancellationException) {
                part0.delete()
                throw e
            } catch (e: AudiobookException) {
                part0.delete()
                failed(e.message ?: "The audiobook couldn't be made")
            } catch (e: Exception) {
                part0.delete()
                failed("The audiobook couldn't be made: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun failed(message: String) = Result.failure(workDataOf(MESSAGE to message))

    private var inForeground = false

    /** In the notification, which keeps it going; Android may refuse when the app isn't in use, and then it goes on without. */
    private suspend fun foreground(info: ForegroundInfo) {
        inForeground = try {
            setForeground(info)
            true
        } catch (e: IllegalStateException) {
            false
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(waiting = true)

    private fun channel(): NotificationManager {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Audiobooks", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun info(p: MakingProgress? = null, waiting: Boolean = false, saving: Boolean = false): ForegroundInfo {
        channel()
        val kind = if (video) "video" else "audiobook"
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (waiting) "Waiting to make the $kind of $title" else "Making the $kind of $title")
            .setContentText(
                when {
                    waiting -> "After the one being made"
                    saving -> "Saving it to ${graph.audiobooks.place.name()}"
                    p == null -> "Starting"
                    p.stage != null -> "${p.stage} · ${(p.fraction * 100).toInt()}%"
                    else -> listOfNotNull("${(p.fraction * 100).toInt()}%", AudiobookText.timestamp(p.heardMs) + " so far", p.chapter).joinToString(" · ")
                },
            )
            .setProgress(1000, ((p?.fraction ?: 0f) * 1000).toInt(), p == null || saving)
            .setContentIntent(open())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(note, n, type) else ForegroundInfo(note, n)
    }

    /** Says it is made; a tap opens the list of audiobooks. */
    private fun done(a: Audiobook) {
        val manager = channel()
        if (!manager.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("The ${if (a.video) "video" else "audiobook"} of ${a.title} is made")
            .setContentText("${AudiobookText.timestamp(a.durationMs)} long, ${a.place?.let { "in $it" } ?: "kept in Booklark"}. Tap to play, share or upload it.")
            .setContentIntent(open())
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(note + 1, n) }
    }

    private fun open(): PendingIntent = PendingIntent.getActivity(
        applicationContext, OPEN,
        Intent(applicationContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_AUDIOBOOKS, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val BOOK = "book"
        const val TITLE = "title"
        const val FROM = "from"
        const val UNTIL = "until"
        const val VIDEO = "video"
        const val PART = "part"
        const val TARGET = "target"
        const val BILINGUAL = "bilingual"
        const val FIRST_CHAPTER = "firstChapter"
        const val LAST_CHAPTER = "lastChapter"
        const val PAGES = "pages"
        const val CHAPTER_COUNT = "chapterCount"
        const val STAGE = "stage"
        const val WAITING = "waiting"
        const val PROGRESS = "progress"
        const val HEARD = "heard"
        const val CHAPTER = "chapter"
        const val SAVING = "saving"
        const val MESSAGE = "message"
        private const val CHANNEL = "audiobooks"
        private const val NOTE = 7400
        private const val OPEN = 7399
        private const val SPACE = 200L shl 20
    }
}
