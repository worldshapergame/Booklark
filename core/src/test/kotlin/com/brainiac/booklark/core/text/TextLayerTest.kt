package com.brainiac.booklark.core.text

import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.Narration
import com.brainiac.booklark.core.speech.NarrationSettings
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A page of a scanned book with the words it was read as laid invisibly over it, as the Internet Archive's PDFs have
 * them: every word placed by itself in Courier, at the size that gives it its width in the picture, so sizes jump from
 * word to word and baselines wander a little; MuPDF hands such words over one or a few at a time, as lines of their
 * own, in blocks that end wherever a line's first letter happens to be small.
 */
class TextLayerTest {
    private val left = 28f
    private val right = 256f

    /** Words of one row of type [real] points high on [baseline], justified unless [last], each placed alone. */
    private class Placed(val text: String, val x0: Float, val x1: Float, val size: Float, val baseline: Float)

    private fun row(words: List<String>, baseline: Float, real: Float, x0: Float, last: Boolean, rnd: Random): List<Placed> {
        // the width a word of the picture has: capitals wider than small letters, narrow ones narrower, give or take
        fun em(c: Char) = when {
            c.isUpperCase() -> 0.7f
            c in "iljtf.,;:'" -> 0.28f
            c in "mw" -> 0.75f
            else -> 0.48f
        }
        val widths = words.map { w -> w.sumOf { em(it).toDouble() }.toFloat() * real * (0.94f + rnd.nextFloat() * 0.12f) }
        val room = right - x0
        val gap = if (last || words.size < 2) real * 0.3f else (room - widths.sum()) / (words.size - 1)
        var x = x0
        return words.mapIndexed { i, w ->
            val width = widths[i]
            // Courier's letters are 0.6 of its size wide: the size that gives the word its width
            val size = width / (0.6f * w.length)
            Placed(w, x, x + width, size, baseline + (rnd.nextFloat() - 0.5f) * 1.2f).also { x += width + gap }
        }
    }

    /**
     * The page as MuPDF reads it: the placed words, one line each (two side by side when close enough), with the
     * letters counted in a [PageText], in blocks broken after the lines given in [breaks].
     */
    private fun page(rows: List<List<Placed>>, breaks: Set<Int>, visible: Boolean = false): FlowPage {
        val text = PageTextBuilder()
        val blocks = ArrayList<FlowBlock>()
        var lines = ArrayList<FlowLine>()
        var n = 0
        for (r in rows) for ((i, w) in r.withIndex()) {
            val at = text.length
            for ((k, c) in w.text.withIndex()) {
                val cx = w.x0 + (w.x1 - w.x0) * k / w.text.length
                text.char(c.code, cx, w.baseline - w.size * 0.63f, cx + w.size * 0.6f, w.baseline + w.size * 0.16f)
            }
            text.lineBreak()
            val span = FlowSpan(w.text, w.size, w.baseline, mono = !visible, at = at, serif = if (visible) true else null, hidden = !visible)
            lines += FlowLine(listOf(span), w.x0, w.baseline - w.size * 0.63f, w.x1, w.baseline + w.size * 0.16f)
            if (n++ in breaks || i == r.size - 1 && r === rows.last()) { blocks += FlowBlock.Text(lines); lines = ArrayList() }
        }
        // the picture of the page, drawn after its words as some PDFs do
        blocks += FlowBlock.Picture(1, 0f, 0f, 332f, 516f)
        return FlowPage(16, 332f, 516f, blocks, text.build())
    }

    private val heading = "PREFACE"
    private val first = listOf(
        "the old mill stood by the river where the water ran",
        "fast under the stones, and the miller's daughter kept",
        "the accounts in a little book with a green cover. In",
        "winter the wheel froze and the village went with-",
        "out bread for a week.",
    )
    private val second = listOf(
        "When the thaw came the miller sent for a smith",
        "from the town, who mended the wheel in two days.",
    )
    private val note = listOf("1 The mill is now a museum, open on Sundays.")

