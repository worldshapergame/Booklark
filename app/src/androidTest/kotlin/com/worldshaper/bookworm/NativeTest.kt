package com.worldshaper.bookworm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.speech.Languages
import com.worldshaper.bookworm.nativelib.Cld2
import com.worldshaper.bookworm.nativelib.Rar
import com.worldshaper.bookworm.speech.PhoneLanguageGuesser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** On a real Android: the app's own native code. CLD2 telling languages apart, and libarchive unpacking RAR. */
@RunWith(AndroidJUnit4::class)
class NativeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = File(instrumentation.targetContext.cacheDir, "native-test").apply { deleteRecursively(); mkdirs() }

    private fun asset(name: String): File = File(dir, name.substringAfterLast('/')).also { f ->
        instrumentation.context.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
    }

    private fun segments(languages: Languages, text: String) =
        languages.segments(text).map { "${it.language}: ${text.substring(it.start, it.end).trim()}" }

    @Test fun cld2NamesLanguages() {
        assertEquals("it", Cld2.detect("C'era una volta un re che aveva tre figlie.").languages.first().first)
        assertEquals("ja", Cld2.detect("今日はいい天気ですね").languages.first().first)
        // CLD2 says "iw"; the app uses today's code
        assertEquals("he", Cld2.detect("שלום עולם, מה שלומך היום?").languages.first().first)
        val nothing = Cld2.detect("1234 ...")
        assertFalse(nothing.reliable)
        assertTrue(nothing.languages.isEmpty())
    }

    @Test fun passagesInOtherLanguagesGetTheirVoice() {
        val en = Languages("en", PhoneLanguageGuesser())
        assertEquals(listOf("en: He said:", "fr: «Je ne sais pas, mon ami»", "en: and left."), segments(en, "He said: «Je ne sais pas, mon ami» and left."))
        assertEquals(listOf("fr: Il pleut, je ne sais pas."), segments(en, "Il pleut, je ne sais pas."))
        // a short reply in the passage's language keeps its voice; once the book's language is back, it doesn't
        assertEquals(listOf("fr: Oui."), segments(en, "Oui."))
        assertEquals(listOf("en: She said nothing at all and left the room."), segments(en, "She said nothing at all and left the room."))
        assertEquals(listOf("en: Merci."), segments(en, "Merci."))
        // single foreign words and names stay in the book's language
        assertEquals(listOf("en: He said ciao and left."), segments(Languages("en", PhoneLanguageGuesser()), "He said ciao and left."))
        assertEquals(listOf("en: She met Giovanni Rossi at the Café de Flore in Paris."),
            segments(Languages("en", PhoneLanguageGuesser()), "She met Giovanni Rossi at the Café de Flore in Paris."))
        assertEquals(listOf("en: Then she whispered:", "it: “Non lo so, amico mio, è troppo tardi.”"),
            segments(Languages("en", PhoneLanguageGuesser()), "Then she whispered: “Non lo so, amico mio, è troppo tardi.”"))
        assertEquals(listOf("de: Es war einmal ein König, der hatte drei Töchter."),
            segments(Languages("en", PhoneLanguageGuesser()), "Es war einmal ein König, der hatte drei Töchter."))
        assertEquals(listOf("it: Disse soltanto:", "en: “I don't know, my friend.”", "it: E se ne andò."),
            segments(Languages("it", PhoneLanguageGuesser()), "Disse soltanto: “I don't know, my friend.” E se ne andò."))
        assertEquals(listOf("en: The sign read", "ja: 東京へようこそ", "en: in red."),
            segments(Languages("en", PhoneLanguageGuesser()), "The sign read 東京へようこそ in red."))
        assertEquals(listOf("ru: Он сказал", "en: hello", "ru: и ушёл."), segments(Languages("ru", PhoneLanguageGuesser()), "Он сказал hello и ушёл."))
    }

    @Test fun rar4Unpacks() {
        // compressed, with a link (skipped) and a folder (skipped)
        val out = File(dir, "rar4")
        val names = Rar.extract(asset("libarchive/rar4-compressed.rar"), out)
        assertEquals(listOf("LibarchiveAddingTest.html", "testdir/test.txt", "testdir/LibarchiveAddingTest.html"), names)
        assertEquals(20111, File(out, "0").length())
        assertTrue(File(out, "0").readText().endsWith("</BODY>\n</HTML>"))
        assertEquals("test text document\r\n", File(out, "1").readText())
        assertEquals(File(out, "0").readText(), File(out, "2").readText())
    }

    @Test fun rar5Unpacks() {
        val out = File(dir, "rar5")
        assertEquals((1..4).map { "test$it.bin" }, Rar.extract(asset("libarchive/rar5-multiple.rar"), out))
        for (magic in 1..4) {
            // how libarchive made its test data: little-endian ints k*k - 3k + 1 + magic
            val data = ByteBuffer.wrap(File(out, "${magic - 1}").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(4096, data.remaining())
            for (k in 1..1024) assertEquals(maxOf(0, k * k - 3 * k + 1 + magic), data.getInt())
        }
    }

    @Test fun encryptedRarIsRefused() {
        val e = assertThrows(IOException::class.java) { Rar.extract(asset("libarchive/rar4-encrypted.rar"), File(dir, "encrypted")) }
        assertTrue(e.message, e.message!!.contains("encrypted"))
    }

    @Test fun damagedRarIsRefused() {
        val bytes = asset("libarchive/rar5-multiple.rar").readBytes()
        fun refused(name: String, damaged: ByteArray): String {
            val f = File(dir, "$name.rar").apply { writeBytes(damaged) }
            return assertThrows(IOException::class.java) { Rar.extract(f, File(dir, name)) }.message!!
        }
        // cut between two files (libarchive alone would just give the first ones), in the middle of one, and garbled
        assertTrue(refused("half", bytes.copyOf(bytes.size / 2)).contains("ends too soon"))
        assertTrue(refused("end", bytes.copyOf(bytes.size - 8)).contains("cut short"))
        val garbled = bytes.copyOf().also { for (i in 600 until 640) it[i] = (it[i].toInt() xor 0x5A).toByte() }
        assertTrue(refused("garbled", garbled).contains("damaged"))
        val rar4 = asset("libarchive/rar4-compressed.rar").readBytes()
        assertTrue(refused("rar4", rar4.copyOf(rar4.size * 2 / 3)).contains("damaged"))
    }
}
