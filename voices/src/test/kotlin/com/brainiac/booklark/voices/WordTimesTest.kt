package com.brainiac.booklark.voices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where words begin when only the length of the whole is known. */
class WordTimesTest {
    @Test fun wordsFollowEachOtherThroughTheSound() {
        val text = "Call me Ishmael. Some years ago, never mind how long."
        val words = WordTimes.estimate(text, text.indices, first = 1000, frames = 44100, lead = 2000)
        assertEquals(listOf("Call", "me", "Ishmael", "Some", "years", "ago", "never", "mind", "how", "long"), words.map { text.substring(it.start, it.end) })
        assertEquals("the first word starts after the quiet", 3000, words.first().frame)
        assertTrue(words.zipWithNext().all { (a, b) -> a.frame < b.frame })
        assertTrue(words.last().frame < 1000 + 44100)
    }

    @Test fun aFullStopTakesLongerThanASpace() {
        val text = "aaaa bbbb. cccc dddd"
        val w = WordTimes.estimate(text, text.indices, 0, 10_000)
        val afterStop = w[2].frame - w[1].frame
        val afterSpace = w[1].frame - w[0].frame
        assertTrue("$afterStop vs $afterSpace", afterStop > afterSpace)
    }

    @Test fun onlyTheRangeIsCounted() {
        val text = "one two. three four"
        val w = WordTimes.estimate(text, 9 until text.length, 500, 1000)
        assertEquals(listOf("three", "four"), w.map { text.substring(it.start, it.end) })
        assertEquals(500, w.first().frame)
    }

    @Test fun wordsWithApostrophesAndAccentsStayWhole() {
        val text = "L'été dell'anno, don't."
        val w = WordTimes.estimate(text, text.indices, 0, 1000)
        assertEquals(listOf("L'été", "dell'anno", "don't"), w.map { text.substring(it.start, it.end) })
    }
}
