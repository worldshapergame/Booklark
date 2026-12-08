package com.brainiac.booklark.voices

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs

/**
 * Real speech from a real Piper voice (it_IT-paola-medium), from the phonemes piper-tts made of the reference texts.
 * It runs only where the voice is: BOOKLARK_PIPER names the folder that holds it (as [ModelDownloader] leaves it,
 * `gradle :voices:fetchPiper -Pinto=dir`). Without it these tests are skipped.
 */
class PiperTest {
    companion object {
        const val KEY = "it_IT-paola-medium"
        private val dir = System.getenv("BOOKLARK_PIPER")?.takeIf { it.isNotBlank() }?.let(::File)
        private val voice = PiperCatalog.BUILT_IN.voice(KEY)!!
        private var piper: Piper? = null

        @BeforeClass @JvmStatic fun load() {
            if (dir != null && File(dir, voice.model).isFile) {
                piper = Piper(File(dir, voice.model), File(dir, voice.config), PiperPhonemesTest.reference)
            }
        }

        @AfterClass @JvmStatic fun unload() { piper?.close() }
    }

    private fun model(): Piper {
        assumeTrue("BOOKLARK_PIPER is not set", piper != null)
        return piper!!
    }

    private val cases = PiperPhonemesTest.cases.filter { it["voice"]!!.jsonPrimitive.content == KEY }
    private val texts = cases.map { it["text"]!!.jsonPrimitive.content }

    @Test fun theVoiceIsWhatWasDownloaded() {
        assumeTrue(dir != null)
        assertTrue(ModelDownloader(okhttp3.OkHttpClient()).installed(PiperCatalog.BUILT_IN.pack(voice), dir!!))
    }

    @Test fun sentencesAreSpokenAtAHumanPace() {
        val p = model()
        assertEquals(2, texts.size)
        for ((k, text) in texts.withIndex()) {
            val start = System.nanoTime()
            val s = p.speak(text)
            val took = (System.nanoTime() - start) / 1e9
            val secs = SpeechFiles.seconds(s)
            println("Piper $KEY: %.2f s of speech in %.2f s (%.1fx real time)".format(secs, took, secs / took))
            assertEquals(22_050, s.rate)
            // about ten words each
            assertTrue("$secs s", secs in 1.5..9.0)
            assertTrue("it is not silent", SpeechFiles.rms(s.samples) > 0.02)
            // each sentence is brought to full loudness
            assertTrue(s.samples.all { abs(it) <= 1f })
            assertTrue(s.samples.maxOf { abs(it) } > 0.99f)
            // as many parts as piper-tts finds sentences, found in the text, each heard after the one before
            assertEquals(cases[k]["sentences"]!!.jsonArray.size, s.parts.size)
            assertEquals(0, s.parts.first().range.first)
            assertEquals(text.trimEnd().length - 1, s.parts.last().range.last)
            for ((a, b) in s.parts.zipWithNext()) {
                assertEquals(a.first + a.frames, b.first)
                assertTrue(a.range.last < b.range.first)
            }
            assertEquals(s.samples.size, s.parts.last().let { it.first + it.frames })
            SpeechFiles.keep("piper-italian-$k", s)
        }
    }

    @Test fun fasterIsShorter() {
        val p = model()
        val text = texts.first()
        val normal = SpeechFiles.seconds(p.speak(text, speed = 1f))
        val fast = SpeechFiles.seconds(p.speak(text, speed = 2f))
        // Piper draws its durations at random (noise_w), and the silence each sentence starts and ends with doesn't
        // halve, so twice the pace can take two thirds of the time (65% seen here); under three quarters still shows
        // that the speed is applied
        assertTrue("$fast s at twice the pace, $normal s at its own", fast < normal * 0.75)
    }

    @Test fun itKeepsUpWithTheListener() {
        val p = model()
        p.speak(texts.first())
        val start = System.nanoTime()
        val s = p.speak(texts.last())
        val rate = SpeechFiles.seconds(s) / ((System.nanoTime() - start) / 1e9)
        assertTrue("%.1fx real time".format(rate), rate > SupertonicSpeed.ENOUGH)
    }
}
