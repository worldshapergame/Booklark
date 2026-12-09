package com.brainiac.booklark.translation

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
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.translate.BookTranslation
import com.brainiac.booklark.translate.ModelUnusableException
import com.brainiac.booklark.translation.Translations.Phase
import com.brainiac.booklark.translation.Translations.Progress
import com.brainiac.booklark.voices.ModelPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Translates a book in the background, shown in a notification: the models it needs downloaded first, then the book
 * from the reader's place on, then from its start. The translated book the reader shows is written again as it goes
 * (first as soon as the pages around the reader are done), so it fills in while it is read.
 */
class TranslateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph
    private val translations get() = graph.translations
    private val note = NOTE + (inputData.getLong(BOOK, 0).toInt() and 0xFFF)
    private var title = ""
    private var target = ""

    override suspend fun doWork(): Result {
        val bookId = inputData.getLong(BOOK, -1)
        target = inputData.getString(TARGET) ?: return Result.failure()
        val book = graph.library.book(bookId) ?: return Result.failure()
        title = book.title
        fun report(phase: Phase, share: Float = 0f, problem: String? = null, note: String? = null) {
            val was = translations.jobs.value[bookId]
            translations.report(Progress(bookId, target, phase, share, was?.version ?: 0, problem, note))
        }
        report(Phase.PREPARING)
        foreground(info(Phase.PREPARING, 0f))
        return try {
            val opened = translations.open(book) { p -> report(Phase.PREPARING, p) }
            opened.use { o ->
                // the book's language, found from its text when it isn't known
                val language = knownLanguageTag(book.language) ?: guessLanguage(o)?.also { graph.library.setLanguage(book.id, it) }
                val known = book.copy(language = language ?: book.language)
                // with Gemini, the models are fetched only for what it doesn't translate (it failing, say)
                val gemini = translations.geminiTranslates
                if (!gemini) language?.let { l ->
                    val packs = translations.packs(l, target)
                        ?: return failed(known, "There are no models to translate ${Translations.name(l)} into ${Translations.name(target)}")
                    if (!fetch(packs.filterNot(translations.models::installed))) return failed(known, "The translation models couldn't be downloaded")
                }
                var outcome = translate(known, o)
                // passages in other languages whose models aren't here: those too, once
                val more = outcome.missing.map(translations.catalog::pack).filterNot(translations.models::installed)
                if (more.isNotEmpty() && fetch(more)) outcome = translate(known, o)
                val geminiProblem = if (gemini) outcome.remoteProblem ?: translations.geminiProblem() else null
                if (outcome.translated == 0 && outcome.runs > 0) {
                    val from = (outcome.unsupported.firstOrNull() ?: language)?.let(Translations::name)
                    val why = when {
                        outcome.missing.isNotEmpty() -> "The translation models couldn't be downloaded"
                        from != null && outcome.unsupported.isNotEmpty() -> "There are no models to translate $from into ${Translations.name(target)}"
                        else -> "It is in ${Translations.name(target)} already"
                    }
                    return failed(known, geminiProblem?.let { "$it ${why.replace("The translation models", "The models for this phone")}." } ?: why)
                }
                layoutNow(book.id)?.let { layout ->
                    translations.view(known, target, layout, o, fresh = true)
                    translations.bump(book.id)
                }
                if (outcome.missing.isEmpty()) {
                    translations.markFinished(known, target, if (gemini && geminiProblem == null) translations.engineId(known, target) else Translations.MODELS)
                }
                report(Phase.DONE, 1f, note = geminiProblem?.let { "$it The models on this phone translated the rest." })
                done(book)
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Reflowed.NoText) {
            failed(book, "This book's pages are pictures without text")
        } catch (e: ModelUnusableException) {
            failed(book, "The ${e.model.pair} model is damaged: delete it in Voices and models and download it again")
        } catch (e: Exception) {
            failed(book, "The book couldn't be translated: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Translates the book from the reader's place, writing the translated book as it goes. */
    private suspend fun translate(book: BookEntity, o: Translations.Opened): BookTranslation.Outcome {
        val t = translations.translation(book, o, target)
        val place = place(o)
        val job = coroutineContext
        var written = SystemClock.elapsedRealtime()
        var writing = 0L
        var first = true
        var shown = 0L
        return withContext(Dispatchers.Default) {
            t.translate(
                place,
                progress = { share, finished ->
                    translations.report(Progress(book.id, target, Phase.TRANSLATING, share, translations.jobs.value[book.id]?.version ?: 0))
                    val now = SystemClock.elapsedRealtime()
                    if (now - shown >= 1000) {
                        shown = now
                        setForegroundAsync(info(Phase.TRANSLATING, share))
                        setProgressAsync(workDataOf(SHARE to share))
                    }
                    // the reader's pages as soon as they are done, then again every so often (more seldom when writing
                    // takes long), and when a chapter is
                    val wait = maxOf(MIN_WRITE_MS, writing * 5)
                    if (first || now - written >= wait || (finished != null && now - written >= MIN_WRITE_MS / 3)) {
                        first = false
                        val layout = layoutNow(book.id)
                        if (layout != null) {
                            runBlocking { translations.view(book, target, layout, o, fresh = true) }
                            translations.bump(book.id)
                        }
                        writing = SystemClock.elapsedRealtime() - now
                        written = SystemClock.elapsedRealtime()
                    }
                },
                cancelled = { !job.isActive },
            )
        }
    }

    /** Where the reader is, in the book's text. */
    private fun place(o: Translations.Opened): BookTranslation.Place {
        val chapter = inputData.getInt(CHAPTER, -1)
        val along = inputData.getFloat(ALONG, -1f)
        val page = inputData.getInt(PAGE, 0)
        return when {
            // a PDF's page: where its text begins in the reflowed text
            o.origin != null -> BookTranslation.Place(0, along.coerceAtLeast(0f).takeIf { along >= 0 } ?: (page.toFloat() / o.origin.pdfPages.coerceAtLeast(1)), "p$page")
            chapter >= 0 -> BookTranslation.Place(o.text.part(chapter) ?: 0, along.coerceAtLeast(0f))
            else -> BookTranslation.Place(0, along.coerceAtLeast(0f))
        }
    }

    /** How the reader shows the book now, when it shows it translated into this language. */
    private fun layoutNow(book: Long) = translations.choice(book)?.takeIf { it.target == target }?.layout

    /** The language most of the book's first words are in. */
    private fun guessLanguage(o: Translations.Opened): String? = translations.detect(BookTranslation.sample(o.text))

    /** Downloads [packs] and waits for them; false when one couldn't be. */
    private suspend fun fetch(packs: List<ModelPack>): Boolean {
        if (packs.isEmpty()) return true
        translations.report(Progress(inputData.getLong(BOOK, -1), target, Phase.DOWNLOADING, 0f, translations.jobs.value[inputData.getLong(BOOK, -1)]?.version ?: 0))
        foreground(info(Phase.DOWNLOADING, 0f))
        return translations.fetch(packs, inputData.getBoolean(WIFI, true))
    }

    private fun failed(book: BookEntity, message: String): Result {
        translations.report(Progress(book.id, target, Phase.FAILED, problem = message))
        val manager = channel()
        if (manager.areNotificationsEnabled()) {
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_sort_alphabetically)
                .setContentTitle("“${book.title}” couldn't be translated")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(open(book.id))
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(note + 1, n) }
        }
        return Result.failure(workDataOf(MESSAGE to message))
    }

    private fun done(book: BookEntity) {
        val manager = channel()
        if (!manager.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_sort_alphabetically)
            .setContentTitle("“${book.title}” is translated into ${Translations.name(target)}")
            .setContentText("Tap to read it")
            .setContentIntent(open(book.id))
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
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Translating", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun info(phase: Phase, share: Float): ForegroundInfo {
        channel()
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_sort_alphabetically)
            .setContentTitle(if (title.isBlank()) "Translating a book" else "Translating “$title” into ${Translations.name(target)}")
            .setContentText(phaseText(phase, share))
            .setProgress(100, (share * 100).toInt(), phase != Phase.TRANSLATING)
            .setContentIntent(open(inputData.getLong(BOOK, -1)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
        // translating a book's text is local file processing, which is what Android and Play's declaration call data sync
        // (media processing is for pictures, sound and video)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(note, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(note, n)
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
        const val TARGET = "target"
        const val WIFI = "wifi"
        const val PAGE = "page"
        const val CHAPTER = "chapter"
        const val ALONG = "along"
        const val SHARE = "share"
        const val MESSAGE = "message"
        private const val CHANNEL = "translating"
        private const val NOTE = 8600
        private const val OPEN = 12600

        /** Writing the translated book again waits at least this long. */
        private const val MIN_WRITE_MS = 15_000L

        /** What translating a book is doing, in a few words. */
        fun phaseText(phase: Phase, share: Float): String = when (phase) {
            Phase.WAITING -> "Starting"
            Phase.DOWNLOADING -> "Downloading the translation models"
            Phase.PREPARING -> "Getting its text ready"
            Phase.TRANSLATING -> "${(share * 100).toInt()}% translated"
            Phase.SAVING -> "Saving it"
            Phase.DONE -> "Translated"
            Phase.FAILED -> "Stopped"
        }
    }
}
