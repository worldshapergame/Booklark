package com.brainiac.booklark.vision

import java.io.File
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Reads lines of text with a PaddleOCR recogniser (PP-OCRv6, or a PP-OCRv5 one for another script): each line,
 * straightened out and 48 pixels high, becomes a row of guesses, one for every few pixels along it, which CTC
 * decoding turns into letters.
 */
internal class TextRecognizer(private val model: Model, private val charset: List<String>) : AutoCloseable {

    /** What a line says, how sure the model is of it (0 to 1), and where along the line each letter was seen. */
    class Reading(val text: String, val confidence: Float, val letters: List<Letter>)

    /** A letter and where the model saw it, as a share of the line's length. */
    class Letter(val text: String, val at: Float)

    /**
     * What each of [lines] says. Each line is a picture [HEIGHT] pixels high, as wide as the line is long at that
     * height ([crop] makes them).
     */
    fun read(lines: List<Raster>): List<Reading?> {
        val out = arrayOfNulls<Reading>(lines.size)
        val order = lines.indices.sortedBy { lines[it].width.toFloat() / lines[it].height }
        for (batch in order.chunked(BATCH)) {
            val ratio = max(BASE_WIDTH.toFloat() / HEIGHT, batch.maxOf { lines[it].width.toFloat() / lines[it].height })
            val width = min(MAX_WIDTH, (HEIGHT * ratio).toInt())
            val plane = HEIGHT * width
            val input = FloatArray(batch.size * 3 * plane)
            val widths = IntArray(batch.size)
            for ((n, i) in batch.withIndex()) {
                val line = lines[i]
                val w = min(width, ceil(HEIGHT * line.width.toFloat() / line.height).toInt()).coerceAtLeast(1)
                widths[n] = w
                val pic = if (line.width == w && line.height == HEIGHT) line else line.scaled(w, HEIGHT)
                // blue, green, red, each (v / 255 - 0.5) / 0.5; the rest of the row stays 0 (grey)
                for (c in 0 until 3) {
                    val shift = when (c) { 0 -> 0; 1 -> 8; else -> 16 }
                    val o = (n * 3 + c) * plane
                    for (y in 0 until HEIGHT) for (x in 0 until w) {
                        input[o + y * width + x] = (pic.pixels[y * w + x] shr shift and 0xFF) / 127.5f - 1f
                    }
                }
            }
            val (scores, shape) = model.run(input, longArrayOf(batch.size.toLong(), 3, HEIGHT.toLong(), width.toLong()))
            val steps = shape[1].toInt()
            val classes = shape[2].toInt()
            check(classes == charset.size + 1) { "The recogniser knows ${classes - 1} letters, its list has ${charset.size}" }
            for ((n, i) in batch.withIndex()) {
                out[i] = decode(charset, scores, n * steps * classes, steps, classes, width.toFloat() / steps / widths[n])
            }
        }
        return out.toList()
    }

    override fun close() = model.close()

    companion object {
        const val HEIGHT = 48
        private const val BASE_WIDTH = 320
        private const val MAX_WIDTH = 3200
        private const val BATCH = 6

        /**
         * The letters in one line's guesses at [offset]: the likeliest class at each step, repeats and blanks dropped,
         * class k being letter k - 1 of [charset]. [stepShare] is how much of the line one step covers.
         */
        internal fun decode(charset: List<String>, scores: FloatArray, offset: Int, steps: Int, classes: Int, stepShare: Float): Reading {
            val letters = ArrayList<Letter>()
            val text = StringBuilder()
            var sure = 0.0
            var previous = 0
            var runStart = 0
            fun finish(cls: Int, from: Int, until: Int) {
                if (cls == 0) return
                val l = Letter(charset[cls - 1], ((from + until) / 2f) * stepShare)
                letters += l
                text.append(l.text)
            }
            val probs = probabilities(scores, offset, steps, classes)
            for (t in 0 until steps) {
                val row = offset + t * classes
                var best = 0
                var bestScore = scores[row]
                for (c in 1 until classes) if (scores[row + c] > bestScore) { best = c; bestScore = scores[row + c] }
                if (best != previous) {
                    finish(previous, runStart, t)
                    runStart = t
                    if (best != 0) sure += probs(row, best)
                }
                previous = best
            }
            finish(previous, runStart, steps)
            val confidence = if (letters.isEmpty()) 0f else (sure / letters.size).toFloat()
            return Reading(text.toString(), confidence, letters)
        }

        /** The probability of a class at a step: the model's own when it gives probabilities, else a softmax of them. */
        private fun probabilities(scores: FloatArray, offset: Int, steps: Int, classes: Int): (Int, Int) -> Float {
            var sum = 0.0
            var negative = false
            for (c in 0 until classes) { val v = scores[offset + c]; sum += v; if (v < 0) negative = true }
            if (!negative && sum in 0.98..1.02) return { row, c -> scores[row + c] }
            return { row, c ->
                var m = scores[row]
                for (k in 1 until classes) m = max(m, scores[row + k])
                var s = 0.0
                for (k in 0 until classes) s += exp((scores[row + k] - m).toDouble())
                (exp((scores[row + c] - m).toDouble()) / s).toFloat()
            }
        }

        /** The picture of the line in [quad] (read from its [Quad.tl]) as [read] takes it. */
        fun crop(page: Raster, quad: Quad): Raster {
            val ratio = quad.width / max(1f, quad.height)
            val w = ceil(HEIGHT * ratio).toInt().coerceIn(1, MAX_WIDTH)
            return page.warped(quad, w, HEIGHT)
        }

        /**
         * The letters a recogniser knows, in the order of its classes after the blank, from the `character_dict` of
         * its inference.yml, with a space added at the end as PaddleOCR adds one.
         */
        fun charset(yml: File): List<String> {
            val lines = yml.readLines()
            val start = lines.indexOfFirst { it.trim() == "character_dict:" }
            require(start >= 0) { "No character_dict in $yml" }
            val indent = lines[start].indexOf('c')
            val out = ArrayList<String>()
            for (line in lines.drop(start + 1)) {
                val item = line.removePrefix(" ".repeat(indent))
                if (!item.startsWith("- ")) break
                out += scalar(item.substring(2))
            }
            require(out.isNotEmpty()) { "An empty character_dict in $yml" }
            out += " "
            return out
        }

        /** A YAML scalar as PyYAML writes the letters of a dictionary: plain, 'single' or "double" quoted. */
        internal fun scalar(s: String): String = when {
            s.length >= 2 && s.startsWith("'") && s.endsWith("'") -> s.substring(1, s.length - 1).replace("''", "'")
            s.length >= 2 && s.startsWith("\"") && s.endsWith("\"") -> unescape(s.substring(1, s.length - 1))
            else -> s
        }

        private fun unescape(s: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i++]
                if (c != '\\' || i >= s.length) { out.append(c); continue }
                when (val e = s[i++]) {
                    'x' -> { out.appendCodePoint(s.substring(i, i + 2).toInt(16)); i += 2 }
                    'u' -> { out.appendCodePoint(s.substring(i, i + 4).toInt(16)); i += 4 }
                    'U' -> { out.appendCodePoint(s.substring(i, i + 8).toInt(16)); i += 8 }
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    '0' -> out.append('\u0000')
                    '_' -> out.append(' ')
                    'N' -> out.append('\u0085')
                    'L' -> out.append(' ')
                    'P' -> out.append(' ')
                    else -> out.append(e)
                }
            }
            return out.toString()
        }
    }
}
