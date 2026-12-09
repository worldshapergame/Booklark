package com.brainiac.booklark

import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowParagraph
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.core.text.ParaKind
import com.brainiac.booklark.core.text.Reflow
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.flowPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.random.Random

/**
 * On a real Android: a scanned page whose recognised words are laid invisibly over its picture one by one, each in a
 * stand-in typewriter font sized to the word's width and on a wandering baseline (as the Internet Archive's scans
 * are), is read back as lines and paragraphs of plain type.
 */
@RunWith(AndroidJUnit4::class)
class TextLayerPdfTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp

    private val heading = "FOREWORD"
    private val first = listOf(
        "The lighthouse at the end of the long pier was built of",
        "grey stone brought by boat from the quarry across the bay,",
        "and for ninety years its keepers climbed the narrow stair",
        "every evening to trim the wick and polish the great lens",
        "until the lamp was changed for one that needed nobody.",
    )
    private val second = listOf(
        "The last keeper stayed on in the cottage below the tower",
        "and wrote down what the old men of the harbour told him.",
    )

    @Test fun wordsLaidOverAScanAreReadAsLinesAndParagraphs() = runBlocking<Unit> {
        val dir = File(app.cacheDir, "fixtures-text-layer").apply { deleteRecursively(); mkdirs() }
        val file = scannedPdf(File(dir, "scanned.pdf"))
        MuBook.open(file, "application/pdf").use { mu ->
            val page = mu.flowPage(0)
            // the scan comes first, behind the words
            assertTrue(page.blocks.first() is FlowBlock.Picture)
            val texts = page.blocks.filterIsInstance<FlowBlock.Text>()
            assertEquals(texts.joinToString("\n") { b -> b.lines.joinToString(" / ") { it.text } }, 3, texts.size)
            assertEquals(listOf(heading) + first + second, texts.flatMap { b -> b.lines.map { it.text } })
            for (l in texts.flatMap { it.lines }) {
                val words = l.spans.filter { it.text.isNotBlank() }
                assertTrue(l.text, words.all { it.hidden && !it.mono && !it.bold && !it.italic })
                assertEquals(l.text, 1, l.spans.map { it.size }.distinct().size)
            }
            val body = texts[1].lines.first().spans.first().size
            assertTrue("body $body", body in 10f..12f)
            assertTrue("the heading is larger", texts[0].lines.single().spans.first().size > body * 1.25f)

            // drawn over the page paragraph by paragraph, not word by word
            val over = PageOverlay.blocks(page)
            assertEquals(listOf(heading, first.joinToString(" "), second.joinToString(" ")), over.map { it.text })

            // reflowed as paragraphs of prose, not as lines of a program
            val paras = Reflow(listOf(page)).flow().filterIsInstance<FlowParagraph>()
            assertTrue(paras.none { it.kind == ParaKind.CODE })
            assertTrue(paras.joinToString("\n") { it.text }, paras.any { it.text == first.joinToString(" ") })
            assertTrue(paras.any { it.text == second.joinToString(" ") })
        }
        dir.deleteRecursively()
    }

    /**
     * A 400 × 600 point page: a grey picture over all of it, and every word of [heading], [first] and [second] in its own
     * text object, invisible (render mode 3), in Courier sized so the word takes the width it has in a book face.
     */
    private fun scannedPdf(f: File): File {
        val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SERIF }
        val rnd = Random(11)
        val content = StringBuilder("q 400 0 0 600 0 0 cm /Scan Do Q\n")
        fun word(w: String, x: Float, baseline: Float, size: Float) {
            face.textSize = size
            val courier = face.measureText(w) / (0.6f * w.length)
            val y = 600f - baseline + (rnd.nextFloat() - 0.5f) * 1.2f
            content.append(String.format(Locale.ROOT, "BT 3 Tr /F1 %.2f Tf 1 0 0 1 %.2f %.2f Tm (%s) Tj ET\n", courier, x, y, w))
        }
        fun line(text: String, x0: Float, x1: Float, baseline: Float, size: Float, justified: Boolean) {
            face.textSize = size
            val words = text.split(" ")
            val widths = words.map { face.measureText(it) }
            val gap = if (justified && words.size > 1) (x1 - x0 - widths.sum()) / (words.size - 1) else face.measureText(" ")
            var x = x0
            for ((i, w) in words.withIndex()) { word(w, x, baseline, size); x += widths[i] + gap }
        }
        face.textSize = 16f
        line(heading, 200f - face.measureText(heading) / 2, 0f, 80f, 16f, false)
        var y = 120f
        for (para in listOf(first, second)) {
            for ((i, l) in para.withIndex()) {
                line(l, if (i == 0) 52f else 34f, 366f, y, 11f, i < para.lastIndex)
                y += 13.5f
            }
        }
        val stream = content.toString().toByteArray(Charsets.ISO_8859_1)
        val grey = byteArrayOf(-24, -30, -28, -20)
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
            ("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 600] /Resources << /Font << /F1 4 0 R >> " +
                "/XObject << /Scan 6 0 R >> >> /Contents 5 0 R >>").toByteArray(),
            "<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>".toByteArray(),
            "<< /Length ${stream.size} >>\nstream\n".toByteArray() + stream + "\nendstream".toByteArray(),
            "<< /Type /XObject /Subtype /Image /Width 2 /Height 2 /ColorSpace /DeviceGray /BitsPerComponent 8 /Length 4 >>\nstream\n".toByteArray() +
                grey + "\nendstream".toByteArray(),
        )
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray())
        val offsets = objects.mapIndexed { i, body ->
            val at = out.size()
            out.write("${i + 1} 0 obj\n".toByteArray()); out.write(body); out.write("\nendobj\n".toByteArray())
            at
        }
        val xref = out.size()
        out.write("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n".toByteArray())
        for (o in offsets) out.write(String.format(Locale.ROOT, "%010d 00000 n \n", o).toByteArray())
        out.write("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n".toByteArray())
        f.writeBytes(out.toByteArray())
        return f
    }
}
