package com.worldshaper.bookworm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.worldshaper.bookworm.core.reading.PageTurn
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.core.reading.Spreads
import com.worldshaper.bookworm.ui.reader.PageTurner
import com.worldshaper.bookworm.ui.reader.Turner
import com.worldshaper.bookworm.ui.reader.TwoPages
import com.worldshaper.bookworm.ui.reader.rememberTurner
import com.worldshaper.bookworm.ui.theme.BookwormTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two pages side by side on a phone turned sideways, with stand-in pages (MuPDF doesn't run on the JVM). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class SpreadShots {
    @get:Rule val compose = createComposeRule()
    private val t = ReaderTheme.PAPER

    @Before fun sideways() = RuntimeEnvironment.setQualifiers("+land")

    /** A printed page, standing against the spine as a fixed page does. */
    @Composable
    private fun BoxScope.Printed(index: Int, onLeft: Boolean) {
        Box(
            Modifier.align(if (onLeft) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().padding(vertical = 10.dp)
                .aspectRatio(0.68f).background(Color(0xFFFFFDF8)),
        ) {
            Text(if (index == 0) "COVER" else "${index + 1}", Modifier.align(if (index == 0) Alignment.Center else Alignment.BottomCenter).padding(10.dp),
                fontFamily = FontFamily.Serif, fontSize = if (index == 0) 28.sp else 13.sp, color = Color(t.ink))
        }
    }

    private fun sheet(name: String, rtl: Boolean, sheet: Int, pose: Boolean = false) {
        lateinit var turner: Turner
        val spreads = Spreads(9, double = true, coverAlone = true)
        compose.setContent {
            BookwormTheme {
                turner = rememberTurner(spreads.firstPage(sheet), 9, spreads)
                val mirror = if (rtl) Modifier.graphicsLayer { scaleX = -1f } else Modifier
                PageTurner(turner, PageTurn.CURL, Color(t.paper), Modifier.fillMaxSize().then(mirror), curlShader = false) { s ->
                    Box(Modifier.fillMaxSize().background(Color(0xFF8E7B62))) {
                        val (first, second) = turner.spreads.sides(s)
                        TwoPages(first, second, rtl, Color(t.ink), false) { index, onLeft -> Printed(index, onLeft) }
                    }
                }
            }
        }
        if (pose) compose.runOnIdle { turner.pose(forward = true, touch = Offset(turner.size.width * 0.45f, turner.size.height * 0.8f)) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun theCoverStandsAloneOnTheRight() = sheet("spread_cover", rtl = false, sheet = 0)
    @Test fun facingPages() = sheet("spread_pages", rtl = false, sheet = 1)
    @Test fun facingPagesRightToLeft() = sheet("spread_rtl", rtl = true, sheet = 1)
    @Test fun turningTwoPages() = sheet("spread_turn", rtl = false, sheet = 1, pose = true)

    @Test fun theTurnerGoesASheetAtATimeAndKeepsThePlace() {
        lateinit var turner: Turner
        compose.setContent { turner = rememberTurner(5, 9) }
        compose.runOnIdle {
            assertEquals(5, turner.page)
            turner.use(Spreads(9, double = true, coverAlone = true))
            assertEquals("page 5 faces page 6: the sheet starts at 5", listOf(5, 6), turner.shown)
            turner.go(1)
            assertEquals(listOf(7, 8), turner.shown)
            assertEquals(true, turner.atEnd)
            turner.jump(2)
            assertEquals(listOf(1, 2), turner.shown)
            assertEquals(1, turner.page)
            turner.use(Spreads(9))
            assertEquals("back to single pages on the same page", 1, turner.page)
        }
    }
}
