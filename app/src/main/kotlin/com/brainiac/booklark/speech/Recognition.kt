package com.brainiac.booklark.speech

import android.os.SystemClock
import com.brainiac.booklark.Trimmable
import com.brainiac.booklark.core.scan.Recognised
import com.brainiac.booklark.core.text.PageText
import com.brainiac.booklark.core.scan.RecognisedLine
import com.brainiac.booklark.core.scan.ScannedWord
import com.brainiac.booklark.core.scan.Spot
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.flowPage
import com.brainiac.booklark.vision.Ocr
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.vision.Point
import com.brainiac.booklark.vision.Raster
import com.brainiac.booklark.voices.ModelPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * The text of pages that are pictures (scanned books, PDFs of page images, comics), recognised on the phone with
 * PaddleOCR's models so that they can be read aloud: each page drawn at about 300 dots an inch and read, one page at
 * a time on a thread of its own, and what was read kept (in [Storage.recognised]), so that a page is recognised once. The models
 * are downloaded when first needed: the main pack, and for some languages a recogniser for their script.
 */
class Recognition(private val models: VoiceModels, storage: Storage) : Trimmable {
    private val root = storage.recognised

    /**
     * Page [page] is a picture of text, and to read it [missing] models must be downloaded first, or the book's
     * [language] be known (null: it isn't), which decides which ones.
     */
    class Needed(val page: Int, val language: String?, val missing: List<ModelPack>) :
        Exception(if (language == null) "Which language the book is in isn't known" else "Text recognition isn't downloaded")

    /** The models that read text in [language]. */
    fun packsFor(language: String): List<ModelPack> = listOfNotNull(OcrPacks.TEXT, OcrPacks.scriptFor(language))

