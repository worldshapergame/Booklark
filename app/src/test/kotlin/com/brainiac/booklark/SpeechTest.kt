package com.brainiac.booklark

import com.brainiac.booklark.data.ListenPrefs
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.Sleep
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.speech.Wav
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.speech.languageTag
import com.brainiac.booklark.speech.pickVoice
import com.brainiac.booklark.ui.reader.sleepText
import com.brainiac.booklark.ui.reader.speedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** The parts of reading aloud that don't need a voice: choosing one, sound handling, the words shown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeechTest {
    @get:Rule val tmp = TemporaryFolder()

    private val voices = listOf(
        Voice("system", "en-us-a", "A", "en-US", quality = 300),
        Voice("system", "en-gb-b", "B", "en-GB", quality = 400),
        Voice("system", "en-in-c", "C", "en-IN", quality = 500),
        Voice("system", "it-it-d", "D", "it-IT", quality = 300),
        Voice("system", "pt-br-e", "E", "pt-BR", quality = 300),
        Voice("system", "pt-pt-f", "F", "pt-PT", quality = 300),
    )

    @Test fun theChosenVoiceWins() {
        assertEquals("en-us-a", pickVoice(voices, "en", "system:en-us-a", region = "GB")?.id)
        // chosen for another language: not used for this one
        assertEquals("it-it-d", pickVoice(voices, "it", "system:en-us-a", region = "GB")?.id)
    }

    @Test fun theRegionDecides() {
        // the tag's own region first
        assertEquals("en-in-c", pickVoice(voices, "en-IN", null, region = "GB")?.id)
        // none of the tag's region: another region's rather than none
        assertEquals("en-gb-b", pickVoice(voices, "en-AU", null, region = "GB")?.id)
        // then the phone's
        assertEquals("en-gb-b", pickVoice(voices, "en", null, region = "GB")?.id)
        // then where the language is most at home
        assertEquals("en-us-a", pickVoice(voices, "en", null, region = "IT")?.id)
        assertEquals("pt-br-e", pickVoice(voices, "pt", null, region = "IT")?.id)
        assertEquals("pt-pt-f", pickVoice(voices, "pt", null, region = "PT")?.id)
        assertNull(pickVoice(voices, "ja", null))
    }

    @Test fun languagesAsTheyAreNamed() {
        assertEquals("en", languageTag("en"))
        assertEquals("en-US", languageTag("en_US"))
        assertEquals("it", languageTag("ita"))
        assertEquals("fr", languageTag("French"))
        assertEquals("it", languageTag("Italiano"))
        assertEquals(Locale.getDefault().language, languageTag(null))
        assertEquals(Locale.getDefault().language, languageTag("  "))
        // a book that names none: its pages tell
        assertNull(knownLanguageTag(null))
        assertNull(knownLanguageTag("und"))
        assertNull(knownLanguageTag("Elvish"))
        assertEquals("it", knownLanguageTag("ita"))
    }

    @Test fun oneVoiceFromTheVoicesOnceChosenForEachLanguage() {
        val old = "it=system:it-it-x-itd-local;en-GB=cloud:en-GB-sonia"
        // the one for the phone's language, whatever its region
        assertEquals("cloud:en-GB-sonia", ListenPrefs.voiceFromOld(old, "en"))
        assertEquals("system:it-it-x-itd-local", ListenPrefs.voiceFromOld(old, "it"))
        // else the first
        assertEquals("system:it-it-x-itd-local", ListenPrefs.voiceFromOld(old, "fr"))
        assertEquals("x:y", ListenPrefs.voiceFromOld("broken;=z;q=;en=x:y", "de"))
        assertNull(ListenPrefs.voiceFromOld(null, "en"))
        assertNull(ListenPrefs.voiceFromOld("", "en"))
        // other languages are told apart only when asked to
        assertFalse(ListenPrefs().detect)
        assertNull(ListenPrefs().voice)
    }

    @Test fun resamplingKeepsTheTone() {
        val from = 22_050
        val to = 24_000
        val pcm = ShortArray(from) { i -> (sin(2 * PI * 440 * i / from) * 10_000).toInt().toShort() }
        val out = Narrator.resample(pcm, from, to)
        assertEquals(to, out.size)
        // the same sine, sampled at the new rate
        var worst = 0
        for (i in 10 until out.size - 10) worst = maxOf(worst, abs(out[i] - (sin(2 * PI * 440 * i / to) * 10_000).toInt()))
        assertTrue("worst error $worst", worst < 120)
        assertTrue(Narrator.resample(pcm, from, from) === pcm)
    }

    @Test fun silenceIsNotSpeech() {
        assertFalse(Narrator.audible(ShortArray(1000)))
        assertFalse(Narrator.audible(ShortArray(1000) { (it % 7 - 3).toShort() }))
        assertTrue(Narrator.audible(Narrator.chime(24_000)))
    }

    @Test fun wavFilesAreRead() {
        val rate = 16_000
        val samples = ShortArray(800) { (it * 13).toShort() }
        val f = File(tmp.root, "a.wav")
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(data.size)
        f.writeBytes(h.array() + data)
        val (pcm, r) = Wav.read(f) ?: error("not read")
        assertEquals(rate, r)
        assertTrue(samples.contentEquals(pcm))
        assertNull(Wav.read(File(tmp.root, "missing.wav")))
    }

    @Test fun wordsForTheBar() {
        assertEquals("1×", speedText(1f))
        assertEquals("1.25×", speedText(1.25f))
        assertEquals("2.5×", speedText(2.5f))
        assertEquals("0.75×", speedText(0.75f))
        assertNull(sleepText(null, 0))
        assertEquals("Stops in 12 min", sleepText(Sleep.After(30, 12 * 60_000L), 1))
        assertEquals("Stops in a minute", sleepText(Sleep.After(30, 30_000L), 0))
        assertEquals("Stops at the end of the chapter", sleepText(Sleep.ChapterEnd(40), 0))
    }
}
