package com.worldshaper.bookworm.core.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadingTimeTest {
    private val minute = 60_000L

    @Test fun countsTheTimeBetweenPages() {
        val c = ReadingClock()
        c.resume(0)
        c.read(1 * minute, page = true)
        c.read(3 * minute, page = true)
        assertEquals(3 * minute to 2, c.take())
        assertEquals(0L to 0, c.take())
    }

    @Test fun aBookLeftOpenCountsOnlyUpToTheCap() {
        val c = ReadingClock(idleCap = 4 * minute)
        c.resume(0)
        c.read(60 * minute, page = true) // an hour on one page: someone walked away
        assertEquals(4 * minute to 1, c.take())
    }

    @Test fun timeOffScreenIsNotCounted() {
        val c = ReadingClock()
        c.resume(0)
        c.pause(2 * minute)
        c.read(30 * minute, page = true) // turned straight after coming back: the time away doesn't count
        c.resume(30 * minute)
        c.read(31 * minute, page = true)
        assertEquals(3 * minute to 2, c.take())
    }

    @Test fun paceNeedsEnoughReadingToGoOn() {
        assertNull(ReadingPace.perPage(10 * minute, 3))
        assertNull(ReadingPace.perPage(minute, 20))
        assertEquals(minute / 2, ReadingPace.perPage(10 * minute, 20))
        assertEquals(15 * minute, ReadingPace.left(30, minute / 2))
    }

    @Test fun saysHowLongInWords() {
        fun words(ms: Long) = ReadingPace.words(ms).replace('\u00A0', ' ')
        assertEquals("under a minute", words(20_000))
        assertEquals("12 min", words(12 * minute))
        assertEquals("1 h 5 min", words(65 * minute))
        assertEquals("3 h", words(180 * minute))
        assertEquals(false, ReadingPace.words(65 * minute).contains(' '), "a duration never breaks over two lines")
    }
}
