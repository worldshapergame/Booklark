package com.worldshaper.bookworm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.mods.Mods
import com.worldshaper.bookworm.speech.ModVoices
import com.worldshaper.bookworm.speech.Mp3
import com.worldshaper.bookworm.speech.Narrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** On a real Android: the phone decoding the MP3 online voices send, and a mod's voice speaking through it. */
@RunWith(AndroidJUnit4::class)
class ModVoiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext
    private val tone = instrumentation.context.assets.open("sound/tone-440hz-3s.mp3").use { it.readBytes() }

    @Test fun mp3IsDecoded() {
        val (pcm, rate) = Mp3.decode(tone)
        assertEquals(24_000, rate)
        assertEquals(3.0, pcm.size / rate.toDouble(), 0.1)
        assertTrue(Narrator.audible(pcm))
        assertEquals(440.0, frequency(pcm.copyOfRange(rate / 2, rate * 2), rate), 440 * 0.02)
    }

    @Test fun aModSpeaksInMp3() = runBlocking<Unit> {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                fun add(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
                add("mod.json", """{"id": "tones", "name": "Tones", "version": "1", "api": 1}""".toByteArray())
                add("tone.mp3", tone)
                add("main.lua", """
                    voices.add{
                      list = function() return {{id = 'a440', name = 'A', language = 'en-US'}} end,
                      speak = function(req)
                        local a, b = req.text:find('world', 1, true)
                        return {audio = files.read('tone.mp3'), format = 'mp3', words = {{first = 1, last = 5, ms = 0}, {first = a, last = b, ms = 1500}}}
                      end,
                    }
                """.trimIndent().toByteArray())
            }
        }.toByteArray()
        val dir = File(app.cacheDir, "mods-test").apply { deleteRecursively() }
        val mods = Mods(dir, OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(zip)))
        val voices = ModVoices(mods.voiceProviders().single())
        val voice = voices.voices().single()
        val text = "Hello world"
        val sound = voices.say(text, voice, 1f, 1f)
        assertEquals(24_000, sound.rate)
        assertEquals(3000.0, sound.millis.toDouble(), 100.0)
        assertTrue(Narrator.audible(sound.pcm))
        assertEquals(listOf("Hello", "world"), sound.words.map { text.substring(it.start, it.end) })
        assertEquals(36_000, sound.words[1].frame)
        // twice as fast, by the app (the mod's voice has one pace): half the time, the same pitch
        val fast = voices.say(text, voice, 2f, 1f)
        assertEquals(1500.0, fast.millis.toDouble(), 100.0)
        assertEquals(440.0, frequency(fast.pcm.copyOfRange(6_000, 30_000), 24_000), 440 * 0.03)
        dir.deleteRecursively()
    }

    private fun frequency(pcm: ShortArray, rate: Int): Double {
        var crossings = 0
        for (i in 1 until pcm.size) if ((pcm[i - 1] < 0) != (pcm[i] < 0)) crossings++
        return crossings / 2.0 / (pcm.size.toDouble() / rate)
    }
}
