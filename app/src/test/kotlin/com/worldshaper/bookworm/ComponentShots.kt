package com.worldshaper.bookworm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.worldshaper.bookworm.data.BookEntity
import com.worldshaper.bookworm.data.BookmarkEntity
import com.worldshaper.bookworm.data.CoverMode
import com.worldshaper.bookworm.data.Storage
import com.worldshaper.bookworm.ui.library.CoverDialog
import com.worldshaper.bookworm.ui.reader.BookmarkOnPage
import com.worldshaper.bookworm.ui.reader.ContentsSheet
import com.worldshaper.bookworm.ui.reader.MoveRibbonOffer
import com.worldshaper.bookworm.ui.reader.ReaderBottomBar
import com.worldshaper.bookworm.ui.reader.ReaderTopBar
import com.worldshaper.bookworm.ui.reader.RibbonOnPage
import com.worldshaper.bookworm.ui.theme.BookwormTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Dialogs and reader controls, shown without a real book (MuPDF's native code doesn't run on the JVM). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class ComponentShots {
    @get:Rule val compose = createComposeRule()

    private val storage by lazy { Storage(ApplicationProvider.getApplicationContext()) }

    @Composable
    private fun FakePage() {
        Column(Modifier.fillMaxSize().background(Color(0xFFF7F1E3)).padding(horizontal = 28.dp, vertical = 64.dp)) {
            Text("VII", Modifier.padding(bottom = 6.dp).align(Alignment.CenterHorizontally), fontFamily = FontFamily.Serif, fontSize = 20.sp, color = Color(0xFF2A2119))
            Text("The Long Field", Modifier.padding(bottom = 22.dp).align(Alignment.CenterHorizontally), fontFamily = FontFamily.Serif, fontSize = 24.sp, color = Color(0xFF2A2119))
            repeat(4) {
                Text(
                    "The orchard kept its silence the way an old house keeps the warmth of a fire long after the last log has burned down. " +
                        "Maren walked between the rows with her hands in her coat, counting the trees she had planted with her father.",
                    Modifier.padding(bottom = 12.dp), fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 26.sp,
                    textAlign = TextAlign.Justify, color = Color(0xFF2A2119),
                )
            }
        }
    }

    @Composable
    private fun Reader(ribbon: Int?, current: Int, chrome: Boolean, offer: Boolean = false) {
        BookwormTheme {
            Box(Modifier.fillMaxSize().background(Color(0xFF2A2420))) {
                FakePage()
                BookmarkOnPage(Modifier.align(Alignment.TopStart).padding(start = 22.dp))
                if (ribbon == current) RibbonOnPage(Modifier.align(Alignment.TopEnd).padding(end = 26.dp))
                if (chrome) {
                    Box(Modifier.align(Alignment.TopCenter)) { ReaderTopBar("The Silent Orchard", true, {}, {}, {}, {}) }
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        ReaderBottomBar(
                            320, current, "VII · The Long Field", ribbon, setOf(20, 77, current, 210), true,
                            {}, {}, {}, {}, {}, preview = { Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3))) { FakePage() } },
                        )
                    }
                }
                if (offer && ribbon != null) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp)) {
                    MoveRibbonOffer(ribbon, {}, {})
                }
            }
        }
    }

    @Test fun readerWithRibbonHere() {
        compose.setContent { Reader(ribbon = 133, current = 133, chrome = true) }
        compose.onRoot().captureRoboImage("build/shots/reader_ribbon_here.png")
    }

    @Test fun readerDraggingRibbon() {
        compose.setContent { Reader(ribbon = 98, current = 133, chrome = true) }
        compose.onNodeWithTag("ribbon-handle").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(18f, 0f)) }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_ribbon_drag.png")
        compose.onNodeWithTag("ribbon-handle").performTouchInput { up() }
    }

    @Test fun readerOffersToMoveRibbon() {
        compose.setContent { Reader(ribbon = 98, current = 140, chrome = false, offer = true) }
        compose.onRoot().captureRoboImage("build/shots/reader_ribbon_offer.png")
    }

    @Test fun bookmarksSheet() {
        val marks = listOf(
            BookmarkEntity(1, 1, "Where the letter is found", "page:20", 0.06f, 1_765_000_000_000),
            BookmarkEntity(2, 1, "Father's list of trees ♥", "page:77", 0.24f, 1_765_100_000_000),
            BookmarkEntity(3, 1, "re-read: the storm chapter", "page:210", 0.66f, 1_765_200_000_000),
        )
        compose.setContent {
            BookwormTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF2A2420))) { FakePage() }
                ContentsSheet(emptyList(), marks, mapOf(1L to 20, 2L to 77, 3L to 210), ribbon = 133, current = 133, {}, {}, {})
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/reader_bookmarks.png")
    }

    @Test fun coverDialog() {
        val cover = Samples.drawCover(storage, "The Silent Orchard", "Maren Holt", 0xFF27413A.toInt(), 0xFFF3E7C8.toInt())
        val book = BookEntity(1, null, "The Silent Orchard", "Maren Holt", format = "PDF", fileName = "a.pdf", openName = "a.pdf",
            originalName = "a.pdf", size = 1, contentHash = "h", pageCount = 320, coverFile = cover)
        compose.setContent { BookwormTheme { CoverDialog(listOf(book), storage, CoverMode.FIRST_PAGE, {}, {}, { _, _ -> }) } }
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/cover_dialog.png")
    }
}
