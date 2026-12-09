package com.brainiac.booklark.ui.reader

import androidx.compose.ui.graphics.ImageBitmap
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PageBox
import java.util.WeakHashMap

/**
 * The pages drawn last, so that a page put on screen anew shows at once rather than blank until it is drawn again: when
 * the book is swapped for a newer copy of itself (the next part of its reflowed text, the whole of it once made, more of
 * its translation) the pages on show are drawn into it first, and the reader then finds them here.
 *
 * Small, since the pages on show hold their pictures anyway: a few beyond them. A book laid out again is forgotten
 * ([forget]), as its pages change, and a page drawn before that isn't kept; everything goes when the reader closes
 * ([clear]). [B] is the book (a [MuBook]; anything in tests).
 */
internal class PageCache<B : Any>(private val kept: Int) {
    /** One page's picture as the reader draws it: [fitted] for a fixed page fitted into its frame (with [trim]). */
    private data class Key(
        val book: Any, val index: Int, val width: Int, val height: Int, val theme: ReaderTheme, val tone: Boolean,
        val fitted: Boolean, val trim: Boolean, val look: Long,
    )

    private val images = object : LinkedHashMap<Key, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, ImageBitmap>?) = size > kept
    }
    /** How many times each book has been forgotten. */
    private val generations = WeakHashMap<B, Int>()
    private val boxes = object : LinkedHashMap<Triple<B, Int, Boolean>, PageBox>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<B, Int, Boolean>, PageBox>?) = size > 64
    }

    fun image(book: B, index: Int, width: Int, height: Int, theme: ReaderTheme, tone: Boolean, fitted: Boolean, trim: Boolean, look: Long): ImageBitmap? =
        synchronized(this) { images[Key(book, index, width, height, theme, tone, fitted, trim, look)] }

    /** Where [book] is at: taken before drawing a page, and given to [keep] with it. */
    fun generation(book: B): Int = synchronized(this) { generations[book] ?: 0 }

    /** Keeps [image], a page drawn when [book] was at [since] (not if it has been laid out again since). */
    fun keep(book: B, index: Int, width: Int, height: Int, theme: ReaderTheme, tone: Boolean, fitted: Boolean, trim: Boolean, look: Long, since: Int, image: ImageBitmap) {
        synchronized(this) {
            if ((generations[book] ?: 0) == since) images[Key(book, index, width, height, theme, tone, fitted, trim, look)] = image
        }
    }

    /** A fixed page's box (its margins trimmed when [trim]). */
    fun box(book: B, index: Int, trim: Boolean): PageBox? = synchronized(this) { boxes[Triple(book, index, trim)] }

    fun keepBox(book: B, index: Int, trim: Boolean, box: PageBox) {
        synchronized(this) { boxes[Triple(book, index, trim)] = box }
    }

    /** [book]'s pages, laid out again or closed. */
    fun forget(book: B) {
        synchronized(this) {
            generations[book] = (generations[book] ?: 0) + 1
            images.keys.removeAll { it.book === book }
            boxes.keys.removeAll { it.first === book }
        }
    }

    fun clear() {
        synchronized(this) {
            images.clear()
            boxes.clear()
        }
    }
}

/** The reader's pages drawn last (see [PageCache]). */
internal val drawnPages = PageCache<MuBook>(kept = 6)

/**
 * Draws page [index] of [mu] as the reader would (a fixed page [fitted] into its frame by [FixedPage], or flowing text),
 * and keeps it, unless it is kept already.
 */
internal suspend fun PageCache<MuBook>.draw(mu: MuBook, index: Int, width: Int, height: Int, theme: ReaderTheme, tone: Boolean, fitted: Boolean, trim: Boolean) {
    val look = mu.looks.value.of(index)
    if (image(mu, index, width, height, theme, tone, fitted, trim, look) != null) return
    val since = generation(mu)
    val box = if (!fitted) null else box(mu, index, trim)
        ?: (if (trim) mu.trimmedBox(index) else mu.bounds(index)).also { keepBox(mu, index, trim, it) }
    val image = renderPage(mu, index, width, height, theme, tone, box)
    keep(mu, index, width, height, theme, tone, fitted, trim, look, since, image)
}
