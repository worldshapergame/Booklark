package com.brainiac.booklark.vision

import java.io.Closeable
import java.io.File

/**
 * What was read on a page. Places are in pixels of the page stood upright: [turned] is how many quarter turns
 * clockwise the picture given was turned by to stand it up, and [width]×[height] its size then.
 */
data class OcrPage(val width: Int, val height: Int, val turned: Int, val lines: List<OcrLine>) {
    /** The page's text, a line of text per line read, in reading order. */
    val text: String get() = lines.joinToString("\n") { it.text }

    /** Where [p], a place on the page stood upright, is in the picture as it was given (before [turned]). */
    fun inPicture(p: Point): Point = when (Math.floorMod(turned, 4)) {
        0 -> p
        // turned a quarter clockwise, the picture's (x, y) went to (its height - y, x)
        1 -> Point(p.y, width - p.x)
        2 -> Point(width - p.x, height - p.y)
        else -> Point(height - p.y, p.x)
    }
}

/**
 * A line of text: what it says, where it is (read from [Quad.tl], the top of the letters along [Quad.tl]–[Quad.tr]),
 * how sure the recogniser is of it (0 to 1), its words, and whether it runs down the page (vertical writing).
 */
data class OcrLine(val text: String, val quad: Quad, val confidence: Float, val words: List<OcrWord>, val vertical: Boolean)

/** A word of a line and where it is. Each Chinese character or kana is a word of its own. */
data class OcrWord(val text: String, val quad: Quad)

/**
 * Reads the text on pictures of pages: stands the page upright, finds the lines, reads them and puts them in reading
 * order. [text] is the folder of the "text" model pack ([OcrPacks.TEXT]); [script], when given, a
 * recogniser pack for a script the main one doesn't know (Korean, Cyrillic, Arabic and so on), read with instead.
 * Not safe to use from several threads at once.
 */
class Ocr(text: File, script: File? = null, threads: Int = defaultThreads()) : Closeable {
    private val onnx = Onnx(threads)
    private val detector: TextDetector
    private val recognizer: TextRecognizer
    private val orientation: Orientation

    init {
        val opened = ArrayList<AutoCloseable>()
        try {
            detector = TextDetector(onnx.open(File(text, OcrPacks.DETECTOR)).also { opened += it })
            val rec = script ?: text
            recognizer = TextRecognizer(
                onnx.open(File(rec, OcrPacks.RECOGNIZER)).also { opened += it },
                TextRecognizer.charset(File(rec, OcrPacks.RECOGNIZER_CONFIG)),
            )
            orientation = Orientation(onnx.open(File(text, OcrPacks.PAGE_ORIENTATION)).also { opened += it })
        } catch (e: Throwable) {
            opened.forEach { runCatching { it.close() } }
            onnx.close()
            throw e
        }
    }

    /**
     * The text on [picture]. With [standUp], a page lying on its side or upside down is stood upright first (when
     * the classifier is sure enough of it, and the recogniser agrees); without, the picture is taken to be upright.
     */
    fun read(picture: Raster, standUp: Boolean = true): OcrPage {
        var lines = lines(picture)
        var turned = 0
        var page = picture
        if (standUp && lines.isNotEmpty()) {
            // the classifier looks at the middle of what it is given: the text, not a blank middle of a sparse page
            val turn = orientation.ofPage(textArea(picture, lines.map { it.first }))
            if (turn.quarters != 0 && turn.confidence >= PAGE_SURE) {
                turned = turn.quarters
                page = picture.turned(turned)
                lines = lines(page)
            }
            if (upsideDown(page, lines)) {
                turned = (turned + 2) % 4
                page = picture.turned(turned)
                lines = lines(page)
            }
        }
        val readings = recognizer.read(lines.map { TextRecognizer.crop(page, it.first) })
        val kept = lines.indices.filter { val r = readings[it]; r != null && r.text.isNotBlank() && r.confidence >= MIN_CONFIDENCE }
        val order = ReadingOrder.of(kept.map { lines[it].first }, kept.map { lines[it].second })
        val out = order.map { k ->
            val i = kept[k]
            val r = readings[i]!!
            OcrLine(r.text.trim(), lines[i].first, r.confidence, words(r, lines[i].first), lines[i].second)
        }
        return OcrPage(page.width, page.height, turned, out)
    }

