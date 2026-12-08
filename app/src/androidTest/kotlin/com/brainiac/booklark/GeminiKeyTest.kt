package com.brainiac.booklark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.brainiac.booklark.translation.KeystoreSealer
import java.security.GeneralSecurityException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a real Android: a Gemini key sealed with a key that never leaves the phone's Keystore (Robolectric has none). It
 * opens again, the sealed bytes don't show it, and once forgotten it can't be opened.
 */
@RunWith(AndroidJUnit4::class)
class GeminiKeyTest {
    private val sealer = KeystoreSealer("booklark.gemini.test")

    @After fun down() = sealer.forget()

    @Test fun aKeySealedHereOpensHereAndNotOnceForgotten() {
        val key = "AIza-not-a-real-key-0123456789".toByteArray()
        val sealed = sealer.seal(key)
        assertEquals(1, sealed[0].toInt())
        assertEquals(1 + 12 + key.size + 16, sealed.size)
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("AIza"))
        assertArrayEquals(key, sealer.open(sealed))
        // sealed twice, it differs (a fresh IV each time), and both open
        val again = sealer.seal(key)
        assertFalse(sealed.contentEquals(again))
        assertArrayEquals(key, KeystoreSealer("booklark.gemini.test").open(again))
        // a changed byte is refused
        val damaged = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { sealer.open(damaged) }

        sealer.forget()
        assertThrows(GeneralSecurityException::class.java) { sealer.open(sealed) }
    }
}
