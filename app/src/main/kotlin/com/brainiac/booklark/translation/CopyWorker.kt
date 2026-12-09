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
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.MainActivity
import com.brainiac.booklark.core.convert.EpubWriter
import com.brainiac.booklark.core.convert.OneFileEpub
import com.brainiac.booklark.core.reading.ReaderCss
import com.brainiac.booklark.core.scan.ScannedPdf
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.translate.BookTranslation
import com.brainiac.booklark.translate.ModelUnusableException
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.Translations.Copy
import com.brainiac.booklark.translation.Translations.Phase
import com.brainiac.booklark.ui.reader.OverPage
import com.brainiac.booklark.voices.ModelPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Makes a copy of a book translated all through, in the background with a notification: as flowing text (an EPUB, or a
 * FictionBook or web page as the book is), or its pages with the translation drawn over them (a PDF whose words can be
 * searched and read aloud). The copy is saved where audiobooks go (Downloads, or the folder chosen) and added to the
 * library beside the book, in the language it was translated into.
 */
class CopyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = (applicationContext as BooklarkApp).graph
    private val translations get() = graph.translations
    private val bookId = inputData.getLong(BOOK, -1)
    private val target = inputData.getString(TARGET).orEmpty()
    private val layout = runCatching { Translator.Layout.valueOf(inputData.getString(LAYOUT).orEmpty()) }.getOrDefault(Translator.Layout.TRANSLATED)
    private val pages = inputData.getBoolean(PAGES, false)
    private val wifi = inputData.getBoolean(WIFI, true)
    private val note = NOTE + (bookId.toInt() and 0xFFF)
    private var title = ""
    private var format = ""
    private var shown = 0L
    private var lastPhase: Phase? = null

    private class CopyException(message: String) : Exception(message)

    override suspend fun doWork(): Result {
        val book = graph.library.book(bookId) ?: return Result.failure()
        if (target.isEmpty()) return Result.failure()
        title = book.title
        format = translations.copyFormat(book, pages)
        report(Phase.PREPARING)
        foreground(info(Phase.PREPARING, 0f))
        var made: File? = null
        return try {
            val named = copyTitle(book.title, target, layout)
            made = if (pages) pages(book, named) else flowing(book, named)
            report(Phase.SAVING)
            foreground(info(Phase.SAVING, 1f))
            val name = ScanMaker.fileName(named) + "." + made.extension
            // where audiobooks go, and into the library beside the book
            val saved = graph.audiobooks.place.save(made, name)
            val id = graph.importer.importFile(made, name, book.folderId)
                ?: if (saved == null) throw CopyException("The copy couldn't be saved") else null
            if (id != null) {
                graph.library.setLanguage(id, target)
                graph.library.book(id)?.let { b -> if (b.title != named) graph.library.update(b.copy(title = named)) }
            }
            translations.report(Copy(book.id, target, format, Phase.DONE, 1f, name = name, place = saved?.place, made = id))
            done(book, name, saved?.place, id)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CopyException) {
            failed(book, e.message.orEmpty())
        } catch (e: Reflowed.NoText) {
            failed(book, "This book's pages are pictures without text")
        } catch (e: ModelUnusableException) {
            failed(book, "The ${e.model.pair} model is damaged: delete it in Voices and models and download it again")
        } catch (e: Exception) {
            failed(book, "The copy couldn't be made: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            made?.delete()
        }
    }

    // ---- as flowing text ----

    /** The book translated all through and written as [named]: an EPUB (or the book's own kind of document). */
    private suspend fun flowing(book: BookEntity, named: String): File {
        val opened = translations.open(book) { p -> report(Phase.PREPARING, p) }
        return opened.use { o ->
            val language = knownLanguageTag(book.language)
                ?: translations.detect(BookTranslation.sample(o.text))?.also { graph.library.setLanguage(book.id, it) }
            val known = book.copy(language = language ?: book.language)
            // with Gemini, the models are fetched only for what it doesn't translate (it failing, say)
            val gemini = translations.geminiTranslates
            if (!gemini) language?.let { l ->
                val packs = translations.packs(l, target)
                    ?: throw CopyException("There are no models to translate ${Translations.name(l)} into ${Translations.name(target)}")
                if (!fetch(packs.filterNot(translations.models::installed))) throw CopyException("The translation models couldn't be downloaded")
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
                throw CopyException(geminiProblem?.let { "$it ${why.replace("The translation models", "The models for this phone")}." } ?: why)
            }
            if (outcome.missing.isEmpty()) {
                translations.markFinished(known, target, if (gemini && geminiProblem == null) translations.engineId(known, target) else Translations.MODELS)
            }
            report(Phase.SAVING)
            val t = translations.translation(known, o, target)
            val scratch = graph.storage.scratch
            withContext(Dispatchers.IO) {
                when (translations.source(book)) {
                    Translations.Source.EPUB, Translations.Source.DOCUMENT ->
                        File(scratch, "copy-${System.nanoTime()}.${o.extension}").also { t.write(it, layout, named) }
                    else -> {
                        // a book's text reflowed, which is one document: made an EPUB with its pictures
                        val xhtml = File(scratch, "copy-${System.nanoTime()}.xhtml")
                        try {
                            t.write(xhtml, layout, named)
                            val dir = o.dir.canonicalFile
                            val epub = OneFileEpub.book(xhtml.readText(), named, book.author, target) { src ->
                                File(dir, src).canonicalFile.takeIf { it.isFile && it.path.startsWith(dir.path + File.separator) }?.readBytes()
                            }
                            val styled = if (layout == Translator.Layout.SIDE_BY_SIDE) epub.copy(css = listOfNotNull(epub.css, SIDE_CSS).joinToString("\n")) else epub
                            File(scratch, "copy-${System.nanoTime()}.epub").also { out -> out.outputStream().buffered().use { EpubWriter.write(styled, it) } }
                        } finally {
                            xhtml.delete()
                        }
                    }
                }
            }
        }
    }

    private suspend fun translate(book: BookEntity, o: Translations.Opened): BookTranslation.Outcome {
        val t = translations.translation(book, o, target)
        val job = coroutineContext
        return withContext(Dispatchers.Default) {
            t.translate(BookTranslation.Place(0), progress = { share, _ -> report(Phase.TRANSLATING, share) }, cancelled = { !job.isActive })
        }
    }

    // ---- as pages ----

    /** The book's pages with their translation drawn over them, as a PDF called [named]. */
    private suspend fun pages(book: BookEntity, named: String): File {
        val scanLanguage = inputData.getString(SCAN_LANGUAGE) ?: knownLanguageTag(book.language)
        val out = File(graph.storage.scratch, "copy-${System.nanoTime()}.pdf")
        val mu = MuBook.open(graph.storage, book)
        try {
            val count = mu.pageCount()
            if (count == 0) throw CopyException("The book has no pages")
            // the type of paragraphs whose own isn't known (read on pictures): serifs for books, not for comics
            val serif = book.format !in COMICS
            var unread = 0
            out.outputStream().buffered(1 shl 16).use { stream ->
                ScannedPdf(stream, title = named, author = book.author, language = target).use { pdf ->
                    for (i in 0 until count) {
                        coroutineContext.ensureActive()
                        val p = translatedPage(book, mu, i, scanLanguage)
                        if (p !is PageTranslations.Page.Ready) unread++
                        val box = mu.bounds(i)
                        val k = PrintedCopy.scale(box)
                        val picture = mu.renderFit(i, (box.width * k).toInt().coerceAtLeast(1), (box.height * k).toInt().coerceAtLeast(1)).bitmap
                        try {
                            val page = withContext(Dispatchers.Default) {
                                val ready = p as? PageTranslations.Page.Ready
                                PrintedCopy.page(
                                    picture, box,
                                    ready?.takeIf { it.blocks.isNotEmpty() }?.let { OverPage(it.blocks, target, serif, it.dx, it.dy) },
                                    ready?.flow,
                                )
                            }
                            pdf.add(page)
                        } finally {
                            picture.recycle()
                        }
                        report(Phase.TRANSLATING, (i + 1f) / count)
                    }
                }
            }
            if (unread == count) throw CopyException("Its pages are pictures, and their language isn't known: choose it in the reader first")
            return out
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            mu.close()
        }
    }

    /** Page [i] translated, the models it needs (and those reading its picture) downloaded first. */
    private suspend fun translatedPage(book: BookEntity, mu: MuBook, i: Int, scanLanguage: String?): PageTranslations.Page {
        val pt = graph.pageTranslations
        var p = pt.page(book, mu, i, target, scanLanguage)
        repeat(2) {
            val missing = when (val q = p) {
                is PageTranslations.Page.Needs -> q.missing
                is PageTranslations.Page.Picture -> q.missing.takeIf { scanLanguage != null }.orEmpty()
                else -> emptyList()
            }
            if (missing.isEmpty()) return p
            if (!fetch(missing)) throw CopyException("The models couldn't be downloaded")
            p = pt.page(book, mu, i, target, scanLanguage)
        }
        return p
    }

    // ---- telling how it goes ----

    private suspend fun fetch(packs: List<ModelPack>): Boolean {
        if (packs.isEmpty()) return true
        report(Phase.DOWNLOADING)
        foreground(info(Phase.DOWNLOADING, 0f))
        return translations.fetch(packs, wifi)
    }

    private fun report(phase: Phase, share: Float = 0f) {
        translations.report(Copy(bookId, target, format, phase, share))
        val now = SystemClock.elapsedRealtime()
        if (now - shown >= 1000 || phase != lastPhase) {
            shown = now
            lastPhase = phase
            setForegroundAsync(info(phase, share))
            setProgressAsync(workDataOf(SHARE to share))
        }
    }

    private fun failed(book: BookEntity, message: String): Result {
        translations.report(Copy(book.id, target, format, Phase.FAILED, problem = message))
        val manager = channel()
        if (manager.areNotificationsEnabled()) {
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle("The ${Translations.name(target)} copy of “${book.title}” wasn't made")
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
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Translated copies", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun info(phase: Phase, share: Float): ForegroundInfo {
        channel()
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle(if (title.isBlank()) "Making a translated copy" else "Making the ${Translations.name(target)} $format of “$title”")
            .setContentText(phaseText(phase, share, pages))
            .setProgress(100, (share * 100).toInt(), phase != Phase.TRANSLATING)
            .setContentIntent(open(bookId))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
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
        const val LAYOUT = "layout"
        const val PAGES = "pages"
        const val SCAN_LANGUAGE = "scanLanguage"
        const val WIFI = "wifi"
        const val SHARE = "share"
        const val MESSAGE = "message"
        private const val CHANNEL = "translated-copies"
        private const val NOTE = 8800
        private const val OPEN = 13600

        /** In other apps too, a side-by-side copy's translations stand apart from what they translate. */
        private val SIDE_CSS = "span.${ReaderCss.TRANSLATION_CLASS} { opacity: 0.72; }"

        private val COMICS = setOf("CBZ", "CBR", "CB7", "CBT", "IMAGE")

        /** What a copy of a book called [title] translated into [target] as [layout] is called. */
        fun copyTitle(title: String, target: String, layout: Translator.Layout): String =
            "$title (${Translations.name(target)}${if (layout == Translator.Layout.SIDE_BY_SIDE) ", side by side" else ""})"

        /** What making a copy is doing, in a few words; [pages] for pages drawn over. */
        fun phaseText(phase: Phase, share: Float, pages: Boolean): String = when (phase) {
            Phase.WAITING -> "Starting"
            Phase.DOWNLOADING -> "Downloading the models it needs"
            Phase.PREPARING -> "Getting its text ready"
            Phase.TRANSLATING -> "${(share * 100).toInt()}% " + if (pages) "of its pages done" else "translated"
            Phase.SAVING -> "Saving it"
            Phase.DONE -> "Made"
            Phase.FAILED -> "Stopped"
        }
    }
}
