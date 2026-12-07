package com.brainiac.booklark

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.Part
import com.brainiac.booklark.core.speech.Utterance
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.Script
import com.brainiac.booklark.speech.SystemVoices
import com.brainiac.booklark.speech.pickVoice
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a real Android: what a printed book's pages give to say, and the phone's own voice saying it. */
@RunWith(AndroidJUnit4::class)
class ListenTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph

    @Test fun aPrintedBookIsReadWithoutItsPageFurniture() = runBlocking<Unit> {
        val dir = File(app.cacheDir, "fixtures-listen").apply { deleteRecursively(); mkdirs() }
        val made = Fixtures.printedPdf(File(dir, "printed.pdf"))
        val id = graph.importer.importFile(made.file, "printed.pdf", null)!!
        val book = graph.library.book(id)!!
        MuBook.open(graph.storage, book).use { mu ->
            val script = Script(mu, printed = true, NarrationSettings(), Languages("en"), Heard(), Mark(0, 0))
            val said = ArrayList<Utterance>()
            while (true) said += script.more() ?: break
            val text = said.joinToString(" ") { it.text }
            assertTrue(text.take(300), text.startsWith("The Orchard") || text.startsWith("Chapter One"))
            assertEquals("the running head is read once: $text", 1, Regex("The Orchard").findAll(text).count())
            assertFalse("page numbers aren't read", Regex("– ?\\d+ ?–|\\b[1-4]\\b").containsMatchIn(text.replace(Regex("(Sentence|part) \\d+"), "")))
            assertTrue("the paragraph goes on over the page (${made.across})", made.across in text)
            assertTrue("every page is read", "Sentence 1 of part 9" in text || "of part 8" in text)
            // each sentence knows where it is: letters of the page it is on, which are somewhere on that page
            for (u in said.filter { it.part == Part.TEXT }) {
                val spots = u.spots()
                assertTrue("“${u.text}” has a place", spots.isNotEmpty())
                for (s in spots) {
                    val rects = script.text(s.page).rects(s.start until s.end)
                    assertTrue("“${u.text}” is on page ${s.page}", rects.isNotEmpty())
                    for (r in rects) assertTrue(r[0] >= 0f && r[2] <= 300f && r[1] >= 0f && r[3] <= 450f)
                }
            }
            // started half way, it begins there
            val later = Script(mu, printed = true, NarrationSettings(), Languages("en"), Heard(), Mark(2, 0)).more()!!
            assertTrue(later.first().at!!.page >= 2)
        }
        graph.library.deleteBooks(listOf(id))
    }

    @Test fun notesReachedByLinksAreReadWhereTheyAreCited() = runBlocking<Unit> {
        val dir = File(app.cacheDir, "fixtures-notes").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.notesEpub(File(dir, "notes.epub")), "notes.epub", null)!!
        val book = graph.library.book(id)!!
        MuBook.open(graph.storage, book).use { mu ->
            val script = Script(mu, printed = false, NarrationSettings(), Languages("en"), Heard(), Mark(0, 0))
            val said = ArrayList<Utterance>()
            while (true) said += script.more() ?: break
            val lines = said.map { "${it.part.name.first()}: ${it.text}" }
            Log.i("ListenTest", lines.joinToString("\n"))
            // each note after the word citing it, without its number
            val one = lines.indexOf("N: The mill burned down in the winter of 1902.")
            assertTrue(lines.toString(), one > 0 && lines[one - 1].endsWith("the old mill stood,"))
            assertTrue(lines.toString(), "N: Both of them went to sea." in lines)
            // and not again with the notes at the end
            assertEquals(lines.toString(), 1, lines.count { "burned down" in it })
            assertEquals(lines.toString(), 1, lines.count { "went to sea" in it })
            assertTrue(lines.toString(), "T: Only the stones were left by the water." in lines)
        }
        graph.library.deleteBooks(listOf(id))
    }

    @Test fun thePhonesOwnVoiceSpeaks() = runBlocking<Unit> {
        val engine = SystemVoices(app)
        val voices = withTimeoutOrNull(20_000) { engine.voices() }.orEmpty()
        Log.i("ListenTest", "the phone has ${voices.size} voices")
        assumeTrue("this phone has no text-to-speech engine", voices.isNotEmpty())
        val voice = pickVoice(voices, "en", null) ?: voices.first()
        val sound = engine.say("The orchard kept its silence, the way an old house keeps the warmth of a fire.", voice, 1f, 1f)
        assertTrue("a second or more of speech: ${sound.pcm.size} samples at ${sound.rate}", sound.pcm.size > sound.rate)
        assertTrue("it can be heard", Narrator.audible(sound.pcm))
        // faster is shorter
        val fast = engine.say("The orchard kept its silence, the way an old house keeps the warmth of a fire.", voice, 2f, 1f)
        assertTrue("${fast.millis} ms at twice the speed, ${sound.millis} ms at its own", fast.millis < sound.millis * 3 / 4)
        engine.close()
    }
}
