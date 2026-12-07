package com.brainiac.booklark.vision

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals

class TextRecognizerTest {
    @Test
    fun lettersAreReadFromTheConfigAsPyYamlWritesThem() {
        val yml = File.createTempFile("rec", ".yml")
        try {
            yml.writeText(
                """
                PostProcess:
                  name: CTCLabelDecode
                  character_dict:
                  - '!'
                  - ''''
                  - a
                  - "é"
                  - ' '
                PreProcess:
                  transform_ops:
                  - DecodeImage: null
                """.trimIndent(),
            )
            assertEquals(listOf("!", "'", "a", "é", " ", " "), TextRecognizer.charset(yml))
        } finally {
            yml.delete()
        }
    }

    @Test
    fun repeatsAndBlanksAreDropped() {
        // classes: blank, a, b, space; steps: a a _ a b b _ space b
        val charset = listOf("a", "b", " ")
        val steps = listOf(1, 1, 0, 1, 2, 2, 0, 3, 2)
        val scores = FloatArray(steps.size * 4)
        for ((t, c) in steps.withIndex()) {
            for (k in 0 until 4) scores[t * 4 + k] = 0.1f / 3
            scores[t * 4 + c] = 0.9f
        }
        val r = TextRecognizer.decode(charset, scores, 0, steps.size, 4, 1f / steps.size)
        assertEquals("aab b", r.text)
        assertEquals(0.9f, r.confidence, 1e-5f)
        listOf(1f / 9, 3.5f / 9, 5f / 9, 7.5f / 9, 8.5f / 9).zip(r.letters.map { it.at }).forEach { (e, a) -> assertEquals(e, a, 1e-5f) }
    }

    @Test
    fun wordsAreCutAtSpacesAndAroundChineseCharacters() {
        val letters = "ab cd中文e".mapIndexed { i, c -> TextRecognizer.Letter(c.toString(), (i + 0.5f) / 8) }
        val line = Quad.of(Box(0f, 0f, 800f, 40f))
        val words = Ocr.words(TextRecognizer.Reading("ab cd中文e", 1f, letters), line)
        assertEquals(listOf("ab", "cd", "中", "文", "e"), words.map { it.text })
        // each word over its own letters, the letters a hundred pixels apart: from two thirds of that before the
        // first to less than half after the last
        assertEquals(0f, words[0].quad.bounds().left, 1f)
        assertEquals(350f - 66f, words[1].quad.bounds().left, 1f)
        assertEquals(450f + 43f, words[1].quad.bounds().right, 1f)
    }
}
