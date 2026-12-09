package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.brainiac.booklark.audiobook.Audiobook
import com.brainiac.booklark.audiobook.AudiobookJob
import com.brainiac.booklark.audiobook.AudiobookMaker
import com.brainiac.booklark.audiobook.Audiobooks
import com.brainiac.booklark.audiobook.Cards
import com.brainiac.booklark.audiobook.Yuv
import com.brainiac.booklark.core.audiobook.Chapter
import com.brainiac.booklark.core.audiobook.Part
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.audiobook.AudiobooksScreen
import com.brainiac.booklark.ui.audiobook.BookToMake
import com.brainiac.booklark.ui.audiobook.MakeAudiobookSheet
import com.brainiac.booklark.ui.audiobook.PlaceDialog
import com.brainiac.booklark.ui.audiobook.Translating
import com.brainiac.booklark.ui.audiobook.YouTubeDialog
import com.brainiac.booklark.ui.audiobook.partName
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

/** Making an audiobook: the dialog, the list of those made and being made, YouTube's sheet, and a video's card. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class AudiobookShots {
    @get:Rule val compose = createComposeRule()

    private val chapters = listOf(
        Part("Prologue", 0, 0), Part("The Orchard", 3, 0), Part("The River", 19, 0), Part("The Lantern", 40, 0), Part("Epilogue", 61, 0),
    )
    private val found = Result.success(BookToMake(chapters, 64, "Supertonic Female 1", 1.2f, { a, b -> chapters[a].page until (chapters.getOrNull(b + 1)?.page ?: 64) }))

    private val made = listOf(
        Audiobook(
            "The-Orchard-Book-1765100000.mp4", 1, "The Orchard Book", "Ada Lane", null, video = true, durationMs = 3 * 3_600_000L + 12 * 60_000L,
            chapters = listOf(Chapter(0, "Prologue"), Chapter(400_000, "The Orchard"), Chapter(4_000_000, "The River"), Chapter(8_000_000, "The Lantern")),
            voice = "Supertonic Female 1", credit = "Voice: Supertonic 3 by Supertone Inc., under the OpenRAIL-M licence.",
            language = "en", made = 2, size = 168_000_000, uri = "content://media/external_primary/downloads/41", place = "Downloads",
        ),
        Audiobook(
            "Notes-1765000000.m4b", 2, "Notes from the Garden", null, "The River to The Lantern", video = false, durationMs = 41 * 60_000L,
            chapters = listOf(Chapter(0, "The River"), Chapter(1_200_000, "The Lantern")), voice = "Piper Paola", credit = null,
            language = "it", made = 1, size = 29_500_000,
        ),
    )
    private val jobs = listOf(
        AudiobookJob(UUID(0, 1), "The Orchard Book", true, AudiobookJob.State.MAKING, 0.37f, 4_210_000, "The River"),
        AudiobookJob(UUID(0, 2), "Notes from the Garden: Prologue", false, AudiobookJob.State.WAITING),
        AudiobookJob(UUID(0, 3), "A Long Book", false, AudiobookJob.State.FAILED, message = "Not enough space: making an audiobook needs at least 200 MB free"),
    )

    @Test fun makeDialog() {
        var made: Triple<Boolean, Int?, Int?>? = null
        var changing = false
        compose.setContent {
            BooklarkTheme { MakeAudiobookSheet("The Orchard Book", found, {}, "Downloads", { changing = true }) { v, a, b, _ -> made = Triple(v, a, b) } }
        }
        compose.onNodeWithText("Saved to Downloads").assertExists()
        compose.onNodeWithText("Change").performClick()
        assertTrue("the place can be changed", changing)
        compose.onNodeWithText("Video").performClick()
        compose.onNodeWithText("Some chapters").performClick()
        compose.onNodeWithText("To: Prologue").performClick()
        compose.onNodeWithText("The River").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/audiobook_make.png")
        compose.onNodeWithText("Make").performClick()
        assertEquals(Triple(true, 0, 2), made)
    }

    @Test fun makeDialogWhileLooking() {
        compose.setContent { BooklarkTheme { MakeAudiobookSheet("The Orchard Book", null, {}, "Downloads", {}) { _, _, _, _ -> } } }
        compose.onNodeWithText("Looking through the book").assertExists()
        captureScreenRoboImage("build/shots/audiobook_make_looking.png")
    }

    @Test fun theWholeBookByDefault() {
        var made: Triple<Boolean, Int?, Int?>? = null
        var heard: Translations.Choice? = Translations.Choice("xx", Translator.Layout.TRANSLATED)
        compose.setContent { BooklarkTheme { MakeAudiobookSheet("The Orchard Book", found, {}, "Downloads", {}) { v, a, b, t -> made = Triple(v, a, b); heard = t } } }
        compose.onNodeWithText("Language").assertDoesNotExist()
        compose.onNodeWithText("Make").performClick()
        assertEquals(Triple(false, null, null), made)
        assertEquals("a book that can't be translated is heard as written", null, heard)
    }

    private fun translatable(reading: Translations.Choice?) = Result.success(
        BookToMake(
            chapters, 64, "Supertonic Female 1", 1.2f, { a, b -> chapters[a].page until (chapters.getOrNull(b + 1)?.page ?: 64) },
            Translating("en", listOf("es", "fr", "it"), "es", reading) { if (it == "fr") null else "Piper ${if (it == "es") "Carlota" else "Paola"}" },
        ),
    )

    @Test fun heardInTheLanguageItIsReadIn() {
        var heard: Translations.Choice? = null
        compose.setContent {
            BooklarkTheme {
                MakeAudiobookSheet("The Orchard Book", translatable(Translations.Choice("es", Translator.Layout.TRANSLATED)), {}, "Downloads", {}) { _, _, _, t -> heard = t }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Into: Spanish").assertExists()
        compose.onNodeWithText("Piper Carlota, at 1.2×", substring = true).assertExists()
        captureScreenRoboImage("build/shots/audiobook_make_translated.png")
        compose.onNodeWithText("Make").performClick()
        assertEquals("as the book is read now", Translations.Choice("es", Translator.Layout.TRANSLATED), heard)
    }

    @Test fun heardInBothLanguages() {
        var heard: Translations.Choice? = null
        compose.setContent {
            BooklarkTheme {
                MakeAudiobookSheet("The Orchard Book", translatable(Translations.Choice("it", Translator.Layout.SIDE_BY_SIDE)), {}, "Downloads", {}) { _, _, _, t -> heard = t }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Each paragraph in English, then in Italian").assertExists()
        compose.onNodeWithText("Supertonic Female 1 and Piper Paola", substring = true).assertExists()
        compose.onNodeWithText("Into: Italian").performClick()
        compose.onNodeWithText("French").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Make").assertIsNotEnabled()
        compose.onNodeWithText("Into: French").performClick()
        compose.onNodeWithText("Spanish").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/audiobook_make_both.png")
        compose.onNodeWithText("Make").performClick()
        assertEquals(Translations.Choice("es", Translator.Layout.SIDE_BY_SIDE), heard)
    }

    @Test fun heardAsWrittenWhenChosen() {
        var heard: Translations.Choice? = Translations.Choice("xx", Translator.Layout.TRANSLATED)
        compose.setContent {
            BooklarkTheme {
                MakeAudiobookSheet("The Orchard Book", translatable(Translations.Choice("es", Translator.Layout.TRANSLATED)), {}, "Downloads", {}) { _, _, _, t -> heard = t }
            }
        }
        compose.onNodeWithText("As written").performClick()
        compose.onNodeWithText("Into: Spanish").assertDoesNotExist()
        compose.onNodeWithText("Make").performClick()
        assertEquals(null, heard)
    }

    @Test fun audiobooksList() {
        var stopped: UUID? = null
        var uploaded: Audiobook? = null
        compose.setContent {
            BooklarkTheme {
                AudiobooksScreen(made, jobs, {}, place = "Downloads", onChangePlace = {}, onStop = { stopped = it }, onDismiss = {},
                    onPlay = {}, onShare = {}, onSave = {}, onUpload = { uploaded = it }, onDelete = {})
            }
        }
        compose.onRoot().captureRoboImage("build/shots/audiobooks.png")
        compose.onNodeWithText("Upload to YouTube").performClick()
        assertEquals(made[0], uploaded)
        compose.onNodeWithText("Making the video of The Orchard Book").assertExists()
        compose.onNodeWithText("Waiting to make the audiobook of Notes from the Garden: Prologue").assertExists()
        compose.onNodeWithText("The audiobook of A Long Book wasn't made").assertExists()
        compose.onNodeWithText("Saved to Downloads").assertExists()
        compose.onNodeWithText("In Downloads").assertExists()
        // one made before audiobooks were saved elsewhere
        compose.onNodeWithText("Kept in Booklark").assertExists()
    }

    @Test fun whereTheyAreSaved() {
        var chosen = ""
        compose.setContent {
            BooklarkTheme { PlaceDialog(downloads = false, folder = "Audiobooks", onDownloads = { chosen = "downloads" }, onFolder = { chosen = "folder" }, onDismiss = {}) }
        }
        compose.onNodeWithText("Audiobooks").assertExists()
        captureScreenRoboImage("build/shots/audiobooks_place.png")
        compose.onNodeWithText("Downloads").performClick()
        assertEquals("downloads", chosen)
        compose.onNodeWithText("Tap to choose another").performClick()
        assertEquals("folder", chosen)
    }

    @Test fun noAudiobooksYet() {
        compose.setContent { BooklarkTheme { AudiobooksScreen(emptyList(), emptyList(), {}, "Audiobooks", {}, {}, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithText("Saved to Audiobooks").assertExists()
        compose.onNodeWithText("No audiobooks yet").assertExists()
        compose.onRoot().captureRoboImage("build/shots/audiobooks_empty.png")
    }

    @Test fun youTubeSheet() {
        var copied: Pair<String, String>? = null
        compose.setContent { BooklarkTheme { YouTubeDialog(made[0], { l, t -> copied = l to t }, {}, {}) } }
        captureScreenRoboImage("build/shots/audiobook_youtube.png")
        compose.onNodeWithContentDescription("Copy the description").performClick()
        val (label, text) = copied!!
        assertEquals("Description", label)
        assertTrue(text, text.startsWith("The Orchard Book, by Ada Lane.\n\nRead aloud by a machine voice (Supertonic Female 1)"))
        assertTrue(text, "0:00 Prologue\n6:40 The Orchard\n1:06:40 The River\n2:13:20 The Lantern" in text)
        assertEquals("The Orchard Book, by Ada Lane (audiobook)", made[0].sharedTitle)
    }

    @Test fun aVideosCard() {
        val cover = Cards.madeCover("The Orchard Book", "Ada Lane", 400, 600)
        val card = Cards.card(cover, "The Orchard Book", "Ada Lane", "Chapter Two: The River and the Long Road Home", "Supertonic Female 1")
        assertEquals(Cards.WIDTH, card.width)
        assertEquals(Cards.HEIGHT, card.height)
        File("build/shots").mkdirs()
        File("build/shots/audiobook_card.png").outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // the words are drawn: the right half isn't all background
        val px = IntArray(Cards.WIDTH * Cards.HEIGHT).also { card.getPixels(it, 0, Cards.WIDTH, 0, 0, Cards.WIDTH, Cards.HEIGHT) }
        val bright = (0 until Cards.HEIGHT).sumOf { y -> (Cards.WIDTH / 2 until Cards.WIDTH).count { x -> Color.red(px[y * Cards.WIDTH + x]) > 200 } }
        assertTrue("$bright bright pixels", bright > 2000)
    }

    @Test fun aVideosPageWithTheSentenceMarked() {
        // a page as MuPDF draws it, as large as a video's page is
        val w = 620
        val h = Cards.PAGE_HEIGHT
        val page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(page)
        c.drawColor(Color.WHITE)
        val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 27f; typeface = android.graphics.Typeface.SERIF }
        val lines = listOf(
            "The orchard kept its silence the way an", "old house keeps the warmth of a fire long", "after the last log has burned down. Maren",
            "walked between the rows with her hands", "in her coat, counting the trees she had", "planted with her father.",
        )
        val lineH = 44f
        for (k in 0 until 20) c.drawText(lines[k % lines.size], 40f, 90f + k * lineH, ink)
        // the second sentence: the end of the third line, and the three after it, as the letters' boxes give it
        fun line(k: Int, from: String = "", to: String = lines[k]) = android.graphics.RectF(
            40f + ink.measureText(from), 90f + k * lineH - 24f, 40f + ink.measureText(to), 90f + k * lineH + 8f,
        )
        val marks = listOf(line(2, from = "after the last log has burned down. "), line(3), line(4), line(5, to = "planted with her father."))
        val frame = Cards.page(
            page, marks, "The Orchard Book", "Chapter Two: The Long Field",
            "Maren walked between the rows with her hands in her coat, counting the trees she had planted with her father.",
            note = false, where = "Page 12 of 320", through = 12 / 320f, voice = "Supertonic Female 1",
        )
        assertEquals(Cards.WIDTH, frame.width)
        assertEquals(Cards.HEIGHT, frame.height)
        File("build/shots").mkdirs()
        File("build/shots/audiobook_page.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // the page is drawn at the picture's full height: where it lands, and how much larger
        val fit = minOf(Cards.PAGE_WIDTH / w.toFloat(), Cards.PAGE_HEIGHT / h.toFloat())
        val top = (Cards.HEIGHT - h * fit) / 2
        fun at(x: Float, y: Float) = frame.getPixel((56 + x * fit).toInt(), (top + y * fit).toInt())
        // the paper under the marked sentence goes yellow; the paper around it stays white
        // (below the letters at the end of a marked line, and past the words of one not marked)
        val marked = at(marks[2].right - 2f, 90f + 4 * lineH + 6f)
        assertTrue(Integer.toHexString(marked), Color.red(marked) > 230 && Color.blue(marked) < 160)
        val plain = at(600f, 90f + 7 * lineH + 2f)
        assertTrue(Integer.toHexString(plain), Color.blue(plain) > 240)
        // the words beside the page are drawn
        val px = IntArray(Cards.WIDTH * Cards.HEIGHT).also { frame.getPixels(it, 0, Cards.WIDTH, 0, 0, Cards.WIDTH, Cards.HEIGHT) }
        val right = (56 + (w * fit).toInt() + 80)
        val bright = (0 until Cards.HEIGHT).sumOf { y -> (right until Cards.WIDTH).count { x -> Color.red(px[y * Cards.WIDTH + x]) > 200 } }
        assertTrue("$bright bright pixels", bright > 5000)
        // and a note is said to be one
        val note = Cards.page(page, emptyList(), "The Orchard Book", null, "The lane is gone now; a road runs where it was.", note = true, "Page 14 of 320", 14 / 320f, "Supertonic Female 1")
        File("build/shots/audiobook_page_note.png").outputStream().use { note.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun coloursAsVideoTakesThem() {
        fun solid(c: Int) = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(c) }
        // BT.709 in its limited range, to within one step (the sums are done in whole numbers)
        fun check(c: Int, y: Int, u: Int, v: Int) {
            val p = Yuv.of(solid(c))
            val got = listOf(p.y[0], p.u[0], p.v[0]).map { it.toInt() and 0xFF }
            for ((g, want) in got.zip(listOf(y, u, v))) assertTrue("$got for ${Integer.toHexString(c)}", kotlin.math.abs(g - want) <= 1)
        }
        check(Color.WHITE, 235, 128, 128)
        check(Color.BLACK, 16, 128, 128)
        check(Color.RED, 63, 102, 240)
        check(Color.GREEN, 173, 42, 26)
        check(Color.BLUE, 32, 240, 118)
    }

    @Test fun namesAndFiles() {
        assertEquals("Supertonic Female 1", AudiobookMaker.voiceName(Voice("supertonic", "en/F1", "Female 1 (Supertonic)", "en")))
        assertEquals("Piper Paola", AudiobookMaker.voiceName(Voice("piper", "it_IT-paola-medium", "Paola (Piper)", "it")))
        assertEquals("Ava", AudiobookMaker.voiceName(Voice("system", "ava", "Ava", "en")))
        assertEquals("The-Orchard-Book-Chapter-2-1765100000.m4b", Audiobooks.fileName("The Orchard Book: Chapter 2", false, 1_765_100_000_000))
        assertEquals("L-été-1765100000.mp4", Audiobooks.fileName("L'été…", true, 1_765_100_000_000))
        assertEquals("The Orchard", partName(chapters, 1, 1))
        assertEquals("The Orchard to The Lantern", partName(chapters, 1, 3))
        val back = Audiobook.fromJson(made[1].toJson())
        assertEquals(made[1], back)
        assertFalse(made[1].video)
        assertEquals("audio/mp4", made[1].mime)
    }
}
