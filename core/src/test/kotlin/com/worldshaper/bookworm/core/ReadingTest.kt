package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.core.reading.Relocate
import com.worldshaper.bookworm.core.reading.Ribbon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadingTest {
    @Test fun positionsRoundTrip() {
        val cases = listOf(
            ReadingPosition(0), ReadingPosition(41), ReadingPosition(12, chapter = 3, along = 0.25f),
            ReadingPosition(5, chapter = 0, along = 0.5f, quote = "It was; a quiet: morning — 100% “sure” & ünïcode"),
        )
        for (p in cases) assertEquals(p, ReadingPosition.parse(p.format()))
        assertNull(ReadingPosition.parse(null))
        assertNull(ReadingPosition.parse("mark:4"))
        assertNull(ReadingPosition.parse("page:-1"))
        assertEquals(ReadingPosition(7), ReadingPosition.parse("page:7;mark:oops"))
        // the MuPDF bookmarks older versions saved only meant something while the book was open
        assertEquals(ReadingPosition(12), ReadingPosition.parse("page:12;mark:9876543210"))
        assertEquals(ReadingPosition(2, chapter = 1, along = 1f), ReadingPosition.parse("page:2;ch:1;at:7.5;q:"))
    }

    @Test fun aReflowedPageIsFoundByItsFirstWords() {
        val quote = Relocate.quoteOf("  The rows of trees\nstood still and the grass was wet. Birds sang")!!
        assertEquals("The rows of trees stood still and the gr", quote)
        val pages = listOf(
            "It was a quiet morning. The rows of trees stood still and the grass was wet.",
            "Birds sang in the hedges.",
            "Later. The rows of trees stood still and the grass was wet again.",
        )
        // the same words twice in the book: the place nearest the guess
        assertEquals(0, Relocate.find(quote, Relocate.order(1, 0, 2)) { pages[it] })
        assertEquals(2, Relocate.find(quote, Relocate.order(2, 0, 2)) { pages[it] })
        // the words begin at the end of a page and go on over the page
        val split = listOf("Last words of a page. The rows of trees stood", "still and the grass was wet.")
        assertEquals(0, Relocate.find(quote, Relocate.order(1, 0, 1)) { split[it] })
        // a page holding all of them beats a nearer one merely ending with their first few words
        val echo = listOf("Down by the river. The rows of trees", "The rows of trees stood still and the grass was wet.")
        assertEquals(1, Relocate.find(quote, Relocate.order(0, 0, 1)) { echo[it] })
        assertNull(Relocate.find("Words that are not in the book", listOf(0, 1, 2)) { pages[it] })
        assertNull(Relocate.find(quote, listOf(0)) { null })

        assertEquals(listOf(5, 4, 6, 3, 7, 8), Relocate.order(5, 3, 8, reach = 3))
        assertEquals(10 + 25, Relocate.guess(Relocate.along(25, 100), 10, 100))
        assertEquals(10 + 99, Relocate.guess(1f, 10, 100))
        assertEquals(0, Relocate.guess(0.7f, 0, 0))
    }

    @Test fun opensAtRibbonElseLastPage() {
        assertEquals(120, Ribbon.startPage(ribbon = 120, last = 200, pages = 300))
        assertEquals(200, Ribbon.startPage(ribbon = null, last = 200, pages = 300))
        assertEquals(0, Ribbon.startPage(null, null, 300))
        assertEquals(9, Ribbon.startPage(ribbon = 50, last = null, pages = 10))
        assertEquals(0, Ribbon.startPage(ribbon = 5, last = 7, pages = 0))
    }

    @Test fun ribbonFollowsReadingButNotLookups() {
        assertEquals(121, Ribbon.follow(120, from = 120, to = 121))
        assertEquals(120, Ribbon.follow(120, from = 120, to = 119), "flipping back leaves it")
        assertEquals(120, Ribbon.follow(120, from = 120, to = 180), "a jump leaves it")
        assertEquals(120, Ribbon.follow(120, from = 60, to = 61), "reading elsewhere leaves it")
        assertEquals(122, Ribbon.follow(120, from = 120, to = 122, step = 2), "a two-page spread turn")
        // look something up and come back: the ribbon carries on from where it was
        var r = 120
        for ((a, b) in listOf(120 to 40, 40 to 41, 41 to 120, 120 to 121, 121 to 122)) r = Ribbon.follow(r, a, b)
        assertEquals(122, r)
    }

    @Test fun progressComesFromTheRibbon() {
        assertEquals(0.5f, Ribbon.progress(ribbon = 50, current = 90, pages = 101))
        assertEquals(0.9f, Ribbon.progress(ribbon = null, current = 90, pages = 101))
        assertEquals(1f, Ribbon.progress(null, 0, 1))
    }

    @Test fun offersToMoveTheRibbonWhenReadingAhead() {
        assertTrue(Ribbon.offerMove(ribbon = 100, current = 160, streak = 3))
        assertFalse(Ribbon.offerMove(ribbon = 100, current = 160, streak = 2))
        assertFalse(Ribbon.offerMove(ribbon = 100, current = 40, streak = 10), "re-reading behind the ribbon")
        assertFalse(Ribbon.offerMove(ribbon = 100, current = 101, streak = 5))
    }
}
