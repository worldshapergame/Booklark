package com.brainiac.booklark.core.text

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageOverlayTest {
    private fun line(text: String, x0: Float, y: Float, x1: Float, size: Float = 11f, bold: Boolean = false, serif: Boolean? = true, horizontal: Boolean = true) =
        FlowLine(listOf(FlowSpan(text, size, y + size * 0.8f, bold = bold, serif = serif)), x0, y, x1, y + size * 1.2f, horizontal)

    /** Lines of [size]-point type set one under the other from [top], each from [x0] to its own end. */
    private fun lines(top: Float, size: Float, vararg spans: Triple<String, Float, Float>) =
        spans.mapIndexed { i, (t, x0, x1) -> line(t, x0, top + i * size * 1.3f, x1, size) }

    @Test
    fun aParagraphIsOneBlockWithItsLinesJoined() {
        val ls = lines(
            100f, 11f,
            Triple("The old fisherman walked slowly to the har-", 70f, 378f),
            Triple("bour, where his boat lay on the grey water", 54f, 378f),
            Triple("of the morning.", 54f, 140f),
        )
        val blocks = PageOverlay.blocks(FlowPage(0, 432f, 648f, listOf(FlowBlock.Text(ls))))
        val b = blocks.single()
        assertEquals("The old fisherman walked slowly to the harbour, where his boat lay on the grey water of the morning.", b.text)
        assertEquals(b.text, b.source)
        assertFalse(b.capitals)
        assertEquals(11f, b.size)
        assertEquals(11f * 1.3f, b.leading, 0.01f)
        assertEquals(3, b.lines)
        assertEquals(FlowAlign.JUSTIFY, b.align)
        assertEquals(54f, b.x0)
        assertEquals(378f, b.x1)
        assertEquals(true, b.serif)
        assertTrue(b.covers(200f, 110f))
        assertFalse(b.covers(200f, 300f))
    }

    @Test
    fun headingsColumnsAndGapsSplitBlocks() {
        val heading = line("Chapter One", 54f, 60f, 200f, size = 20f, bold = true)
        val body = line("It was a quiet morning in the harbour town.", 54f, 86f, 378f)
        // a second column beside the first, and a paragraph after a gap
        val column = line("Meanwhile, on the other side of the bay,", 400f, 86f, 700f)
        val after = line("Later the wind rose and the boats came in.", 54f, 140f, 378f)
        val blocks = PageOverlay.blocks(FlowPage(0, 760f, 648f, listOf(FlowBlock.Text(listOf(heading, body, column, after)))))
        assertEquals(listOf("Chapter One", "It was a quiet morning in the harbour town.", "Meanwhile, on the other side of the bay,", "Later the wind rose and the boats came in."), blocks.map { it.text })
        assertTrue(blocks[0].bold)
        assertEquals(20f, blocks[0].size)
        assertFalse(blocks[1].bold)
    }

    @Test
    fun numbersAloneAndTurnedLinesStayAsTheyAre() {
        val number = FlowBlock.Text(listOf(line("17", 210f, 620f, 222f, size = 9f)))
        val turned = FlowBlock.Text(listOf(line("DRAFT — NOT FOR SALE", 20f, 300f, 30f, horizontal = false)))
        val picture = FlowBlock.Picture(1, 54f, 200f, 378f, 400f)
        val text = FlowBlock.Text(listOf(line("A caption under the picture.", 54f, 404f, 300f, size = 9f)))
        val blocks = PageOverlay.blocks(FlowPage(0, 432f, 648f, listOf(number, turned, picture, text)))
        assertEquals(listOf("A caption under the picture."), blocks.map { it.text })
    }

    @Test
    fun wordsBrokenOverALineAreMendedAndChineseLinesJoinWithoutSpaces() {
        assertEquals("the Anglo-Saxon harbour", PageOverlay.join(listOf("the Anglo-", "Saxon harbour")))
        assertEquals("the harbour", PageOverlay.join(listOf("the har-", "bour")))
        assertEquals("the harbour", PageOverlay.join(listOf("the har\u00AD", "bour")))
        assertEquals("1990-2000", PageOverlay.join(listOf("1990-", "2000")))
        assertEquals("then - at last - home", PageOverlay.join(listOf("then -", "at last -", "home")))
        assertEquals("老渔夫慢慢地走向港口。", PageOverlay.join(listOf("老渔夫慢慢地", "走向港口。")))
        assertEquals("one two", PageOverlay.join(listOf("  one ", "", " two")))
    }

    @Test
    fun capitalsAreTranslatedInSentenceCase() {
        val balloon = lines(
            40f, 9f,
            Triple("WAIT! THE BOAT IS", 30f, 110f),
            Triple("STILL OUT THERE. WE", 26f, 114f),
            Triple("HAVE TO GO BACK!", 32f, 108f),
        )
        val b = PageOverlay.blocks(FlowPage(0, 400f, 600f, listOf(FlowBlock.Text(balloon)))).single()
        assertTrue(b.capitals)
        assertEquals("Wait! The boat is still out there. We have to go back!", b.source)
        assertEquals(FlowAlign.CENTER, b.align)
        assertFalse(PageOverlay.capitals("OK"))
        assertFalse(PageOverlay.capitals("The NATO summit"))
        assertTrue(PageOverlay.capitals("ÉTÉ À PARIS"))
    }

    @Test
    fun aPageIsHeardInItsTranslationWhereItHasOne() {
        val heading = line("Chapter One", 54f, 60f, 200f, size = 20f, bold = true)
        val body = lines(
            100f, 11f,
            Triple("The old fisherman walked slowly to the har-", 70f, 378f),
            Triple("bour, where his boat lay on the grey water", 54f, 378f),
            Triple("of the morning.", 54f, 140f),
        )
        val balloon = lines(400f, 9f, Triple("WAIT! THE BOAT IS", 30f, 110f), Triple("STILL OUT THERE.", 26f, 114f))
        val page = FlowPage(
            3, 432f, 648f,
            listOf(FlowBlock.Text(listOf(heading)), FlowBlock.Text(body), FlowBlock.Text(balloon), FlowBlock.Picture(0, 50f, 450f, 300f, 600f)),
        )
        val blocks = PageOverlay.blocks(page)
        assertEquals(3, blocks.size)
        // the heading left as it is (already in the language, say); the others translated
        val translated = mapOf(
            blocks[1] to "El viejo pescador caminó despacio hasta el puerto, donde su barca yacía sobre el agua gris de la mañana.",
            blocks[2] to "¡ESPERA! LA BARCA SIGUE AHÍ FUERA.",
        )
        val heard = PageOverlay.spoken(page, translated)
        assertEquals(3, heard.index)
        val texts = heard.blocks.filterIsInstance<FlowBlock.Text>().map { b -> b.lines.joinToString(" ") { it.text } }
        assertEquals(
            listOf("Chapter One", translated.getValue(blocks[1]), "¡Espera! La barca sigue ahí fuera."),
            texts,
        )
        assertEquals(1, heard.blocks.filterIsInstance<FlowBlock.Picture>().size)
        // the page's text holds what is said, and each paragraph's letters lie inside its box, row by row
        val t = heard.text.text
        for ((b, said) in blocks.zip(texts)) {
            val at = t.indexOf(said)
            assertTrue(at >= 0, said)
            for (i in at until at + said.length) {
                assertTrue(heard.text.left(i) >= b.x0 - 0.01f && heard.text.right(i) <= b.x1 + 0.01f, "letter $i of $said")
                assertTrue(heard.text.top(i) >= b.y0 - 0.01f && heard.text.bottom(i) <= b.y1 + 0.01f, "letter $i of $said")
            }
        }
        // the spans point at where their letters begin
        for (b in heard.blocks.filterIsInstance<FlowBlock.Text>()) {
            val span = b.lines.single().spans.single()
            assertEquals(span.text, t.substring(span.at, span.at + span.text.length))
        }
        // the long paragraph's letters fill its three rows, a row ending where a word does
        val first = t.indexOf("El viejo")
        val tops = (first until first + translated.getValue(blocks[1]).length).map { heard.text.top(it) }.distinct()
        assertEquals(3, tops.size)
        assertEquals(1, heard.blocks.filterIsInstance<FlowBlock.Text>()[0].lines.size)

        // both: each paragraph as it is, then its translation (one without a translation once)
        val both = PageOverlay.spoken(page, translated, both = true).blocks.filterIsInstance<FlowBlock.Text>().map { it.lines.single().text }
        assertEquals(
            listOf(
                "Chapter One", blocks[1].text, translated.getValue(blocks[1]),
                "Wait! The boat is still out there.", "¡Espera! La barca sigue ahí fuera.",
            ),
            both,
        )
    }

    @Test
    fun alignmentIsToldFromTheLinesEdges() {
        val left = lines(0f, 10f, Triple("one two three four", 50f, 300f), Triple("five six", 50f, 160f), Triple("seven eight nine", 50f, 280f))
        assertEquals(FlowAlign.LEFT, PageOverlay.align(left))
        val right = lines(0f, 10f, Triple("one two three four", 50f, 300f), Triple("five six", 190f, 300f), Triple("seven", 230f, 300f))
        assertEquals(FlowAlign.RIGHT, PageOverlay.align(right))
        val centred = lines(0f, 10f, Triple("one two three four", 50f, 300f), Triple("five six", 120f, 230f), Triple("seven", 150f, 200f))
        assertEquals(FlowAlign.CENTER, PageOverlay.align(centred))
        // one line: the PDF's word, else by where it stands on the page
        val alone = lines(0f, 10f, Triple("A Title", 180f, 252f))
        assertEquals(FlowAlign.CENTER, PageOverlay.align(alone, pageWidth = 432f))
        assertEquals(FlowAlign.RIGHT, PageOverlay.align(alone, FlowAlign.RIGHT, 432f))
        assertEquals(FlowAlign.LEFT, PageOverlay.align(lines(0f, 10f, Triple("A line", 54f, 120f)), pageWidth = 432f))
    }

    @Test
    fun recognisedTextHasNoKnownSerifs() {
        val l = FlowLine(listOf(FlowSpan("Recognised words here", 10f, 18f)), 10f, 10f, 200f, 22f)
        assertNull(PageOverlay.blocks(FlowPage(0, 300f, 300f, listOf(FlowBlock.Text(listOf(l))))).single().serif)
    }

    @Test
    fun theTypeShrinksJustEnoughToFit() {
        // fits from 7.3 points down
        assertEquals(11f, PageOverlay.fit(11f, 5f) { true })
        val s = PageOverlay.fit(11f, 5f) { it <= 7.3f }
        assertTrue(s <= 7.3f && s > 7.15f, "$s")
        assertEquals(5f, PageOverlay.fit(11f, 5f) { false })
        assertEquals(PageOverlay.smallest(11f), 11f * 0.45f)
        assertEquals(4f, PageOverlay.smallest(6f))
        assertEquals(3f, PageOverlay.smallest(3f))
    }

    /** A [w]×[h] picture of [paper] with a block of "text" (stripes of [ink] two pixels in five) at [x0]..[x1] × [y0]..[y1]. */
    private fun page(w: Int, h: Int, paper: Int, ink: Int, x0: Int, y0: Int, x1: Int, y1: Int): IntArray {
        val px = IntArray(w * h) { paper }
        for (y in y0 until y1) for (x in x0 until x1) if ((x / 2 + y / 3) % 5 < 2) {
            // antialiased edges: half the strokes' pixels lie between the ink and the paper
            px[y * w + x] = if (x % 2 == 0) ink else mix(ink, paper)
        }
        return px
    }

    private fun mix(a: Int, b: Int): Int {
        fun c(s: Int) = ((a shr s and 0xFF) + (b shr s and 0xFF)) / 2
        return (0xFF shl 24) or (c(16) shl 16) or (c(8) shl 8) or c(0)
    }

    private fun near(want: Int, got: Int, by: Int = 12) {
        for (s in listOf(16, 8, 0)) assertTrue(abs((want shr s and 0xFF) - (got shr s and 0xFF)) <= by, "${Integer.toHexString(want)} vs ${Integer.toHexString(got)}")
    }

    @Test
    fun thePaperIsTakenFromAroundTheBlockAndTheInkFromIt() {
        val cream = 0xFFF4ECD8.toInt()
        val brown = 0xFF3B2A1A.toInt()
        val px = page(300, 200, cream, brown, 40, 50, 260, 120)
        val c = PageOverlay.colours(px, 300, 200, 40, 50, 260, 120, ring = 4)
        near(cream, c.paper, 8)
        near(brown, c.ink)
        assertTrue(c.flat)
    }

    @Test
    fun aComicBalloonAndANightPage() {
        // white letters on a dark blue page
        val navy = 0xFF14213D.toInt()
        val white = 0xFFFAFAFA.toInt()
        val night = PageOverlay.colours(page(200, 100, navy, white, 20, 20, 180, 80), 200, 100, 20, 20, 180, 80, ring = 3)
        near(navy, night.paper, 8)
        near(white, night.ink)
        // a balloon touching the picture's edge: the paper is still found around what there is of it
        val edge = PageOverlay.colours(page(200, 100, white, 0xFF000000.toInt(), 0, 0, 120, 60), 200, 100, 0, 0, 120, 60, ring = 3)
        near(white, edge.paper, 8)
        near(0xFF000000.toInt(), edge.ink)
    }

    @Test
    fun inkTooFaintToReadBecomesPlain() {
        val paper = 0xFFE8E8E8.toInt()
        val faint = 0xFFD0D0D0.toInt()
        val c = PageOverlay.colours(page(100, 60, paper, faint, 10, 10, 90, 50), 100, 60, 10, 10, 90, 50, ring = 3)
        assertEquals(PageOverlay.NEAR_BLACK, c.ink)
        // nothing in the block at all
        val empty = PageOverlay.colours(IntArray(100 * 60) { 0xFF202020.toInt() }, 100, 60, 10, 10, 90, 50, ring = 3)
        assertEquals(PageOverlay.NEAR_WHITE, empty.ink)
    }

    @Test
    fun aBusyBackgroundIsntFlat() {
        val w = 200
        val h = 100
        // a photograph: every pixel its own colour
        val px = IntArray(w * h) { i -> (0xFF shl 24) or ((i * 37) and 0xFF shl 16) or ((i * 91) and 0xFF shl 8) or ((i * 13) and 0xFF) }
        assertFalse(PageOverlay.colours(px, w, h, 50, 30, 150, 70, ring = 6).flat)
    }
}
