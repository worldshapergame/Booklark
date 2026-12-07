package com.brainiac.booklark

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.speech.Listening
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * On a real Android: a book read aloud goes on under another app's notification sound, waits out a call and carries
 * on, and goes a page on or back with the notification's buttons.
 */
@RunWith(AndroidJUnit4::class)
class NarratorTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph
    private val audio = app.getSystemService(AudioManager::class.java)

    /** A voice that needs nothing: a mod that hums each sentence, 40 ms a letter. */
    private fun hum(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            fun add(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            add("mod.json", """{"id": "hum", "name": "Hum", "version": "1", "api": 1}""".toByteArray())
            add("main.lua", """
                voices.add{
                  list = function() return {{id = 'hum', name = 'Hum', language = 'en'}} end,
                  speak = function(req)
                    return {audio = string.rep(string.char(0, 16, 0, 240), #req.text * 320), format = 'pcm16', rate = 16000}
                  end,
                }
            """.trimIndent().toByteArray())
        }
    }.toByteArray()

    private suspend fun until(what: String, ms: Long = 20_000, ok: (Listening) -> Boolean): Listening {
        val s = withTimeoutOrNull(ms) { graph.narrator.state.first { it != null && ok(it) } }
        assertNotNull("$what (${graph.narrator.state.value})", s)
        return s!!
    }

    private fun focus(gain: Int, usage: Int) = AudioFocusRequest.Builder(gain)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).build())
        .setOnAudioFocusChangeListener { }
        .build()

    @Test fun readsOnThroughOtherSoundsAndTurnsPagesFromTheNotification() = runBlocking<Unit> {
        val mods = graph.mods
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(hum())))
        val before = graph.settings.listen.first()
        graph.settings.updateListen { it.copy(voice = "hum:hum", detect = false) }
        val dir = File(app.cacheDir, "fixtures-narrator").apply { deleteRecursively(); mkdirs() }
        val made = Fixtures.printedPdf(File(dir, "printed.pdf"))
        val id = graph.importer.importFile(made.file, "printed.pdf", null)!!
        val book = graph.library.book(id)!!
        try {
            graph.narrator.start(book, reflowed = false, layout = null, Mark(0, 0))
            until("it reads the first page") { it.book == id && it.playing && !it.waiting && it.page == 0 }

            // another app's notification sound: the voice goes on, only lower
            val ding = focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioAttributes.USAGE_NOTIFICATION)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(ding))
            delay(800)
            graph.narrator.state.value!!.let { assertTrue("still reading under a notification", it.playing); assertFalse(it.held) }
            audio.abandonAudioFocusRequest(ding)

            // a call: held, and on again after it
            val call = focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_VOICE_COMMUNICATION)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(call))
            until("held for the call") { it.held && !it.playing }
            audio.abandonAudioFocusRequest(call)
            until("reading again after the call") { it.playing && !it.held }

            // the notification's buttons: the next page, and back
            graph.narrator.page(1)
            until("on to the next page") { it.playing && it.page == 1 }
            graph.narrator.page(-1)
            until("back to the page before") { it.playing && it.page == 0 }

            // the language of a book that names none is that of its pages
            assertEquals("en", graph.narrator.state.value!!.language)
        } finally {
            graph.narrator.stop()
            withTimeoutOrNull(5_000) { graph.narrator.state.first { it == null } }
            graph.library.deleteBooks(listOf(id))
            graph.settings.updateListen { before }
            mods.remove("hum")
            dir.deleteRecursively()
        }
    }
}