    /**
     * The lines on [page], each read from its start, and whether it runs down the page: tall narrow boxes are
     * vertical writing, read from their top.
     */
    private fun lines(page: Raster): List<Pair<Quad, Boolean>> = detector.detect(page).map { q ->
        val vertical = q.height >= q.width * 1.5f
        (if (vertical) q.startingLater(1) else q) to vertical
    }

    /** The part of [page] around [quads], with a little room around it, or all of it when they cover most of it. */
    private fun textArea(page: Raster, quads: List<Quad>): Raster {
        val room = maxOf(page.width, page.height) * 0.02f
        val left = (quads.minOf { it.bounds().left } - room).toInt().coerceAtLeast(0)
        val top = (quads.minOf { it.bounds().top } - room).toInt().coerceAtLeast(0)
        val right = (quads.maxOf { it.bounds().right } + room).toInt().coerceAtMost(page.width)
        val bottom = (quads.maxOf { it.bounds().bottom } + room).toInt().coerceAtMost(page.height)
        if (right - left < 64 || bottom - top < 64) return page
        return page.cropped(left, top, right - left, bottom - top)
    }

    /**
     * Whether [page] is upside down after all: its longest lines read better turned round. The recogniser, taught
     * on lines the right way up, is far less sure of upside-down ones, in every script; the classifiers that look
     * at the shapes of the letters are less reliable outside Latin and Chinese.
     */
    private fun upsideDown(page: Raster, lines: List<Pair<Quad, Boolean>>): Boolean {
        val longest = lines.filter { !it.second }.map { it.first }.sortedByDescending { it.width }.take(CHECKED_LINES)
        if (longest.isEmpty()) return false
        val asIs = recognizer.read(longest.map { TextRecognizer.crop(page, it) })
        val turned = recognizer.read(longest.map { TextRecognizer.crop(page, it.startingLater(2)) })
        val a = asIs.sumOf { (it?.confidence ?: 0f).toDouble() } / longest.size
        val b = turned.sumOf { (it?.confidence ?: 0f).toDouble() } / longest.size
        return b > a + FLIP_MARGIN
    }

    override fun close() {
        detector.close()
        recognizer.close()
        orientation.close()
        onnx.close()
    }

    companion object {
        /** Lines read with less confidence than this are left out: what remains of them is mostly noise. */
        const val MIN_CONFIDENCE = 0.5f
        private const val PAGE_SURE = 0.85f
        private const val CHECKED_LINES = 4
        private const val FLIP_MARGIN = 0.15

        fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

        /**
         * The words of [reading] and where they are in [line]: from just before the first letter to just after the
         * last, by how far apart the line's letters are.
         */
        internal fun words(reading: TextRecognizer.Reading, line: Quad): List<OcrWord> {
            val letters = reading.letters
            if (letters.isEmpty()) return emptyList()
            // the usual distance between neighbouring letters, or the line's height if there is no telling. The model
            // sees each letter a little after its middle: measured on drawn pages, a word starts about two thirds of
            // that distance before its first letter is seen and ends less than half of it after the last
            val gaps = letters.zipWithNext().filter { (a, b) -> a.text.isNotBlank() && b.text.isNotBlank() }.map { (a, b) -> b.at - a.at }.sorted()
            val pitch = if (gaps.isNotEmpty()) gaps[gaps.size / 2] else line.height / line.width.coerceAtLeast(1f)
            val out = ArrayList<OcrWord>()
            var start = -1
            fun flush(end: Int) {
                if (start < 0) return
                val text = letters.subList(start, end).joinToString("") { it.text }
                val from = (letters[start].at - pitch * 0.66f).coerceIn(0f, 1f)
                val to = (letters[end - 1].at + pitch * 0.43f).coerceIn(0f, 1f)
                out += OcrWord(text, line.part(from, to))
                start = -1
            }
            for ((i, l) in letters.withIndex()) {
                when {
                    l.text.isBlank() -> flush(i)
                    standsAlone(l.text) -> { flush(i); start = i; flush(i + 1) }
                    else -> if (start < 0) start = i
                }
            }
            flush(letters.size)
            return out
        }

        /** Whether [letter] is a word by itself: Chinese characters and kana, written without spaces. */
        private fun standsAlone(letter: String): Boolean {
            val cp = letter.codePointAt(0)
            return when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
                else -> false
            }
        }
    }
}