    /** Those of them not yet downloaded. */
    fun missing(language: String): List<ModelPack> = packsFor(language).filterNot(models::installed)

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-ocr").apply { priority = Thread.NORM_PRIORITY - 1 } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val lock = Mutex()
    private var ocr: Pair<String, Ocr>? = null
    private var idle: Job? = null
    private var used = 0L
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * How the text of [book]'s pages that are pictures is had while it is read: each recognised when it is reached
     * (in the language [language] gives, null while it isn't known), and the next few started on, so that they are
     * ready by the time the voice gets there. [recognising] is told which page is being read, and null when none is.
     */
    fun pictures(book: BookEntity, mu: MuBook, language: () -> String?, recognising: (Int?) -> Unit = {}): Script.Pictures =
        object : Script.Pictures {
            private var ahead: Job? = null

            override suspend fun of(page: FlowPage): FlowPage {
                if (!scanned(page)) return page
                val lang = language()
                if (lang == null) {
                    // what was read before, whichever language it was read as, is good enough to go on with
                    kept(book, page)?.let { return it }
                    throw Needed(page.index, null, emptyList())
                }
                val missing = missing(lang)
                if (missing.isNotEmpty()) throw Needed(page.index, lang, missing)
                val read = try {
                    recognising(page.index)
                    recognised(book, mu, page, lang)
                } finally {
                    recognising(null)
                }
                // the pages after it, while this one is being said
                ahead?.cancel()
                ahead = scope.launch {
                    val count = runCatching { mu.pageCount() }.getOrDefault(0)
                    for (i in page.index + 1..min(count - 1, page.index + AHEAD)) {
                        if (!isActive) break
                        val next = try { mu.flowPage(i) } catch (e: CancellationException) { throw e } catch (e: Throwable) { break }
                        if (!scanned(next)) continue
                        try { recognised(book, mu, next, lang) } catch (e: CancellationException) { throw e } catch (e: Throwable) { break }
                    }
                }
                return read
            }
        }

    /**
     * Whether [page] is a picture of text: it has no letters of its own, and a picture covers much of it. (A page
     * with a little text over a picture, like a scan with a page number added, is taken as it is.)
     */
    fun scanned(page: FlowPage): Boolean {
        if (page.text.text.any { it.isLetterOrDigit() }) return false
        val area = page.width * page.height
        if (area <= 0f) return false
        val pictures = page.blocks.filterIsInstance<FlowBlock.Picture>().sumOf { ((it.x1 - it.x0) * (it.y1 - it.y0)).toDouble() }
        return pictures >= area * 0.3
    }

    /** [page] of [book] with its text recognised in [language]: as it was kept, or read now. */
    suspend fun recognised(book: BookEntity, mu: MuBook, page: FlowPage, language: String): FlowPage {
        // read before: no need to wait for a page further on that is being recognised meanwhile
        read(book, page, keyFor(language))?.let { return it }
        return lock.withLock { recognisedNow(book, mu, page, language) }
    }

    private suspend fun recognisedNow(book: BookEntity, mu: MuBook, page: FlowPage, language: String): FlowPage {
        val key = keyFor(language)
        read(book, page, key)?.let { return it }
        val picture = withContext(thread) { draw(mu, page.index) }
        val found = withContext(thread) {
            val o = ocrFor(key, language)
            try {
                o.read(picture.first)
            } finally {
                used = SystemClock.elapsedRealtime()
                release()
            }
        }
        val (sx, sy) = picture.second
        val lines = found.lines.map { line ->
            RecognisedLine(line.words.map { w ->
                fun at(p: Point): Spot = found.inPicture(p).let { Spot(it.x * sx, it.y * sy) }
                ScannedWord(w.text, at(w.quad.tl), at(w.quad.tr), at(w.quad.br), at(w.quad.bl))
            })
        }
        keep(book, page.index, key, page.width, page.height, lines)
        return Recognised.flowPage(page.index, page.width, page.height, lines)
    }

    /** Page [index] drawn for reading, and how many points of the page a pixel of it is, across and down. */
    private suspend fun draw(mu: MuBook, index: Int): Pair<Raster, Pair<Float, Float>> {
        val b = mu.bounds(index)
        val scale = min(DPI / 72f, MAX_SIDE / max(b.width, b.height))
        val w = (b.width * scale).toInt().coerceAtLeast(1)
        val h = (b.height * scale).toInt().coerceAtLeast(1)
        val bmp = mu.renderArea(index, b, scale, 0, 0, w, h).bitmap
        try {
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            return Raster(w, h, pixels) to (b.width / w to b.height / h)
        } finally {
            bmp.recycle()
        }
    }

    private fun keyFor(language: String) = OcrPacks.scriptFor(language)?.id ?: OcrPacks.TEXT.id

    private fun ocrFor(key: String, language: String): Ocr {
        idle?.cancel()
        ocr?.let { (k, o) -> if (k == key) return o else o.close() }
        ocr = null
        val script = OcrPacks.scriptFor(language)?.let(models::dir)
        return Ocr(models.dir(OcrPacks.TEXT), script, threads = THREADS).also { ocr = key to it }
    }

    /** The models are let go of a while after the last page: they hold about 100 MB. */
    private fun release() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_MS)
            ocr?.second?.close()
            ocr = null
        }
    }

    override fun trim() {
        scope.launch {
            if (ocr != null && !lock.isLocked && Trimmable.rested(used)) {
                idle?.cancel()
                ocr?.second?.close()
                ocr = null
            }
        }
    }

    // ---- what was read, kept ----

    @Serializable private class Kept(val version: Int, val width: Float, val height: Float, val lines: List<List<KeptWord>>)
    @Serializable private class KeptWord(val t: String, val q: FloatArray)

    private fun dir(book: BookEntity) = File(root, book.id.toString())
    private fun file(book: BookEntity, index: Int, key: String) = File(dir(book), "$key/$index.json")

    private fun read(book: BookEntity, page: FlowPage, key: String): FlowPage? = runCatching {
        val f = file(book, page.index, key)
        if (!f.isFile) return null
        val k = json.decodeFromString(Kept.serializer(), f.readText())
        if (k.version != VERSION) return null
        Recognised.flowPage(page.index, page.width, page.height, lines(k))
    }.getOrNull()

    /**
     * The text recognised on page [index] of [book] before, with where each letter is (in the page's points): read
     * as [language] when it was, else as any. Null when the page hasn't been recognised.
     */
    fun keptText(book: BookEntity, index: Int, language: String? = null): PageText? = runCatching {
        val keys = listOfNotNull(language?.let(::keyFor)) + (dir(book).list()?.sorted().orEmpty())
        for (key in keys.distinct()) {
            val f = file(book, index, key)
            if (!f.isFile) continue
            val k = json.decodeFromString(Kept.serializer(), f.readText())
            if (k.version != VERSION) continue
            return@runCatching Recognised.flowPage(index, k.width, k.height, lines(k)).text
        }
        null
    }.getOrNull()

    private fun lines(k: Kept) = k.lines.map { words ->
        RecognisedLine(words.map { w -> ScannedWord(w.t, Spot(w.q[0], w.q[1]), Spot(w.q[2], w.q[3]), Spot(w.q[4], w.q[5]), Spot(w.q[6], w.q[7])) })
    }

    /** [page] as it was read in any language before, or null. */
    fun kept(book: BookEntity, page: FlowPage): FlowPage? =
        dir(book).listFiles()?.firstNotNullOfOrNull { d -> read(book, page, d.name) }

    private fun keep(book: BookEntity, index: Int, key: String, width: Float, height: Float, lines: List<RecognisedLine>) {
        runCatching {
            val f = file(book, index, key)
            f.parentFile?.mkdirs()
            val k = Kept(VERSION, width, height, lines.map { l ->
                l.words.map { w -> KeptWord(w.text, floatArrayOf(w.tl.x, w.tl.y, w.tr.x, w.tr.y, w.br.x, w.br.y, w.bl.x, w.bl.y)) }
            })
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(Kept.serializer(), k))
            tmp.renameTo(f)
        }
    }

    companion object {
        /** Lets go of what was read in [book] (it was deleted). */
        fun forget(storage: Storage, book: BookEntity) {
            File(storage.recognised, book.id.toString()).deleteRecursively()
        }

        /** How sharp pages are drawn to be read, and how large at most on their longer side. */
        private const val DPI = 300f
        private const val MAX_SIDE = 2400f
        /** Recognising uses two threads, leaving the rest to the voice, which is speaking meanwhile. */
        private const val THREADS = 2
        /** How many pages beyond the one being read are recognised ahead. */
        private const val AHEAD = 2
        private const val IDLE_MS = 90_000L
        /** Raised when what is kept changes, so pages are read again. */
        private const val VERSION = 1
    }
}
