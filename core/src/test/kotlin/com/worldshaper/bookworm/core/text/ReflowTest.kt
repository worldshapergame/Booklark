package com.worldshaper.bookworm.core.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReflowTest {
    /** Pages laid out roughly like a 6×9 inch paperback: text from x 54 to 378, 11-point type. */
    private class Page(val index: Int) {
        val blocks = ArrayList<FlowBlock>()
        var y = 60f

        fun line(text: String, y: Float, x0: Float, x1: Float, size: Float = 11f, bold: Boolean = false, mono: Boolean = false) =
            FlowLine(listOf(FlowSpan(text, size, y + size * 0.8f, bold = bold, mono = mono)), x0, y, x1, y + size * 1.2f)

        fun head(text: String, top: Boolean = true) {
            val x1 = 54f + text.length * 4.5f
            blocks += FlowBlock.Text(listOf(line(text, if (top) 24f else 616f, 54f, x1, size = 9f)))
        }

        /** A paragraph's lines: all but the last fill the measure; [indent] the first. */
        fun para(vararg lines: String, indent: Boolean = true, lastFull: Boolean = false, size: Float = 11f, bold: Boolean = false,
                 align: FlowAlign = FlowAlign.UNKNOWN, mono: Boolean = false, ragged: Boolean = false): FlowBlock.Text {
            val ls = lines.mapIndexed { i, t ->
                val x0 = if (i == 0 && indent) 70f else 54f
                val x1 = if ((i == lines.size - 1 && !lastFull) || ragged) x0 + t.length * size * 0.48f else 378f
                line(t, y, x0, x1, size, bold, mono).also { y += size * 1.3f }
            }
            y += 2f
            return FlowBlock.Text(ls, align).also { blocks += it }
        }

        fun centred(text: String, size: Float) {
            val w = text.length * size * 0.5f
            blocks += FlowBlock.Text(listOf(line(text, y, 216f - w / 2, 216f + w / 2, size)), FlowAlign.CENTER)
            y += size * 1.6f
        }

        fun build() = FlowPage(index, 432f, 648f, blocks)
    }

    private fun book(): List<FlowPage> {
        val pages = ArrayList<FlowPage>()
        // a title page
        pages += Page(0).apply { y = 200f; centred("The Silent Orchard", 24f); centred("Maren Holt", 14f) }.build()
        // the first chapter
        pages += Page(1).apply {
            head("12 THE SILENT ORCHARD")
            head("– 12 –", top = false)
            para("Chapter One", indent = false, size = 18f)
            para(
                "It was a quiet morning in the orchard and the rows of trees",
                "stood still. The grass was wet, and a well-known path ran",
                "down to the river.",
            )
            para(
                "Nobody had walked there since the spring, when the old",
                "gardener left and the gate was locked behind him; the orch-",
                indent = true, lastFull = true,
            )
        }.build()
        pages += Page(2).apply {
            head("A QUIET MORNING 13")
            para(
                "ard went wild after that, its branches heavy and its well-",
                "known paths lost under the brambles and the nettles of the",
                indent = false, lastFull = true,
            )
        }.build()
        pages += Page(3).apply {
            head("14 THE SILENT ORCHARD")
            head("– 14 –", top = false)
            val p = para(
                "River Lane, where the children used to play until dark.",
                "Then they grew up and went away, one after the other, and",
                indent = false, lastFull = true,
            )
            // a footnote mark after "dark" and the note at the foot of the page
            blocks[blocks.indexOf(p)] = FlowBlock.Text(listOf(
                FlowLine(listOf(
                    FlowSpan("River Lane, where the children used to play until dark.", 11f, p.lines[0].baseline),
                    FlowSpan("1", 7f, p.lines[0].baseline - 4f),
                ), p.lines[0].x0, p.lines[0].y0, p.lines[0].x1, p.lines[0].y1),
                p.lines[1],
            ))
            y = 560f
            para("1 The lane is gone now; a road runs where it was.", indent = false, size = 8.5f)
        }.build()
        pages += Page(4).apply {
            head("A QUIET MORNING 15")
            para(
                "the orchard was left to the birds and the wind.",
                indent = false,
            )
            blocks += FlowBlock.Picture(1, 100f, 160f, 330f, 360f)
            blocks += FlowBlock.Picture(2, 200f, 380f, 220f, 392f) // an ornament
            y = 400f
            para("Chapter Two", indent = false, size = 18f)
            para("The woods are lovely,", "dark and deep, and the", "miles go on.", indent = false, ragged = true)
            para("val trees = orchard.rows()", "trees.forEach { it.water() }", indent = false, mono = true, ragged = true)
        }.build()
        pages += Page(5).apply {
            head("16 THE SILENT ORCHARD")
            blocks += FlowBlock.Picture(1, 0f, 0f, 432f, 648f) // the scanned page under its own text
            para(
                "When the gardener came back, years later, he found the gate",
                "open and the trees older than he remembered them. He stood",
                "a long while at the gate before he went in, and then he",
                "walked down to the river the way he always had.",
            )
            para("Short words.", indent = true)
            para("The end.", indent = false, align = FlowAlign.RIGHT)
        }.build()
        return pages
    }

    private fun write(pages: List<FlowPage>): Pair<String, List<Int>> {
        val sb = StringBuilder()
        val anchored = Reflow(pages).write(sb, "The Silent Orchard") { p, id -> "f$p-$id.jpg" }
        return sb.toString() to anchored
    }

    @Test fun runningHeadsAndPageNumbersAreLeftOut() {
        val (x, _) = write(book())
        assertFalse("THE SILENT ORCHARD" in x, x)
        assertFalse("A QUIET MORNING" in x, x)
        assertFalse("– 1" in x, x)
        // the title itself stays
        assertTrue("<h1 class=\"c\"><span id=\"p0\">The</span> Silent Orchard</h1>" in x, x)
        assertTrue("<h3 class=\"c\">Maren Holt</h3>" in x, x)
    }

    @Test fun paragraphsGoOnOverPagesAndBrokenWordsAreJoined() {
        val (x, _) = write(book())
        // a word broken over a page, and over a line, is joined; one the book writes with a hyphen keeps it
        assertTrue("the orch<span id=\"p2\">ard</span> went wild" in x, x)
        assertTrue("old gardener" in x, x)
        assertTrue("its well-known paths" in x, x)
        // a sentence going on over a page with a capital letter, and its paragraph with it
        assertTrue("nettles of the <span id=\"p3\">River</span> Lane" in x, x)
        assertTrue("one after the other, and <span id=\"p4\">the</span> orchard was left to the birds" in x, x)
        // a footnote mark stays raised, and the note waits until the paragraph has ended
        assertTrue("until dark.<sup>1</sup> Then they grew up" in x, x)
        val note = x.indexOf("<p class=\"note\">1 The lane is gone now")
        assertTrue(note > x.indexOf("left to the birds and the wind.</p>"), x)
    }

    @Test fun headingsPicturesVerseAndCode() {
        val (x, anchored) = write(book())
        assertTrue("<h2><span id=\"p1\">Chapter</span> One</h2>" in x, x)
        assertTrue("<h2>Chapter Two</h2>" in x, x)
        // a picture is kept, an ornament and a scan under its own text are not
        assertTrue("<img src=\"f4-1.jpg\" style=\"width:230pt\"" in x, x)
        assertFalse("f4-2.jpg" in x, x)
        assertFalse("f5-1.jpg" in x, x)
        // lines of verse keep their breaks
        assertTrue("The woods are lovely,<br/>dark and deep, and the<br/>miles go on." in x, x)
        assertTrue("<pre class=\"code\">val trees = orchard.rows()<br/>trees.forEach { it.water() }</pre>" in x, x)
        assertTrue("<div class=\"r\">The end.</div>" in x, x)
        assertTrue("<p>Short words.</p>" in x, x)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), anchored)
        // well-formed enough for an XML parser
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(x.byteInputStream())
    }

    @Test fun pageNumbersAndRunningHeads() {
        for (t in listOf("12", "– 12 –", "- 7 -", "[3]", "xiv", "XLII", "Page 3", "Page 3 of 40", "p. 12", "12 / 300", "Seite 9"))
            assertTrue(Reflow.isPageNumber(t), t)
        for (t in listOf("mix", "dim", "Chapter 3", "12 apples", "", "I said", "1984 was a year"))
            assertFalse(Reflow.isPageNumber(t), t)
        assertEquals(Reflow.key("12   THE SILENT ORCHARD"), Reflow.key("48 The Silent Orchard"))
        assertEquals(Reflow.key("Chapter IV: Rain"), Reflow.key("Chapter 12 — Rain"))
    }

    @Test fun chapterHeadingsAreNotMistakenForRunningHeads() {
        // "Chapter N" at the top of each chapter's first page, body-sized: the same words, but once a chapter
        val pages = (0 until 30).map { i ->
            Page(i).apply {
                y = 40f
                if (i % 6 == 0) para("Chapter ${i / 6 + 1}", indent = false)
                y = 100f
                para("Some words of page $i go on and on across the line here.", "And end.")
            }.build()
        }
        val (x, _) = write(pages)
        val text = x.replace(Regex("<[^>]+>"), "")
        for (c in 1..5) assertTrue("Chapter $c" in text, x)
    }

    @Test fun inABookOfIndentedParagraphsAPageBeginningFlushGoesOnAfterAFullStop() {
        val first = Page(0).apply {
            para("One paragraph begins here with an indent and goes on to the", "end of its line and then ends.")
            para("Another paragraph begins with an indent and runs for a line", "and the next one, and stops.")
            para("A third begins the same way and runs on to the bottom of the", "page, where a sentence ends.", lastFull = true)
        }.build()
        val second = Page(1).apply {
            para("Then the paragraph goes on over the page without an indent", "and ends here.", indent = false)
            para("A new paragraph is indented as they all are in this book and", "this one ends the book.")
        }.build()
        val (x, _) = write(listOf(first, second))
        assertTrue("where a sentence ends. <span id=\"p1\">Then</span> the paragraph goes on" in x, x)
        assertTrue("<p>A new paragraph is indented" in x, x)
    }

    @Test fun aBookOfScansHasNoTextToReflow() {
        val scans = (0 until 30).map { i -> FlowPage(i, 432f, 648f, listOf(FlowBlock.Picture(1, 0f, 0f, 432f, 648f))) }
        assertFalse(Reflow(scans).hasText)
        assertTrue(Reflow(book()).hasText)
    }

    @Test fun xmlIsEscaped() {
        val sb = StringBuilder()
        Reflow.escape(sb, "a < b & c > \"d\" \u0001 😀 \uD800")
        assertEquals("a &lt; b &amp; c &gt; &quot;d&quot;  😀 ", sb.toString())
    }
}
