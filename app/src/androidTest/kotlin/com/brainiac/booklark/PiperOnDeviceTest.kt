package com.brainiac.booklark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.nativelib.Espeak
import com.brainiac.booklark.nativelib.EspeakData
import com.brainiac.booklark.speech.PiperVoices
import com.brainiac.booklark.speech.SpeechUnavailable
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.voices.EspeakClause
import com.brainiac.booklark.voices.PiperCatalog
import com.brainiac.booklark.voices.PiperConfig
import com.brainiac.booklark.voices.PiperPhonemes
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On a real Android: espeak-ng, built into the app, gives the phonemes piper-tts 1.9.0 gave for the same texts (and
 * so the voices hear what they were trained on); every Piper voice offered has its espeak-ng voice and dictionaries in
 * the app; and with no voice downloaded, Piper says so plainly.
 */
@RunWith(AndroidJUnit4::class)
class PiperOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BooklarkApp
    private val dir = File(app.cacheDir, "espeak-test")
    private val data = EspeakData(app.assets, dir)

    private fun fixture(name: String) = instrumentation.context.assets.open("piper/$name").use { it.readBytes().toString(Charsets.UTF_8) }

    private val cases: List<JsonObject> by lazy {
        Json.parseToJsonElement(fixture("phonemes.json")).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
    }

    @Test fun espeakGivesPipersPhonemes() {
        dir.deleteRecursively()
        assertEquals(20, cases.size)
        for (case in cases) {
            val voice = case["voice"]!!.jsonPrimitive.content
            val espeak = case["espeak"]!!.jsonPrimitive.content
            val text = case["text"]!!.jsonPrimitive.content
            val expected = case["clauses"]!!.jsonArray.map { c ->
                val a = c.jsonArray
                EspeakClause(a[0].jsonPrimitive.content, a[1].jsonPrimitive.content.firstOrNull(), a[2].jsonPrimitive.boolean)
            }
            val got = Espeak.clauses(data.ready(espeak), espeak, text).map { EspeakClause(it.phonemes, it.end, it.endsSentence) }
            assertEquals("$voice: $text", expected, got)
            // and so the same ids for the voice
            val config = PiperConfig.parse(fixture("$voice.onnx.json"))
            val ids = case["ids"]!!.jsonArray.map { s -> s.jsonArray.map { it.jsonPrimitive.long }.toLongArray() }
            val sentences = PiperPhonemes.sentences(got, config.vowelClusters)
            assertEquals(voice, ids.size, sentences.size)
            for ((k, s) in sentences.withIndex()) assertArrayEquals("$voice sentence $k", ids[k], PiperPhonemes.ids(s, config.ids))
        }
    }

    @Test fun everyVoiceOfferedHasItsEspeakData() {
        dir.deleteRecursively()
        for (espeak in PiperCatalog.BUILT_IN.voices.map { it.espeak }.distinct()) {
            val dicts = data.dictionaries[espeak]
            assertTrue("no data for $espeak", dicts != null && "en_dict" in dicts)
            val clauses = Espeak.clauses(data.ready(espeak), espeak, "1, 2, 3.")
            assertTrue(espeak, clauses.isNotEmpty() && clauses.all { it.phonemes.isNotBlank() })
            for (d in dicts!!) assertTrue("$espeak: $d", File(dir, d).length() > 0)
        }
    }

    @Test fun onlyTheDictionariesUsedAreCopiedOut() {
        dir.deleteRecursively()
        data.ready("it")
        val dicts = dir.list().orEmpty().filter { it.endsWith("_dict") }.toSet()
        assertEquals(setOf("en_dict", "it_dict"), dicts)
        assertTrue(File(dir, "phondata").length() > 0 && File(dir, "lang").isDirectory)
        // the app's data dir lies outside backups
        assertTrue(EspeakData(app).dir.path.startsWith(app.noBackupFilesDir.path))
    }

    @Test fun withoutTheVoiceThereIsNoPiper() = runBlocking {
        val models = VoiceModels(app, OkHttpClient(), File(app.cacheDir, "no-models").apply { deleteRecursively() })
        val engine = PiperVoices(models) { _, _ -> error("not asked") }
        assertTrue(engine.voices().isEmpty())
        val voice = PiperVoices.voicesOf(models.piper.voice("it_IT-paola-medium")!!).single()
        val e = runCatching { engine.say("Buonasera.", voice, 1f, 1f) }.exceptionOrNull()
        assertTrue(e.toString(), e is SpeechUnavailable && !e.engineDown && e.message!!.contains("isn't downloaded"))
        assertFalse(engine.usable(models.piper.voice("it_IT-paola-medium")!!))
        engine.close()
    }
}
