package com.brainiac.booklark.scan

import com.brainiac.booklark.core.scan.RecognisedLine
import com.brainiac.booklark.core.scan.ScanPhoto
import com.brainiac.booklark.core.scan.ScanTitle
import com.brainiac.booklark.core.scan.ScannedPage
import com.brainiac.booklark.core.scan.ScannedPdf
import com.brainiac.booklark.core.scan.ScannedWord
import com.brainiac.booklark.core.scan.Spot
import com.brainiac.booklark.data.Importer
import com.brainiac.booklark.data.LibraryRepository
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.vision.Ocr
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.vision.OcrPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.max

/**
 * Makes a scan into a book in the library: its photos made into pages (those not made yet), the text on each page
 * read (each page once: what was read is kept beside it, so that pages added later are the only ones read), and a
 * PDF written of the pages with their text laid invisibly over them, so the book can be searched, its text selected
 * and read aloud. A new scan becomes a new book; one made before has its book's file replaced, the book kept.
 */
class ScanMaker(
    private val store: ScanStore,
    private val scanner: Scanner,
    private val models: VoiceModels,
    private val importer: Importer,
    private val library: LibraryRepository,
    private val storage: Storage,
) {
    /** How far making a book has got: [phase] (one of [MAKING], [READING], [WRITING]), and the page of how many. */
    class Progress(val phase: String, val page: Int, val pages: Int, val title: String)

    class ScanException(message: String) : Exception(message)

    /**
     * Makes the scan in [dir] into its book, called [title] (when blank: what its first page suggests, or the day it
     * was scanned). The models reading its language must be here. Returns the book's id; the scan is then kept under
     * it ([ScanStore.ofBook]).
     */
    suspend fun make(dir: File, title: String, progress: suspend (Progress) -> Unit = {}): Long = withContext(Dispatchers.IO) {
        var session = store.load(dir) ?: throw ScanException("The scan is gone")
        if (session.photos.isEmpty()) throw ScanException("The scan has no pages")
        val language = session.language ?: "en"
        var named = title.trim().ifBlank { session.title.trim() }
        // the photos not made into pages yet (from the gallery, or made again since)
        for ((k, p) in session.photos.withIndex()) {
            if (p.pages > 0 && (0 until p.pages).all { File(dir, p.pageFile(it)).isFile }) continue
            progress(Progress(MAKING, k + 1, session.photos.size, named))
            val m = scanner.make(dir, p)
            session = session.made(p.id, p.rev, m.pages, m.quad, m.bent, m.flattened)
            store.save(dir, session)
        }
        val pages = session.pages
        // the text of each page, read once
        val missing = models.let { m -> listOfNotNull(OcrPacks.TEXT, OcrPacks.scriptFor(language)).filterNot(m::installed) }
        if (missing.isNotEmpty()) throw ScanException("Text recognition isn't downloaded")
        val texts = ArrayList<PageText>()
        var ocr: Ocr? = null
        try {
            for ((k, page) in pages.withIndex()) {
                coroutineContext.ensureActive()
                val (photo, _, i) = page
                progress(Progress(READING, k + 1, pages.size, named))
                val kept = readKept(File(dir, photo.textFile(i)), language)
                texts += kept ?: run {
                    val o = ocr ?: Ocr(models.dir(OcrPacks.TEXT), OcrPacks.scriptFor(language)?.let(models::dir)).also { ocr = it }
                    read(o, dir, photo, i, language)
                }
            }
        } finally {
            ocr?.close()
        }
        if (named.isBlank()) {
            named = texts.firstOrNull()?.let { t -> ScanTitle.suggest(lines(t), t.height.toFloat()) }
                ?: "Scan of ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date())}"
        }
        // the book
        progress(Progress(WRITING, pages.size, pages.size, named))
        val pdf = File(storage.scratch, "scan-${System.nanoTime()}.pdf")
        try {
            pdf.outputStream().buffered().use { out ->
                ScannedPdf(out, title = named, language = language).use { w ->
                    for ((k, page) in pages.withIndex()) {
                        val (photo, _, i) = page
                        val t = texts[k]
                        val pt = PAGE_PT / max(t.width, t.height)
                        w.add(ScannedPage(File(dir, photo.pageFile(i)).readBytes(), t.width * pt, t.height * pt, lines(t).flatMap { it.words }))
                    }
                }
            }
            val book = session.book
            val id = if (book != null && library.book(book) != null) {
                if (!importer.replace(book, pdf)) throw ScanException("The book couldn't take its new pages")
                book
            } else {
                importer.importFile(pdf, "${fileName(named)}.pdf", session.folder) ?: throw ScanException("The book couldn't be put in the library")
            }
            library.setLanguage(id, language)
            library.book(id)?.let { b -> if (b.title != named) library.update(b.copy(title = named)) }
            val kept = store.belongsTo(dir, id)
            session = session.copy(book = id, title = named)
            store.save(kept, session)
            File(kept, ScanStore.BEFORE).delete()
            store.tidy(kept, session)
            id
        } finally {
            pdf.delete()
        }
    }

    /**
     * The text read on a page: its picture's size, its lines' words with their corners in its pixels, and which
     * recogniser read it ([keyFor] the language it was read as).
     */
    @Serializable
    class PageText(val width: Int, val height: Int, val lines: List<List<Word>>, val key: String = "")

    @Serializable
    class Word(val t: String, val q: FloatArray)

    companion object {
        const val MAKING = "making"
        const val READING = "reading"
        const val WRITING = "writing"

        /** A page's longer side in the PDF, in points: an A4 page's. */
        private const val PAGE_PT = 842f
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Which recogniser reads [language]: the text read by another isn't kept for it. */
        fun keyFor(language: String) = OcrPacks.scriptFor(language)?.id ?: OcrPacks.TEXT.id

        /** The text read on a page before, kept in [f], if it was read as [language] is. */
        fun readKept(f: File, language: String): PageText? = runCatching {
            if (f.isFile) JSON.decodeFromString(PageText.serializer(), f.readText()).takeIf { it.key == keyFor(language) } else null
        }.getOrNull()

        /**
         * Reads page [i] of [photo] as [language] (with [ocr], which reads it): stands it upright if it was lying on
         * its side (turning its picture too), and keeps what was read.
         */
        fun read(ocr: Ocr, dir: File, photo: ScanPhoto, i: Int, language: String): PageText {
            val file = File(dir, photo.pageFile(i))
            val (picture, _) = Scanner.decode(file, Int.MAX_VALUE)
            val found: OcrPage = ocr.read(picture)
            if (found.turned != 0) Scanner.writeJpeg(picture.turned(found.turned), file, Scanner.QUALITY)
            val text = PageText(found.width, found.height, found.lines.map { line ->
                line.words.map { w -> Word(w.text, floatArrayOf(w.quad.tl.x, w.quad.tl.y, w.quad.tr.x, w.quad.tr.y, w.quad.br.x, w.quad.br.y, w.quad.bl.x, w.quad.bl.y)) }
            }, keyFor(language))
            val out = File(dir, photo.textFile(i))
            val tmp = File(dir, "${out.name}.tmp")
            tmp.writeText(JSON.encodeToString(PageText.serializer(), text))
            tmp.renameTo(out)
            return text
        }

        fun lines(t: PageText): List<RecognisedLine> = t.lines.map { words ->
            RecognisedLine(words.map { w -> ScannedWord(w.t, Spot(w.q[0], w.q[1]), Spot(w.q[2], w.q[3]), Spot(w.q[4], w.q[5]), Spot(w.q[6], w.q[7])) })
        }

        /** [title] as a file's name: without the letters file names can't have. */
        fun fileName(title: String) = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(100).ifBlank { "Scan" }

        /** The title page [i] of [photo] in the scan in [dir] suggests, read as [language] (with [ocr] if not read yet). */
        fun suggestTitle(ocr: () -> Ocr, dir: File, photo: ScanPhoto, i: Int, language: String): String? {
            val t = readKept(File(dir, photo.textFile(i)), language) ?: read(ocr(), dir, photo, i, language)
            return ScanTitle.suggest(lines(t), t.height.toFloat())
        }
    }
}
