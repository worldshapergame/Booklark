package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import com.brainiac.booklark.core.scan.ScanPhoto
import com.brainiac.booklark.core.scan.ScanSession
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.scan.ScanWorker
import com.brainiac.booklark.scan.Scans
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.scan.CameraScreen
import com.brainiac.booklark.ui.scan.CameraView
import com.brainiac.booklark.ui.scan.CornersEditor
import com.brainiac.booklark.ui.scan.LocalPictures
import com.brainiac.booklark.ui.scan.MakeBookFields
import com.brainiac.booklark.ui.scan.NoCamera
import com.brainiac.booklark.ui.scan.PageEditor
import com.brainiac.booklark.ui.scan.Pictures
import com.brainiac.booklark.ui.scan.ReviewScreen
import com.brainiac.booklark.ui.scan.ScanBanner
import com.brainiac.booklark.ui.scan.cameraHint
import com.brainiac.booklark.ui.scan.tiles
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.vision.AutoShutter
import com.brainiac.booklark.vision.OcrPacks
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Scanning a book: the camera screen as a page is looked for, held still and taken; the pages looked over; one page
 * changed and its corners set; the book made; and the library's banner while it is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class ScanShots {
    @get:Rule val compose = createComposeRule()

    private val dir = File("build/scan-shots")

    /** A page of a book: a heading and lines of text, or a picture of a spread's left half. */
    private fun page(n: Int, w: Int = 600, h: Int = 840): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(android.graphics.Color.rgb(250, 249, 245))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(30, 30, 30); typeface = Typeface.SERIF }
        if (n == 1) {
            ink.textSize = 46f
            c.drawText("Field Notes", 120f, 220f, ink)
            ink.textSize = 26f
            c.drawText("on the Birds of the Valley", 125f, 270f, ink)
        } else {
            ink.textSize = 18f
            c.drawText("${n - 1}", w / 2f - 6, h - 40f, ink)
            val words = "the lark rose over the wet field and sang as it climbed into the light above the hedges".split(" ")
            var y = 80f
            var k = n
            while (y < h - 90) {
                val line = (0 until 9).joinToString(" ") { words[(k + it * 3) % words.size] }
                c.drawText(line, 50f, y, ink)
                y += 28f
                k += 5
            }
        }
        return b
    }

    /** A photo of a page lying on a wooden desk, a little turned and tilted, its corners at [corners]. */
    private fun photo(w: Int = 900, h: Int = 1200, corners: FloatArray = floatArrayOf(170f, 210f, 760f, 170f, 800f, 1010f, 130f, 1040f)): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(android.graphics.Color.rgb(122, 82, 52))
        val grain = Paint().apply { color = android.graphics.Color.rgb(104, 68, 42); strokeWidth = 3f }
        for (y in 0 until h step 23) c.drawLine(0f, y.toFloat(), w.toFloat(), y + 40f, grain)
        val paper = Path().apply { moveTo(corners[0], corners[1]); for (i in 1 until 4) lineTo(corners[i * 2], corners[i * 2 + 1]); close() }
        c.drawPath(paper, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(240, 236, 226) })
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(70, 66, 60); strokeWidth = 5f }
        for (i in 1 until 24) {
            val t = i / 25f
            fun lerp(a: Int, b2: Int) = corners[a] + (corners[b2] - corners[a]) * t
            val x0 = lerp(0, 6); val y0 = lerp(1, 7); val x1 = lerp(2, 4); val y1 = lerp(3, 5)
            c.drawLine(x0 + (x1 - x0) * 0.1f, y0 + (y1 - y0) * 0.1f, x0 + (x1 - x0) * (0.85f - (i % 4) * 0.1f), y0 + (y1 - y0) * (0.85f - (i % 4) * 0.1f), ink)
        }
        return b
    }

    private val pictures = HashMap<String, ImageBitmap>()
    private val fake = Pictures { file, _ ->
        pictures.getOrPut(file.name) {
            val n = file.name.substringBefore('.').toIntOrNull() ?: 0
            val i = file.name.split('.').getOrNull(2)?.toIntOrNull() ?: 0
            (if (file.name.startsWith("photo")) photo() else page(if (n == 1) 1 else n * 2 + i)).asImageBitmap()
        }
    }

    /** A scan of seven photos: the title page, a spread made into two pages, three pages, and one still being made. */
    private fun session(): ScanSession {
        var s = ScanSession(language = "en")
        for (i in 1..7) s = s.added("photo-$i.jpg")
        for (i in 1..6) s = s.made(i, 0, if (i == 2) 2 else 1, null, bent = i == 4)
        return s
    }

    private fun camera(stage: AutoShutter.Stage, steady: Float, auto: Boolean, count: Int, name: String) {
        var shutters = 0
        compose.setContent {
            BooklarkTheme {
                CompositionLocalProvider(LocalPictures provides fake) {
                    var size by remember { mutableStateOf(IntSize.Zero) }
                    val corners = floatArrayOf(230f, 560f, 870f, 500f, 930f, 1620f, 160f, 1680f)
                    val photo = remember { photo(1080, 2400, corners).asImageBitmap() }
                    // the photo shown as the camera would, filling the screen
                    val outline = if (size == IntSize.Zero) null else {
                        val k = maxOf(size.width / 1080f, size.height / 2400f)
                        val ox = (size.width - 1080 * k) / 2
                        val oy = (size.height - 2400 * k) / 2
                        (0 until 4).map { Offset(ox + corners[it * 2] * k, oy + corners[it * 2 + 1] * k) }
                    }
                    CameraScreen(
                        preview = {
                            androidx.compose.foundation.Image(
                                photo, null, Modifier.fillMaxSize().onSizeChanged { size = it },
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            )
                        },
                        view = CameraView(outline, stage, steady),
                        auto = auto, torch = false, last = if (count > 0) File(dir, "3.0.0.jpg") else null, count = count,
                        taking = false, flash = 0,
                        onAuto = {}, onTorch = {}, onShutter = { shutters++ }, onPages = {}, onClose = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/$name.png")
        compose.onNodeWithContentDescription("Take the page").performClick()
        assertEquals(1, shutters)
    }

    @Test fun lookingForAPage() {
        camera(AutoShutter.Stage.LOOKING, 0f, auto = true, count = 0, name = "scan_camera_looking")
        compose.onNodeWithText("Looking for a page").assertExists()
    }

    @Test fun holdingAPageStill() {
        camera(AutoShutter.Stage.HOLD_STILL, 0.6f, auto = true, count = 4, name = "scan_camera_hold_still")
        compose.onNodeWithText("Hold still").assertExists()
        compose.onNodeWithText("4").assertExists()
    }

    @Test fun aPageTaken() {
        camera(AutoShutter.Stage.TAKEN, 1f, auto = true, count = 5, name = "scan_camera_taken")
        compose.onNodeWithText("Taken: turn the page").assertExists()
    }

    @Test fun takenByHandWhenNotByItself() {
        assertEquals("Tap the button to take the page", cameraHint(CameraView(null, AutoShutter.Stage.HOLD_STILL), auto = false))
        assertEquals("Hold still", cameraHint(CameraView(null, AutoShutter.Stage.HOLD_STILL), auto = true))
    }

    @Test fun withoutTheCamera() {
        var photos = 0
        compose.setContent { BooklarkTheme { NoCamera(refused = true, onAsk = {}, onSettings = {}, onPhotos = { photos++ }, onClose = {}) } }
        compose.onNodeWithText("Open settings").assertExists()
        captureScreenRoboImage("build/shots/scan_no_camera.png")
        compose.onNodeWithText("Choose photos instead").performClick()
        assertEquals(1, photos)
    }

    @Test fun thePagesLookedOver() {
        val s = session()
        val t = tiles(s, dir)
        assertEquals("the spread is two pages; the photo still being made stands for its page", 8, t.size)
        assertTrue(t.last().file.name.startsWith("photo") && !t.last().made)
        var opened = -1
        var made = 0
        var flatten = 0
        compose.setContent {
            BooklarkTheme {
                CompositionLocalProvider(LocalPictures provides fake) {
                    ReviewScreen(
                        t, before = 0, adding = null, curved = s.curved.size, flattener = VoiceModels.State.Absent(0), flattenerSize = OcrPacks.FLATTEN.size,
                        onFlatten = { flatten++ }, onPage = { opened = it }, onCamera = {}, onPhotos = {}, onThrowAway = {}, onMake = { made++ }, onClose = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("8 pages").assertExists()
        compose.onNodeWithText("A page curves", substring = true).assertExists()
        captureScreenRoboImage("build/shots/scan_review.png")
        compose.onNodeWithContentDescription("Page 3").performClick()
        assertEquals("pages 2 and 3 are the spread", 2, opened)
        compose.onNodeWithText("Download page flattening", substring = true).performClick()
        assertEquals(1, flatten)
        compose.onNodeWithText("Make the book").assertIsEnabled().performClick()
        assertEquals(1, made)
    }

    @Test fun pagesAddedToABook() {
        var s = session()
        for (i in 8..9) s = s.added("photo-$i.jpg").made(i, 0, 1, null, bent = false)
        compose.setContent {
            BooklarkTheme {
                CompositionLocalProvider(LocalPictures provides fake) {
                    ReviewScreen(
                        tiles(s, dir), before = 8, adding = "Field Notes", curved = 0, flattener = null, flattenerSize = OcrPacks.FLATTEN.size,
                        onFlatten = {}, onPage = {}, onCamera = {}, onPhotos = {}, onThrowAway = {}, onMake = {}, onClose = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("2 new pages").assertExists()
        compose.onNodeWithText("Adding to “Field Notes”").assertExists()
        captureScreenRoboImage("build/shots/scan_review_adding.png")
    }

    @Test fun aPageChanged() {
        val p = session()[2]!!
        val turns = ArrayList<Int>()
        var split: ScanPhoto.Split? = null
        var corners = 0
        val moves = ArrayList<Int>()
        compose.setContent {
            BooklarkTheme {
                CompositionLocalProvider(LocalPictures provides fake) {
                    PageEditor(
                        p, listOf(File(dir, p.pageFile(0)), File(dir, p.pageFile(1))), number = 2, place = 1, photos = 7,
                        onCorners = { corners++ }, onTurn = { turns += it }, onClean = {}, onSplit = { split = it }, onMove = { moves += it }, onDelete = {}, onBack = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Pages 2 and 3").assertExists()
        captureScreenRoboImage("build/shots/scan_page.png")
        compose.onNodeWithText("Turn right").performClick()
        compose.onNodeWithText("Turn left").performClick()
        assertEquals(listOf(1, -1), turns)
        compose.onNodeWithText("Two pages").performClick()
        assertEquals("made two pages by itself: now one", ScanPhoto.Split.ONE, split)
        compose.onNodeWithText("Corners").performClick()
        assertEquals(1, corners)
        compose.onNodeWithContentDescription("Move it later").performClick()
        compose.onNodeWithContentDescription("Move it earlier").performClick()
        assertEquals(listOf(1, -1), moves)
    }

    @Test fun cornersSetByHand() {
        var done: List<Float>? = null
        val picture = photo().asImageBitmap()
        compose.setContent {
            BooklarkTheme {
                CornersEditor(picture, 0.5f, listOf(340f, 420f, 1520f, 340f, 1600f, 2020f, 260f, 2080f), onDone = { done = it }, onCancel = {})
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/scan_corners.png")
        compose.onNodeWithText("Done").performClick()
        // in the photo's own pixels, twice the picture's
        assertEquals(listOf(340f, 420f, 1520f, 340f, 1600f, 2020f, 260f, 2080f), done)
        compose.onNodeWithText("Whole photo").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf(0f, 0f, 1800f, 0f, 1800f, 2400f, 0f, 2400f), done)
    }

    /**
     * What making the book asks. (Shown in a card rather than its dialog: in a dialog's window the test's screen gives
     * the title field the focus, and Compose never comes to rest under Robolectric.)
     */
    @Test fun theBookMade() {
        var title by mutableStateOf("")
        var folders = 0
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).padding(24.dp), contentAlignment = Alignment.Center) {
                    Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
                        Column(Modifier.padding(24.dp)) {
                            Text("Make the book", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.height(16.dp))
                            MakeBookFields(
                                adding = null, pages = 8, title = title, onTitle = { title = it }, suggesting = true,
                                folder = "Nature › Birds", onFolder = { folders++ }, language = "en", onLanguage = {},
                                missingBytes = OcrPacks.TEXT.size, wifiOnly = true,
                            )
                            Spacer(Modifier.height(20.dp))
                            Row(Modifier.align(Alignment.End)) {
                                TextButton({}) { Text("Not yet") }
                                Button({}) { Text("Make the book") }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("Nature › Birds", substring = true).assertExists()
        compose.onNodeWithText("Reading the first page for its title…").assertExists()
        compose.onNodeWithText("Reading it needs text recognition downloaded once", substring = true).assertExists()
        captureScreenRoboImage("build/shots/scan_make.png")
        compose.onNodeWithText("Nature › Birds", substring = true).performClick()
        assertEquals(1, folders)
    }

    @Test fun theLibrarySaysWhatIsBeingMade() {
        compose.setContent {
            BooklarkTheme {
                ScanBanner(
                    listOf(
                        Scans.Making("Field Notes", null, ScanMaker.READING, 3, 8),
                        Scans.Making("", null, ScanWorker.DOWNLOADING, 0, 0),
                        Scans.Making("A Year of Birds", 4, ScanMaker.WRITING, 12, 12),
                    ),
                    MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        compose.onNodeWithText("Making “Field Notes” · Reading page 3 of 8").assertExists()
        compose.onNodeWithText("Making a book from the scan · Downloading text recognition").assertExists()
        compose.onNodeWithText("Adding pages to “A Year of Birds” · Putting the book together").assertExists()
        captureScreenRoboImage("build/shots/scan_banner.png")
    }
}
