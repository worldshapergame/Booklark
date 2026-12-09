package com.brainiac.booklark

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brainiac.booklark.speech.PiperVoices
import com.brainiac.booklark.speech.SpeechUnavailable
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.library.piperLanguages
import com.brainiac.booklark.voices.PiperCatalog
import com.brainiac.booklark.voices.PiperFile
import com.brainiac.booklark.voices.PiperVoice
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
import java.util.Locale

/**
 * Piper's voices as the reader sees them: each offered once downloaded, unless too slow; their names; the one suggested
 * for each language; and every voice of the catalog downloadable through the app's models.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PiperVoicesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val none = com.brainiac.booklark.voices.Phonemizer { _, _ -> error("not asked") }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun everyVoiceCanBeDownloaded() {
        val models = VoiceModels(context, OkHttpClient(), tmp.newFolder("models"))
        val catalog = PiperCatalog.BUILT_IN
        // Supertonic, every Piper voice, text recognition (with a recogniser for each other alphabet, and page
        // flattening), and translation
        val ocr = com.brainiac.booklark.vision.OcrPacks.ALL.size
        val translation = com.brainiac.booklark.translate.TranslationCatalog.BUILT_IN.models.size
        assertEquals(1 + catalog.voices.size + ocr + translation, models.packs.size)
        for (v in catalog.voices) assertEquals(catalog.pack(v), models.pack(PiperCatalog.PACK_PREFIX + v.key))
        assertEquals("Paola (Piper)", models.pack("piper-it_IT-paola-medium")!!.name)
    }

    @Test fun beforeItIsDownloadedAVoiceIsNotOffered() = runBlocking {
        val engine = PiperVoices(VoiceModels(context, OkHttpClient(), tmp.newFolder("models")), none)
        assertTrue(engine.voices().isEmpty())
        val paola = PiperVoices.voicesOf(PiperCatalog.BUILT_IN.voice("it_IT-paola-medium")!!).single()
        val e = runCatching { engine.say("Ciao.", paola, 1f, 1f) }.exceptionOrNull()
        // the other voices may still speak: Piper isn't left alone for it
        assertTrue(e.toString(), e is SpeechUnavailable && !e.engineDown && e.message!!.contains("isn't downloaded"))
    }

    @Test fun downloadedItIsOfferedUnlessTooSlow() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            // a stand-in for a voice: three small files, fetched as a real one is
            val dir = "it/it_IT/prova/medium/"
            val files = listOf("${dir}it_IT-prova-medium.onnx" to "model", "${dir}it_IT-prova-medium.onnx.json" to "{}", "${dir}MODEL_CARD" to "# Card")
            for ((_, body) in files) server.enqueue(MockResponse.Builder().body(body).build())
            val v = PiperVoice(
                "it_IT-prova-medium", "prova", "it_IT", "medium", "it", 22050,
                files = files.map { (path, body) -> PiperFile(path, body.length.toLong(), sha(body.toByteArray())) },
                licences = listOf("CC0"),
            )
            val catalog = PiperCatalog("0123456789abcdef", listOf(v), host = server.url("/").toString())
            val models = VoiceModels(context, OkHttpClient(), tmp.newFolder("models"), catalog)
            val engine = PiperVoices(models, none)
            val pack = engine.pack(v)
            assertTrue(pack.base.startsWith(server.url("/").toString()) && pack.base.endsWith("/0123456789abcdef/"))
            models.downloader.fetch(pack, models.dir(pack))
            assertEquals(listOf("Prova (Piper)"), engine.voices().map { it.name })
            assertEquals("it-IT", engine.voices().single().language)
            models.saveSpeed(pack, SupertonicSpeed(0.6, 0.6))
            assertTrue("too slow: not offered", engine.voices().isEmpty())
            models.saveSpeed(pack, SupertonicSpeed(9.0, 9.0))
            assertEquals(1, engine.voices().size)
            // deleted (as VoiceModels.delete does, without its download to stop)
            models.downloader.delete(models.dir(pack))
            models.changed(pack)
            assertTrue(engine.voices().isEmpty())
        } finally {
            server.close()
        }
    }

    @Test fun aVoiceOfSeveralSpeakersOffersTenOfThem() {
        val v = PiperCatalog.BUILT_IN.voice("en_GB-vctk-medium")!!
        val voices = PiperVoices.voicesOf(v)
        assertEquals(10, voices.size)
        assertEquals("Vctk 1 (Piper)", voices.first().name)
        assertEquals("en_GB-vctk-medium/${v.speakers.first().id}", voices.first().id)
        assertEquals("English (United Kingdom) · Vctk 3 (Piper)", voices[2].label)
        assertFalse(voices.any { it.online })
        // below Supertonic's, and a voice of one speaker before one of many
        assertTrue(voices.all { it.quality < 500 })
        assertTrue(PiperVoices.quality(PiperCatalog.BUILT_IN.voice("en_GB-cori-medium")!!) > voices.first().quality)
    }

    @Test fun eachLanguageHasAVoiceSuggested() {
        val catalog = PiperCatalog.BUILT_IN
        val best = PiperVoices.recommended(catalog)
        assertEquals(catalog.voices.map { it.language }.toSet(), best.keys)
        // the best quality
        assertEquals("it_IT-serena-high", best.getValue("it_IT").key)
        // of voices as good, one of a single speaker
        for ((language, v) in best) {
            val asGood = catalog.voices.filter { it.language == language && it.quality == v.quality }
            if (asGood.any { it.speakers.isEmpty() }) assertTrue(v.key, v.speakers.isEmpty())
        }
        val languages = piperLanguages(catalog, Locale.ENGLISH)
        assertEquals(best.size, languages.size)
        assertEquals(languages.map { it.name }.sortedBy { it.lowercase() }, languages.map { it.name })
        for (l in languages) assertEquals(best.getValue(l.language), l.voices.first())
        assertTrue(languages.any { it.name == "Catalan (Spain)" })
    }

    @Test fun aVoiceThatIsNotThereIsLetGoQuietly() {
        val engine = PiperVoices(VoiceModels(context, OkHttpClient(), tmp.newFolder("models")), none)
        engine.changed("piper-it_IT-paola-medium")
        engine.changed("supertonic-3")
        engine.close()
    }

    @Test fun twoVoicesOfOneNameAreToldApartByQuality() {
        val catalog = PiperCatalog.BUILT_IN
        assertEquals("Serena, high (Piper)", PiperVoices.voicesOf(catalog.voice("it_IT-serena-high")!!, catalog).single().name)
        assertEquals("Serena, medium (Piper)", PiperVoices.voicesOf(catalog.voice("it_IT-serena-medium")!!, catalog).single().name)
        assertEquals("Paola (Piper)", PiperVoices.voicesOf(catalog.voice("it_IT-paola-medium")!!, catalog).single().name)
        // and so no two voices of a language share a name
        for ((_, vs) in catalog.voices.groupBy { it.language }) {
            val names = vs.flatMap { PiperVoices.voicesOf(it, catalog) }.map { it.name }
            assertEquals(names.toString(), names.size, names.toSet().size)
        }
    }
}
