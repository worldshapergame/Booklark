package com.brainiac.booklark.voices

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The phonemes and ids made from espeak-ng's clauses match Piper's own, for sentences in ten languages: the reference
 * (src/test/resources/piper/phonemes.json) was made by piper-tts 1.9.0 itself, with each voice's real config.
 */
class PiperPhonemesTest {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        private fun resource(name: String) =
            PiperPhonemesTest::class.java.getResourceAsStream("/piper/$name")!!.bufferedReader().use { it.readText() }

        /** Each reference case: its voice, text, espeak-ng's clauses and Piper's sentences and ids. */
        val cases: List<JsonObject> by lazy { json.parseToJsonElement(resource("phonemes.json")).jsonObject["cases"]!!.jsonArray.map { it.jsonObject } }

        fun config(voice: String) = PiperConfig.parse(resource("$voice.onnx.json"))

        fun clauses(case: JsonObject) = case["clauses"]!!.jsonArray.map { c ->
            val a = c.jsonArray
            EspeakClause(a[0].jsonPrimitive.content, a[1].jsonPrimitive.content.firstOrNull(), a[2].jsonPrimitive.boolean)
        }

        /** espeak-ng as it answered piper-tts for the reference texts. */
        val reference = Phonemizer { voice, text ->
            val case = cases.firstOrNull { it["espeak"]!!.jsonPrimitive.content == voice && it["text"]!!.jsonPrimitive.content == text }
                ?: error("no reference for $voice: $text")
            clauses(case)
        }
    }

    @Test fun sentencesAndIdsAreThoseOfPiper() {
        assertEquals(20, cases.size)
        for (case in cases) {
            val voice = case["voice"]!!.jsonPrimitive.content
            val config = config(voice)
            assertEquals(case["espeak"]!!.jsonPrimitive.content, config.espeakVoice)
            val sentences = PiperPhonemes.sentences(clauses(case), config.vowelClusters)
            val expected = case["sentences"]!!.jsonArray.map { s -> s.jsonArray.map { it.jsonPrimitive.content } }
            assertEquals("$voice: ${case["text"]}", expected, sentences)
            val ids = case["ids"]!!.jsonArray.map { s -> s.jsonArray.map { it.jsonPrimitive.long }.toLongArray() }
            assertEquals(ids.size, sentences.size)
            for ((k, s) in sentences.withIndex()) assertArrayEquals("$voice sentence $k", ids[k], PiperPhonemes.ids(s, config.ids))
        }
    }

    @Test fun vowelClustersAreJoined() {
        val clusters = setOf(listOf("a", "ɪ"), listOf("o", "ʊ"))
        val s = PiperPhonemes.sentences(listOf(EspeakClause("maɪ bˈoʊt", '.', true)), clusters)
        assertEquals(listOf(listOf("m", "aɪ", " ", "b", "ˈ", "oʊ", "t", ".")), s)
    }

    @Test fun languageSwitchesAreDroppedAndAccentsSplit() {
        // "(en)" and "(fa)" mark a word in another language; "ɐ̃" is a letter and a combining tilde
        val s = PiperPhonemes.sentences(listOf(EspeakClause("man (en)pˈaɪθən(fa) sɐ̃", null, false)), emptySet())
        assertEquals(listOf(listOf("m", "a", "n", " ", "p", "ˈ", "a", "ɪ", "θ", "ə", "n", " ", "s", "ɐ", "̃")), s)
    }

    @Test fun aClauseThatGoesOnGetsASpace() {
        val s = PiperPhonemes.sentences(listOf(EspeakClause("a", ',', false), EspeakClause("b", '?', true), EspeakClause("c", null, false)), emptySet())
        assertEquals(listOf(listOf("a", ",", " ", "b", "?"), listOf("c")), s)
    }

    @Test fun unknownPhonemesAreLeftOut() {
        val ids = mapOf("_" to intArrayOf(0), "^" to intArrayOf(1), "$" to intArrayOf(2), "a" to intArrayOf(14))
        assertArrayEquals(longArrayOf(1, 0, 14, 0, 14, 0, 2), PiperPhonemes.ids(listOf("a", "̪", "a"), ids))
    }

    @Test fun configIsRead() {
        val it = config("it_IT-paola-medium")
        assertEquals(22050, it.sampleRate)
        assertEquals("it", it.espeakVoice)
        assertEquals(0.5f, it.noiseScale)
        assertEquals(0.333f, it.noiseW)
        assertEquals(5, it.vowelClusters.size)
        val old = config("uk_UA-lada-x_low")
        assertEquals(16000, old.sampleRate)
        assertEquals(emptySet<List<String>>(), old.vowelClusters)
    }

    @Test fun sentencesAreFoundInTheText() {
        assertEquals(listOf(0..11, 12..24), PiperText.sentenceRanges("Hello there! How are you?", 2))
        assertEquals(listOf(0..7, 8..23), PiperText.sentenceRanges("Bon dia! Com estàs avui?", 2))
        assertEquals(listOf(0..8), PiperText.sentenceRanges("Bon dia! ", 1))
        // espeak-ng read "p.m." as part of the sentence but "Dec." as its end: the counts differ, so it can't tell
        assertEquals(null, PiperText.sentenceRanges("It's 3:45 p.m. on Dec. 7th.", 2))
        assertEquals(null, PiperText.sentenceRanges("One. Two.", 3))
    }
}
