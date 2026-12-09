package com.brainiac.booklark.doc

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.StructuredTextWalker
import com.brainiac.booklark.core.text.FlowAlign
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowLine
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.FlowSpan
import com.brainiac.booklark.core.text.PageTextBuilder
import com.brainiac.booklark.core.text.PictureLook
import com.brainiac.booklark.core.text.Reflow
import com.brainiac.booklark.core.text.TextLayer
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * For a reflowed PDF: which of the PDF's pages have text (or a picture) to find, and the PDF's own contents. [window]:
 * the PDF's pages this text holds, when only those around the reader have been reflowed yet ([Reflowed.openPart]).
 */
class Origin(val anchored: IntArray, val pdfPages: Int, val toc: List<TocEntry>, val window: IntRange? = null)

/**
 * PDFs shown as flowing text, laid out like an EPUB at the reader's type size. The PDF's text is read page by page,
 * turned into one XHTML document by [Reflow] (running heads and page numbers left out, paragraphs joined over pages)
 * and kept with its pictures in the app's cache, so it is made once per book. The pages around the reader are
 * reflowed first, at once ([openPart]), and the whole book meanwhile in the background ([whole]).
 */
object Reflowed {
    /** The PDF has no text to reflow: its pages are pictures (a scan without OCR). */
    class NoText : Exception("This PDF's pages are pictures without text, so there is nothing to reflow.")

    internal const val XHTML = "book.xhtml"
    private const val PAGES = "pages"

    /** The folder [book]'s reflowed text and pictures are kept in. */
    internal fun folder(storage: Storage, book: BookEntity) = File(storage.reflowed, "${prefix(book)}v${Reflow.VERSION}")
    private fun prefix(book: BookEntity) = book.contentHash.take(24) + "-"
    private fun partPrefix(book: BookEntity) = prefix(book) + "part"

    /** Whether [book] has been reflowed already (and opens at once). */
    fun ready(storage: Storage, book: BookEntity): Boolean = File(folder(storage, book), XHTML).isFile && File(folder(storage, book), PAGES).isFile

    /** Forgets [book]'s reflowed text, as when the book leaves the library. */
    fun forget(storage: Storage, book: BookEntity) {
        storage.reflowed.listFiles { f -> f.name.startsWith(prefix(book)) }?.forEach { it.deleteRecursively() }
    }

    /**
     * [book], open in [pdf], as flowing text: reflowed first if that hasn't been done, with [progress] told how far
     * along it is (0..1). Throws [NoText] for a PDF without any.
     */
    suspend fun open(storage: Storage, book: BookEntity, pdf: MuBook, progress: (Float) -> Unit = {}): MuBook {
        val origin = prepare(storage, book, pdf, progress)
        return MuBook.open(File(folder(storage, book), XHTML), "application/xhtml+xml").also { it.origin = origin }
    }

    /**
     * Makes [book]'s reflowed text (in [folder], as [XHTML]) if that hasn't been done, and says how its pages answer
     * to the book's. [pdf] can be any book MuPDF lays out: one laid out for the screen is reflowed from its pages.
     * While the whole book is being made in the background ([whole]), that is waited for instead.
     */
    suspend fun prepare(storage: Storage, book: BookEntity, pdf: MuBook, progress: (Float) -> Unit = {}): Origin {
        val dir = folder(storage, book)
        synchronized(wholes) { wholes[dir.name] }?.await(progress)
        // one at a time: a reflow given up on (the switch turned off and on again) finishes clearing up first
        making.withLock { if (!ready(storage, book)) make(storage, book, pdf, dir, progress) }
        val anchored = File(dir, PAGES).readText().split(',').mapNotNull { it.trim().toIntOrNull() }.toIntArray()
        return Origin(anchored, pdf.pageCount(), runCatching { pdf.outline() }.getOrDefault(emptyList()))
    }

    private val making = Mutex()

    /** The whole book being reflowed in the background, and how far it has got. */
    class Whole internal constructor(private val job: Deferred<Unit>, val progress: StateFlow<Float>) {
        /** Waits until it is done (throwing what stopped it), telling [progress] how far it gets meanwhile. */
        suspend fun await(progress: (Float) -> Unit = {}) = coroutineScope {
            val told = launch { this@Whole.progress.collect { progress(it) } }
            try { job.await() } finally { told.cancel() }
        }
    }

    private val wholes = HashMap<String, Whole>()