    private fun scan(visible: Boolean = false): FlowPage {
        val rnd = Random(7)
        val rows = ArrayList<List<Placed>>()
        rows += row(listOf(heading), 40f, 11f, 120f, true, rnd)
        var y = 60f
        for ((i, l) in first.withIndex()) { rows += row(l.split(' '), y, 8f, left, i == first.size - 1, rnd); y += 9.7f }
        for ((i, l) in second.withIndex()) { rows += row(l.split(' '), y, 8f, if (i == 0) left + 9.7f else left, i == second.size - 1, rnd); y += 9.7f }
        y += 14f
        for (l in note) { rows += row(l.split(' '), y, 6.5f, left + 7f, true, rnd); y += 8f }
        // blocks broken in the middle of sentences, as MuPDF does when a line begins with a small word
        return page(rows, breaks = setOf(0, 8, 23, 40), visible = visible)
    }

    @Test
    fun wordsPlacedOneByOneAreLinesAgain() {
        val page = TextLayer.rebuild(scan())
        val lines = page.lines().map { it.text }.toList()
        assertEquals(listOf(heading) + first + second + note, lines)
        for (l in page.lines()) {
            // one size and one baseline a line, and nothing set as a typewriter's
            assertEquals(1, l.spans.map { it.size }.distinct().size, l.text)
            assertEquals(1, l.spans.map { it.baseline }.distinct().size, l.text)
            assertTrue(l.spans.none { it.mono || it.bold || it.italic }, l.text)
        }
        // the picture under the text comes first
        assertTrue(page.blocks.first() is FlowBlock.Picture)
    }

    @Test
    fun paragraphsAreBlocksAgain() {
        val blocks = TextLayer.rebuild(scan()).blocks.filterIsInstance<FlowBlock.Text>().map { b -> b.lines.map { it.text } }
        assertEquals(listOf(listOf(heading), first, second, note), blocks)
    }

    @Test
    fun sizesAreTheType_sNotTheStandInFont_s() {
        val texts = TextLayer.rebuild(scan()).blocks.filterIsInstance<FlowBlock.Text>()
        val body = texts[1].lines.first().size
        // the type in the picture is 8 points on lines 9.7 apart
        assertTrue(abs(body - 8f) < 0.6f, "body $body")
        assertEquals(1, (texts[1].lines + texts[2].lines).map { it.size }.distinct().size)
        assertTrue(texts[0].lines.single().size > body * 1.25f, "the heading is larger")
        assertTrue(texts[3].lines.single().size < body * 0.9f, "the note is smaller")
        // lines' boxes don't touch: one line a row
        val ls = texts[1].lines
        for ((a, b) in ls.zipWithNext()) assertTrue(b.y0 > a.y1, "${a.text} / ${b.text}")
    }

    @Test
    fun theLettersStillPointAtThePage_sText() {
        val page = TextLayer.rebuild(scan())
        for (l in page.lines()) for (s in l.spans) {
            if (s.at < 0) { assertTrue(s.text.isBlank()); continue }
            assertEquals(s.text, page.text.text.substring(s.at, s.at + s.text.length))
        }
    }

    @Test
    fun translatedOverThePageParagraphByParagraph() {
        val blocks = PageOverlay.blocks(TextLayer.rebuild(scan()))
        assertEquals(4, blocks.size)
        assertEquals(heading, blocks[0].text)
        assertEquals(
            "the old mill stood by the river where the water ran fast under the stones, and the miller's daughter kept " +
                "the accounts in a little book with a green cover. In winter the wheel froze and the village went " +
                "without bread for a week.",
            blocks[1].text,
        )
        assertEquals(second.joinToString(" "), blocks[2].text)
        assertEquals(FlowAlign.JUSTIFY, blocks[1].align)
        assertEquals(null, blocks[1].serif)
    }

    @Test
    fun reflowedAsParagraphsNotAsAProgram() {
        val items = Reflow(listOf(TextLayer.rebuild(scan()))).flow().filterIsInstance<FlowParagraph>()
        assertTrue(items.none { it.kind == ParaKind.CODE })
        val texts = items.map { it.text }
        assertTrue(texts.any { it.startsWith("the old mill stood") && it.endsWith("without bread for a week.") }, texts.joinToString("\n"))
        assertTrue("When the thaw came the miller sent for a smith from the town, who mended the wheel in two days." in texts, texts.joinToString("\n"))
        assertTrue(texts.none { '\n' in it })
    }

