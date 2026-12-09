package com.brainiac.booklark.enhance

import android.graphics.Bitmap
import android.util.Log
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PagePicture
import com.brainiac.booklark.doc.PictureSwaps
import com.brainiac.booklark.vision.Pictures
import com.brainiac.booklark.vision.Raster
import com.brainiac.booklark.vision.UpscalePlan
import com.brainiac.booklark.vision.Upscaler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One open book's pictures made larger with [kind]'s model as it is read: the pages on show first, then the next
 * [AHEAD]. A picture is enhanced when it is set small for its pixels ([UpscalePlan]) and, with the Faithful model, is
 * type or a drawing rather than a photograph. The copies are drawn in place of the originals ([PictureSwaps]).
 */
class BookPictures internal constructor(
    private val enhancement: Enhancement,
    private val mu: MuBook,
    val kind: Upscaler.Kind,
    val pages: EnhancedPages,
) : PictureSwaps {
    /** The page whose pictures are being made larger, and how far it has got (0..1). */
    data class Working(val page: Int, val done: Float)

    private val _working = MutableStateFlow<Working?>(null)
    val working: StateFlow<Working?> = _working.asStateFlow()

    /** What went wrong, to be said once. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()
    fun told() { _problem.value = null }

    private data class Place(val shown: List<Int>, val page: Int, val pages: Int) {
        /** The pages to have ready: those on show, then the next few. */
        val wanted: List<Int> get() = (shown + ((page + 1)..(page + AHEAD))).distinct().filter { it in 0 until pages }
    }

    private val place = MutableStateFlow<Place?>(null)

    /** The reader shows [shown] (the page turned to, [page], among them) of a book of [pages]. */
    fun follow(shown: Collection<Int>, page: Int, pages: Int) {
        place.value = Place(shown.sorted(), page, pages)
    }

    // ---- drawing (on the book's thread) ----

    /** The copies loaded for drawing, the pages drawn last kept. */
    private val loaded = object : LinkedHashMap<Int, List<Pair<PagePicture, Image>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<Pair<PagePicture, Image>>>): Boolean {
            val drop = size > KEEP_LOADED
            if (drop) eldest.value.forEach { it.second.destroy() }
            return drop
        }
    }

    override fun forPage(index: Int): List<Pair<PagePicture, Image>> {
        loaded[index]?.let { return it }
        // a page not done yet is looked for again the next time it is drawn
        val page = pages.page(index) ?: return emptyList()
        val list = page.pictures.mapNotNull { p ->
            runCatching {
                val m = Matrix(p.at[0], p.at[1], p.at[2], p.at[3], p.at[4], p.at[5])
                PagePicture(p.w, p.h, m) to Image(File(pages.dir, p.file).path)
            }.onFailure { Log.w(Enhancement.TAG, "page ${index + 1}: ${p.file} not loaded", it) }.getOrNull()
        }
        loaded[index] = list
        return list
    }

    // ---- making them ----

    /** Enhances the pages wanted as the reader goes, until [scope] ends. */
    fun start(scope: CoroutineScope): Job = scope.launch {
        val failed = HashSet<Int>()
        while (isActive) {
            val at = place.value ?: place.first { it != null }!!
            val next = withContext(Dispatchers.IO) { at.wanted.firstOrNull { it !in failed && !pages.done(it) } }
            if (next == null) {
                place.first { it != at }
                continue
            }
            try {
                prepare(next) { place.value?.wanted?.contains(next) != true }
            } catch (e: CancellationException) {
                // the reader went elsewhere: the page waits until it is near again
                if (!isActive) throw e
            } catch (e: OutOfMemoryError) {
                failed += next
                _problem.value = "A picture on page ${next + 1} was too large to enhance on this phone"
            } catch (e: LinkageError) {
                Log.w(Enhancement.TAG, "no upscaling library", e)
                _problem.value = "Pictures can't be enhanced on this phone"
                return@launch
            } catch (e: Exception) {
                Log.w(Enhancement.TAG, "page ${next + 1} wasn't enhanced", e)
                failed += next
                _problem.value = "Page ${next + 1}'s pictures couldn't be enhanced"
            }
        }
    }

    /**
     * Makes page [index]'s pictures larger, unless [moved] says the reader has gone elsewhere. The book open twice (read,
     * and a copy being saved) never makes the same page in both at once: the second to come finds it made.
     */
    internal suspend fun prepare(index: Int, moved: () -> Boolean = { false }) = enhancement.alone(pages.dir, index) {
        if (withContext(Dispatchers.IO) { pages.done(index) }) {
            // made meanwhile by the other: drawn with it
            mu.run { loaded.remove(index)?.forEach { it.second.destroy() } }
            mu.redraw(index)
        } else {
            make(index, moved)
        }
    }

    private suspend fun make(index: Int, moved: () -> Boolean) {
        val job = currentCoroutineContext().job
        val stop = { !job.isActive || moved() }
        _working.value = Working(index, 0f)
        try {
            val found = mu.pictures(index)
            // those set small enough on the page for their pixels, and how much each needs (not those under a finer
            // picture, as the paper of a layered scan is under its type: they don't show)
            val wanted = wanted(found)
            val total = wanted.sumOf { (p, _) -> p.width.toDouble() * p.height }.coerceAtLeast(1.0)
            var before = 0.0
            val made = ArrayList<EnhancedPages.Picture>()
            for ((n, w) in wanted.withIndex()) {
                val (p, factor) = w
                val area = p.width.toDouble() * p.height
                if (stop()) throw CancellationException("moved on")
                val pixels = mu.pixels(p)
                if (pixels != null && UpscalePlan.worth(kind, Pictures.kind(pixels))) {
                    val big = enhancement.upscale(kind, pixels, factor, stop) { f ->
                        _working.value = Working(index, ((before + f * area) / total).toFloat())
                    }
                    val file = withContext(Dispatchers.IO) { write(big, index, n) }
                    made += EnhancedPages.Picture(p.width, p.height, listOf(p.at.a, p.at.b, p.at.c, p.at.d, p.at.e, p.at.f), file.name)
                }
                before += area
            }
            withContext(Dispatchers.IO) { pages.save(index, EnhancedPages.Page(made)) }
            // drawn anew with the copies
            mu.run { loaded.remove(index)?.forEach { it.second.destroy() } }
            if (made.isNotEmpty()) mu.redraw(index)
            enhancement.makeRoom()
        } finally {
            _working.value = null
        }
    }

    /** The page a copy of the book is being written from, kept until it is written. */
    @Volatile internal var holding: Int? = null

    /** Whether page [page] of the pictures in [dir] is one this book needs now (on show, near, or being copied). */
    internal fun keeps(dir: File, page: Int): Boolean =
        dir == pages.dir && (page == holding || page in place.value?.wanted.orEmpty())

    /** The pictures made larger on page [index], if it is done. */
    suspend fun on(index: Int): EnhancedPages.Page? = withContext(Dispatchers.IO) { pages.page(index) }

    /** Lets go of the copies loaded for drawing. */
    suspend fun close() {
        enhancement.closed(this)
        mu.run { loaded.values.forEach { l -> l.forEach { it.second.destroy() } }; loaded.clear() }
    }

    private fun write(r: Raster, index: Int, n: Int): File {
        // JPEG, unless the picture lets the page show through
        val opaque = r.pixels.all { it ushr 24 == 0xFF }
        val bmp = Bitmap.createBitmap(r.pixels, r.width, r.height, Bitmap.Config.ARGB_8888)
        try {
            val f = pages.file(index, n, if (opaque) "jpg" else "png")
            val tmp = File(f.path + ".tmp")
            tmp.outputStream().buffered().use { bmp.compress(if (opaque) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, QUALITY, it) }
            if (!tmp.renameTo(f)) { tmp.delete(); error("couldn't keep ${f.name}") }
            return f
        } finally {
            bmp.recycle()
        }
    }

    companion object {
        /**
         * Of a page's pictures ([found], in the order they are drawn), those worth making larger and by how much: set
         * small enough on the page for their pixels, and not under a finer picture (the paper of a layered scan,
         * under its type, doesn't show).
         */
        fun wanted(found: List<PagePicture>): List<Pair<PagePicture, Int>> {
            val placed = found.map { p -> p.box.let { b -> UpscalePlan.Placed(b.x0, b.y0, b.x1, b.y1, ppi(p)) } }
            return found.withIndex().mapNotNull { (i, p) ->
                val factor = UpscalePlan.factor(p.width, p.height, p.widthPt, p.heightPt)
                if (factor > 1 && !UpscalePlan.hidden(placed, i)) p to factor else null
            }
        }

        private fun ppi(p: PagePicture) =
            minOf(p.width / (p.widthPt / 72f).coerceAtLeast(0.01f), p.height / (p.heightPt / 72f).coerceAtLeast(0.01f))

        /** Pages ahead of the one being read that are made ready. */
        const val AHEAD = 2
        private const val KEEP_LOADED = 6
        private const val QUALITY = 90
    }
}
