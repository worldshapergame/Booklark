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
import com.brainiac.booklark.core.text.Reflow
import com.brainiac.booklark.core.text.TextLayer
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/** For a reflowed PDF: which of the PDF's pages have text (or a picture) to find, and the PDF's own contents. */
class Origin(val anchored: IntArray, val pdfPages: Int, val toc: List<TocEntry>)

/**
 * PDFs shown as flowing text, laid out like an EPUB at the reader's type size. The PDF's text is read page by page,
 * turned into one XHTML document by [Reflow] (running heads and page numbers left out, paragraphs joined over pages)
 * and kept with its pictures in the app's cache, so it is made once per book.
 */
object Reflowed {
    /** The PDF has no text to reflow: its pages are pictures (a scan without OCR). */
    class NoText : Exception("This PDF's pages are pictures without text, so there is nothing to reflow.")

    internal const val XHTML = "book.xhtml"
    private const val PAGES = "pages"

    /** The folder [book]'s reflowed text and pictures are kept in. */
    internal fun folder(storage: Storage, book: BookEntity) = File(storage.reflowed, "${prefix(book)}v${Reflow.VERSION}")
    private fun prefix(book: BookEntity) = book.contentHash.take(24) + "-"

    /** Whether [book] has been reflowed already (and opens at once). */
    fun ready(storage: Storage, book: BookEntity): Boolean = File(folder(storage, book), XHTML).isFile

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
     */
    suspend fun prepare(storage: Storage, book: BookEntity, pdf: MuBook, progress: (Float) -> Unit = {}): Origin {
        val dir = folder(storage, book)
        // one at a time: a reflow given up on (the switch turned off and on again) finishes clearing up first
        making.withLock { if (!File(dir, XHTML).isFile || !File(dir, PAGES).isFile) make(storage, book, pdf, dir, progress) }
        val anchored = File(dir, PAGES).readText().split(',').mapNotNull { it.trim().toIntOrNull() }.toIntArray()
        return Origin(anchored, pdf.pageCount(), runCatching { pdf.outline() }.getOrDefault(emptyList()))
    }

    private val making = Mutex()

    private suspend fun make(storage: Storage, book: BookEntity, pdf: MuBook, dir: File, progress: (Float) -> Unit) = withContext(Dispatchers.Default) {
        forget(storage, book)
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
            val names = HashMap<Pair<Int, Int>, String>()
            val pictures = reflow.pictures
            for ((k, pp) in pictures.withIndex()) {
                coroutineContext.ensureActive()
                val (page, pic) = pp
                val name = "f$page-${pic.id}.jpg"
                if (runCatching { savePicture(pdf, page, pic, File(work, name)) }.isSuccess) names[page to pic.id] = name
                progress(0.8f + 0.18f * (k + 1) / pictures.size)
            }
            val anchored = File(work, XHTML).bufferedWriter().use { w -> reflow.write(w, book.title) { p, id -> names[p to id] } }
            File(work, PAGES).writeText(anchored.joinToString(","))
            dir.deleteRecursively()
            if (!work.renameTo(dir)) error("The reflowed book couldn't be saved")
            progress(1f)
        } finally {
            work.deleteRecursively()
        }
    }

    /** Draws picture [pic] of PDF page [page] (as it shows on the page, so clipping and overlays come too) into [to]. */
    private suspend fun savePicture(pdf: MuBook, page: Int, pic: FlowBlock.Picture, to: File) {
        val b = pdf.bounds(page)
        val box = PageBox(b.x0 + pic.x0, b.y0 + pic.y0, b.x0 + pic.x1, b.y0 + pic.y1)
        // sharp on a phone's screen, but not huge
        val scale = minOf(2.5f, 1400f / box.width, 1400f / box.height)
        val drawn = pdf.renderArea(page, box, scale, 0, 0, (box.width * scale).toInt().coerceAtLeast(1), (box.height * scale).toInt().coerceAtLeast(1))
        try {
            to.outputStream().use { drawn.bitmap.compress(Bitmap.CompressFormat.JPEG, 86, it) }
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
