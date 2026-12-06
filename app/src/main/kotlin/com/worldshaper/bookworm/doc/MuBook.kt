package com.worldshaper.bookworm.doc

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Outline
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.RectI
import com.artifex.mupdf.fitz.StructuredTextWalker
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import com.worldshaper.bookworm.core.format.BookFormat
import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.data.BookEntity
import com.worldshaper.bookworm.data.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

/**
 * An open book in MuPDF. MuPDF allows one thread at a time per document, so every call runs on the
 * book's own thread; callers just suspend.
 */
class MuBook private constructor(
    private val doc: Document,
    private val thread: ExecutorCoroutineDispatcher,
) : Closeable {
    val reflowable: Boolean = doc.isReflowable

    suspend fun <T> run(block: (Document) -> T): T = withContext(thread) { block(doc) }

    /**
     * Lays a reflowable book out for a page of [width]×[height] points with [em]-point type, styled with [css]
     * on top of the book's own styles (or instead of them when [publisherCss] is false).
     */
    suspend fun layout(width: Float, height: Float, em: Float, css: String? = null, publisherCss: Boolean = true) = run {
        if (reflowable) {
            if (css != null) it.style(publisherCss, css)
            it.layout(width, height, em)
        }
    }

    /**
     * The fixed layout used for covers and thumbnails, so a page number picked for a cover always means the
     * same page of a reflowable book whatever size the reader uses.
     */
    suspend fun layoutForThumbnails() = layout(360f, 560f, 11f)

    suspend fun pageCount(): Int = run { it.countPages() }

    fun metaNow(key: String): String? = runCatching { doc.getMetaData(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun meta(key: String): String? = run { _ -> metaNow(key) }

    /** Renders page [index] [width] pixels wide (height follows the page's shape). */
    suspend fun render(index: Int, width: Int): Bitmap = run { d ->
        val page = d.loadPage(index)
        try {
            val b = page.bounds
            val scale = width / (b.x1 - b.x0)
            AndroidDrawDevice.drawPage(page, Matrix(scale))
        } finally { page.destroy() }
    }

    /**
     * Draws page [index] [width] pixels wide on a transparent background, for reflowable books: the type comes out
     * in the theme's ink and the reader lays it on its own paper.
     */
    suspend fun renderInk(index: Int, width: Int): Bitmap = run { d ->
        val page = d.loadPage(index)
        try {
            val b = page.bounds
            val m = Matrix(width / (b.x1 - b.x0))
            val r = RectI(b.transform(m))
            val bmp = Bitmap.createBitmap((r.x1 - r.x0).coerceAtLeast(1), (r.y1 - r.y0).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val dev = AndroidDrawDevice(bmp, r.x0, r.y0, false) // false: keep the transparent background
            try { page.run(dev, m, null); dev.close() } finally { dev.destroy() }
            bmp
        } finally { page.destroy() }
    }

    /**
     * Draws page [index] as large as fits in [maxWidth]×[maxHeight] pixels, on white, with where its pictures are
     * (in the bitmap's pixels) so a theme can recolour the page around them.
     */
    suspend fun renderFit(index: Int, maxWidth: Int, maxHeight: Int): RenderedPage = run { d ->
        val page = d.loadPage(index)
        try {
            val b = page.bounds
            val scale = minOf(maxWidth / (b.x1 - b.x0), maxHeight / (b.y1 - b.y0))
            val m = Matrix(scale)
            val r = RectI(b.transform(m))
            val bmp = Bitmap.createBitmap((r.x1 - r.x0).coerceAtLeast(1), (r.y1 - r.y0).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val dev = AndroidDrawDevice(bmp, r.x0, r.y0, true)
            try { page.run(dev, m, null); dev.close() } finally { dev.destroy() }
            val pictures = ArrayList<android.graphics.Rect>()
            runCatching {
                val text = page.toStructuredText("preserve-images")
                try {
                    text.walk(object : StructuredTextWalker {
                        override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) {
                            val p = RectI(Rect(bbox).transform(m))
                            pictures.add(android.graphics.Rect(p.x0 - r.x0, p.y0 - r.y0, p.x1 - r.x0, p.y1 - r.y0))
                        }
                        override fun beginTextBlock(bbox: Rect, justify: Int) {}
                        override fun endTextBlock() {}
                        override fun beginLine(bbox: Rect, wmode: Int, dir: Point) {}
                        override fun endLine() {}
                        override fun onChar(c: Int, origin: Point, font: Font, size: Float, quad: Quad, argb: Int, flags: Int, bidi: Int) {}
                        override fun beginStruct(standard: String?, raw: String?, index: Int) {}
                        override fun endStruct() {}
                        override fun onVector(bbox: Rect, info: StructuredTextWalker.VectorInfo, argb: Int) {}
                    })
                } finally { text.destroy() }
            }
            RenderedPage(bmp, pictures)
        } finally { page.destroy() }
    }

    /** A mark for page [page] that still finds the same text after the book is laid out again. */
    suspend fun bookmark(page: Int): Long = run { it.makeBookmark(it.locationFromPageNumber(page)) }

    /** The page that holds [bookmark] in the current layout. */
    suspend fun pageOf(bookmark: Long): Int = run { it.pageNumberFromLocation(it.findBookmark(bookmark)) }

    /** [page] as a position that survives relayouts. */
    suspend fun positionOf(page: Int): ReadingPosition =
        ReadingPosition(page, if (reflowable) runCatching { bookmark(page) }.getOrNull() else null)

    /** The page [position] is on in the current layout. */
    suspend fun pageOf(position: ReadingPosition): Int {
        val mark = position.mark
        val page = if (mark != null && reflowable) runCatching { pageOf(mark) }.getOrNull() ?: position.page else position.page
        return page.coerceAtLeast(0)
    }

    /** The page's size in points. */
    suspend fun pageSize(index: Int): Pair<Float, Float> = run { d ->
        val page = d.loadPage(index)
        try { val b = page.bounds; (b.x1 - b.x0) to (b.y1 - b.y0) } finally { page.destroy() }
    }

    suspend fun outline(): List<TocEntry> = run { d ->
        fun walk(items: Array<Outline>?, depth: Int, out: MutableList<TocEntry>) {
            for (o in items.orEmpty()) {
                val page = runCatching { d.pageNumberFromLocation(d.resolveLink(o)) }.getOrDefault(-1)
                out.add(TocEntry(o.title ?: "", page, depth))
                walk(o.down, depth + 1, out)
            }
        }
        ArrayList<TocEntry>().also { walk(runCatching { d.loadOutline() }.getOrNull(), 0, it) }
    }

    override fun close() {
        thread.executor.execute { runCatching { doc.destroy() } }
        thread.close()
    }

    companion object {
        /** Opens [file], telling MuPDF what it is with [mime] (or the file's extension when null). */
        suspend fun open(file: File, mime: String?): MuBook = withContext(Dispatchers.IO) {
            val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "mupdf-${file.name}") }.asCoroutineDispatcher()
            try {
                val doc = withContext(thread) {
                    if (mime != null && mime != "image/*") Document.openDocument(file.absolutePath, mime) else Document.openDocument(file.absolutePath)
                }
                MuBook(doc, thread)
            } catch (e: Throwable) {
                thread.close()
                throw e
            }
        }

        /** The MIME type to open a book of [format] with, or null to let MuPDF go by the file's extension. */
        fun mimeFor(format: BookFormat?): String? = format?.takeIf { it.opener == BookFormat.Opener.MUPDF }?.mime

        /** Opens a book of the library (its readable copy, when it was converted on import). */
        suspend fun open(storage: Storage, book: BookEntity): MuBook =
            open(storage.book(book.openName), mimeFor(BookFormat.entries.firstOrNull { it.name == book.format }))

        const val META_TITLE = Document.META_INFO_TITLE
        const val META_AUTHOR = Document.META_INFO_AUTHOR
        const val META_FORMAT = Document.META_FORMAT
    }
}

data class TocEntry(val title: String, val page: Int, val depth: Int)

/** A drawn page and where its pictures are, in the bitmap's pixels. */
class RenderedPage(val bitmap: Bitmap, val pictures: List<android.graphics.Rect>)
