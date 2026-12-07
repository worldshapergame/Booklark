package com.brainiac.booklark.core.scan

import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Scanned-page PDFs: written here, and read back by poppler's pdftotext, pdfinfo and pdffonts when
 * BOOKLARK_PDFTOTEXT names pdftotext (the other two next to it), as any PDF reader would read them.
 */
class ScannedPdfTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A page drawn with [lines] of text, and its words where they were drawn. */
    private class Drawn(val page: ScannedPage, val lines: List<String>, val boxes: List<Pair<String, FloatArray>>)

    private fun draw(lines: List<String>, gray: Boolean = false, scale: Float = 0.5f): Drawn {
        val w = 1240; val h = 1754
        val image = BufferedImage(w, h, if (gray) BufferedImage.TYPE_BYTE_GRAY else BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.WHITE
        g.fillRect(0, 0, w, h)
        g.color = Color.BLACK
        g.font = Font(Font.SERIF, Font.PLAIN, 32)
        val m = g.fontMetrics
        val words = ArrayList<ScannedWord>()
        val boxes = ArrayList<Pair<String, FloatArray>>()
        var base = 150
        for (line in lines) {
            var x = 120
            val parts = line.split(' ')
            for ((k, word) in parts.withIndex()) {
                g.drawString(word, x, base)
                val right = (x + m.stringWidth(word)).toFloat()
                val top = (base - m.ascent).toFloat()
                val bottom = (base + m.descent).toFloat()
                words += ScannedWord(word, Spot(x.toFloat(), top), Spot(right, top), Spot(right, bottom), Spot(x.toFloat(), bottom), spaceAfter = k < parts.size - 1)
                boxes += word to floatArrayOf(x * scale, top * scale, right * scale, bottom * scale)
                x += m.stringWidth("$word ")
            }
            base += 60
        }
        g.dispose()
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
        return Drawn(ScannedPage(jpeg, w * scale, h * scale, words), lines, boxes)
    }

    private fun write(vararg pages: ScannedPage, title: String? = "A Quiet Harbour", language: String? = "en"): File {
        val file = tmp.newFile("scan.pdf")
        file.outputStream().use { out ->
            ScannedPdf(out, title, "Ann Example", language, created = ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, ZoneOffset.UTC)).use { pdf ->
                pages.forEach(pdf::add)
            }
        }
        System.getenv("BOOKLARK_PDF_OUT")?.takeIf { it.isNotEmpty() }?.let { file.copyTo(File(it, "scan-${System.nanoTime()}.pdf"), true) }
        return file
    }

    private val ENGLISH = listOf("The lighthouse keeper rose before the sun,", "as he had every morning for thirty-one years.", "14 March 1987, wind from the north-east.")

    @Test
    fun everyObjectIsWhereTheIndexSays() {
        val bytes = write(draw(ENGLISH).page, draw(listOf("Page two"), gray = true).page).readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.7\n"))
        val xref = text.substringAfterLast("startxref\n").substringBefore("\n").toInt()
        val table = text.substring(xref).lines()
        assertEquals("xref", table[0])
        val count = table[1].split(' ')[1].toInt()
        for (n in 1 until count) {
            val offset = table[2 + n].substring(0, 10).toInt()
            assertTrue(text.startsWith("$n 0 obj\n", offset), "object $n at $offset")
        }
        assertTrue(text.trimEnd().endsWith("%%EOF"))
    }

    @Test
    fun theFontIsAWellMadeTrueTypeFont() {
        val bytes = GlyphlessFont.bytes
        val font = Font.createFont(Font.TRUETYPE_FONT, ByteArrayInputStream(bytes))
        assertEquals(GlyphlessFont.NAME, font.getFontName(java.util.Locale.ROOT))
        assertEquals(2, font.numGlyphs)
        // the checksum of the whole font, with head's adjustment, comes out as the format says
        var sum = 0L
        for (i in bytes.indices step 4) {
            var word = 0L
            for (k in 0 until 4) word = (word shl 8) or (if (i + k < bytes.size) bytes[i + k].toLong() and 0xFF else 0)
            sum = (sum + word) and 0xFFFFFFFFL
        }
        assertEquals(0xB1B0AFBAL, sum)
    }

    @Test
    fun jpegSizesAreRead() {
        val rgb = draw(listOf("x")).page.jpeg
        val gray = draw(listOf("x"), gray = true).page.jpeg
        Jpeg.info(rgb).let { assertEquals(1240, it.width); assertEquals(1754, it.height); assertEquals(3, it.components) }
        assertEquals(1, Jpeg.info(gray).components)
    }

    @Test
    fun numbersAndTextStringsAreWrittenShort() {
        assertEquals("12.5", ScannedPdf.n(12.5f))
        assertEquals("0", ScannedPdf.n(-0.00001f))
        assertEquals("620", ScannedPdf.n(620f))
        assertEquals("<FEFF0041D83DDE00>", ScannedPdf.text("A😀"))
    }

    // --- read back by poppler

    private fun tool(name: String): String {
        val pdftotext = System.getenv("BOOKLARK_PDFTOTEXT").orEmpty()
        assumeTrue("BOOKLARK_PDFTOTEXT isn't set", pdftotext.isNotEmpty() && File(pdftotext).canExecute())
        return File(File(pdftotext).parentFile, name).path
    }

    private fun run(vararg command: String): String {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, p.exitValue(), out)
        return out
    }

    private fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun theTextComesOutAsItWasRead() {
        val one = draw(ENGLISH)
        val two = draw(listOf("Nothing moved on the horizon."))
        val file = write(one.page, two.page)
        val text = run(tool("pdftotext"), "-enc", "UTF-8", file.path, "-")
        assertEquals(words((one.lines + two.lines).joinToString(" ")), words(text))
        // lines come out as lines, with single spaces between the words
        assertTrue(text.lines().contains(ENGLISH[1]), text)
    }

    @Test
    fun eachWordIsWhereItIsOnThePicture() {
        val drawn = draw(ENGLISH)
        val file = write(drawn.page)
        val html = run(tool("pdftotext"), "-bbox", "-enc", "UTF-8", file.path, "-")
        val found = Regex("""<word xMin="([\d.]+)" yMin="([\d.]+)" xMax="([\d.]+)" yMax="([\d.]+)">([^<]*)</word>""").findAll(html)
            .map { it.groupValues[5] to it.groupValues.subList(1, 5).map(String::toFloat) }.toList()
        assertEquals(drawn.boxes.map { it.first }, found.map { it.first })
        for ((d, f) in drawn.boxes.zip(found)) {
            for (k in 0 until 4) assertEquals(d.second[k], f.second[k], 1.5f, "${d.first}: ${d.second.toList()} vs ${f.second}")
        }
    }

    @Test
    fun anyLettersSurvive() {
        val lines = listOf("Où est la gare? Straße, Brücke, perché", "Η θάλασσα ήταν ήρεμη", "Утром над рекой стоял туман", "雨の日に本を読む 中文书", "Emoji 😀 and 𝄞")
        val file = write(draw(lines).page)
        val text = run(tool("pdftotext"), "-enc", "UTF-8", file.path, "-")
        assertEquals(words(lines.joinToString(" ")), words(text))
    }

    @Test
    fun theFileSaysWhatItIs() {
        val file = write(draw(ENGLISH).page, draw(listOf("two")).page)
        val info = run(tool("pdfinfo"), file.path)
        assertTrue(Regex("Title:\\s+A Quiet Harbour").containsMatchIn(info), info)
        assertTrue(Regex("Author:\\s+Ann Example").containsMatchIn(info), info)
        assertTrue(Regex("Producer:\\s+Booklark").containsMatchIn(info), info)
        assertTrue(Regex("Pages:\\s+2").containsMatchIn(info), info)
        assertTrue(Regex("Page size:\\s+620 x 877 pts").containsMatchIn(info), info)
        val fonts = run(tool("pdffonts"), file.path)
        val row = fonts.lines().first { it.startsWith(GlyphlessFont.NAME) }
        assertTrue(Regex("CID TrueType\\s+Identity-H\\s+yes\\s+no\\s+yes").containsMatchIn(row), fonts)
    }

    @Test
    fun turnedLinesAreReadAlongThemselves() {
        val drawn = draw(listOf("upright words"))
        // a line running down the page, read from its top (vertical writing, or a label on a chart)
        val down = ScannedWord("downwards", Spot(1100f, 300f), Spot(1100f, 700f), Spot(1060f, 700f), Spot(1060f, 300f), spaceAfter = false)
        val file = write(ScannedPage(drawn.page.jpeg, drawn.page.widthPt, drawn.page.heightPt, drawn.page.words + down))
        val text = run(tool("pdftotext"), "-enc", "UTF-8", file.path, "-")
        assertTrue(words(text).containsAll(listOf("upright", "words", "downwards")), text)
    }
}
