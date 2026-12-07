package com.brainiac.booklark.core.scan

import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.Narration
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.Part
import com.brainiac.booklark.core.text.FlowBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecognisedTest {
    /** A line of [text] from [x], its top at [top], [height] points high, each letter [pitch] wide and words a letter apart. */
    private fun line(text: String, x: Float, top: Float, height: Float = 14f, pitch: Float = 7f): RecognisedLine {
        var at = x
        val words = text.split(' ').map { w ->
            val right = at + w.length * pitch
            ScannedWord(w, Spot(at, top), Spot(right, top), Spot(right, top + height), Spot(at, top + height)).also { at = right + pitch }
        }
        return RecognisedLine(words)
    }

    @Test
    fun theTextIsTheLinesOneAfterAnother() {
        val page = Recognised.flowPage(3, 400f, 600f, listOf(line("Once upon", 50f, 100f), line("a time", 50f, 120f)))
        assertEquals(3, page.index)
        assertEquals("Once upon\na time\n", page.text.text)
        val lines = page.blocks.filterIsInstance<FlowBlock.Text>().flatMap { it.lines }
        assertEquals(listOf("Once upon", "a time"), lines.map { it.text })
        // each span starts where its line does in the page's text
        assertEquals(listOf(0, 10), lines.map { it.spans.single().at })
    }

    @Test
    fun eachLetterIsWhereItIsInItsWord() {
        val page = Recognised.flowPage(0, 400f, 600f, listOf(line("Once upon", 50f, 100f)))
        val t = page.text
        // "O" is the first of four letters of a word from 50 to 78
        assertEquals(50f, t.left(0)); assertEquals(57f, t.right(0)); assertEquals(100f, t.top(0)); assertEquals(114f, t.bottom(0))
        assertEquals(71f, t.left(3)); assertEquals(78f, t.right(3))
        // the space spans the gap to the next word
        assertEquals(78f, t.left(4)); assertEquals(85f, t.right(4))
        assertEquals(85f, t.left(5))
        assertTrue(!t.placed(9))
    }

    @Test
    fun blankLinesColumnsAndHeadingsStartBlocks() {
        val lines = listOf(
            line("A Heading", 50f, 40f, height = 28f, pitch = 14f),
            line("first paragraph goes", 50f, 90f),
            line("on here", 50f, 108f),
            // a blank line before it
            line("second one", 50f, 150f),
            // the top of the next column
            line("right column", 230f, 90f),
        )
        val page = Recognised.flowPage(0, 400f, 600f, lines)
        val blocks = page.blocks.filterIsInstance<FlowBlock.Text>().map { b -> b.lines.map { it.text } }
        assertEquals(listOf(listOf("A Heading"), listOf("first paragraph goes", "on here"), listOf("second one"), listOf("right column")), blocks)
        val sizes = page.blocks.filterIsInstance<FlowBlock.Text>().map { it.lines.first().size }
        assertTrue(sizes[0] > sizes[1] * 1.5f, "$sizes")
        assertEquals(sizes[1], sizes[2])
    }

    @Test
    fun linesASlightlyDifferentHeightAreTheSameSize() {
        val page = Recognised.flowPage(0, 400f, 600f, listOf(line("tall Capitals", 50f, 100f, 15f), line("low ones", 50f, 118f, 12f), line("more", 50f, 134f)))
        assertEquals(1, page.blocks.size)
        assertEquals(1, page.blocks.filterIsInstance<FlowBlock.Text>().flatMap { it.lines }.map { it.size }.distinct().size)
    }

    @Test
    fun aRecognisedPageIsReadAloudAndShownWhereItIs() {
        val lines = listOf(
            line("The keeper rose before the sun, as he had", 70f, 100f),
            line("every morning. He climbed the stairs.", 50f, 118f),
            line("Nothing moved on the water.", 70f, 136f),
        )
        val page = Recognised.flowPage(0, 400f, 600f, lines)
        val said = Narration.narrate(listOf(page), Mark(0, 0), toEnd = true, printed = true, NarrationSettings(), Heard(), Languages("en")).utterances
        val text = said.filter { it.part == Part.TEXT }.joinToString(" ") { it.text }
        assertTrue(text.startsWith("The keeper rose before the sun, as he had every morning."), text)
        assertTrue(text.contains("Nothing moved on the water."), text)
        // where "Nothing" is said is where it is on the page
        val u = said.first { it.text.startsWith("Nothing") }
        val at = u.at!!
        assertEquals(70f, page.text.left(at.char))
        assertEquals(136f, page.text.top(at.char))
    }
}
