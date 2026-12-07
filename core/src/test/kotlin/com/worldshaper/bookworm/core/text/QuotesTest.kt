package com.worldshaper.bookworm.core.text

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuotesTest {
    private val page = "The orchard kept its silence the way an old house keeps the\n" +
        "warmth of a fire long after the last log has burned down. Maren walked be-\n" +
        "tween the rows with her hands in her coat.\n"

    private fun IntRange.of(s: String) = s.substring(first, last + 1)

    @Test fun findsAPassageAgainAfterTheLinesBreakDifferently() {
        val start = page.indexOf("keeps")
        val end = page.indexOf("long") + 4
        val q = Quotes.make(page, start, end)
        assertEquals("keeps the warmth of a fire long", q.exact)
        val relaid = "The orchard kept its silence the way an old\nhouse keeps the warmth of a\nfire long after the last log has burned down."
        assertEquals("keeps the warmth of a\nfire long", Quotes.locate(q, relaid)!!.of(relaid))
    }

    @Test fun joinsWordsHyphenatedAtALineEnd() {
        val start = page.indexOf("walked")
        val q = Quotes.make(page, start, page.indexOf("rows") + 4)
        assertEquals("walked between the rows", q.exact)
        val relaid = "Maren walked between the rows with her hands"
        assertEquals("walked between the rows", Quotes.locate(q, relaid)!!.of(relaid))
    }

    @Test fun picksTheRightOneOfTwoSamePassagesByWhatSurroundsThem() {
        val text = "He said yes. Then she said no. Later he said yes. And the rain began."
        val second = text.lastIndexOf("he said yes")
        val q = Quotes.make(text, second, second + "he said yes".length)
        assertEquals(second, Quotes.locate(q, text)!!.first)
    }

    @Test fun findsThePartOfAPassageThatRunsOverThePage() {
        val q = TextQuote("the last log has burned down and the embers glowed", "a fire long after ", " until morning")
        val endOfPage = "warmth of a fire long after the last log has burned"
        assertEquals("the last log has burned", Quotes.locate(q, endOfPage)!!.of(endOfPage))
        val nextPage = "down and the embers glowed until morning came."
        assertEquals("down and the embers glowed", Quotes.locate(q, nextPage)!!.of(nextPage))
    }

    @Test fun aShortMarkScoresHigherWhereItsSurroundingsAgree() {
        // the same word on two pages: only the page it was marked on has the words around it
        val marked = "and the orchard kept its silence the way"
        val at = marked.indexOf("silence")
        val q = Quotes.make(marked, at, at + "silence".length)
        val here = Quotes.find(q, marked)!!
        val elsewhere = Quotes.find(q, "a different silence fell over the town")!!
        assertEquals(QuotePart.WHOLE, here.part)
        assertTrue(here.context > elsewhere.context + 10)
    }

    @Test fun tellsWhichPartOfAPassageAPageHolds() {
        val q = TextQuote("the last log has burned down and the embers glowed", "a fire long after ", " until morning")
        assertEquals(QuotePart.BEGINNING, Quotes.find(q, "warmth of a fire long after the last log has burned")!!.part)
        assertEquals(QuotePart.ENDING, Quotes.find(q, "down and the embers glowed until morning came.")!!.part)
    }

    @Test fun aPassageThatIsNotThereIsNotFound() {
        assertNull(Quotes.locate(TextQuote("a lighthouse at the end of the world", "", ""), page))
    }

    @Test fun aLongPressSelectsTheWord() {
        val i = page.indexOf("silence") + 3
        assertEquals("silence", Quotes.wordAt(page, i, Locale.ENGLISH).of(page))
        assertEquals("tween", Quotes.wordAt(page, page.indexOf("tween") + 1, Locale.ENGLISH).of(page))
    }

    @Test fun searchIgnoresCaseAccentsAndLineBreaks() {
        val text = "Café society met at the CAFE by the river; the cafe-\nteria was closed."
        val hits = Quotes.findAll(text, "cafe")
        assertEquals(3, hits.size)
        assertEquals("Café", hits[0].of(text))
        assertEquals("CAFE", hits[1].of(text))
        assertEquals("…river; the cafeteria was closed.", Quotes.snippet(text, Quotes.findAll(text, "cafeteria")[0], 12))
    }

    @Test fun notesComeOutAsMarkdownByChapter() {
        val md = NotesExport.markdown("The Silent Orchard", "Maren Holt", listOf(
            NoteItem("The orchard kept its silence", "lovely opening", 0, "I"),
            NoteItem("the last log", null, 4, "I"),
            NoteItem("a lighthouse", null, 30, "II"),
        ))
        assertEquals(1, Regex("## I\n").findAll(md).count())
        assertTrue(md.contains("> The orchard kept its silence\n>\n> — page 1\n\nlovely opening\n"))
        assertTrue(md.indexOf("## II") > md.indexOf("the last log"))
    }
}
