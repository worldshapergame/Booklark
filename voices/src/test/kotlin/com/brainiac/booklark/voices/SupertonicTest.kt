package com.brainiac.booklark.voices

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Real speech from the real model. It runs only where the model is: BOOKLARK_SUPERTONIC names the folder that holds it
 * (as [ModelDownloader] leaves it). Without it these tests are skipped.
 */
class SupertonicTest {
    companion object {
        private val dir = System.getenv("BOOKLARK_SUPERTONIC")?.takeIf { it.isNotBlank() }?.let(::File)
        private var tts: Supertonic? = null

        @BeforeClass @JvmStatic fun load() {
            if (dir != null && dir.isDirectory) tts = Supertonic(dir)
        }

        @AfterClass @JvmStatic fun unload() { tts?.close() }
    }

    private fun model(): Supertonic {
        assumeTrue("BOOKLARK_SUPERTONIC is not set", tts != null)
        return tts!!
    }

    private fun rms(a: FloatArray, from: Int = 0, to: Int = a.size): Double {
        var s = 0.0
        for (i in from until to) s += a[i] * a[i]
        return sqrt(s / (to - from).coerceAtLeast(1))
    }

    private fun seconds(s: Supertonic.Speech) = s.samples.size.toDouble() / s.rate

    /** With BOOKLARK_SPEECH_OUT set, the speech is also written there as a WAV file, to be listened to. */
    private fun keep(name: String, s: Supertonic.Speech) {
        val out = System.getenv("BOOKLARK_SPEECH_OUT")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        out.mkdirs()
        val pcm = java.nio.ByteBuffer.allocate(s.samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (x in s.samples) pcm.putShort((x.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(s.rate).putInt(s.rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.capacity())
        File(out, "$name.wav").writeBytes(h.array() + pcm.array())
    }

    @Test fun theModelIsWhatWasDownloaded() {
        assumeTrue(dir != null)
        assertTrue(ModelDownloader(okhttp3.OkHttpClient()).installed(Packs.SUPERTONIC_3, dir!!) ||
            Packs.SUPERTONIC_3.files.all { File(dir, it.path).length() == it.size })
    }

    @Test fun aSentenceIsSpokenAtAHumanPace() {
        val t = model()
        val text = "The lark sang above the open book, and the reader turned another page."
        val start = System.nanoTime()
        val s = t.speak(text, "en", "F1", speed = 1f, random = Random(7))
        val took = (System.nanoTime() - start) / 1e9
        val secs = seconds(s)
        println("Supertonic: %.2f s of speech in %.2f s (%.2fx real time, %d threads)".format(secs, took, secs / took, Supertonic.defaultThreads()))
        assertEquals(44_100, s.rate)
        // about 13 words: between 2 and 9 seconds is a person speaking
        assertTrue("$secs s", secs in 2.0..9.0)
        assertTrue("it is not silent", rms(s.samples) > 0.01)
        assertTrue("no sample is out of range", s.samples.all { abs(it) <= 1.5f })
        assertEquals(listOf(text.indices), s.parts.map { it.range })
        keep("english-F1", s)
    }

    @Test fun fasterIsShorter() {
        val t = model()
        val text = "Reading aloud is slower than reading in your head."
        val slow = seconds(t.speak(text, "en", "M1", speed = 0.8f, random = Random(1)))
        val fast = seconds(t.speak(text, "en", "M1", speed = 1.6f, random = Random(1)))
        assertTrue("$slow vs $fast", fast < slow * 0.7)
    }

    @Test fun itsSpeedIsMeasured() {
        val speed = SupertonicSpeed.measure(model())
        println("Supertonic speed: %.2fx with 8 steps, %.2fx with 4".format(speed.withEight, speed.withFour))
        assertTrue("fewer steps are faster: $speed", speed.withFour > speed.withEight)
    }

    @Test fun theSameNoiseSaysTheSameThing() {
        val t = model()
        val a = t.speak("Once more.", "en", "F3", random = Random(5)).samples
        val b = t.speak("Once more.", "en", "F3", random = Random(5)).samples
        assertTrue(a.contentEquals(b))
    }

    @Test fun otherLanguagesAndALongSentenceInPieces() {
        val t = model()
        val it = t.speak("Il lettore ascolta la voce che legge il libro ad alta voce.", "it", "M2", random = Random(3))
        assertTrue(rms(it.samples) > 0.01)
        keep("italian-M2", it)
        val long = (1..12).joinToString(", ") { "and then the story went on for a while longer" } + "."
        val s = t.speak(long, "en", "F2", speed = 1.4f, random = Random(4))
        assertTrue("cut into pieces", s.parts.size > 1)
        keep("long-F2", s)
        // the pieces cover the text and follow one another in the sound
        assertEquals(long.length, s.parts.sumOf { it.range.last - it.range.first + 1 } + s.parts.zipWithNext().sumOf { (a, b) -> b.range.first - a.range.last - 1 })
        s.parts.zipWithNext().forEach { (a, b) -> assertTrue(b.first >= a.first + a.frames) }
        s.parts.forEach { p -> assertTrue("each piece is heard", rms(s.samples, p.first, p.first + p.frames) > 0.01) }
    }
}
