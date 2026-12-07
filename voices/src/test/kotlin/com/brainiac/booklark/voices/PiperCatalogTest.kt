package com.brainiac.booklark.voices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Piper voices the app offers (piper-voices.json, made by `gradle :voices:piperCatalog`): each passes the licence
 * rule, so does every voice it was finetuned from, and each of its files is pinned.
 */
class PiperCatalogTest {
    private val catalog = PiperCatalog.BUILT_IN
    private val keys = catalog.voices.map { it.key }.toSet()

    @Test fun pinnedToOneRevision() {
        assertTrue(catalog.revision.matches(Regex("[0-9a-f]{40}")))
        assertTrue("about a hundred voices", catalog.voices.size in 80..150)
        assertEquals(catalog.voices.size, keys.size)
    }

    @Test fun everyVoiceMayBeSoldAndSoMayItsBase() {
        for (v in catalog.voices) {
            assertEquals(v.key, "", PiperLicences.judge(v.licences))
            if (v.base != null) assertTrue("${v.key}: its base ${v.base} is named", v.baseVoices.isNotEmpty())
            for (b in v.baseVoices) assertTrue("${v.key}: its base $b is offered too (so it passed)", b in keys)
        }
    }

    @Test fun voicesKnownNotToBeForSaleAreLeftOut() {
        // non-commercial datasets, and voices finetuned from them
        for (k in listOf("en_US-lessac-medium", "en_US-ryan-high", "en_US-amy-medium", "de_DE-thorsten-high",
                "en_GB-alan-medium", "zh_CN-xiao_ya-medium", "ko_KR-kss-medium", "en_US-bryce-medium")) {
            assertTrue(k, k !in keys)
        }
    }

    @Test fun onlyVoicesThatNeedNothingButEspeak() {
        for (v in catalog.voices) {
            assertTrue(v.key, v.espeak.isNotBlank() && v.espeak != "ar")
            assertTrue(v.key, v.quality in setOf("x_low", "low", "medium", "high"))
            assertTrue(v.key, v.sampleRate in setOf(16000, 22050, 44100))
            assertTrue(v.key, v.speakers.size <= 10)
        }
    }

    @Test fun everyFileIsPinned() {
        for (v in catalog.voices) {
            assertEquals(v.key, 3, v.files.size)
            for (f in v.files) {
                assertTrue(f.path, f.path.startsWith(v.language.substringBefore('_') + "/" + v.language + "/"))
                assertTrue(f.path, f.sha256.matches(Regex("[0-9a-f]{64}")))
                assertTrue(f.path, f.size > 0)
            }
            assertTrue(v.key, v.files.single { it.path.endsWith(".onnx") }.size > 10_000_000)
            val pack = catalog.pack(v)
            assertEquals("piper-${v.key}", pack.id)
            assertTrue(pack.base.contains(catalog.revision))
            assertEquals(v.card, pack.licenceFile)
        }
    }

    @Test fun languagesSupertonicLacksAreCovered() {
        val languages = catalog.voices.map { it.language.substringBefore('_') }.toSet()
        for (l in listOf("ca", "fa", "eu", "no", "kk", "ta", "te")) assertTrue(l, l in languages)
    }

    @Test fun eachVoiceIsCreditedWithWhatItWasFinetunedFrom() {
        val paola = catalog.voice("it_IT-paola-medium")!!
        val c = catalog.credit(paola)
        assertTrue(c, c.startsWith("Paola, a Piper voice speaking Italian (Italy) (medium quality)\n"))
        assertTrue(c, "Licence: CC0\n" in c)
        assertTrue(c, "Trained on: https://github.com/OHF-Voice/voice-datasets" in c)
        // hifi_tts_92 is CC BY: its makers are named too
        assertTrue(c, Regex("Finetuned from .*hifi_tts_92.*, under .*CC BY 4\\.0").containsMatchIn(c))
        assertTrue(c, c.endsWith("Model: https://huggingface.co/rhasspy/piper-voices/tree/${catalog.revision}/it/it_IT/paola/medium"))
        assertEquals(catalog.voices.size, catalog.credits().split("\n\n").size)
    }
}
