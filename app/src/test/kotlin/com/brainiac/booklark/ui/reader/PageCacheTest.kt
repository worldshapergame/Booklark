package com.brainiac.booklark.ui.reader

import androidx.compose.ui.graphics.ImageBitmap
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.doc.PageBox
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The pages the reader drew last are found again as they were drawn, and only so: not for another size, theme or look,
 * not once their book is laid out again (nor when drawn before that and kept after), and only the latest few.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PageCacheTest {
    private val theme = ReaderTheme.entries.first()
    private fun picture() = ImageBitmap(2, 2)

    @Test fun aPageIsFoundAsItWasDrawn() {
        val cache = PageCache<String>(kept = 6)
        val book = "book"
        val a = picture()
        cache.keep(book, 3, 100, 200, theme, false, true, false, look = 0, since = cache.generation(book), image = a)
        assertSame(a, cache.image(book, 3, 100, 200, theme, false, true, false, 0))
        // drawn otherwise: another page, size, theme, toning, kind of page, trim or look of its pictures
        assertNull(cache.image(book, 4, 100, 200, theme, false, true, false, 0))
        assertNull(cache.image(book, 3, 101, 200, theme, false, true, false, 0))
        assertNull(cache.image(book, 3, 100, 200, ReaderTheme.entries.last(), false, true, false, 0))
        assertNull(cache.image(book, 3, 100, 200, theme, true, true, false, 0))
        assertNull(cache.image(book, 3, 100, 200, theme, false, false, false, 0))
        assertNull(cache.image(book, 3, 100, 200, theme, false, true, true, 0))
        assertNull(cache.image(book, 3, 100, 200, theme, false, true, false, 1))
        // another copy of the book has pages of its own
        assertNull(cache.image("another copy", 3, 100, 200, theme, false, true, false, 0))
    }

    @Test fun aBookLaidOutAgainHasItsPagesDrawnAgain() {
        val cache = PageCache<String>(kept = 6)
        val book = "book"
        cache.keep(book, 0, 100, 200, theme, false, false, false, 0, cache.generation(book), picture())
        cache.keepBox(book, 0, false, PageBox(0f, 0f, 10f, 10f))
        // a drawing begun before the book is laid out again, finished after
        val since = cache.generation(book)
        cache.forget(book)
        assertNull(cache.image(book, 0, 100, 200, theme, false, false, false, 0))
        assertNull(cache.box(book, 0, false))
        cache.keep(book, 1, 100, 200, theme, false, false, false, 0, since, picture())
        assertNull("drawn from the old layout", cache.image(book, 1, 100, 200, theme, false, false, false, 0))
        // drawn from the new one: kept
        val b = picture()
        cache.keep(book, 1, 100, 200, theme, false, false, false, 0, cache.generation(book), b)
        assertSame(b, cache.image(book, 1, 100, 200, theme, false, false, false, 0))
    }

    @Test fun onlyTheLatestFewAreKept() {
        val cache = PageCache<String>(kept = 3)
        val pictures = (0 until 5).map { picture() }
        for ((i, p) in pictures.withIndex()) cache.keep("book", i, 100, 200, theme, false, true, false, 0, 0, p)
        assertNull(cache.image("book", 0, 100, 200, theme, false, true, false, 0))
        assertNull(cache.image("book", 1, 100, 200, theme, false, true, false, 0))
        for (i in 2 until 5) assertSame(pictures[i], cache.image("book", i, 100, 200, theme, false, true, false, 0))
        cache.clear()
        assertNull(cache.image("book", 4, 100, 200, theme, false, true, false, 0))
    }

    @Test fun aPageTranslationIsSetOnceForItsPicture() {
        val image = picture()
        val box = PageBox(0f, 0f, 100f, 200f)
        val over = OverPage(emptyList(), "it", serif = true)
        assertNull(OverDrawing.lately(over, image, box))
        val set = emptyList<SetBlock>()
        OverDrawing.keep(over, image, box, set)
        assertSame(set, OverDrawing.lately(over, image, box))
        // the same page box found again: still the same
        assertSame(set, OverDrawing.lately(over, image, PageBox(0f, 0f, 100f, 200f)))
        // a newer translation of the page, another picture of it, or another part of it: set again
        assertNull(OverDrawing.lately(OverPage(emptyList(), "it", serif = true), image, box))
        assertNull(OverDrawing.lately(over, picture(), box))
        assertNull(OverDrawing.lately(over, image, PageBox(0f, 0f, 100f, 150f)))
        assertNull(OverDrawing.lately(null, image, box))
    }
}
