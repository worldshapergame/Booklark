package com.brainiac.booklark.voices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text as Supertonic reads it: cleaned up as Supertone's SDK does, and long sentences cut where they can be. */
class SupertonicTextTest {
    @Test fun languagesAreItsOwnCodes() {
        assertEquals("it", SupertonicText.language("it-IT"))
        assertEquals("pt", SupertonicText.language("pt-BR"))
        assertEquals("id", SupertonicText.language("in-ID"))
        assertEquals("id", SupertonicText.language("id"))
        assertNull("it doesn't speak Chinese", SupertonicText.language("zh-CN"))
        assertEquals(31, SupertonicText.LANGUAGES.size)
    }

    @Test fun textIsCleanedUpAsTheModelWasTaught() {
        assertEquals("<en>He said \"hello\" - and left.</en>", SupertonicText.prepare("He said “hello” — and left", "en"))
        assertEquals("<en>Mail me at home, for example, now!</en>", SupertonicText.prepare("Mail me @home , e.g., now !", "en"))
        // as in the reference code, the space before a quote goes too
        assertEquals("<it>Che bello'davvero'?</it>", SupertonicText.prepare("Che bello ‘‘davvero’’? 😀", "it"))
        // letters with accents come apart into letter and accent, as in training
        assertEquals("<fr>César.</fr>", SupertonicText.prepare("César", "fr"))
    }

    @Test fun unknownLettersAreLeftOut() {
        val indexer = IntArray(128) { -1 }.also { for (c in 'a'..'z') it[c.code] = c.code - 'a'.code; it['<'.code] = 30; it['>'.code] = 31; it['/'.code] = 32 }
        assertEquals(listOf(0L, 1L, 2L), SupertonicText.ids("ab中c", indexer).toList())
    }

    @Test fun aLongSentenceIsCutAtItsCommasKeepingEveryLetter() {
        val text = "In the morning the fog lay low over the river, and the boats waited at the quay, their lamps still lit, " +
            "while the men smoked and talked of the weather, of prices, of the long winter that was coming; nobody hurried. " +
            "Then the bell rang."
        val chunks = SupertonicText.chunks(text, 80)
        assertTrue(chunks.toString(), chunks.size > 2)
        assertTrue(chunks.all { it.last - it.first + 1 <= 80 })
        // in order, not overlapping, and every letter in one of them
        assertTrue(chunks.zipWithNext().all { (a, b) -> a.last < b.first })
        val covered = chunks.flatMap { it.toList() }.toSet()
        assertTrue(text.indices.filter { !text[it].isWhitespace() }.all { it in covered })
        // cut after a sentence end or a comma, never inside a word
        for (c in chunks.dropLast(1)) assertTrue(text.substring(c.first, c.last + 1), text[c.last] in ",.;")
    }

    @Test fun aShortSentenceIsOneStretch() {
        assertEquals(listOf(2 until 13), SupertonicText.chunks("  Hello there  ", 300))
        assertEquals(emptyList<IntRange>(), SupertonicText.chunks("   ", 300))
    }

    @Test fun anEndlessWordIsCutAnyway() {
        val chunks = SupertonicText.chunks("a".repeat(250), 120)
        assertEquals(listOf(0..119, 120..239, 240..249), chunks)
    }
}
