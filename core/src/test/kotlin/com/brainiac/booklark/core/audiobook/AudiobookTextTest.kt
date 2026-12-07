package com.brainiac.booklark.core.audiobook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudiobookTextTest {
    @Test fun timesAsYouTubeWritesThem() {
        assertEquals("0:00", AudiobookText.timestamp(0))
        assertEquals("0:59", AudiobookText.timestamp(59_999))
        assertEquals("2:03", AudiobookText.timestamp(123_000))
        assertEquals("1:02:03", AudiobookText.timestamp(3_723_000))
        assertEquals("12:00:00", AudiobookText.timestamp(43_200_000))
    }

    @Test fun chaptersFromTheContents() {
        val contents = listOf(
            Part("The Orchard", 0, 0),
            Part("One", 2, 1), Part("Two", 9, 1), Part("Three", 15, 1),
            Part("A section", 10, 2),
        )
        // all under the book's title: the level below
        assertEquals(listOf("One", "Two", "Three"), AudiobookText.chapterParts(contents, 0, 100).map { it.title })
        // only those within what is made
        assertEquals(listOf("Two", "Three"), AudiobookText.chapterParts(contents, 5, 100).map { it.title })
        val flat = listOf(Part("Preface", 0, 0), Part("One", 3, 0), Part("Notes", 3, 0), Part("", 7, 0))
        assertEquals(listOf("Preface", "One"), AudiobookText.chapterParts(flat, 0, 10).map { it.title })
        assertEquals(emptyList(), AudiobookText.chapterParts(emptyList(), 0, 10))
    }

    @Test fun youTubeChaptersFollowItsRules() {
        val total = 600_000L
        val cs = listOf(Chapter(2_400, "Title"), Chapter(5_000, "Preface"), Chapter(60_500, "One"), Chapter(65_000, "Two"), Chapter(300_000, "Three"), Chapter(595_000, "Notes"))
        val yt = AudiobookText.youTubeChapters(cs, total)!!
        // the first at 0:00; a chapter shorter than 10 s gives way to the next; whole seconds; the last, too short, goes
        assertEquals(listOf(0L to "Preface", 60_000L to "Two", 300_000L to "Three"), yt.map { it.startMs to it.title })
        // fewer than three: none
        assertNull(AudiobookText.youTubeChapters(listOf(Chapter(0, "A"), Chapter(30_000, "B")), total))
        assertNull(AudiobookText.youTubeChapters(emptyList(), total))
    }

    @Test fun theTitleFits() {
        assertEquals("The Orchard, by A. Writer (audiobook)", AudiobookText.youTubeTitle("The Orchard", "A. Writer"))
        assertEquals("The Orchard: Part ‹1› (audiobook)", AudiobookText.youTubeTitle("The Orchard", null, "Part <1>"))
        val long = AudiobookText.youTubeTitle("A".repeat(150), "B")
        assertEquals(AudiobookText.TITLE_MAX, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test fun theDescriptionSaysWhatItIs() {
        val chapters = listOf(Chapter(0, "One"), Chapter(61_000, "Two <and> more"), Chapter(3_700_000, "Three"))
        val d = AudiobookText.description("The Orchard", "A. Writer", "Paola (Piper)", chapters, "Licence: CC0")
        assertTrue(d.startsWith("The Orchard, by A. Writer.\n\nRead aloud by a machine voice (Paola (Piper)), not by a person."), d)
        assertTrue("Chapters\n0:00 One\n1:01 Two ‹and› more\n1:01:40 Three" in d, d)
        assertTrue(d.endsWith("Licence: CC0"))
        assertFalse('<' in d || '>' in d)
        // too many chapters to list: none rather than a list cut short, and never too long
        val many = (0 until 2000).map { Chapter(it * 20_000L, "Chapter number $it") }
        val big = AudiobookText.description("T", null, "V", many, "C")
        assertFalse("Chapters" in big)
        assertTrue(big.length <= AudiobookText.DESCRIPTION_MAX)
    }
}
