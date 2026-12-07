package com.worldshaper.bookworm.core.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadsTest {
    @Test fun onePageAtATime() {
        val s = Spreads(5)
        assertEquals(5, s.sheets)
        assertEquals(3, s.sheetOf(3))
        assertEquals(3 to null, s.sides(3))
        assertEquals(4, s.sheetOf(99))
    }

    @Test fun twoAtATimeFromTheFirstPage() {
        val s = Spreads(5, double = true)
        assertEquals(3, s.sheets)
        assertEquals(listOf(0 to 1, 2 to 3, 4 to null), (0 until s.sheets).map { s.sides(it) })
        assertEquals(listOf(0, 0, 1, 1, 2), (0 until 5).map { s.sheetOf(it) })
        assertEquals(4, s.firstPage(2)); assertEquals(3, s.lastPage(1))
        assertEquals(2, Spreads(4, double = true).sheets)
    }

    @Test fun theCoverStandsAlone() {
        val s = Spreads(6, double = true, coverAlone = true)
        assertEquals(4, s.sheets)
        assertEquals(listOf(null to 0, 1 to 2, 3 to 4, 5 to null), (0 until s.sheets).map { s.sides(it) })
        assertEquals(listOf(0, 1, 1, 2, 2, 3), (0 until 6).map { s.sheetOf(it) })
        assertEquals(listOf(1, 2), s.pagesOf(1))
        assertEquals(0, s.firstPage(0))
        // every page is on exactly one sheet, in order
        for (n in 1..9) for (cover in listOf(false, true)) {
            val t = Spreads(n, double = true, coverAlone = cover)
            assertEquals((0 until n).toList(), (0 until t.sheets).flatMap { t.pagesOf(it) })
            for (p in 0 until n) assertTrue(p in t.pagesOf(t.sheetOf(p)))
        }
    }

    @Test fun anEmptyBookStillHasASheet() {
        assertEquals(1, Spreads(0, double = true).sheets)
        assertEquals(emptyList<Int>(), Spreads(0).pagesOf(0))
    }

    @Test fun onlyAWideScreenTakesTwoPages() {
        assertTrue(Spreads.roomForTwo(840f, 390f))
        assertFalse("a phone held upright", Spreads.roomForTwo(390f, 840f))
        assertFalse("a big but squarish tablet", Spreads.roomForTwo(800f, 760f))
        assertFalse("too narrow for two", Spreads.roomForTwo(500f, 300f))
    }
}