    @Test
    fun aParagraphGoesOnOverThePageAfterItsNotes() {
        val next = TextLayer.rebuild(page(listOf(row("and the miller's wife baked again.".split(' '), 60f, 8f, left, true, Random(3))), emptySet()).let {
            FlowPage(17, it.width, it.height, it.blocks, it.text)
        })
        val rnd = Random(5)
        val rows = ArrayList<List<Placed>>()
        var y = 60f
        val body = listOf(
            "the old mill stood by the river where the water ran",
            "fast under the stones, and the miller's daughter kept",
            "the accounts in a little book with a green cover. In",
            "winter the wheel froze and the village went without",
            "bread for a week, until the thaw came at last",
        )
        for (l in body) { rows += row(l.split(' '), y, 8f, left, false, rnd); y += 9.7f }
        // the notes at the foot of the page
        y = 440f
        val notes = listOf("1 The mill is now a museum, open on Sundays and on the", "first Monday of every month.")
        for ((i, l) in notes.withIndex()) { rows += row(l.split(' '), y, 6.5f, if (i == 0) left + 7f else left, i == notes.size - 1, rnd); y += 7.8f }
        val items = Reflow(listOf(TextLayer.rebuild(page(rows, setOf(20))), next)).flow().filterIsInstance<FlowParagraph>()
        val main = items.filter { !it.note }.also { assertEquals(1, it.size, items.joinToString("\n") { p -> "${p.kind} ${p.note} ${p.text}" }) }.single()
        assertTrue(main.text.endsWith("until the thaw came at last and the miller's wife baked again."), main.text)
        assertTrue(items.single { it.note }.text.startsWith("1 The mill is now a museum"))
    }

    @Test
    fun readAloudInSentences() {
        val page = TextLayer.rebuild(scan())
        val said = Narration.narrate(listOf(page), Mark(16, 0), toEnd = true, printed = true, NarrationSettings(), Heard(), Languages("en"))
            .utterances.map { it.text }
        assertTrue("When the thaw came the miller sent for a smith from the town, who mended the wheel in two days." in said, said.joinToString("\n"))
        assertTrue(said.any { it.startsWith("In winter the wheel froze") && it.endsWith("without bread for a week.") }, said.joinToString("\n"))
    }

    @Test
    fun visibleTextIsLeftAsItIs() {
        val page = scan(visible = true)
        assertSame(page, TextLayer.rebuild(page))
        assertFalse(TextLayer.hidden(page))
    }

    @Test
    fun aScanUnderItsOwnWordsIsNotKeptAsAPicture() {
        val rnd = Random(3)
        // a title page: a few lines read off the scan, which the words stand for
        val title = page(listOf(
            row("THE BOOK OF THE".split(' '), 120f, 14f, 60f, true, rnd),
            row("OLD MILL".split(' '), 150f, 14f, 90f, true, rnd),
            row("with notes by the miller's daughter".split(' '), 200f, 8f, 50f, true, rnd),
        ), breaks = setOf(3, 5))
        assertTrue(Reflow(listOf(TextLayer.rebuild(title))).pictures.isEmpty())
        // a plate with its caption: the picture is the point
        val plate = page(listOf(row("The mill in 1890".split(' '), 480f, 8f, 80f, true, rnd)), breaks = emptySet())
        assertEquals(1, Reflow(listOf(TextLayer.rebuild(plate))).pictures.size)
        // pictures laid over each other (a scan's background and its letters) are saved as one
        val layered = FlowPage(3, 332f, 516f, listOf(
            FlowBlock.Picture(1, 0f, 0f, 332f, 516f), FlowBlock.Picture(2, 2f, 1f, 330f, 515f), FlowBlock.Picture(3, 40f, 40f, 140f, 140f),
        ))
        assertEquals(listOf(1), Reflow(listOf(layered)).pictures.map { it.second.id })
        val apart = FlowPage(3, 332f, 516f, listOf(FlowBlock.Picture(1, 20f, 20f, 300f, 200f), FlowBlock.Picture(2, 20f, 260f, 300f, 480f)))
        assertEquals(listOf(1, 2), Reflow(listOf(apart)).pictures.map { it.second.id })
    }
}
