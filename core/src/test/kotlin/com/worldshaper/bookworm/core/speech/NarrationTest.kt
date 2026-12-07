package com.worldshaper.bookworm.core.speech

import com.worldshaper.bookworm.core.text.FlowBlock
import com.worldshaper.bookworm.core.text.FlowLine
import com.worldshaper.bookworm.core.text.FlowPage
import com.worldshaper.bookworm.core.text.FlowSpan
import com.worldshaper.bookworm.core.text.PageTextBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A printed page for tests: 432×648 points, 11-point text from x 54 to 378, every letter placed on the page. */
internal class Printed(val index: Int) {
    val blocks = ArrayList<FlowBlock>()
    private val text = PageTextBuilder()
    var y = 60f

    private fun span(t: String, size: Float, baseline: Float, x0: Float, x1: Float, y0: Float): FlowSpan {
        val at = text.length
        val w = (x1 - x0) / t.length.coerceAtLeast(1)
        for ((k, c) in t.withIndex()) text.char(c.code, x0 + k * w, y0, x0 + (k + 1) * w, y0 + size * 1.2f)
        return FlowSpan(t, size, baseline, at = at)
    }

    /** A line of text from [x0] to [x1] at [top], perhaps with a small raised [sup] (a note's mark) at its end. */
    private fun line(t: String, top: Float, x0: Float, x1: Float, size: Float, sup: String? = null): FlowLine {
        val base = top + size * 0.8f
        val supW = (sup?.length ?: 0) * 3f
        val spans = mutableListOf(span(t, size, base, x0, x1 - supW, top))
        if (sup != null) spans += span(sup, size * 0.64f, base - size * 0.35f, x1 - supW, x1, top - 2f)
        text.lineBreak()
        return FlowLine(spans, x0, top, x1, top + size * 1.2f)
    }

    fun head(t: String, top: Boolean = true) {
        blocks += FlowBlock.Text(listOf(line(t, if (top) 24f else 616f, 54f, 54f + t.length * 4.5f, 9f)))
        text.lineBreak()
    }

    /** A paragraph: all its lines but the last fill the measure; [indent] its first; [sups] marks after lines. */
    fun para(vararg lines: String, indent: Boolean = true, lastFull: Boolean = false, size: Float = 11f, sups: Map<Int, String> = emptyMap()) {
        val ls = lines.mapIndexed { i, t ->
            val x0 = if (i == 0 && indent) 70f else 54f
            val x1 = if (i == lines.size - 1 && !lastFull) x0 + t.length * size * 0.48f else 378f
            line(t, y, x0, x1, size, sups[i]).also { y += size * 1.3f }
        }
        y += 2f
        blocks += FlowBlock.Text(ls)
        text.lineBreak()
    }

    fun centred(t: String, size: Float) {
        val w = t.length * size * 0.5f
        blocks += FlowBlock.Text(listOf(line(t, y, 216f - w / 2, 216f + w / 2, size)))
        text.lineBreak()
        y += size * 1.6f
    }

    fun build() = FlowPage(index, 432f, 648f, blocks, text.build())
}

