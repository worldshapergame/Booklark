package com.brainiac.booklark.core.speech

import com.brainiac.booklark.core.text.FlowPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkedNotesTest {
    /** A book whose notes are at its end, reached by links from their marks (blue numbers). */
    private val pages = listOf(
        Printed(0).apply {
            para("Chapter One", indent = false, size = 18f)
            para(
                "It was by the river that the old mill stood, and the miller",
                "lived there with his wife and his two sons for many years.",
                sups = mapOf(0 to "1"),
            )
        }.build(),
        Printed(1).apply {
            para(
                "Years later the mill was gone, and the sons had gone too.",
                sups = mapOf(0 to "2"),
            )
        }.build(),
        Printed(2).apply {
            para("Notes", indent = false, size = 18f)
            para("1. The mill burned down in the winter of 1902.", indent = false)
            para("2. Both of them went to sea.", indent = false)
            para("Index", indent = false, size = 18f)
            para("Orchard, 12", indent = false)
        }.build(),
    )

    /** A link over the letters of [page] from the [n]th occurrence of [what] to the start of [to]'s [at]. */
    private fun link(page: FlowPage, what: String, to: FlowPage?, at: String?, n: Int = 0): LinkTo {
        val t = page.text
        var i = -1
        repeat(n + 1) { i = t.text.indexOf(what, i + 1) }
        check(i >= 0) { what }
        val j = i + what.length - 1
        val y = if (to == null || at == null) Float.NaN else to.text.top(to.text.text.indexOf(at))
        return LinkTo(t.left(i), minOf(t.top(i), t.top(j)), t.right(j), maxOf(t.bottom(i), t.bottom(j)), to?.index ?: 0, y)
    }

    private val links = mapOf(
        0 to listOf(link(pages[0], "1", pages[2], "1. The mill")),
        1 to listOf(link(pages[1], "2", pages[2], "2. Both")),
        // the way back from the notes to where they are cited
        2 to listOf(link(pages[2], "1.", pages[0], null), link(pages[2], "12", pages[2], "Orchard").let { LinkTo(it.x0, it.y0, it.x1, it.y1, 3, 60f) }),
    )

    private fun linked(): LinkedNotes {
        val found = HashMap<Pair<Int, Int>, LinkedNote>()
        for (p in pages) for (m in NoteLinks.marks(p, links[p.index].orEmpty())) {
            val n = NoteLinks.note(m.mark, pages[m.link.page], m.link.y, printed = true) ?: continue
            for (c in m.letters) found[p.index to c] = n
        }
        return LinkedNotes { page, char -> found[page to char] }
    }

    private fun said(n: Narrated) = n.utterances.map { u -> "${u.part.name.first()}: ${u.text}" }

    private fun narrate(from: Mark = Mark(0, 0), heard: Heard = Heard(), settings: NarrationSettings = NarrationSettings()) =
        Narration.narrate(pages, from, toEnd = true, printed = true, settings, heard, Languages("en"), linked())

    @Test
    fun onlyTheLinksOfNotesMarksAreTakenForThem() {
        val marks = pages.associate { p -> p.index to NoteLinks.marks(p, links[p.index].orEmpty()).map { it.mark } }
        assertEquals(mapOf(0 to listOf("1"), 1 to listOf("2"), 2 to emptyList()), marks)
        // nor a contents page's page numbers, after their leader dots or a space
        val contents = Printed(0).apply { para("Chapter One ........ 3", indent = false); para("Chapter Two 9", indent = false) }.build()
        val toPages = listOf(link(contents, "3", pages[2], "Notes"), link(contents, "9", pages[2], "Notes"))
        assertEquals(emptyList(), NoteLinks.marks(contents, toPages))
        // a link over words isn't one either
        assertEquals(emptyList(), NoteLinks.marks(pages[1], listOf(link(pages[1], "the mill", pages[2], "1. The"))))
    }

    @Test
    fun aNoteIsWhereItsLinkGoes() {
        val note = assertNotNull(NoteLinks.note("1", pages[2], link(pages[0], "1", pages[2], "1. The mill").y, printed = true))
        assertEquals("1. The mill burned down in the winter of 1902.", note.paragraphs.single().text.trim())
        // a heading is not a note
        assertNull(NoteLinks.note("3", pages[2], pages[2].text.top(0), printed = true))
        // a link that says only the page: the note there beginning with the mark
        assertEquals("2. Both of them went to sea.", NoteLinks.note("2", pages[2], Float.NaN, printed = true)?.paragraphs?.single()?.text?.trim())
        assertNull(NoteLinks.note("3", pages[2], Float.NaN, printed = true))
        // a reflowed book's links can leave out the page's top margin, putting the place above the note (on the
        // heading, or on the note before): the note beginning with the mark is still the one taken
        for ((mark, at) in listOf("1" to "1. The mill", "2" to "2. Both")) {
            val y = pages[2].text.top(pages[2].text.text.indexOf(at)) - 36f
            assertEquals(at, NoteLinks.note(mark, pages[2], y, printed = true)?.paragraphs?.single()?.text?.trim()?.take(at.length))
        }
    }

    @Test
    fun aLinkedNoteIsReadAfterItsWordAndNotAgainWhereItStands() {
        assertEquals(
            listOf(
                "H: Chapter One",
                "T: It was by the river that the old mill stood, and the miller",
                // the note the blue number goes to, without its number
                "N: The mill burned down in the winter of 1902.",
                "T: lived there with his wife and his two sons for many years.",
                "T: Years later the mill was gone, and the sons had gone too.",
                "N: Both of them went to sea.",
                "H: Notes",
                // the notes said already are not said again at the end
                "H: Index",
                "T: Orchard, 12",
            ),
            said(narrate()),
        )
    }

    @Test
    fun linkedNotesCanComeAfterTheSentenceOrNotAtAll() {
        val after = said(narrate(settings = NarrationSettings(notes = NoteTime.AFTER_SENTENCE)))
        val i = after.indexOf("N: The mill burned down in the winter of 1902.")
        assertTrue(after[i - 1].endsWith("for many years."), after.toString())
        val never = said(narrate(settings = NarrationSettings(notes = NoteTime.SKIP)))
        assertTrue(never.none { it.startsWith("N:") })
        // not said where they are cited, they are where they stand
        assertTrue("T: The mill burned down in the winter of 1902." in never, never.toString())
    }

    @Test
    fun listeningThatBeginsAmongTheNotesReadsThem() {
        val heard = Heard()
        narrate(heard = heard)
        val notes = pages[2]
        val at = Mark(2, notes.text.text.indexOf("1. The mill"))
        val again = said(narrate(from = at, heard = heard))
        // (a numbered paragraph's number is said on its own)
        assertEquals(listOf("T: 1.", "T: The mill burned down in the winter of 1902."), again.take(2))
        assertTrue("T: Both of them went to sea." in again, again.toString())
        // listening on into them from before passes them by
        assertTrue(said(narrate(from = Mark(2, 0), heard = heard)).none { it.contains("mill") })
    }
}
