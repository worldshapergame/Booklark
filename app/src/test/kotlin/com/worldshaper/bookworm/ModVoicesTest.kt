package com.worldshaper.bookworm

import com.worldshaper.bookworm.mods.ModLimits
import com.worldshaper.bookworm.mods.Mods
import com.worldshaper.bookworm.speech.Backoff
import com.worldshaper.bookworm.speech.ModVoices
import com.worldshaper.bookworm.speech.SpeechUnavailable
import com.worldshaper.bookworm.speech.Stretch
import com.worldshaper.bookworm.speech.Voice
import com.worldshaper.bookworm.speech.candidates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voices from mods as the reader uses them (the sound joined, the words placed, made faster than the mod's voice can
 * go), the order voices are tried in, leaving an engine alone after it fails, and the stretch that keeps the pitch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModVoicesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun down() = scope.cancel()

    /** A voice mod made of [main], added and loaded. */
    private fun mod(main: String): ModVoices = runBlocking {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                for ((name, text) in mapOf("mod.json" to MANIFEST, "main.lua" to main)) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            }
        }.toByteArray()
        val mods = Mods(tmp.newFolder(), OkHttpClient(), scope, limits = ModLimits(speakMs = 5_000))
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(zip)))
        ModVoices(mods.voiceProviders().single())
    }

    @Test fun aModSpeaks() = runBlocking {
        val voices = mod(TONE_MOD)
        val list = voices.voices()
        assertEquals(listOf(Voice("tones", "a440", "A (440 Hz)", "en-GB", online = false, female = true, quality = 50, multilingual = false)), list)
        assertEquals("tones:a440", list.single().key)

        // two parts, the second at another rate: joined at the first one's, the words where they are heard
        val text = "Già fatto, très bien"
        val sound = voices.say(text, list.single(), 1f, 1f)
        assertEquals(16_000, sound.rate)
        assertEquals(16_000 + 8_000, sound.pcm.size)
        assertEquals(listOf("Già", "fatto", "très", "bien"), sound.words.map { text.substring(it.start, it.end) })
        assertEquals(listOf(0, 4_000, 16_000, 20_000), sound.words.map { it.frame })
        assertTrue(sound.pcm.any { it > 5000 })

        // three times as fast: the mod's voice goes to twice, the rest is stretched
        val fast = voices.say(text, list.single(), 3f, 1f)
        assertEquals((24_000 / 1.5).toDouble(), fast.pcm.size.toDouble(), 2.0)
        assertEquals(20_000 / 1.5, fast.words.last().frame.toDouble(), 2.0)
    }

    @Test fun aFailingModSaysWhetherItIsDown() = runBlocking {
        val voices = mod("""
            voices.add{
              list = function() return {{id = 'x', language = 'en'}} end,
              speak = function(req)
                if req.text == 'gone' then voices.fail('That voice is gone', false) end
                voices.fail('Out of reach', true)
              end,
            }
        """)
        val x = voices.voices().single()
        try { voices.say("gone", x, 1f, 1f); fail() } catch (e: SpeechUnavailable) { assertFalse(e.engineDown); assertEquals("That voice is gone", e.message) }
        try { voices.say("other", x, 1f, 1f); fail() } catch (e: SpeechUnavailable) { assertTrue(e.engineDown) }
    }

    // ---- which voice, and leaving engines alone ----

    private val onlineVoices = listOf(
        Voice("voices", "en-US-AnaNeural", "Ana", "en-US", true, true, 700),
        Voice("voices", "en-US-AriaNeural", "Aria", "en-US", true, true, 1020),
        Voice("voices", "en-US-AvaMultilingualNeural", "Ava (multilingual)", "en-US", true, true, 1040, multilingual = true),
        Voice("voices", "it-IT-IsabellaNeural", "Isabella", "it-IT", true, true, 1000),
        Voice("voices", "it-IT-GiuseppeMultilingualNeural", "Giuseppe (multilingual)", "it-IT", true, false, 1040, multilingual = true),
    )
    private val phoneVoices = listOf(
        Voice("system", "en-us-x", "X", "en-US", quality = 400),
        Voice("system", "it-it-y", "Y", "it-IT", quality = 300),
        Voice("system", "ja-jp-z", "Z", "ja-JP", quality = 300),
    )

    @Test fun whoSaysWhat() {
        val both = listOf(onlineVoices, phoneVoices)
        fun ids(l: List<Voice>) = l.map { it.id }
        // the book's language: each engine's best, online first
        assertEquals(listOf("en-US-AvaMultilingualNeural", "en-us-x"), ids(candidates(both, "en-US", "en", { null })))
        // a passage in Italian of an English book: the book's multilingual voice keeps reading it
        assertEquals(listOf("en-US-AvaMultilingualNeural", "it-IT-GiuseppeMultilingualNeural", "it-it-y"), ids(candidates(both, "it", "en", { null })))
        // unless a voice is chosen for Italian, which comes first whichever engine it is
        val chosen = mapOf("it" to "system:it-it-y")
        assertEquals(listOf("it-it-y", "it-IT-GiuseppeMultilingualNeural"), ids(candidates(both, "it", "en", { chosen[it] })))
        // the book's voice chosen and not multilingual: Italian is read by an Italian voice
        val aria = mapOf("en" to "voices:en-US-AriaNeural")
        assertEquals(listOf("it-IT-GiuseppeMultilingualNeural", "it-it-y"), ids(candidates(both, "it", "en", { aria[it] })))
        assertEquals(listOf("en-US-AriaNeural", "en-us-x"), ids(candidates(both, "en", "en", { aria[it] })))
        // the online voices out of reach: only the phone's
        assertEquals(listOf("ja-jp-z"), ids(candidates(listOf(phoneVoices), "ja", "en", { null })))
        // no voice for the language: the book's language's
        assertEquals(listOf("en-us-x"), ids(candidates(listOf(phoneVoices), "ko", "en", { null })))
        assertEquals(emptyList<String>(), ids(candidates(listOf(emptyList()), "ko", "en", { null })))
    }

    @Test fun aFailingEngineIsLeftAlone() {
        var t = 0L
        val b = Backoff({ t })
        assertTrue(b.ready("voices"))
        assertTrue(b.failed("voices"))
        assertFalse(b.ready("voices"))
        assertTrue(b.ready("system"))
        t = 29_999; assertFalse(b.ready("voices"))
        t = 30_000; assertTrue(b.ready("voices"))
        // failing again: twice as long, up to five minutes
        assertFalse(b.failed("voices"))
        t += 59_999; assertFalse(b.ready("voices"))
        t += 1; assertTrue(b.ready("voices"))
        repeat(5) { b.failed("voices") }
        t += 299_999; assertFalse(b.ready("voices"))
        t += 1; assertTrue(b.ready("voices"))
        // working again: forgiven
        assertTrue(b.worked("voices"))
        assertFalse(b.worked("voices"))
        assertTrue(b.failed("voices"))
        t += 30_000; assertTrue(b.ready("voices"))
    }

    // ---- faster speech ----

    @Test fun stretchingKeepsThePitch() {
        val rate = 24_000
        val tone = ShortArray(rate * 2) { (sin(2 * PI * 220 * it / rate) * 9000).toInt().toShort() }
        for (factor in listOf(1.25f, 1.5f, 2f)) {
            val out = Stretch.faster(tone, rate, factor)
            assertEquals((tone.size / factor).toInt(), out.size)
            val middle = out.copyOfRange(out.size / 4, out.size * 3 / 4)
            assertEquals("pitch at ×$factor", 220.0, frequency(middle, rate), 220 * 0.03)
            assertEquals("loudness at ×$factor", rms(tone), rms(middle), rms(tone) * 0.15)
        }
        // nothing to do
        assertTrue(Stretch.faster(tone, rate, 1f) === tone)
    }

    private fun frequency(pcm: ShortArray, rate: Int): Double {
        var crossings = 0
        for (i in 1 until pcm.size) if ((pcm[i - 1] < 0) != (pcm[i] < 0)) crossings++
        return crossings / 2.0 / (pcm.size.toDouble() / rate)
    }

    private fun rms(pcm: ShortArray) = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)

    companion object {
        const val MANIFEST = """{"id": "tones", "name": "Tones", "version": "1", "api": 1}"""

        /**
         * A mod whose voice says tones: a part of a second at 16 kHz with two words, and half a second at 24 kHz with
         * two more; as fast as asked up to twice its pace.
         */
        val TONE_MOD = """
            local function tone(rate, seconds, hz)
              local out = {}
              for i = 0, rate * seconds - 1 do
                local v = math.floor(math.sin(2 * math.pi * hz * i / rate) * 12000)
                if v < 0 then v = v + 65536 end
                out[#out + 1] = string.char(v % 256, math.floor(v / 256))
              end
              return table.concat(out)
            end
            local function at(text, word, ms) local a, b = text:find(word, 1, true) return {first = a, last = b, ms = ms} end
            voices.add{
              list = function()
                return {{id = 'a440', name = 'A (440 Hz)', language = 'en-GB', female = true, quality = 50}}
              end,
              speak = function(req)
                local t = req.text
                return {
                  speed = math.min(req.speed, 2),
                  parts = {
                    {audio = tone(16000, 1, 440), format = 'pcm16', rate = 16000, words = {at(t, 'Già', 0), at(t, 'fatto', 250)}},
                    {audio = tone(24000, 0.5, 440), format = 'pcm16', rate = 24000, words = {at(t, 'très', 0), at(t, 'bien', 250)}},
                  },
                }
              end,
            }
        """
    }
}
