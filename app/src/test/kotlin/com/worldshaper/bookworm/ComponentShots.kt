package com.worldshaper.bookworm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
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
import com.worldshaper.bookworm.data.ReaderPrefs
import com.worldshaper.bookworm.data.Storage
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.ui.library.CoverDialog
import com.worldshaper.bookworm.ui.reader.AutoBar
import com.worldshaper.bookworm.ui.reader.BackChip
import com.worldshaper.bookworm.ui.reader.StatsContent
import com.worldshaper.bookworm.data.ReadingDay
import com.worldshaper.bookworm.ui.reader.BookmarkOnPage
import com.worldshaper.bookworm.ui.reader.ContentsSheet
import com.worldshaper.bookworm.ui.reader.MoveRibbonOffer
import com.worldshaper.bookworm.ui.reader.PageTurner
import com.worldshaper.bookworm.ui.reader.ThumbStrip
import com.worldshaper.bookworm.ui.reader.Turner
import com.worldshaper.bookworm.ui.reader.rememberTurner
import com.worldshaper.bookworm.core.reading.PageTurn
import com.worldshaper.bookworm.ui.reader.ReaderBottomBar
import com.worldshaper.bookworm.ui.reader.ReaderSettingsContent
import com.worldshaper.bookworm.ui.reader.StatusLine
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
    private fun FakePage(paper: Color = Color(0xFFF7F1E3), ink: Color = Color(0xFF2A2119), family: FontFamily = FontFamily.Serif, numeral: String = "VII") {
        Column(Modifier.fillMaxSize().background(paper).padding(horizontal = 28.dp, vertical = 64.dp)) {
            Text(numeral, Modifier.padding(bottom = 6.dp).align(Alignment.CenterHorizontally), fontFamily = family, fontSize = 20.sp, color = ink)
            Text("The Long Field", Modifier.padding(bottom = 22.dp).align(Alignment.CenterHorizontally), fontFamily = family, fontSize = 24.sp, color = ink)
            repeat(4) {
                Text(
                    "The orchard kept its silence the way an old house keeps the warmth of a fire long after the last log has burned down. " +
                        "Maren walked between the rows with her hands in her coat, counting the trees she had planted with her father.",
                    Modifier.padding(bottom = 12.dp), fontFamily = family, fontSize = 17.sp, lineHeight = 26.sp,
                    textAlign = TextAlign.Justify, color = ink,
                )
            }
        }
    }

    @Composable
    private fun Reader(ribbon: Int?, current: Int, chrome: Boolean, offer: Boolean = false, thumbs: Boolean = false, backTo: Int? = null, auto: Boolean = false) {
        BookwormTheme {
            Box(Modifier.fillMaxSize().background(Color(0xFF2A2420))) {
                FakePage()
                BookmarkOnPage(Modifier.align(Alignment.TopStart).padding(start = 22.dp))
                if (ribbon == current) RibbonOnPage(Modifier.align(Alignment.TopEnd).padding(end = 26.dp))
                if (chrome) {
                    Box(Modifier.align(Alignment.TopCenter)) { ReaderTopBar("The Silent Orchard", true, {}, {}, {}, {}, {}) }
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        ReaderBottomBar(
                            320, current, "VII · The Long Field", ribbon, setOf(20, 77, current, 210), true,
                            {}, {}, {}, {}, {}, preview = { Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3))) { FakePage() } },
                            thumbs = if (!thumbs) null else ({
                                ThumbStrip(320, current, false, {}) { i ->
                                    Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3)).padding(5.dp)) {
                                        Column { repeat(7) { k -> Box(Modifier.fillMaxWidth(if ((i + k) % 3 == 0) 0.6f else 1f).padding(vertical = 2.dp).background(Color(0xFF8A7E6A)).padding(1.dp)) } }
                                    }
                                }
                            }),
                            backTo = backTo,
                        )
                    }
                }
                if (auto) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 36.dp)) {
                    AutoBar(false, false, 30, { 0.62f }, {}, {}, {}, {})
                }
                if (!chrome && backTo != null) Box(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, bottom = 40.dp)) {
                    BackChip(backTo) {}
                }
                if (offer && ribbon != null) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp)) {
                    MoveRibbonOffer(ribbon, {}, {})
                }
            }
        }
    }

    @Composable
    private fun WithSettings(prefs: ReaderPrefs, reflowable: Boolean, tab: Int, rightToLeft: Boolean = false) {
        BookwormTheme {
            Box(Modifier.fillMaxSize()) {
                FakePage(Color(prefs.theme.paper), Color(prefs.theme.ink))
                Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 8.dp) {
                    ReaderSettingsContent(prefs, reflowable, {}, startTab = tab, rightToLeft = rightToLeft)
                }
            }
        }
    }

    @Test fun readerSettingsLook() {
        compose.setContent { WithSettings(ReaderPrefs(theme = ReaderTheme.SEPIA), reflowable = true, tab = 0) }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_look.png")
    }

    @Test fun readerSettingsForPdf() {
        compose.setContent { WithSettings(ReaderPrefs(theme = ReaderTheme.DAY, fitWidth = true), reflowable = false, tab = 0, rightToLeft = true) }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_pdf.png")
    }

    @Test fun readerPdfWithThumbnails() {
        compose.setContent { Reader(ribbon = 98, current = 133, chrome = true, thumbs = true) }
        compose.onRoot().captureRoboImage("build/shots/reader_thumbnails.png")
    }

    @Test fun readerAfterFollowingALink() {
        compose.setContent { Reader(ribbon = 98, current = 301, chrome = false, backTo = 41) }
        compose.onRoot().captureRoboImage("build/shots/reader_back_chip.png")
    }

    @Test fun readerTurningByItself() {
        compose.setContent { Reader(ribbon = 98, current = 301, chrome = false, auto = true) }
        compose.onRoot().captureRoboImage("build/shots/reader_auto.png")
    }

    @Test fun readerBarWithHistory() {
        compose.setContent { Reader(ribbon = 98, current = 301, chrome = true, backTo = 41) }
        compose.onRoot().captureRoboImage("build/shots/reader_history.png")
    }

    @Test fun readingStatistics() {
        val today = 20_430L
        val minutes = listOf(0, 18, 25, 0, 40, 12, 0, 0, 33, 51, 22, 0, 15, 27)
        val days = minutes.mapIndexedNotNull { i, m ->
            if (m == 0) null else ReadingDay(1, today - 13 + i, m * 60_000L, (m * 0.8f).toInt())
        }
        compose.setContent {
            BookwormTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF2A2420))) {
                    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                        Column(Modifier.padding(top = 24.dp)) { StatsContent(days, today, chapterLeft = 9, bookLeft = 187) }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/reader_stats.png")
    }

    @Test fun readerSettingsControls() {
        compose.setContent { WithSettings(ReaderPrefs(theme = ReaderTheme.NIGHT, brightness = 0.4f), reflowable = true, tab = 1) }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_controls.png")
    }

    @Test fun readerThemes() {
        compose.setContent {
            BookwormTheme {
                Row(Modifier.fillMaxSize()) {
                    for ((t, f) in listOf(ReaderTheme.PAPER to FontFamily.Serif, ReaderTheme.DUSK to FontFamily.SansSerif, ReaderTheme.NIGHT to FontFamily.Serif)) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            FakePage(Color(t.paper), Color(t.ink), f)
                            StatusLine(Color(t.ink), "VII · The Long Field", 133, 320,
                                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/reader_themes.png")
    }

    private fun curlShot(shader: Boolean, name: String) {
        lateinit var turner: Turner
        val t = ReaderTheme.PAPER
        compose.setContent {
            BookwormTheme {
                turner = rememberTurner(3, 10)
                PageTurner(turner, PageTurn.CURL, Color(t.paper), Modifier.fillMaxSize(), curlShader = shader) { i ->
                    FakePage(Color(t.paper), Color(t.ink), numeral = listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")[i])
                }
            }
        }
        compose.runOnIdle { turner.pose(forward = true, touch = Offset(turner.size.width * 0.3f, turner.size.height * 0.72f)) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun pageCurl() = curlShot(shader = true, "reader_curl")

    @Test fun pageFoldOnOlderPhones() = curlShot(shader = false, "reader_fold")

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