    /**
     * [book]'s whole text reflowed in [scope] (going on when the reader closes), from a copy of the PDF of its own so
     * the pages on screen aren't kept waiting; the one already under way if it is. Done at once when it was before.
     */
    fun whole(scope: CoroutineScope, storage: Storage, book: BookEntity): Whole = synchronized(wholes) {
        val dir = folder(storage, book)
        wholes[dir.name]?.let { return it }
        val progress = MutableStateFlow(if (ready(storage, book)) 1f else 0f)
        val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            try {
                MuBook.open(storage, book).use { pdf ->
                    making.withLock { if (!ready(storage, book)) make(storage, book, pdf, dir) { progress.value = it } }
                }
                progress.value = 1f
            } finally {
                synchronized(wholes) { wholes.remove(dir.name) }
            }
        }
        Whole(job, progress).also { wholes[dir.name] = it; job.start() }
    }

    /** The pages of the PDF around the reader's, reflowed by themselves ([openPart]); closing it lets its files go. */
    class Part internal constructor(val mu: MuBook, val pages: IntRange, private val dir: File) : java.io.Closeable {
        override fun close() {
            mu.close()
            synchronized(open) { open.remove(dir.name) }
            dir.deleteRecursively()
        }
    }

    /** The parts open now, kept when stale ones are cleared away. */
    private val open = HashSet<String>()

    /**
     * The PDF's pages around [page] (from [before] pages before it to [after] after it, or on until there is text
     * enough) reflowed at once and opened as flowing text, to be read while the whole book is being made; null when
     * those pages have no text (the book may have none). [progress] is told how far along it is (0..1).
     */
    suspend fun openPart(
        storage: Storage, book: BookEntity, pdf: MuBook, page: Int, before: Int = 2, after: Int = 8, progress: (Float) -> Unit = {},
    ): Part? = withContext(Dispatchers.Default) {
        val count = pdf.pageCount()
        if (count <= 0) return@withContext null
        val first = (page - before).coerceIn(0, count - 1)
        var last = (page + after).coerceIn(first, count - 1)
        val pages = ArrayList<FlowPage>()
        var i = first
        while (i <= last) {
            coroutineContext.ensureActive()
            pages += runCatching { pdf.flowPage(i) }.getOrElse { FlowPage(i, 1f, 1f, emptyList()) }
            progress(0.8f * pages.size / (last - first + 1))
            // blank leaves, a cover, plates: read on until there is something to show
            if (i == last && last < count - 1 && pages.size < 40 && Reflow(pages).letters < 400) last++
            i++
        }
        val reflow = Reflow(pages)
        if (reflow.letters < 40) return@withContext null
        val name = "${partPrefix(book)}${Reflow.VERSION}-$first-$last"
        val dir = File(storage.reflowed, name)
        synchronized(open) {
            // parts left by a reader closed before it could clear them away
            storage.reflowed.listFiles { f -> f.name.startsWith(partPrefix(book)) && f.name.removeSuffix(".part") !in open && f.name.removeSuffix(".part") != name }?.forEach { it.deleteRecursively() }
            open += name
        }
        try {
            if (!File(dir, PAGES).isFile) {
                val work = File(storage.reflowed, "$name.part").apply { deleteRecursively(); mkdirs() }
                try {
                    write(pdf, reflow, book, work) { progress(0.8f + 0.2f * it) }
                    dir.deleteRecursively()
                    if (!work.renameTo(dir)) error("The reflowed pages couldn't be saved")
                } finally { work.deleteRecursively() }
            }
            val anchored = File(dir, PAGES).readText().split(',').mapNotNull { it.trim().toIntOrNull() }.toIntArray()
            val origin = Origin(anchored, count, runCatching { pdf.outline() }.getOrDefault(emptyList()), first..last)
            val mu = MuBook.open(File(dir, XHTML), "application/xhtml+xml").also { it.origin = origin }
            progress(1f)
            Part(mu, first..last, dir)
        } catch (e: Throwable) {
            synchronized(open) { open.remove(name) }
            dir.deleteRecursively()
            throw e
        }
    }

    private suspend fun make(storage: Storage, book: BookEntity, pdf: MuBook, dir: File, progress: (Float) -> Unit) = withContext(Dispatchers.Default) {
        // an older version's text, if any (the parts being read stay)
        storage.reflowed.listFiles { f -> f.name.startsWith(prefix(book) + "v") }?.forEach { it.deleteRecursively() }
        val work = File(storage.reflowed, dir.name + ".part").apply { deleteRecursively(); mkdirs() }
        try {
            val count = pdf.pageCount()
            val pages = ArrayList<FlowPage>(count)
            for (i in 0 until count) {
                coroutineContext.ensureActive()
                pages += runCatching { pdf.flowPage(i) }.getOrElse { FlowPage(i, 1f, 1f, emptyList()) }
                progress(0.8f * (i + 1) / count)
            }
            val reflow = Reflow(pages)
            if (!reflow.hasText) throw NoText()
            write(pdf, reflow, book, work) { progress(0.8f + 0.18f * it) }
            dir.deleteRecursively()
            if (!work.renameTo(dir)) error("The reflowed book couldn't be saved")
            progress(1f)
        } finally {
            work.deleteRecursively()
        }
    }

    /** Writes [reflow]'s text as [XHTML] into [to], with its pictures drawn from [pdf], and the pages anchored as [PAGES]. */
    private suspend fun write(pdf: MuBook, reflow: Reflow, book: BookEntity, to: File, progress: (Float) -> Unit) {
        val names = HashMap<Pair<Int, Int>, String>()
        val pictures = reflow.pictures
        for ((k, pp) in pictures.withIndex()) {
            coroutineContext.ensureActive()
            val (page, pic) = pp
            val name = "f$page-${pic.id}.jpg"
            if (runCatching { savePicture(pdf, page, pic, File(to, name)) }.getOrDefault(false)) names[page to pic.id] = name
            progress((k + 1f) / pictures.size)
        }
        val anchored = File(to, XHTML).bufferedWriter().use { w -> reflow.write(w, book.title) { p, id -> names[p to id] } }
        File(to, PAGES).writeText(anchored.joinToString(","))
    }

    /**
     * Draws picture [pic] of PDF page [page] (as it shows on the page, so clipping and overlays come too) into [to];
     * false when it comes out as nothing but paper (a blank leaf of a scan), which isn't worth showing.
     */
    private suspend fun savePicture(pdf: MuBook, page: Int, pic: FlowBlock.Picture, to: File): Boolean {
        val b = pdf.bounds(page)
        val box = PageBox(b.x0 + pic.x0, b.y0 + pic.y0, b.x0 + pic.x1, b.y0 + pic.y1)
        // sharp on a phone's screen, but not huge
        val scale = minOf(2.5f, 1400f / box.width, 1400f / box.height)
        val drawn = pdf.renderArea(page, box, scale, 0, 0, (box.width * scale).toInt().coerceAtLeast(1), (box.height * scale).toInt().coerceAtLeast(1))
        try {
            val bm = drawn.bitmap
            val px = IntArray(bm.width * bm.height).also { bm.getPixels(it, 0, bm.width, 0, 0, bm.width, bm.height) }
            if (PictureLook.blank(px)) return false
            to.outputStream().use { bm.compress(Bitmap.CompressFormat.JPEG, 86, it) }
            return true
        } finally {
            drawn.bitmap.recycle()
        }
    }
}

