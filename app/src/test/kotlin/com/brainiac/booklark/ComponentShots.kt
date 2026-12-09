package com.brainiac.booklark

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookmarkEntity
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.ReaderPrefs
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.ui.library.CoverDialog
import com.brainiac.booklark.ui.reader.FontChoices
import com.brainiac.booklark.core.reading.CustomFont
import com.brainiac.booklark.core.reading.TypeSettings
import com.brainiac.booklark.ui.library.BackupBanner
import com.brainiac.booklark.ui.library.BackupDialog
import com.brainiac.booklark.ui.library.RestoreDialog
import com.brainiac.booklark.data.AnnotationEntity
import com.brainiac.booklark.data.BackupManifest
import com.brainiac.booklark.data.BackupState
import com.brainiac.booklark.data.BookBackup
import com.brainiac.booklark.data.FolderEntity
import com.brainiac.booklark.data.ReadingDay
import com.brainiac.booklark.data.SettingValue
import kotlinx.serialization.json.JsonPrimitive
import com.brainiac.booklark.ui.reader.AutoBar
import com.brainiac.booklark.ui.reader.BackChip
import com.brainiac.booklark.ui.reader.StatsContent
import com.brainiac.booklark.ui.reader.BookmarkOnPage
import com.brainiac.booklark.ui.reader.ContentsSheet
import com.brainiac.booklark.ui.reader.MoveRibbonOffer
import com.brainiac.booklark.ui.reader.PageTurner
import com.brainiac.booklark.ui.reader.ThumbStrip
import com.brainiac.booklark.ui.reader.Turner
import com.brainiac.booklark.ui.reader.rememberTurner
import com.brainiac.booklark.core.reading.PageTurn
import com.brainiac.booklark.ui.reader.ReaderBottomBar
import com.brainiac.booklark.ui.reader.ReaderSettingsContent
import com.brainiac.booklark.ui.reader.ReflowingCard
import com.brainiac.booklark.ui.reader.ReflowingRest
import com.brainiac.booklark.ui.reader.StatusLine
import com.brainiac.booklark.ui.reader.ReaderTopBar
import com.brainiac.booklark.ui.reader.RibbonOnPage
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.data.ListenPrefs
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.ui.reader.VoiceChoices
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
    private fun Reader(
        ribbon: Int?, current: Int, chrome: Boolean, offer: Boolean = false, thumbs: Boolean = false, backTo: Int? = null, auto: Boolean = false,
        readingAloud: Boolean = false,
    ) {
        BooklarkTheme {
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
                            backTo = backTo, onReadAloud = {}, readingAloud = readingAloud,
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
    private fun WithSettings(
        prefs: ReaderPrefs, reflowable: Boolean, tab: Int, rightToLeft: Boolean = false, fonts: FontChoices = FontChoices(), reflowText: Boolean? = null,
        voice: VoiceChoices? = null,
    ) {
        BooklarkTheme {
            Box(Modifier.fillMaxSize()) {
                FakePage(Color(prefs.theme.paper), Color(prefs.theme.ink))
                Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), shadowElevation = 8.dp) {
                    ReaderSettingsContent(prefs, reflowable, {}, startTab = tab, rightToLeft = rightToLeft, fonts = fonts, reflowText = reflowText, voice = voice)
                }
            }
        }
    }

    @Test fun readerSettingsVoice() {
        val voices = listOf(
            Voice("system", "en-us-x-iol-local", "Voice IOL", "en-US", quality = 400),
            Voice("system", "en-gb-x-rjs-local", "Voice RJS", "en-GB", quality = 400),
            Voice("system", "it-it-x-itd-local", "Voice ITD", "it-IT", quality = 400),
            Voice("system", "fr-fr-x-frc-local", "Voice FRC", "fr-FR", quality = 400),
            Voice("cloud", "en-US-aria", "Aria (multilingual)", "en-US", online = true, female = true, quality = 1040, multilingual = true),
            Voice("cloud", "it-IT-giulia", "Giulia", "it-IT", online = true, female = true, quality = 1000),
        )
        val prefs = ListenPrefs(speed = 1.25f, voice = "cloud:it-IT-giulia")
        compose.setContent { WithSettings(ReaderPrefs(), reflowable = true, tab = 2, voice = VoiceChoices(prefs, "en", voices)) }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_voice.png")
        // the one voice for every book, chosen a language at a time
        compose.onNodeWithText("Choose").performScrollTo().performClick()
        compose.onNodeWithText("Giulia").assertIsSelected()
        compose.onNodeWithText("Italian").performClick()
        compose.onNodeWithText("English (the book's)").performClick()
        compose.onNodeWithText("Voice RJS").assertIsDisplayed()
        compose.onNodeWithText("Voice ITD").assertDoesNotExist()
        captureScreenRoboImage("build/shots/reader_settings_voice_picker.png")
    }

    @Test fun readerSettingsLook() {
        compose.setContent { WithSettings(ReaderPrefs(theme = ReaderTheme.SEPIA), reflowable = true, tab = 0) }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_look.png")
    }

    @Test fun readerSettingsWithAnImportedFont() {
        val dir = "/usr/share/fonts/truetype/liberation"
        val faces = listOf("Regular" to (false to false), "Bold" to (true to false), "Italic" to (false to true))
            .map { (n, s) -> CustomFont.Face("$dir/LiberationSerif-$n.ttf", s.first, s.second) }
        val font = CustomFont(CustomFont.idOf("Liberation Serif"), "Liberation Serif", faces)
        val other = CustomFont(CustomFont.idOf("Liberation Mono"), "Liberation Mono", listOf(CustomFont.Face("$dir/LiberationMono-Regular.ttf", false, false)))
        compose.setContent {
            WithSettings(
                ReaderPrefs(theme = ReaderTheme.SEPIA, type = TypeSettings(customFont = font.id)), reflowable = true, tab = 0,
                fonts = FontChoices(listOf(other, font), note = "notes.txt isn't a TrueType or OpenType font"),
            )
        }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_fonts.png")
    }

    @Test fun readerSettingsForPdf() {
        compose.setContent { WithSettings(ReaderPrefs(theme = ReaderTheme.DAY, fitWidth = true), reflowable = false, tab = 0, rightToLeft = true, reflowText = false) }
        compose.onRoot().captureRoboImage("build/shots/reader_settings_pdf.png")
    }

    @Test fun reflowingAPdf() {
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize()) {
                    FakePage(Color(0xFFFFFFFF), Color(0xFF111111))
                    ReflowingCard(0.42f, Modifier.align(Alignment.Center))
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/reader_reflowing.png")
    }

    @Test fun reflowingTheRestOfAPdf() {
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize()) {
                    FakePage(Color(0xFFFFFFFF), Color(0xFF111111))
                    ReflowingRest(0.37f, Modifier.align(Alignment.TopCenter).padding(top = 32.dp))
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/reader_reflowing_rest.png")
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

    @Test fun readerBarWhileReadingAloud() {
        compose.setContent { Reader(ribbon = 98, current = 301, chrome = true, readingAloud = true) }
        // stopping is here, now that the listening bar's button only puts it away
        compose.onNodeWithContentDescription("Stop reading aloud").assertExists()
        compose.onRoot().captureRoboImage("build/shots/reader_reading_aloud.png")
    }

    @Test fun readingStatistics() {
        val today = 20_430L
        val minutes = listOf(0, 18, 25, 0, 40, 12, 0, 0, 33, 51, 22, 0, 15, 27)
        val days = minutes.mapIndexedNotNull { i, m ->
            if (m == 0) null else ReadingDay(1, today - 13 + i, m * 60_000L, (m * 0.8f).toInt())
        }
        compose.setContent {
            BooklarkTheme {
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
            BooklarkTheme {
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
            BooklarkTheme {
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
            BooklarkTheme {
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
        compose.setContent { BooklarkTheme { CoverDialog(listOf(book), storage, CoverMode.FIRST_PAGE, {}, {}, { _, _ -> }) } }
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/cover_dialog.png")
    }

    @Test fun backupDialog() {
        compose.setContent { BooklarkTheme { BackupDialog(34, 1_840_000_000L, {}, {}) } }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/backup_dialog.png")
    }

    @Test fun restoreDialog() {
        fun b(i: Int, marks: Int, notes: Int) = BookBackup(
            BookEntity(i.toLong(), null, "Book $i", format = "EPUB", fileName = "$i.epub", openName = "$i.epub", originalName = "$i.epub", size = 1, contentHash = "h$i"),
            marks = List(marks) { AnnotationEntity(bookId = i.toLong(), position = "1", progress = 0f, exact = "x", prefix = "", suffix = "", color = 0, note = if (it < notes) "n" else null) },
            days = List(i) { ReadingDay(i.toLong(), 20_400L + it, 60_000, 2) },
        )
        val m = BackupManifest(
            made = 1_796_000_000_000L, withFiles = true,
            folders = listOf(FolderEntity(1, null, "Classics"), FolderEntity(2, 1, "Russian")),
            books = (1..34).map { b(it, if (it % 3 == 0) 7 else 0, if (it % 9 == 0) 3 else 0) },
            settings = listOf(SettingValue("theme_mode", "s", JsonPrimitive("DARK"))),
        )
        compose.setContent { BooklarkTheme { RestoreDialog(m, {}, {}) } }
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/restore_dialog.png")
    }

    @Test fun backupBanners() {
        compose.setContent {
            BooklarkTheme {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                    BackupBanner(BackupState(running = true, done = 12, total = 70), shelf = true) {}
                    Spacer(Modifier.height(8.dp))
                    BackupBanner(BackupState(result = "Added 31 books · brought 3 books up to date · 77 marks · 4 bookmarks"), shelf = false) {}
                    Spacer(Modifier.height(8.dp))
                    BackupBanner(BackupState(result = "Couldn't bring it back: This backup was made by a newer Booklark", failed = true), shelf = false) {}
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/backup_banners.png")
    }
}
