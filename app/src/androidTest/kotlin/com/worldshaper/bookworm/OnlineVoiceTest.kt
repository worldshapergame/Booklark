package com.worldshaper.bookworm

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.speech.EdgeVoices
import com.worldshaper.bookworm.speech.Mp3
import com.worldshaper.bookworm.speech.Narrator
import com.worldshaper.bookworm.speech.SpeechUnavailable
import com.worldshaper.bookworm.speech.pickVoice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a real Android: the phone decoding what Edge's voices send, and (when the service can be reached) Edge speaking. */
@RunWith(AndroidJUnit4::class)
class OnlineVoiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext

    @Test fun theVoicesMp3IsDecoded() {
        // three seconds of Edge's Ava (multilingual), as the service sent it
        val mp3 = instrumentation.context.assets.open("edge-sample.mp3").use { it.readBytes() }
        val (pcm, rate) = Mp3.decode(mp3)
        assertEquals(24_000, rate)
        // 48 kb/s: 6000 bytes a second
        val seconds = pcm.size / rate.toDouble()
        assertEquals(mp3.size / 6000.0, seconds, 0.25)
        assertTrue(Narrator.audible(pcm))
    }

    @Test fun anEdgeVoiceSpeaks() = runBlocking<Unit> {
        val edge = EdgeVoices(File(app.cacheDir, "edge-test").apply { deleteRecursively(); mkdirs() })
        val voices = edge.voices()
        if (voices.isEmpty()) Log.w("OnlineVoiceTest", "Edge's voices can't be reached from here: not checked")
        assumeTrue("Edge's voices can't be reached", voices.isNotEmpty())
        val voice = pickVoice(voices, "en-US", null)!!
        assertEquals("en-US-AvaMultilingualNeural", voice.id)
        val text = "The orchard kept its silence, and the river ran high."
        val sound = try {
            edge.say(text, voice, 1f, 1f)
        } catch (e: SpeechUnavailable) {
            Log.w("OnlineVoiceTest", "Edge didn't answer: ${e.message}", e)
            assumeTrue("Edge didn't answer: ${e.message}", false)
            return@runBlocking
        }
        assertTrue("${sound.millis} ms", sound.millis in 1500..8000)
        assertTrue(Narrator.audible(sound.pcm))
        val said = sound.words.map { text.substring(it.start, it.end) }
        assertEquals(listOf("The", "orchard", "kept", "its", "silence", "and", "the", "river", "ran", "high"), said)
        assertTrue(sound.words.all { it.frame in 0 until sound.pcm.size })
        assertTrue(sound.words.zipWithNext().all { (a, b) -> a.frame < b.frame })

        // three times as fast: twice from the service, the rest stretched, the pitch kept
        val fast = edge.say(text, voice, 3f, 1f)
        val ratio = fast.millis.toDouble() / sound.millis
        assertTrue("×3 took $ratio of the time", ratio in 0.25..0.45)
        assertTrue(Narrator.audible(fast.pcm))
        assertEquals(10, fast.words.size)
    }
}
