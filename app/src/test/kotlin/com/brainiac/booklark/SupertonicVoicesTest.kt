package com.brainiac.booklark

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brainiac.booklark.speech.SpeechUnavailable
import com.brainiac.booklark.speech.SupertonicVoices
import com.brainiac.booklark.speech.soundOf
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.library.SUPERTONIC_LICENCE
import com.brainiac.booklark.ui.library.reflow
import com.brainiac.booklark.ui.library.useRestrictions
import com.brainiac.booklark.voices.ModelFile
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.Packs
import com.brainiac.booklark.voices.Speech
import com.brainiac.booklark.voices.Supertonic
import com.brainiac.booklark.voices.SupertonicSpeed
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * Supertonic's voices as the reader sees them: none until the model is downloaded, none where it is too slow, and its
 * speech as 16-bit sound with each word placed. Also its licence, read before it is downloaded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SupertonicVoicesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun models() = VoiceModels(context, OkHttpClient(), tmp.newFolder("models"))

    @Test fun everyModelOfferedCanBeDownloaded() {
        val m = models()
        // the download job finds its model by id: one missing (page flattening, once) quietly fails at once
        for (p in com.brainiac.booklark.vision.OcrPacks.ALL) assertEquals(p.id, p, m.pack(p.id))
        assertEquals(Packs.SUPERTONIC_3, m.pack(Packs.SUPERTONIC_3.id))
    }

    @Test fun beforeItIsDownloadedItHasNoVoicesAndSaysSo() = runBlocking {
        val engine = SupertonicVoices(models())
        assertTrue(engine.voices().isEmpty())
        val e = runCatching { engine.say("Hello.", SupertonicVoices.VOICES.first(), 1f, 1f) }.exceptionOrNull()
        assertTrue(e.toString(), e is SpeechUnavailable && e.engineDown && e.message!!.contains("isn't downloaded"))
    }

    @Test fun downloadedItsVoicesAreOfferedUnlessTooSlow() = runBlocking {
        // a stand-in for the model: two small files, fetched as the real one is
        val a = "{}".toByteArray()
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse.Builder().body(okio.Buffer().write(a)).build())
            val sha = MessageDigest.getInstance("SHA-256").digest(a).joinToString("") { "%02x".format(it) }
            val pack = ModelPack("test-voice", "Test voice", server.url("/").toString(), listOf(ModelFile("a.json", a.size.toLong(), sha)), "MIT", "a.json")
            val models = models()
            models.downloader.fetch(pack, models.dir(pack))
            val engine = SupertonicVoices(models, pack)
            assertTrue("not timed yet: offered", engine.voices().isNotEmpty())
            models.saveSpeed(pack, SupertonicSpeed(withEight = 0.4, withFour = 0.9))
            assertTrue("too slow: not offered", engine.voices().isEmpty())
            models.saveSpeed(pack, SupertonicSpeed(withEight = 2.0, withFour = 3.6))
            assertEquals(SupertonicVoices.VOICES, engine.voices())
            assertEquals(SupertonicSpeed(2.0, 3.6), models.speed(pack))
        } finally {
            server.close()
        }
    }

    @Test fun tenVoicesInEachLanguage() {
        val v = SupertonicVoices.VOICES
        assertEquals(310, v.size)
        val it1 = v.single { it.id == "it/F1" }
        assertEquals("Italian · Female 1 (Supertonic)", it1.label)
        assertEquals(true, it1.female)
        assertEquals("Male 5 (Supertonic)", v.single { it.id == "ko/M5" }.name)
        assertFalse(v.any { it.online || it.multilingual })
    }

    @Test fun speechIsSixteenBitWithItsWordsInPlace() {
        val rate = 44_100
        val text = "Good morning, reader. Shall we?"
        // two stretches, each with a little quiet before the voice, and one sample too loud
        val first = 0 until 20
        val second = 21 until text.length
        val samples = FloatArray(rate * 3) { i ->
            val inFirst = i in 2_205 until rate
            val inSecond = i in rate + 4_410 until rate * 3
            if (inFirst || inSecond) 0.3f * kotlin.math.sin(i * 0.05f) else 0f
        }
        samples[rate / 2] = 1.7f
        val speech = Speech(samples, rate, listOf(Speech.Part(first, 0, rate), Speech.Part(second, rate, rate * 2)))
        val sound = soundOf(text, speech)
        assertEquals(rate, sound.rate)
        assertEquals(samples.size, sound.pcm.size)
        assertEquals("clipped, not wrapped", Short.MAX_VALUE, sound.pcm[rate / 2])
        assertEquals(listOf("Good", "morning", "reader", "Shall", "we"), sound.words.map { text.substring(it.start, it.end) })
        assertTrue("in order", sound.words.zipWithNext().all { (x, y) -> x.frame < y.frame })
        // each stretch's first word starts where its voice does, not in the quiet before it
        assertTrue(sound.words[0].frame in 2_100..2_400)
        assertTrue(sound.words[3].frame in rate + 4_300..rate + 4_600)
    }

    @Test fun itsLicenceIsShownWithWhatItMayNotBeUsedFor() {
        val text = context.assets.open(SUPERTONIC_LICENCE).use { it.readBytes().toString(Charsets.UTF_8) }
        assertTrue(text.contains("Open RAIL-M"))
        val items = useRestrictions(text)
        assertEquals(('a'..'m').map { "($it)" }, items.map { it.take(3) })
        assertTrue(items[4], items[4].contains("machine generated"))
        assertFalse("each item on one line", items.any { '\n' in it })
        // the whole licence, reflowed for a phone: list items stay on lines of their own
        val lines = reflow(text).lines()
        assertTrue(lines.any { it.startsWith("(b) For the purpose of exploiting") })
    }
}