/** How a font's letters look, worked out once per font. */
private class FontStyle(val bold: Boolean, val italic: Boolean, val mono: Boolean, val serif: Boolean)

private val BOLD_NAME = Regex("bold|black|heavy|semibold|demi", RegexOption.IGNORE_CASE)
private val ITALIC_NAME = Regex("italic|oblique|slanted", RegexOption.IGNORE_CASE)
private val MONO_NAME = Regex("mono|courier|consol|menlo|typewriter|code", RegexOption.IGNORE_CASE)
private val SANS_NAME = Regex("sans|grotesk|gothic|helvetica|arial|verdana|calibri|segoe|roboto", RegexOption.IGNORE_CASE)
private val SERIF_NAME = Regex("times|georgia|garamond|minion|palatino|baskerville|caslon|cambria|bodoni|didot|charter|libertin|utopia|serif", RegexOption.IGNORE_CASE)

/** MuPDF's marks for letters drawn bold (by the font or by stroking them), filled and stroked. */
private const val CHAR_BOLD = 8
private const val CHAR_FILLED = 16
private const val CHAR_STROKED = 32

/**
 * Page [index]'s text as [FlowPage] blocks of styled lines, in the order the page gives them, and where its pictures
 * are; in points from the page's top left. Words laid invisibly over a scan are put back into lines and paragraphs
 * ([TextLayer]).
 */
