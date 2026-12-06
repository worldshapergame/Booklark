package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.core.reading.Ribbon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadingTest {
    @Test fun positionsRoundTrip() {
        for (p in listOf(ReadingPosition(0), ReadingPosition(41), ReadingPosition(12, 9_876_543_210L), ReadingPosition(3, -5)))
            assertEquals(p, ReadingPosition.parse(p.format()))
        assertNull(ReadingPosition.parse(null))
        assertNull(ReadingPosition.parse("mark:4"))
        assertNull(ReadingPosition.parse("page:-1"))
        assertEquals(ReadingPosition(7), ReadingPosition.parse("page:7;mark:oops"))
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
