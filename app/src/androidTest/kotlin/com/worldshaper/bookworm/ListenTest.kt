package com.worldshaper.bookworm

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.speech.Heard
import com.worldshaper.bookworm.core.speech.Languages
import com.worldshaper.bookworm.core.speech.Mark
import com.worldshaper.bookworm.core.speech.NarrationSettings
import com.worldshaper.bookworm.core.speech.Part
import com.worldshaper.bookworm.core.speech.Utterance
import com.worldshaper.bookworm.doc.MuBook
import com.worldshaper.bookworm.speech.Narrator
import com.worldshaper.bookworm.speech.Script
import com.worldshaper.bookworm.speech.SystemVoices
import com.worldshaper.bookworm.speech.pickVoice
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
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp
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
