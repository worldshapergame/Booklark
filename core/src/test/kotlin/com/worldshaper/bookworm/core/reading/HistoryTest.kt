package com.worldshaper.bookworm.core.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HistoryTest {
    @Test fun goesBackAndForwardLikeABrowser() {
        val h = History()
        assertFalse(h.canGoBack)
        h.jumped(10, 200) // a footnote link
        h.jumped(200, 350) // then a chapter from the contents
        assertEquals(200, h.back(350))
        assertEquals(10, h.back(200))
        assertNull(h.back(10))
        assertEquals(200, h.forward(10))
        assertEquals(350, h.forward(200))
        assertFalse(h.canGoForward)
    }

    @Test fun aNewJumpForgetsWhereForwardWent() {
        val h = History()
        h.jumped(10, 200)
        h.back(200)
        assertTrue(h.canGoForward)
        h.jumped(12, 40)
        assertFalse(h.canGoForward)
        assertEquals(12, h.backTo)
    }

    @Test fun readingOnAfterAJumpGoesBackToWhereTheJumpStarted() {
        val h = History()
        h.jumped(10, 200)
        // pages 200..203 read by turning: going back still returns to page 10, and forward to where reading got to
        assertEquals(10, h.back(203))
        assertEquals(203, h.forward(10))
    }

    @Test fun keepsOnlyTheLastJumps() {
        val h = History(limit = 3)
        for (i in 0 until 10) h.jumped(i * 10, i * 10 + 5)
        var n = 0
        var at = 100
        while (true) { at = h.back(at) ?: break; n++ }
        assertEquals(3, n)
    }

    @Test fun understandsPagesAndPercentages() {
        assertEquals(119, GoTo.parse("120", 300))
        assertEquals(135, GoTo.parse("45%", 300))
        assertEquals(135, GoTo.parse(" 45 % ", 300))
        assertEquals(150, GoTo.parse("0,5", 300))
        assertEquals(299, GoTo.parse("100%", 300))
        assertEquals(0, GoTo.parse("1", 300))
        assertNull(GoTo.parse("0", 300))
        assertNull(GoTo.parse("301", 300))
        assertNull(GoTo.parse("chapter", 300))
        assertNull(GoTo.parse("150%", 300))
    }
}