class NarrationTest {
    private fun book(): List<FlowPage> = listOf(
        Printed(0).apply { y = 200f; centred("The Silent Orchard", 24f); centred("Maren Holt", 14f) }.build(),
        Printed(1).apply {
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
                lastFull = true,
            )
        }.build(),
        Printed(2).apply {
            head("A QUIET MORNING 13")
            para(
                "ard went wild after that, its branches heavy and its well-",
                "known paths lost under the brambles and the nettles of the",
                indent = false, lastFull = true,
            )
        }.build(),
        Printed(3).apply {
            head("14 THE SILENT ORCHARD")
            head("– 14 –", top = false)
            para(
                "River Lane, where the children used to play until dark.",
                "Then they grew up and went away, one after the other, and",
                indent = false, lastFull = true, sups = mapOf(0 to "1"),
            )
            y = 560f
            para("1 The lane is gone now; a road runs where it was.", indent = false, size = 8.5f)
        }.build(),
        Printed(4).apply {
            head("A QUIET MORNING 15")
            para("the orchard was left to the birds and the wind.", indent = false)
            para("Years later Maren came back with a key.")
        }.build(),
    )

    private fun narrate(
        pages: List<FlowPage> = book(), settings: NarrationSettings = NarrationSettings(), from: Mark = Mark(0, 0),
        languages: Languages = Languages("en"),
    ) = Narration.narrate(pages, from, toEnd = true, printed = true, settings, Heard(), languages)

    private fun said(n: Narrated) = n.utterances.map { u -> "${u.part.name.first()}: ${u.text}" }

    @Test
    fun aPrintedBookIsReadTheWayAPersonWould() {
        val n = narrate()
        assertEquals(
            listOf(
                "H: The Silent Orchard",
                "H: Maren Holt",
                // the book's title at the top of the page has been said already, as the title
                "H: Chapter One",
                "T: It was a quiet morning in the orchard and the rows of trees stood still.",
                "T: The grass was wet, and a well-known path ran down to the river.",
                // a long sentence is said in two breaths; the word broken over the page is said whole
                "T: Nobody had walked there since the spring, when the old gardener left and the gate was locked behind him;",
                "T: the orchard went wild after that, its branches heavy and its well-known paths lost under the brambles and the nettles of the River Lane, where the children used to play until dark.",
                // the footnote, after the word that cites it, without its mark
                "N: The lane is gone now; a road runs where it was.",
                "T: Then they grew up and went away, one after the other, and the orchard was left to the birds and the wind.",
                // a running head met for the first time, before the next paragraph, without its page number
                "R: A Quiet Morning",
                "T: Years later Maren came back with a key.",
            ),
            said(n),
        )
        assertNull(n.next)
        assertTrue(n.utterances.all { it.language == "en" })
        val headingPause = n.utterances[2].pauseAfter
        assertEquals(Narration.HEADING_PAUSE, headingPause)
        assertEquals(Narration.PARAGRAPH_PAUSE, n.utterances[4].pauseAfter)
        assertEquals(0, n.utterances[3].pauseAfter)
    }

    @Test
    fun whatIsSaidIsShownWhereItIsOnThePages() {
        val pages = book()
        val n = narrate(pages)
        fun shown(u: Utterance) = u.spots().joinToString(" | ") { s -> "${s.page}:" + pages[s.page].text.text.substring(s.start, s.end) }
        val broken = n.utterances.first { it.text.startsWith("the orchard went wild") }
        assertEquals(
            "1:the orch | 2:ard went wild after that, its branches heavy and its well-\nknown paths lost under the brambles and the nettles of the | " +
                "3:River Lane, where the children used to play until dark.",
            shown(broken),
        )
        assertEquals("3:The lane is gone now; a road runs where it was.", shown(n.utterances.first { it.part == Part.NOTE }))
        assertEquals("2:A QUIET MORNING", shown(n.utterances.first { it.part == Part.RUNNING }))
        assertEquals(Mark(1, broken.spots().first().start), broken.at)
        // one word of it, as a voice says it
        val w = broken.text.indexOf("wild")
        assertEquals(listOf(Spot(2, broken.spots()[1].start + 9, broken.spots()[1].start + 13)), broken.spots(w, w + 4))
    }

    @Test
    fun footnotesCanComeAfterTheSentenceOrTheParagraphOrNotAtAll() {
        fun order(notes: NoteTime) = said(narrate(settings = NarrationSettings(notes = notes))).drop(6).take(3)
        assertEquals("N: The lane is gone now; a road runs where it was.", order(NoteTime.AFTER_SENTENCE)[1])
        assertEquals(
            listOf(
                "T: the orchard went wild after that, its branches heavy and its well-known paths lost under the brambles and the nettles of the River Lane, where the children used to play until dark.",
                "T: Then they grew up and went away, one after the other, and the orchard was left to the birds and the wind.",
                "N: The lane is gone now; a road runs where it was.",
            ),
            order(NoteTime.AFTER_PARAGRAPH),
        )
        val skipped = said(narrate(settings = NarrationSettings(notes = NoteTime.SKIP)))
        assertTrue(skipped.none { it.startsWith("N:") })
        // the note's own words are never read where they stand at the foot of the page, nor its mark
        assertTrue(skipped.none { "lane is gone" in it || "dark.1" in it || "dark. 1" in it })
    }

    @Test
    fun aNoteCitedInsideASentenceComesRightAfterItsWord() {
        val pages = listOf(Printed(0).apply {
            para("The wall was built by the monks", "of the abbey, who also planted the trees.", sups = mapOf(0 to "2"))
            y = 580f
            para("2 Cistercians, from the valley.", indent = false, size = 8.5f)
        }.build())
        assertEquals(
            listOf("T: The wall was built by the monks", "N: Cistercians, from the valley.", "T: of the abbey, who also planted the trees."),
            said(narrate(pages)),
        )
    }

    @Test
    fun runningHeadsCanBeReadEveryTimeOrNever() {
        val always = said(narrate(settings = NarrationSettings(running = RunningText.ALWAYS))).filter { it.startsWith("R:") }
        assertEquals(listOf("R: The Silent Orchard", "R: A Quiet Morning", "R: The Silent Orchard", "R: A Quiet Morning"), always)
        assertTrue(said(narrate(settings = NarrationSettings(running = RunningText.NEVER))).none { it.startsWith("R:") })
    }

    @Test
    fun readingBeginsAtThePageAndHeardThingsAreNotSaidAgain() {
        val pages = book()
        // from page 3: the sentence that was going on as the page began, then on; the book's title, not heard as the
        // title this time, is read once as a running head, when the next paragraph begins
        val heard = Heard()
        val n = Narration.narrate(pages, Mark(3, 0), toEnd = true, printed = true, NarrationSettings(), heard, Languages("en"))
        assertEquals(
            listOf(
                "T: the orchard went wild after that, its branches heavy and its well-known paths lost under the brambles and the nettles of the River Lane, where the children used to play until dark.",
                "N: The lane is gone now; a road runs where it was.",
                "T: Then they grew up and went away, one after the other, and the orchard was left to the birds and the wind.",
                "R: The Silent Orchard",
                "R: A Quiet Morning",
                "T: Years later Maren came back with a key.",
            ),
            said(n),
        )
        // listening again from page 2: what has been heard (the running heads, the note) isn't said again
        val again = Narration.narrate(pages, Mark(2, 0), toEnd = true, printed = true, NarrationSettings(), heard, Languages("en"))
        assertTrue(said(again).none { it.startsWith("R:") || it.startsWith("N:") })
        // but from before where they were said, they are said again
        heard.rewind(Mark(3, 0))
        val rewound = Narration.narrate(pages, Mark(3, 0), toEnd = true, printed = true, NarrationSettings(), heard, Languages("en"))
        assertEquals(said(n), said(rewound))
    }

    @Test
    fun exponentsAreReadButMarksWithoutANoteAreNot() {
        val pages = listOf(Printed(0).apply {
            para("Energy is E = mc² for a body at rest, as the", "physicist wrote in his famous paper.", sups = mapOf(1 to "7"))
        }.build())
        assertEquals(
            listOf("T: Energy is E = mc 2 for a body at rest, as the physicist wrote in his famous paper."),
            said(narrate(pages)),
        )
    }

    @Test
    fun aBookIsReadStretchByStretchAsIfAllAtOnce() {
        val pages = (0 until 12).map { p ->
            Printed(p).apply {
                head(if (p % 2 == 0) "${p + 1} THE SILENT ORCHARD" else "CHAPTER ONE ${p + 1}")
                if (p > 0) para("went on and on until the end of it was reached at last.", indent = false)
                for (k in 1..2) para(
                    "Paragraph $k of page $p begins here and it is long enough",
                    "to fill a line or two of the page before it comes to its end.",
                )
                para("The last one of page $p does not end on it, but it goes", "on over the page as paragraphs often do, so that it", lastFull = true)
            }.build()
        }
        fun all(settings: NarrationSettings) = Narration.narrate(pages, Mark(0, 0), toEnd = true, printed = true, settings, Heard(), Languages("en")).utterances.map { it.text }
        fun inStretches(settings: NarrationSettings): List<String> {
            val heard = Heard()
            val out = ArrayList<String>()
            var from = Mark(0, 0)
            repeat(20) {
                val start = (from.page - 2).coerceAtLeast(0)
                val end = minOf(start + 5, pages.size)
                val n = Narration.narrate(pages.subList(start, end), from, toEnd = end == pages.size, printed = true, settings, heard, Languages("en"))
                out += n.utterances.map { it.text }
                from = n.next ?: return out
            }
            error("never got to the end")
        }
        for (s in listOf(NarrationSettings(), NarrationSettings(running = RunningText.ALWAYS))) assertEquals(all(s), inStretches(s))
        assertTrue(all(NarrationSettings()).count { it == "The Silent Orchard" } == 1)
    }

    @Test
    fun eachLanguageIsSaidByItsOwnVoice() {
        val pages = listOf(Printed(0).apply {
            para("He looked at her and said: «Je ne sais pas, mon ami,» and", "then the sign read 東京へようこそ in red.")
        }.build())
        val n = narrate(pages, languages = Languages("en", FakeGuesser))
        assertEquals(
            listOf("en: He looked at her and said:", "fr: «Je ne sais pas, mon ami,»", "en: and then the sign read", "ja: 東京へようこそ", "en: in red."),
            n.utterances.map { "${it.language}: ${it.text}" },
        )
        assertEquals(Narration.PARAGRAPH_PAUSE, n.utterances.last().pauseAfter)
        assertTrue(n.utterances.dropLast(1).all { it.pauseAfter == 0 })
    }
}

/** Tells English, French and Italian apart by a few words, like a language identifier would. */
internal object FakeGuesser : LanguageGuesser {
    private val words = mapOf(
        "en" to setOf("he", "she", "the", "and", "said", "looked", "at", "her", "then", "sign", "read", "in", "red", "left", "was", "a"),
        "fr" to setOf("je", "ne", "sais", "pas", "mon", "ami", "oui", "merci", "le", "la", "est", "il", "pleut"),
        "it" to setOf("non", "lo", "so", "amico", "mio", "il", "è", "che", "sono", "ciao", "piove"),
    )

    override fun guess(text: String): List<Pair<String, Float>> {
        val ws = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        if (ws.isEmpty()) return listOf("und" to 1f)
        val counts = words.mapValues { (_, set) -> ws.count { it in set } }.filterValues { it > 0 }
        val total = counts.values.sum().toFloat()
        if (total == 0f) return listOf("und" to 1f)
        return counts.map { (lang, n) -> lang to n / total }.sortedByDescending { it.second }
    }
}
