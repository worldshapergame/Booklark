package com.brainiac.booklark.doc

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.FileStream
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Location
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Outline
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.RectI
import com.artifex.mupdf.fitz.StructuredTextWalker
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.reading.PageClean
import com.brainiac.booklark.core.reading.PageTrim
import com.brainiac.booklark.core.reading.ReadingPosition
import com.brainiac.booklark.core.reading.Relocate
import com.brainiac.booklark.core.text.PageText
import com.brainiac.booklark.core.text.PageTextBuilder
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.vision.Raster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    /**
     * For a PDF opened reflowed (see [Reflowed]): how this flowing text's pages answer to the PDF's. Positions are
     * then kept in the PDF's pages, so the same bookmark, note or place works with the book reflowed or not.
     */
    var origin: Origin? = null
        internal set

    /** The page of this layout each PDF page's text begins on, as they are asked for. */
    private val anchors = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    private suspend fun anchorPage(pdfPage: Int): Int = anchors[pdfPage] ?: run { d ->
        runCatching { d.pageNumberFromLocation(d.resolveLink("#p$pdfPage")) }.getOrDefault(-1)
    }.also { anchors[pdfPage] = it }

    /** The PDF page the text on page [page] of this layout comes from (for a reflowed PDF). */
    suspend fun originOf(page: Int): Int {
        val o = origin ?: return page
        val a = o.anchored
        if (a.isEmpty()) return 0
        // the last PDF page whose text begins on or before this page
        var lo = 0
        var hi = a.size - 1
        var found = a[0]
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = anchorPage(a[mid])
            if (p in 0..page) { found = a[mid]; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }

    /** The page of this layout where PDF page [pdfPage]'s text begins (for a reflowed PDF). */
    suspend fun pageOfOrigin(pdfPage: Int): Int {
        val o = origin ?: return pdfPage
        val a = o.anchored
        if (a.isEmpty()) return 0
        // the PDF page itself, or the next one with any text when it has none
        val i = a.indexOfFirst { it >= pdfPage }.let { if (it < 0) a.size - 1 else it }
        return anchorPage(a[i]).coerceAtLeast(0)
    }

    suspend fun <T> run(block: (Document) -> T): T = withContext(thread) { block(doc) }

    /**
     * Pictures drawn in place of the pages' own (their enhanced copies), asked for on the book's thread as each page is
     * drawn; null: the pages are drawn as they are.
     */
    @Volatile var swaps: PictureSwaps? = null
        set(value) {
            if (field === value) return
            field = value
            _looks.update { Looks(it.all + 1, emptyMap()) }
        }

    /**
     * Pages drawn for reading are cleaned up as they are drawn (see [PageClean]): the paper made white, the type darker
     * and crisper, photographs left as they are.
     */
    @Volatile var cleaned: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            _looks.update { Looks(it.all + 1, emptyMap()) }
        }

    /** Each page's paper and type, from the first time it was drawn whole, so its close-ups are cleaned alike. */
    private val cleanTones = java.util.concurrent.ConcurrentHashMap<Int, PageClean.Tones>()

    private val _looks = MutableStateFlow(Looks(0, emptyMap()))

    /** Changes when what pages look like changes (their pictures enhanced, or no longer), so they are drawn again. */
    val looks: StateFlow<Looks> = _looks.asStateFlow()

    /** Page [index] looks different now: it is drawn again. */
    fun redraw(index: Int) = _looks.update { Looks(it.all, it.pages + (index to (it.pages[index] ?: 0) + 1)) }

    /** The pictures page [index] draws, where they are (stencils, which only lend their shape to a colour, left out). */
    suspend fun pictures(index: Int): List<PagePicture> = run { d ->
        val page = d.loadPage(index)
        try {
            PictureCollector().also { page.run(it, Matrix.Identity(), null) }.found
        } finally { page.destroy() }
    }

    /** [picture]'s pixels, as found on its page (null when MuPDF can't give them as colours). */
    suspend fun pixels(picture: PagePicture): Raster? = run { picture.image?.let(::rasterOf) }

    /**
     * Lays a reflowable book out for a page of [width]×[height] points with [em]-point type, styled with [css]
     * on top of the book's own styles (or instead of them when [publisherCss] is false).
     */
    suspend fun layout(width: Float, height: Float, em: Float, css: String? = null, publisherCss: Boolean = true) = run {
        texts.clear()
        links.clear()
        anchors.clear()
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
     * Draws page [index] (or just its [box], in points) as large as fits in [maxWidth]×[maxHeight] pixels, on white,
     * with where its pictures are so a theme can recolour the page around them.
     */
    suspend fun renderFit(
        index: Int, maxWidth: Int, maxHeight: Int, box: PageBox? = null, swapped: Boolean = true, clean: Boolean = false,
    ): RenderedPage {
        val b = box ?: bounds(index)
        val scale = minOf(maxWidth / b.width, maxHeight / b.height)
        return renderArea(index, b, scale, 0, 0, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), swapped, clean)
    }

    /**
     * Draws part of page [index]: the page's [box] scaled by [scale] makes a picture whose top-left is (0, 0), and
     * the [width]×[height] pixels from ([x], [y]) of it are drawn (white where the page doesn't reach). For sharp
     * close-ups when zoomed in. Pictures come back in the drawn bitmap's pixels. Pictures with enhanced copies (see
     * [swaps]) are drawn as those, unless [swapped] is false. With [clean], the page is cleaned up when [cleaned] is
     * on (for the reader's own pages: not for recognising or copying them).
     */
    suspend fun renderArea(
        index: Int, box: PageBox, scale: Float, x: Int, y: Int, width: Int, height: Int, swapped: Boolean = true,
        clean: Boolean = false,
    ): RenderedPage {
        val drawn = drawArea(index, box, scale, x, y, width, height, swapped)
        if (!clean || !swapped || !cleaned) return drawn
        val whole = x <= 0 && y <= 0 && width >= box.width * scale - 2f && height >= box.height * scale - 2f
        return withContext(Dispatchers.Default) { cleanUp(index, drawn, whole) }
    }

    private suspend fun drawArea(
        index: Int, box: PageBox, scale: Float, x: Int, y: Int, width: Int, height: Int, swapped: Boolean,
    ): RenderedPage = run { d ->
        val page = d.loadPage(index)
        try {
            val m = Matrix(scale, 0f, 0f, scale, -box.x0 * scale, -box.y0 * scale)
            val bmp = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            // the enhanced copies of its pictures, if any (a page is drawn as it is when they can't be had)
            val swaps = if (!swapped) emptyList() else swaps?.let { runCatching { it.forPage(index) }.getOrNull() }.orEmpty()
            val dev = AndroidDrawDevice(bmp, x, y, true)
            try {
                page.run(if (swaps.isEmpty()) dev else SwapDevice(dev, swaps, scale, m.e, m.f), m, null)
                dev.close()
            } finally { dev.destroy() }
            RenderedPage(bmp, pictures(page, m, x, y))
        } finally { page.destroy() }
    }

    /**
     * [drawn] cleaned up in place (see [PageClean]), its photographs put back as they were. The page's tones are
     * taken from it when it is the [whole] page, and kept for its close-ups.
     */
    private fun cleanUp(index: Int, drawn: RenderedPage, whole: Boolean): RenderedPage {
        val bmp = drawn.bitmap
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        // the photographs on it, kept as they are
        val photos = drawn.pictures.mapNotNull { r ->
            val c = android.graphics.Rect(r)
            if (!c.intersect(0, 0, w, h) || c.width() < 8 || c.height() < 8) return@mapNotNull null
            val step = maxOf(1, (c.width() * c.height() / 4000.0).let { kotlin.math.sqrt(it) }.toInt())
            val samples = ArrayList<Int>()
            for (yy in c.top until c.bottom step step) for (xx in c.left until c.right step step) samples += px[yy * w + xx]
            if (!com.brainiac.booklark.core.reading.PagePicture.isPhoto(samples.toIntArray())) return@mapNotNull null
            c to IntArray(c.width() * c.height()).also { bmp.getPixels(it, 0, c.width(), c.left, c.top, c.width(), c.height()) }
        }
        val tones = cleanTones[index] ?: PageClean.tones(px).also { if (whole) cleanTones[index] = it }
        PageClean.apply(px, w, h, tones)
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        for ((c, kept) in photos) bmp.setPixels(kept, 0, c.width(), c.left, c.top, c.width(), c.height())
        return drawn
    }

    private fun pictures(page: com.artifex.mupdf.fitz.Page, m: Matrix, x: Int, y: Int): List<android.graphics.Rect> {
        val pictures = ArrayList<android.graphics.Rect>()
        runCatching {
            val text = page.toStructuredText("preserve-images")
            try {
                text.walk(object : StructuredTextWalker {
                    override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) {
                        val p = RectI(Rect(bbox).transform(m))
                        pictures.add(android.graphics.Rect(p.x0 - x, p.y0 - y, p.x1 - x, p.y1 - y))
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
        return pictures
    }

    /** The whole of page [index], in points. */
    suspend fun bounds(index: Int): PageBox = run { d ->
        val page = d.loadPage(index)
        try { page.bounds.let { PageBox(it.x0, it.y0, it.x1, it.y1) } } finally { page.destroy() }
    }

    private val trimmed = java.util.concurrent.ConcurrentHashMap<Int, PageBox>()
    private val texts = java.util.concurrent.ConcurrentHashMap<Int, PageText>()
    private val links = java.util.concurrent.ConcurrentHashMap<Int, List<PageLink>>()

    /** The links on page [index] (the current layout's, for reflowable books): footnote marks, contents entries, web addresses. */
    suspend fun links(index: Int): List<PageLink> {
        links[index]?.let { return it }
        val found = run { d ->
            val page = d.loadPage(index)
            try {
                page.links.orEmpty().map { k ->
                    val b = k.bounds
                    val dest = if (k.isExternal) null else runCatching { d.resolveLinkDestination(k) }.getOrNull()
                    val to = if (k.isExternal) null else {
                        (dest?.let { runCatching { d.pageNumberFromLocation(it) }.getOrNull() }
                            ?: runCatching { d.pageNumberFromLocation(d.resolveLink(k)) }.getOrNull())?.takeIf { it >= 0 }
                    }
                    val y = if (to != null && dest != null && dest.hasY()) dest.y else Float.NaN
                    PageLink(PageBox(b.x0, b.y0, b.x1, b.y1), to, if (k.isExternal) k.uri else null, y)
                }
            } finally { page.destroy() }
        }
        if (links.size > 24) links.clear()
        links[index] = found
        return found
    }

    /**
     * Page [index]'s text and where every letter is on it, in points (the current layout's, for reflowable books).
     * Kept for the pages being read; a search going through the whole book passes [keep] false.
     */
    suspend fun text(index: Int, keep: Boolean = true): PageText {
        texts[index]?.let { return it }
        val t = run { d ->
            val page = d.loadPage(index)
            try {
                val st = page.toStructuredText()
                try {
                    val b = PageTextBuilder()
                    st.walk(object : StructuredTextWalker {
                        override fun onChar(c: Int, origin: Point, font: Font, size: Float, quad: Quad, argb: Int, flags: Int, bidi: Int) {
                            b.char(c, minOf(quad.ul_x, quad.ll_x), minOf(quad.ul_y, quad.ur_y), maxOf(quad.ur_x, quad.lr_x), maxOf(quad.ll_y, quad.lr_y))
                        }
                        override fun endLine() = b.lineBreak()
                        override fun endTextBlock() = b.lineBreak()
                        override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) {}
                        override fun beginTextBlock(bbox: Rect, justify: Int) {}
                        override fun beginLine(bbox: Rect, wmode: Int, dir: Point) {}
                        override fun beginStruct(standard: String?, raw: String?, index: Int) {}
                        override fun endStruct() {}
                        override fun onVector(bbox: Rect, info: StructuredTextWalker.VectorInfo, argb: Int) {}
                    })
                    b.build()
                } finally { st.destroy() }
            } finally { page.destroy() }
        }
        // a page that is a picture of text: what was recognised on it, when it has been
        val had = if (t.text.any { it.isLetterOrDigit() }) t else pictureText?.invoke(index) ?: t
        // a page still without text isn't remembered while its text may yet be recognised
        if (keep && (had.text.isNotBlank() || pictureText == null)) {
            if (texts.size > 24) texts.clear()
            texts[index] = had
        }
        return had
    }

    /**
     * The text recognised on a page that is a picture of text (a scan), when it has been: used for such pages by
     * [text], so they can be selected, marked and searched. Pages without text aren't remembered while this is set,
     * so that one recognised later is found.
     */
    @Volatile var pictureText: (suspend (Int) -> PageText?)? = null

    /** Forgets page [index]'s text, which has just been recognised. */
    fun forgetText(index: Int) { texts.remove(index) }

    /**
     * Page [index] without its blank margins: what is printed on it, with a little room left around. Found by drawing
     * the page small and looking for ink, so it works for scans too. Remembered per page.
     */
    suspend fun trimmedBox(index: Int): PageBox {
        trimmed[index]?.let { return it }
        val full = bounds(index)
        val scale = 160f / full.width
        val small = renderArea(index, full, scale, 0, 0, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1))
        val bmp = small.bitmap
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        bmp.recycle()
        val ink = PageTrim.inkBox(px, w, h)
        val box = if (ink == null) full else PageBox(
            full.x0 + ink[0] / scale, full.y0 + ink[1] / scale, full.x0 + ink[2] / scale, full.y0 + ink[3] / scale,
        ).padded(full, 0.025f)
        trimmed[index] = box
        return box
    }

    /**
     * [page] as a position that outlasts this layout and closing the book. MuPDF's own bookmarks for reflowable books
     * point into the laid-out text in memory, so they are lost when the book is closed or restyled; this keeps the
     * chapter, how far through it the page begins and the page's first words instead.
     */
    suspend fun positionOf(page: Int): ReadingPosition {
        if (!reflowable) return ReadingPosition(page)
        val (chapter, inChapter, count) = run { d ->
            val loc = d.locationFromPageNumber(page)
            Triple(loc.chapter.coerceAtLeast(0), loc.page.coerceAtLeast(0), d.countPages(loc.chapter.coerceAtLeast(0)))
        }
        val quote = runCatching { Relocate.quoteOf(text(page).text) }.getOrNull()
        return ReadingPosition(originOf(page), chapter, Relocate.along(inChapter, count), quote)
    }

    /**
     * The page [position] is on in the current layout: for reflowable books the page where its first words now are,
     * looked for around where it would be from how far through its chapter it was.
     */
    suspend fun pageOf(position: ReadingPosition): Int {
        val last = (pageCount() - 1).coerceAtLeast(0)
        val chapter = position.chapter
        val along = position.along
        // a page number alone: of the PDF, for a reflowed one
        val byPage = if (origin != null) pageOfOrigin(position.page).coerceIn(0, last) else position.page.coerceIn(0, last)
        if (!reflowable) return byPage
        val origin = origin
        if (origin != null) {
            // a reflowed PDF: from where the PDF page's text begins (the same in the whole book and in a part of it)
            val quote = position.quote ?: return byPage
            return Relocate.find(quote, Relocate.order(byPage, 0, last)) { p -> runCatching { text(p, keep = false).text }.getOrNull() } ?: byPage
        }
        if (chapter == null || along == null) return byPage
        val (start, count) = run { d ->
            val c = chapter.coerceIn(0, (d.countChapters() - 1).coerceAtLeast(0))
            d.pageNumberFromLocation(Location(c, 0)) to d.countPages(c)
        }
        if (start < 0 || count <= 0) return byPage
        val guess = Relocate.guess(along, start, count)
        val quote = position.quote ?: return guess
        return Relocate.find(quote, Relocate.order(guess, start, start + count - 1)) { p ->
            runCatching { text(p, keep = false).text }.getOrNull()
        } ?: guess
    }

    /** The page's size in points. */
    suspend fun pageSize(index: Int): Pair<Float, Float> = bounds(index).let { it.width to it.height }

    suspend fun outline(): List<TocEntry> {
        // a reflowed PDF has the PDF's contents, each entry where its page's text begins; or, without any, its headings
        val o = origin
        if (o != null && o.toc.isNotEmpty()) {
            // in a part of the book reflowed by itself, only what it holds can be gone to
            return o.toc.map { it.copy(page = if (it.page < 0 || o.window?.contains(it.page) == false) -1 else pageOfOrigin(it.page)) }
        }
        return ownOutline()
    }

    private suspend fun ownOutline(): List<TocEntry> = run { d ->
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
        /** Opens [file]; [mime] says what it is when MuPDF can't tell from the file itself. */
        suspend fun open(file: File, mime: String?): MuBook = withContext(Dispatchers.IO) {
            val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "mupdf-${file.name}") }.asCoroutineDispatcher()
            try {
                val doc = withContext(thread) {
                    // openDocument(path, String) takes an accelerator file, not a type, and MuPDF 1.28's binding aborts the
                    // whole app when given one. So books open by path (MuPDF goes by the content and the extension), and the
                    // type is only tried after that fails, through a stream, where it really is the type.
                    runCatching { Document.openDocument(file.absolutePath) }.getOrElse { first ->
                        if (mime == null || mime == "image/*") throw first
                        Document.openDocument(FileStream(file, "r"), mime)
                    }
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
        suspend fun open(storage: Storage, book: BookEntity): MuBook {
            if (!withContext(Dispatchers.IO) { storage.hasFile(book) }) throw NotOnThisPhone()
            return open(storage.book(book.openName), mimeFor(BookFormat.entries.firstOrNull { it.name == book.format }))
        }

        const val META_TITLE = Document.META_INFO_TITLE
        const val META_AUTHOR = Document.META_INFO_AUTHOR
        const val META_FORMAT = Document.META_FORMAT
    }
}

data class TocEntry(val title: String, val page: Int, val depth: Int)

/** A book of the library whose file isn't on this phone: the library came back from Google's backup without it. */
class NotOnThisPhone : java.io.FileNotFoundException(
    "Its place, notes and bookmarks came back from a backup, but the book's file didn't. Add the same file again " +
        "(the library's + button) and it opens where you left off."
)

/**
 * A link on a page: where it is, in points, and where it goes: a [page] of the book (at height [y] on it, when the link
 * says) or a web address ([uri]).
 */
data class PageLink(val box: PageBox, val page: Int?, val uri: String?, val y: Float = Float.NaN) {
    fun covers(x: Float, y: Float, slack: Float) = x >= box.x0 - slack && x <= box.x1 + slack && y >= box.y0 - slack && y <= box.y1 + slack
}

/** A rectangle of a page, in points. */
data class PageBox(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width get() = (x1 - x0).coerceAtLeast(1f)
    val height get() = (y1 - y0).coerceAtLeast(1f)

    /** Grown by [share] of the page's size on every side, but never past [page]. */
    fun padded(page: PageBox, share: Float): PageBox {
        val m = maxOf(page.width, page.height) * share
        return PageBox(maxOf(page.x0, x0 - m), maxOf(page.y0, y0 - m), minOf(page.x1, x1 + m), minOf(page.y1, y1 + m))
    }
}

/** A drawn page and where its pictures are, in the bitmap's pixels. */
class RenderedPage(val bitmap: Bitmap, val pictures: List<android.graphics.Rect>)
