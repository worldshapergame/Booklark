package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowLine
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.FlowSpan
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.ui.reader.OverDrawing
import com.brainiac.booklark.ui.reader.OverPage
import com.brainiac.booklark.ui.reader.PageChip
import com.brainiac.booklark.ui.reader.SetBlock
import com.brainiac.booklark.ui.reader.TranslateDialog
import com.brainiac.booklark.ui.reader.TranslateState
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Translations drawn over fixed pages: a book's page and a comic's balloon painted here, the way MuPDF and text
 * recognition would find their text, then drawn over in Italian, and checked pixel by pixel (only the paragraphs'
 * boxes change, each covered in its paper and set in its ink); with the chip over such pages and the dialog's choices.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class PageOverlayShots {
    @get:Rule val compose = createComposeRule()

    /** Pixels a point, for the pages painted here. */
    private val k = 2f

    /** A page being painted, [w]×[h] points, and its lines as MuPDF would give them. */
    private inner class Painter(val w: Float, val h: Float, paper: Int) {
        val bitmap: Bitmap = Bitmap.createBitmap((w * k).toInt(), (h * k).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(paper) }
        val canvas = Canvas(bitmap)
        val blocks = ArrayList<FlowBlock>()

        /** Lines of [size]-point type in [ink] from [x] with their baselines [leading] apart from [baseline]; centred about [x] when [centre]. */
        fun lines(text: List<String>, x: Float, baseline: Float, size: Float, leading: Float, ink: Int, face: Typeface, centre: Boolean = false, serif: Boolean? = true): FlowBlock.Text {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textSize = size * k; typeface = face }
            val ls = text.mapIndexed { i, t ->
                val width = paint.measureText(t) / k
                val x0 = if (centre) x - width / 2 else x
                val base = baseline + i * leading
                canvas.drawText(t, x0 * k, base * k, paint)
                FlowLine(
                    listOf(FlowSpan(t, size, base, bold = face.isBold, italic = face.isItalic, serif = serif)),
                    x0, base - size * 0.9f, x0 + width, base + size * 0.25f,
                )
            }
            return FlowBlock.Text(ls).also { blocks += it }
        }

        fun page() = FlowPage(0, w, h, blocks)
    }

    private val brown = 0xFF2B1D10.toInt()
    private val cream = 0xFFF4ECD8.toInt()
    private val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)

    /** A book's page: a heading, a justified paragraph, a picture with an italic caption and the page's number. */
    private fun bookPage(paper: Int = cream, ink: Int = brown): Pair<Painter, List<String>> {
        val p = Painter(300f, 400f, paper)
        p.lines(listOf("The Grey Sea"), 150f, 60f, 18f, 22f, ink, Typeface.create(Typeface.SERIF, Typeface.BOLD), centre = true)
        p.lines(
            listOf(
                "The old fisherman walked slowly to the",
                "harbour, where his boat lay on the grey",
                "water of the morning. He had sailed these",
                "waters for forty years, and he knew every",
                "rock and every current of the bay.",
            ),
            40f, 100f, 10f, 13f, ink, serif,
        )
        p.canvas.drawRect(RectF(40f * k, 180f * k, 260f * k, 300f * k), Paint().apply { color = 0xFF7A8C99.toInt() })
        p.lines(listOf("The harbour at dawn."), 150f, 318f, 9f, 11f, ink, Typeface.create(Typeface.SERIF, Typeface.ITALIC), centre = true)
        p.lines(listOf("17"), 150f, 380f, 9f, 11f, ink, serif, centre = true)
        return p to listOf(
            "Il mare grigio",
            "Il vecchio pescatore camminava lentamente verso il porto, dove la sua barca giaceva sull'acqua grigia del mattino. " +
                "Aveva navigato in queste acque per quarant'anni e conosceva ogni scoglio e ogni corrente della baia.",
            "Il porto all'alba.",
        )
    }

    /** A comic's panel: sky, a white balloon and its lettering in capitals, as text recognition reads it (no known serifs). */
    private fun comicPage(): Pair<Painter, List<String>> {
        val p = Painter(200f, 160f, 0xFF6FA8DC.toInt())
        p.canvas.drawOval(RectF(30f * k, 20f * k, 170f * k, 100f * k), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        p.lines(
            listOf("WAIT! THE BOAT IS", "STILL OUT THERE. WE", "HAVE TO GO BACK!"), 100f, 48f, 9f, 11.5f, 0xFF111111.toInt(),
            Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD), centre = true, serif = null,
        )
        return p to listOf("Aspetta! La barca è ancora là fuori. Dobbiamo tornare indietro!")
    }

    /** [page]'s paragraphs with [translations], set the way the reader does it, in capitals where the page is. */
    private fun over(page: FlowPage, translations: List<String>, serif: Boolean): OverPage {
        val blocks = PageOverlay.blocks(page)
        assertEquals(translations.size, blocks.size)
        return OverPage(
            blocks.zip(translations).map { (b, t) -> PageTranslations.Over(b, if (b.capitals) t.uppercase(Locale.ITALIAN) else t) },
            "it", serif,
        )
    }

    private fun drawn(p: Painter, over: OverPage): Pair<Bitmap, List<SetBlock>> {
        val set = OverDrawing.set(over, p.bitmap, PageBox(0f, 0f, p.w, p.h))
        val out = p.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        OverDrawing.draw(Canvas(out), set, 0f, 0f, k)
        return out to set
    }

    private fun near(a: Int, b: Int, by: Int) =
        listOf(16, 8, 0).all { s -> abs((a shr s and 0xFF) - (b shr s and 0xFF)) <= by }

    /** Checks that [after] differs from [before] only inside the blocks' covers, and each cover is its paper with ink on it. */
    private fun check(before: Bitmap, after: Bitmap, set: List<SetBlock>, paper: Int, ink: Int) {
        val w = before.width
        val h = before.height
        val a = IntArray(w * h).also { before.getPixels(it, 0, w, 0, 0, w, h) }
        val b = IntArray(w * h).also { after.getPixels(it, 0, w, 0, 0, w, h) }
        fun inCover(x: Int, y: Int) = set.any { s -> x >= s.x0 * k - 1 && x <= s.x1 * k + 1 && y >= s.y0 * k - 1 && y <= s.y1 * k + 1 }
        var outside = 0
        for (y in 0 until h) for (x in 0 until w) if (a[y * w + x] != b[y * w + x] && !inCover(x, y)) outside++
        assertEquals("pixels changed outside the paragraphs' boxes", 0, outside)
        for (s in set) {
            assertTrue("paper ${Integer.toHexString(s.paper)}", near(s.paper, paper, 10))
            assertTrue("ink ${Integer.toHexString(s.layout.paint.color)}", near(s.layout.paint.color, ink, 12))
            var inked = 0
            var total = 0
            for (y in (s.y0 * k).toInt() + 1 until (s.y1 * k).toInt()) for (x in (s.x0 * k).toInt() + 1 until (s.x1 * k).toInt()) {
                val p = b[y * w + x]
                total++
                if (near(p, ink, 40)) inked++
                // nothing of the page shows through: every pixel is the paper, the ink or between them
                else assertTrue("a stray colour ${Integer.toHexString(p)} in ${s.layout.text}", between(p, s.paper, s.layout.paint.color))
            }
            assertTrue("no translation drawn in ${s.layout.text}", inked > total / 50)
        }
    }

    /** Whether [p] lies on the way from [a] to [b] (antialiased type), give or take a little. */
    private fun between(p: Int, a: Int, b: Int): Boolean {
        val t = (0..20).map { it / 20f }
        return t.any { f ->
            listOf(16, 8, 0).all { s ->
                val want = (a shr s and 0xFF) + ((b shr s and 0xFF) - (a shr s and 0xFF)) * f
                abs((p shr s and 0xFF) - want) <= 26
            }
        }
    }

    @Test
    fun aBookPageIsCoveredParagraphByParagraph() {
        val (p, italian) = bookPage()
        val before = p.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val (after, set) = drawn(p, over(p.page(), italian, serif = true))
        check(before, after, set, cream, brown)
        // the heading in the middle, on one line; the longer paragraph made smaller to fit
        assertEquals(listOf("Il mare grigio", italian[1], "Il porto all'alba."), set.map { it.layout.text.toString() })
        assertTrue(set[0].size <= 18f && set[0].size >= PageOverlay.smallest(18f))
        assertEquals(1, set[0].layout.lineCount)
        assertEquals(Layout.Alignment.ALIGN_CENTER, set[0].layout.getParagraphAlignment(0))
        assertTrue(set[1].size < 10f && set[1].size >= PageOverlay.smallest(10f))
        assertTrue(set[1].layout.paint.typeface.isBold.not())
        assertTrue(set[2].layout.paint.typeface.isItalic)
        // the page's number stays as it is
        assertTrue(set.none { it.y0 > 360f })
        shot("translate_over_book", before, after)
    }

    @Test
    fun aComicsBalloonIsLetteredInCapitals() {
        val (p, italian) = comicPage()
        val before = p.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val over = over(p.page(), italian, serif = false)
        // the lettering went to the translator in sentence case
        assertEquals("Wait! The boat is still out there. We have to go back!", over.blocks.single().block.source)
        val (after, set) = drawn(p, over)
        check(before, after, set, 0xFFFFFFFF.toInt(), 0xFF111111.toInt())
        val b = set.single()
        assertEquals("ASPETTA! LA BARCA È ANCORA LÀ FUORI. DOBBIAMO TORNARE INDIETRO!", b.layout.text.toString())
        assertEquals(Layout.Alignment.ALIGN_CENTER, b.layout.getParagraphAlignment(0))
        assertTrue(b.layout.paint.typeface.isBold)
        shot("translate_over_comic", before, after)
    }

    @Test
    fun aNightPageKeepsItsColours() {
        val navy = 0xFF1B2433.toInt()
        val light = 0xFFD8D2C4.toInt()
        val (p, italian) = bookPage(navy, light)
        val before = p.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val (after, set) = drawn(p, over(p.page(), italian, serif = true))
        check(before, after, set, navy, light)
    }

    private fun shot(name: String, before: Bitmap, after: Bitmap) {
        compose.setContent {
            BooklarkTheme {
                Column(Modifier.fillMaxSize().background(Color(0xFF3A3A3A)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, bmp) in listOf("Original" to before, "Italian" to after)) Column(Modifier.weight(1f)) {
                            Text(label, color = Color.White, modifier = Modifier.padding(bottom = 4.dp))
                            Image(bmp.asImageBitmap(), label, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test
    fun theChipOverAPageSaysWhatItWaitsFor() {
        var tapped = false
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3)).padding(top = 40.dp, start = 16.dp, end = 16.dp), contentAlignment = Alignment.TopCenter) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        PageChip("Translating this page…", working = true, onClick = null)
                        PageChip("Translating it needs English → Italian (36 MB): tap to download", working = false, onClick = { tapped = true })
                        PageChip("This page is a picture of text: tap to have it read", working = false, onClick = {})
                        PageChip("Downloading the translation: 12 MB of 36 MB", working = true, onClick = null)
                    }
                }
            }
        }
        compose.onNodeWithText("tap to download", substring = true).performClick()
        assertTrue(tapped)
        compose.onRoot().captureRoboImage("build/shots/translate_page_chips.png")
    }

    @Test
    fun theDialogSaysThePagesAreDrawnOver() {
        val catalog = TranslationCatalog.BUILT_IN
        val enIt = catalog.pack(catalog.model("en", "it")!!)
        var shown: Translator.Layout? = null
        compose.setContent {
            BooklarkTheme {
                TranslateDialog(
                    TranslateState("en", listOf("it", "de"), "it", null, listOf(enIt), wifiOnly = true, job = null, overPages = true, flowing = true),
                    onTarget = {}, onShow = { shown = it }, onStop = {}, onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Its pages in Italian, the translation drawn over them").assertExists()
        compose.onNodeWithText("Each paragraph with its translation under it, as flowing text").assertExists()
        compose.onRoot().captureRoboImage("build/shots/translate_dialog_pages.png")
        compose.onNodeWithText("Translated").performClick()
        assertEquals(Translator.Layout.TRANSLATED, shown)
    }

    @Test
    fun aComicHasNoSideBySide() {
        compose.setContent {
            BooklarkTheme {
                TranslateDialog(
                    TranslateState(null, listOf("it"), "it", null, emptyList(), wifiOnly = true, job = null, overPages = true, flowing = false),
                    onTarget = {}, onShow = {}, onStop = {}, onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Side by side").assertDoesNotExist()
        compose.onNodeWithText("Translated").assertExists()
        compose.onNodeWithText("Original").assertExists()
    }
}
