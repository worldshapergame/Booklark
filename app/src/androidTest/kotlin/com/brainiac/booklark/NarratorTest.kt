package com.brainiac.booklark

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.speech.Listening
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.doc.MuBook
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/**
 * On a real Android: a book read aloud shows its notification, goes on under another app's notification sound, waits
 * out a call and carries on, and goes a page on or back with the notification's buttons.
 */
@RunWith(AndroidJUnit4::class)
class NarratorTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph
    private val audio = app.getSystemService(AudioManager::class.java)

    private suspend fun until(what: String, ms: Long = 20_000, ok: (Listening) -> Boolean): Listening {
        Log.i(TAG, "waiting: $what")
        val s = withTimeoutOrNull(ms) { graph.narrator.state.first { it != null && ok(it) } }
        assertNotNull("$what (${graph.narrator.state.value})", s)
        Log.i(TAG, "done: $what")
        return s!!
    }

    /** The app's media notification (the one with a media session), once it is posted; null if it isn't within 10 s. */
    private suspend fun mediaNotification(): StatusBarNotification? {
        val notes = app.getSystemService(NotificationManager::class.java)
        return withTimeoutOrNull(10_000) {
            var found: StatusBarNotification? = null
            while (found == null) {
                found = notes.activeNotifications.firstOrNull { it.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) }
                if (found == null) delay(200)
            }
            found
        }
    }

    private fun focus(gain: Int, usage: Int) = AudioFocusRequest.Builder(gain)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).build())
        .setOnAudioFocusChangeListener { }
        .build()

    @Test fun readsOnThroughOtherSoundsAndTurnsPagesFromTheNotification() = runBlocking<Unit> {
        val mods = graph.mods
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(Fixtures.humMod())))
        val before = graph.settings.listen.first()
        graph.settings.updateListen { it.copy(voice = "hum:hum", detect = false) }
        val dir = File(app.cacheDir, "fixtures-narrator").apply { deleteRecursively(); mkdirs() }
        val made = Fixtures.printedPdf(File(dir, "printed.pdf"))
        val id = graph.importer.importFile(made.file, "printed.pdf", null)!!
        val book = graph.library.book(id)!!
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        // Android 16 gives the speaker only to an app on screen (or one already playing in the background)
        Log.i(TAG, "showing the app")
        val shown = ActivityScenario.launch(MainActivity::class.java)
        try {
            Log.i(TAG, "starting to read")
            graph.narrator.start(book, reflowed = false, layout = null, Mark(0, 0))
            until("it reads the first page") { it.book == id && it.playing && !it.waiting && it.page == 0 }

            // the notification with the voice's buttons, named for the book
            val posted = mediaNotification()
            assertNotNull("the reading-aloud notification", posted)
            assertEquals(book.title, posted!!.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

            // another app's notification sound: the voice goes on, only lower
            Log.i(TAG, "a notification sound")
            val ding = focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioAttributes.USAGE_NOTIFICATION)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(ding))
            delay(800)
            graph.narrator.state.value!!.let { assertTrue("still reading under a notification", it.playing); assertFalse(it.held) }
            audio.abandonAudioFocusRequest(ding)

            // a call: held, and on again after it
            Log.i(TAG, "a call")
            val call = focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_VOICE_COMMUNICATION)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(call))
            until("held for the call") { it.held && !it.playing }
            audio.abandonAudioFocusRequest(call)
            until("reading again after the call") { it.playing && !it.held }

            // the notification's buttons: the next page, and back
            Log.i(TAG, "the next page")
            graph.narrator.page(1)
            until("on to the next page") { it.playing && it.page == 1 }
            graph.narrator.page(-1)
            until("back to the page before") { it.playing && it.page == 0 }

            // the language of a book that names none is that of its pages
            assertEquals("en", graph.narrator.state.value!!.language)
        } finally {
            Log.i(TAG, "stopping")
            graph.narrator.stop()
            withTimeoutOrNull(5_000) { graph.narrator.state.first { it == null } }
            graph.library.deleteBooks(listOf(id))
            graph.settings.updateListen { before }
            mods.remove("hum")
            dir.deleteRecursively()
            shown.close()
        }
    }

    /**
     * A book whose pages are pictures of text (as the scans people read aloud are): reading stops at the first page
     * and asks, rather than ending at once with nothing said; once the listener says which language it is in, the
     * models are downloaded, the page is recognised on the phone and its text read.
     */
    @Test fun aBookOfPicturesOfTextIsRecognisedAndRead() = runBlocking<Unit> {
        val mods = graph.mods
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(Fixtures.humMod(languages = listOf("en", "ru")))))
        val before = graph.settings.listen.first()
        graph.settings.updateListen { it.copy(voice = "hum:hum", detect = false) }
        // from nothing, as on a phone that has never read such a book
        val packs = graph.recognition.packsFor("ru")
        for (p in packs) graph.models.delete(p)
        val dir = File(app.cacheDir, "fixtures-scanned").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.scannedRussianPdf(File(dir, "scanned.pdf")), "scanned.pdf", null)!!
        val book = graph.library.book(id)!!
        val shown = ActivityScenario.launch(MainActivity::class.java)
        try {
            graph.narrator.start(book, reflowed = false, layout = null, Mark(0, 0))
            val asked = until("it asks how to read the pictures") { it.needs != null }
            assertFalse("it hasn't given up", asked.ended)
            assertEquals(0, asked.needs!!.page)
            assertNull("the book doesn't say which language it is in", asked.needs!!.language)

            // not now: it says why it stopped; play asks again
            graph.narrator.notNow()
            until("it says why it stopped") { it.problem == Narrator.PICTURES && !it.playing && it.needs == null }
            graph.narrator.play()
            until("asked again") { it.needs != null }

            // Russian: the models come, the page is recognised, and its text is read
            graph.narrator.recognise("ru", wifiOnly = false)
            val words = Fixtures.SCANNED_RUSSIAN[0].lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 2 }.toSet()
            val read = until("it reads the page's text", ms = 300_000) { l ->
                val said = l.utterance?.text?.lowercase()?.split(Regex("[^\\p{L}]+")).orEmpty()
                l.playing && l.page == 0 && said.count { it in words } >= 3
            }
            Log.i(TAG, "read: ${read.utterance?.text}")
            assertEquals("ru", read.language)
            assertEquals("ru", graph.library.book(id)!!.language)
            assertTrue(packs.all(graph.models::installed))
            // and on to the next picture
            until("on to the second page", ms = 120_000) { it.playing && it.page == 1 }
            // the recognised page can now be selected, marked and searched: its text is the recognised text
            val kept = graph.recognition.keptText(graph.library.book(id)!!, 0, "ru")
            assertNotNull("the page's text is kept", kept)
            MuBook.open(graph.storage, graph.library.book(id)!!).use { mu ->
                assertTrue("the page has no text of its own", mu.text(0, keep = false).text.none { it.isLetter() })
                mu.pictureText = { i -> graph.recognition.keptText(book, i, "ru") }
                val t = mu.text(0)
                val found = t.text.lowercase().split(Regex("[^\\p{L}]+")).count { it in words }
                assertTrue("recognised words to select: ${t.text.take(200)}", found >= 5)
                // each letter has its place on the page, to press and hold
                val i = t.text.indexOfFirst { it.isLetter() }
                assertTrue(t.placed(i) && t.right(i) > t.left(i))
            }
        } finally {
            graph.narrator.stop()
            withTimeoutOrNull(5_000) { graph.narrator.state.first { it == null } }
            graph.library.deleteBooks(listOf(id))
            graph.settings.updateListen { before }
            mods.remove("hum")
            dir.deleteRecursively()
            shown.close()
        }
    }

    private companion object {
        const val TAG = "NarratorTest"
    }
}
