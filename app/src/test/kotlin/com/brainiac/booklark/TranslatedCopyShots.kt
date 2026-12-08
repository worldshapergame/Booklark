package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.scan.ScannedPdf
import com.brainiac.booklark.core.scan.ScannedWord
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowLine
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.FlowSpan
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.CopyWorker
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.translation.PrintedCopy
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.reader.OverPage
import com.brainiac.booklark.ui.reader.TranslateDialog
import com.brainiac.booklark.ui.reader.TranslateState
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Translated copies: a page of a PDF copy made from a page painted here (its picture with the translation drawn over
 * it, and the translation's words as its text, in reading order and where they are drawn), read back by poppler's
 * pdftotext when BOOKLARK_PDFTOTEXT names it; and the Translate dialog's Save a copy, in each of its states.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class TranslatedCopyShots {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val brown = 0xFF2B1D10.toInt()
    private val cream = 0xFFF4ECD8.toInt()

    /** A book's page, 300×400 points painted [k] pixels a point: a heading, a paragraph, a picture with its caption and the page's number. */
    private fun bookPage(k: Float): Pair<Bitmap, FlowPage> {
        val bitmap = Bitmap.createBitmap((300 * k).toInt(), (400 * k).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(cream) }
        val canvas = Canvas(bitmap)
        val blocks = ArrayList<FlowBlock>()
        fun lines(text: List<String>, x: Float, baseline: Float, size: Float, leading: Float, face: Typeface, centre: Boolean = false) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brown; textSize = size * k; typeface = face }
            blocks += FlowBlock.Text(text.mapIndexed { i, t ->
                val width = paint.measureText(t) / k
                val x0 = if (centre) x - width / 2 else x
                val base = baseline + i * leading
                canvas.drawText(t, x0 * k, base * k, paint)
                FlowLine(listOf(FlowSpan(t, size, base, bold = face.isBold, italic = face.isItalic, serif = true)), x0, base - size * 0.9f, x0 + width, base + size * 0.25f)
            })
        }
        val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        lines(listOf("The Grey Sea"), 150f, 60f, 18f, 22f, Typeface.create(Typeface.SERIF, Typeface.BOLD), centre = true)
        lines(
            listOf(
                "The old fisherman walked slowly to the",
                "harbour, where his boat lay on the grey",
                "water of the morning. He had sailed these",
                "waters for forty years, and he knew every",
                "rock and every current of the bay.",
            ),
            40f, 100f, 10f, 13f, serif,
        )
        canvas.drawRect(RectF(40f * k, 180f * k, 260f * k, 300f * k), Paint().apply { color = 0xFF7A8C99.toInt() })
        lines(listOf("The harbour at dawn."), 150f, 318f, 9f, 11f, Typeface.create(Typeface.SERIF, Typeface.ITALIC), centre = true)
        lines(listOf("17"), 150f, 380f, 9f, 11f, serif, centre = true)
        return bitmap to FlowPage(0, 300f, 400f, blocks)
    }

    private val italian = listOf(
        "Il mare grigio",
        "Il vecchio pescatore camminava lentamente verso il porto, dove la sua barca giaceva sull'acqua grigia del mattino. " +
            "Aveva navigato in queste acque per quarant'anni e conosceva ogni scoglio e ogni corrente della baia.",
        "Il porto all'alba.",
    )

    private fun over(flow: FlowPage): OverPage {
        val blocks = PageOverlay.blocks(flow)
        assertEquals("the page's number is left as it is", italian.size, blocks.size)
        return OverPage(blocks.zip(italian).map { (b, t) -> PageTranslations.Over(b, t) }, "it", serif = true)
    }

    private fun ScannedWord.inside(w: Int, h: Int) = listOf(tl, tr, br, bl).all { it.x >= -1 && it.y >= -1 && it.x <= w + 1 && it.y <= h + 1 }

    @Test
    fun aPageOfTheCopyIsItsPictureWithTheTranslationAsItsText() {
        val box = PageBox(0f, 0f, 300f, 400f)
        val k = PrintedCopy.scale(box)
        assertEquals("about 150 dots an inch", 150f / 72f, k, 0.001f)
        val (picture, flow) = bookPage(k)
        val before = picture.copy(Bitmap.Config.ARGB_8888, false)
        val page = PrintedCopy.page(picture, box, over(flow), flow)
        assertEquals(300f, page.widthPt)
        assertEquals(400f, page.heightPt)
        val jpeg = BitmapFactory.decodeByteArray(page.jpeg, 0, page.jpeg.size)
        assertEquals(picture.width, jpeg.width)
        assertEquals(picture.height, jpeg.height)

        // the words in reading order: the translations where their paragraphs were, the page's number as it is
        val text = page.words.joinToString(" ") { it.text }
        assertTrue(text, text.startsWith("Il mare grigio Il vecchio pescatore camminava"))
        assertTrue(text, text.contains("corrente della baia. Il porto all'alba. 17"))
        assertTrue(text, text.endsWith("17"))
        assertFalse(text, text.contains("fisherman"))
        for (word in page.words) assertTrue("${word.text} is off the page", word.inside(picture.width, picture.height))
        // each word where it is drawn: the heading's across the middle at the top, the number's at the foot
        val heading = page.words.take(3)
        assertTrue(heading.first().tl.x > 60 * k && heading.last().tr.x < 240 * k)
        assertTrue(heading.all { it.tl.y > 36 * k && it.bl.y < 70 * k })
        val number = page.words.last()
        assertTrue(number.tl.x > 140 * k && number.tr.x < 160 * k && number.tl.y > 370 * k && number.bl.y < 384 * k)
        // the lines of a paragraph go down the page, and each line's words left to right
        val paragraph = page.words.drop(3).takeWhile { it.text != "Il" || it === page.words[3] }
        assertTrue(paragraph.zipWithNext().all { (a, b) -> b.tl.y > a.tl.y + 1 || (b.tl.x > a.tl.x && kotlin.math.abs(b.tl.y - a.tl.y) < 1) })
        assertTrue("the paragraph's words are within its box", paragraph.all { it.tl.x >= 39 * k && it.tr.x <= 262 * k && it.tl.y >= 88 * k && it.bl.y <= 170 * k })

        // the picture changed only where the translation is drawn: the picture between them is as it was
        assertEquals(before.getPixel((150 * k).toInt(), (240 * k).toInt()), picture.getPixel((150 * k).toInt(), (240 * k).toInt()))
        assertTrue("the heading is drawn over", (0 until picture.width).any { x -> picture.getPixel(x, (55 * k).toInt()) != before.getPixel(x, (55 * k).toInt()) })

        // the PDF, as another reader finds its text
        val file = tmp.newFile("copy.pdf")
        file.outputStream().use { out -> ScannedPdf(out, title = "The Grey Sea (Italian)", language = "it").use { it.add(page) } }
        shot("translated_copy_page", before, picture)
        val pdftotext = System.getenv("BOOKLARK_PDFTOTEXT").orEmpty()
        assumeTrue("BOOKLARK_PDFTOTEXT isn't set", pdftotext.isNotEmpty() && File(pdftotext).canExecute())
        val p = ProcessBuilder(pdftotext, "-enc", "UTF-8", file.path, "-").redirectErrorStream(true).start()
        val read = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        assertEquals(read, 0, p.exitValue())
        val words = read.split(Regex("\\s+")).filter { it.isNotEmpty() }
        // (a word broken over a line's end, with its hyphen, is read whole)
        assertEquals(text.replace(Regex("(?<=\\p{L})- (?=\\p{L})"), "").split(' '), words)
    }

    @Test
    fun aWordBrokenOverALinesEndIsHyphenatedInScriptsWithSpaces() {
        assertTrue(PrintedCopy.brokenAt("transla" + "tion", 7))
        assertFalse(PrintedCopy.brokenAt("the word", 4))
        assertFalse(PrintedCopy.brokenAt("word next", 5))
        assertFalse("between Chinese characters", PrintedCopy.brokenAt("中文字幕", 2))
        assertFalse("between Japanese kana", PrintedCopy.brokenAt("ひらがな", 2))
        assertFalse("after a number", PrintedCopy.brokenAt("1999年", 4))
        assertTrue("Cyrillic", PrintedCopy.brokenAt("перевод", 3))
    }

    @Test
    fun aCopyIsCalledWhatItIs() {
        assertEquals("The Grey Sea (Italian)", CopyWorker.copyTitle("The Grey Sea", "it", Translator.Layout.TRANSLATED))
        assertEquals("The Grey Sea (German, side by side)", CopyWorker.copyTitle("The Grey Sea", "de", Translator.Layout.SIDE_BY_SIDE))
        assertEquals("42% of its pages done", CopyWorker.phaseText(Translations.Phase.TRANSLATING, 0.42f, pages = true))
        assertEquals("42% translated", CopyWorker.phaseText(Translations.Phase.TRANSLATING, 0.42f, pages = false))
    }

    private fun dialog(format: String, copy: Translations.Copy?, layout: Translator.Layout = Translator.Layout.TRANSLATED, onSave: () -> Unit = {}, onStop: () -> Unit = {}) {
        compose.setContent {
            BooklarkTheme {
                TranslateDialog(
                    TranslateState(
                        "en", listOf("it", "de"), "it", Translations.Choice("it", layout), emptyList(), wifiOnly = true, job = null,
                        overPages = format == "PDF", flowing = true, copyFormat = format, copyPlace = "Downloads", copy = copy,
                    ),
                    onTarget = {}, onShow = {}, onStop = {}, onDismiss = {}, onSaveCopy = onSave, onStopCopy = onStop,
                )
            }
        }
    }

    @Test
    fun theDialogOffersACopyOfTheBookAsItIsShown() {
        var saved = false
        dialog("EPUB", null, onSave = { saved = true })
        compose.onNodeWithText("Save a copy").assertExists()
        compose.onNodeWithText("An EPUB of the book in Italian, saved in Downloads and put in your library").assertExists()
        compose.onRoot().captureRoboImage("build/shots/translate_copy_offer.png")
        compose.onNodeWithText("Save").performClick()
        assertTrue(saved)
    }

    @Test
    fun theDialogSaysHowTheCopyIsGoing() {
        var stopped = false
        dialog("PDF", Translations.Copy(1, "it", "PDF", Translations.Phase.TRANSLATING, 0.42f), onStop = { stopped = true })
        compose.onNodeWithText("A PDF of its pages with the translation drawn over them, saved in Downloads and put in your library").assertExists()
        compose.onNodeWithText("42% of its pages done").assertExists()
        compose.onNodeWithText("Save").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/shots/translate_copy_making.png")
        compose.onNodeWithText("Stop").performClick()
        assertTrue(stopped)
    }

    @Test
    fun theDialogSaysWhereTheCopyWent() {
        dialog(
            "EPUB", Translations.Copy(1, "it", "EPUB", Translations.Phase.DONE, 1f, name = "The Grey Sea (Italian, side by side).epub", place = "Downloads"),
            layout = Translator.Layout.SIDE_BY_SIDE,
        )
        compose.onNodeWithText("An EPUB of the book in Italian, side by side, saved in Downloads and put in your library").assertExists()
        compose.onNodeWithText("Saved as “The Grey Sea (Italian, side by side).epub” in Downloads, and put in your library.").assertExists()
        compose.onRoot().captureRoboImage("build/shots/translate_copy_made.png")
    }

    @Test
    fun theDialogSaysWhyACopyWasntMade() {
        dialog("EPUB", Translations.Copy(1, "it", "EPUB", Translations.Phase.FAILED, problem = "The translation models couldn't be downloaded"))
        compose.onNodeWithText("The translation models couldn't be downloaded").assertExists()
        compose.onNodeWithText("Save").assertExists()
    }

    @Test
    fun aCopyIsOnlyOfferedForTheLanguageShown() {
        compose.setContent {
            BooklarkTheme {
                TranslateDialog(
                    TranslateState(
                        "en", listOf("it", "de"), "de", Translations.Choice("it", Translator.Layout.TRANSLATED), emptyList(), wifiOnly = true, job = null,
                        copyFormat = "EPUB",
                    ),
                    onTarget = {}, onShow = {}, onStop = {}, onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Save a copy").assertDoesNotExist()
    }

    private fun shot(name: String, before: Bitmap, after: Bitmap) {
        compose.setContent {
            BooklarkTheme {
                Column(Modifier.fillMaxSize().background(Color(0xFF3A3A3A)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, bmp) in listOf("The book's page" to before, "The PDF copy's page" to after)) Column(Modifier.weight(1f)) {
                            Text(label, color = Color.White, modifier = Modifier.padding(bottom = 4.dp))
                            Image(bmp.asImageBitmap(), label, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }
}
