package com.worldshaper.bookworm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.core.text.Quotes
import com.worldshaper.bookworm.data.AnnotationEntity
import com.worldshaper.bookworm.data.MarkKind
import com.worldshaper.bookworm.doc.MuBook
import com.worldshaper.bookworm.ui.reader.MarkPlaces
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a real Android: MuPDF's letters and where they are, marks found again, and marks kept with their book. */
@RunWith(AndroidJUnit4::class)
class MarkingTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp
    private val graph get() = app.graph

    @Test fun pageTextHasTheLettersWhereTheyAreDrawn() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-text").apply { deleteRecursively(); mkdirs() }
        MuBook.open(Fixtures.all(dir).getValue("pdf"), "application/pdf").use { mu ->
            val t = mu.text(0)
            val words = "quiet morning"
            val at = t.text.indexOf(words)
            assertTrue("page text: ${t.text}", at >= 0)
            val rects = t.rects(at until at + words.length)
            assertEquals(1, rects.size)
            val r = rects[0]
            // the fixture draws this line 30 points in, on a baseline 80 points down
            assertTrue("rect ${r.toList()}", r[0] > 30f && r[2] < 280f && r[1] in 55f..80f && r[3] in 74f..95f)
            // a long press in the middle of the words lands on them, and picks a whole word
            val i = t.indexAt((r[0] + r[2]) / 2, (r[1] + r[3]) / 2)
            assertNotNull(i)
            assertTrue(i!! in at until at + words.length)
            val word = Quotes.wordAt(t.text, at + 2)
            assertEquals("quiet", t.text.substring(word.first, word.last + 1))
        }
    }

    @Test fun aMarkIsFoundOnItsOwnPageAmongPagesWithTheSameWords() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-find").apply { deleteRecursively(); mkdirs() }
        MuBook.open(Fixtures.all(dir).getValue("pdf"), "application/pdf").use { mu ->
            // every page of the fixture has this line; only the page's heading tells them apart
            val t = mu.text(1)
            val at = t.text.indexOf("quiet morning")
            val q = Quotes.make(t.text, at, at + "quiet morning".length)
            val mark = AnnotationEntity(7, 1, ReadingPosition(1).format(), 0.5f, q.exact, q.prefix, q.suffix, MarkKind.HIGHLIGHT, 0)
            val places = MarkPlaces(mu, mu.pageCount())
            assertEquals(listOf(1), places.place(mark, near = 0).map { it.first })
            assertEquals(listOf(1), places.place(mark, near = 2).map { it.first })
        }
    }

    @Test fun marksAndNotesAreKeptWithTheirBook() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-notes").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.all(dir).getValue("pdf"), "notes.pdf", null)!!
        graph.library.addAnnotation(
            AnnotationEntity(bookId = id, position = ReadingPosition(0).format(), progress = 0f, exact = "quiet morning",
                prefix = "It was a", suffix = "in the", color = 0xFFF5C84C.toInt()),
        )
        val saved = graph.library.annotations(id).first().single()
        graph.library.updateAnnotation(saved.copy(note = "the first line", kind = MarkKind.UNDERLINE))
        val changed = graph.library.annotations(id).first().single()
        assertEquals("the first line", changed.note)
        assertEquals(MarkKind.UNDERLINE, changed.kind)

        graph.library.deleteBooks(listOf(id))
        assertTrue("marks go with their book", graph.library.annotations(id).first().isEmpty())
    }
}