suspend fun MuBook.flowPage(index: Int): FlowPage = run { d ->
    val page = d.loadPage(index)
    try {
        val bounds = page.bounds
        val ox = bounds.x0
        val oy = bounds.y0
        val st = page.toStructuredText("preserve-images,paragraph-break")
        try {
            val blocks = ArrayList<FlowBlock>()
            val styles = HashMap<String, FontStyle>()
            // the page's text, letter by letter where it is on the page, as the reader has it (MuBook.text)
            val all = PageTextBuilder()
            st.walk(object : StructuredTextWalker {
                var lines = ArrayList<FlowLine>()
                var align = FlowAlign.UNKNOWN
                var spans = ArrayList<FlowSpan>()
                var box: Rect? = null
                var horizontal = true
                val text = StringBuilder()
                var size = 0f
                var baseline = 0f
                var bold = false
                var italic = false
                var mono = false
                var serif: Boolean? = false
                var hidden = false
                var at = 0
                var pictures = 0

                fun endSpan() {
                    if (text.isNotEmpty()) spans += FlowSpan(text.toString(), size, baseline, bold, italic, mono, at, serif, hidden)
                    text.setLength(0)
                }

                override fun beginTextBlock(bbox: Rect, justify: Int) {
                    lines = ArrayList()
                    align = when (justify) {
                        1 -> FlowAlign.LEFT
                        2 -> FlowAlign.CENTER
                        3 -> FlowAlign.RIGHT
                        4 -> FlowAlign.JUSTIFY
                        else -> FlowAlign.UNKNOWN
                    }
                }

                override fun endTextBlock() {
                    if (lines.isNotEmpty()) blocks += FlowBlock.Text(lines, align)
                    all.lineBreak()
                }

                override fun beginLine(bbox: Rect, wmode: Int, dir: Point) {
                    spans = ArrayList()
                    box = bbox
                    horizontal = wmode == 0 && dir.x > 0.9f && abs(dir.y) < 0.1f
                }

                override fun endLine() {
                    endSpan()
                    val b = box ?: return
                    if (spans.isNotEmpty()) lines += FlowLine(spans, b.x0 - ox, b.y0 - oy, b.x1 - ox, b.y1 - oy, horizontal)
                    all.lineBreak()
                }

                override fun onChar(c: Int, origin: Point, font: Font, size: Float, quad: Quad, argb: Int, flags: Int, bidi: Int) {
                    val name = font.name ?: ""
                    val style = styles.getOrPut(name) {
                        FontStyle(
                            bold = font.isBold || BOLD_NAME.containsMatchIn(name),
                            italic = font.isItalic || ITALIC_NAME.containsMatchIn(name),
                            mono = font.isMono || MONO_NAME.containsMatchIn(name),
                            serif = !SANS_NAME.containsMatchIn(name) && (runCatching { font.isSerif }.getOrDefault(false) || SERIF_NAME.containsMatchIn(name)),
                        )
                    }
                    val s = Math.round(size * 4) / 4f
                    val base = Math.round((origin.y - oy) * 2) / 2f
                    // neither filled nor stroked: drawn invisibly over a picture of the page (the words a scan was read
                    // as), in a stand-in font that says nothing of how the letters look (TextLayer makes its lines)
                    val h = flags and (CHAR_FILLED or CHAR_STROKED) == 0
                    val b = !h && (style.bold || flags and CHAR_BOLD != 0)
                    val i = !h && style.italic
                    val m = style.mono
                    val sf = if (h) null else style.serif
                    if (text.isNotEmpty() && (s != this.size || base != baseline || b != bold || i != italic || m != mono || sf != serif || h != hidden)) endSpan()
                    if (text.isEmpty()) {
                        this.size = s; baseline = base; bold = b; italic = i; mono = m; serif = sf; hidden = h; at = all.length
                    }
                    text.appendCodePoint(c)
                    all.char(c, minOf(quad.ul_x, quad.ll_x), minOf(quad.ul_y, quad.ur_y), maxOf(quad.ur_x, quad.lr_x), maxOf(quad.ll_y, quad.lr_y))
                }

                override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) {
                    blocks += FlowBlock.Picture(++pictures, bbox.x0 - ox, bbox.y0 - oy, bbox.x1 - ox, bbox.y1 - oy)
                }

                override fun beginStruct(standard: String?, raw: String?, index: Int) {}
                override fun endStruct() {}
                override fun onVector(bbox: Rect, info: StructuredTextWalker.VectorInfo, argb: Int) {}
            })
            TextLayer.rebuild(FlowPage(index, bounds.x1 - bounds.x0, bounds.y1 - bounds.y0, blocks, all.build()))
        } finally {
            st.destroy()
        }
    } finally {
        page.destroy()
    }
}
