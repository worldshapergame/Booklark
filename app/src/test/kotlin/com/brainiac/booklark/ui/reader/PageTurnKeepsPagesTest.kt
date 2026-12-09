package com.brainiac.booklark.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.reading.PageTurn
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A page drawn ready next to the one on show is the same page once turned to: its drawing isn't thrown away and made
 * again at the end of the turn (which showed it blank, waiting, for a moment after every turn).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PageTurnKeepsPagesTest {
    @get:Rule val compose = createComposeRule()

    private fun turns(style: PageTurn) {
        // how many times each page's drawing was made
        val made = HashMap<Int, Int>()
        lateinit var turner: Turner
        compose.setContent {
            turner = rememberTurner(5, 20)
            PageTurner(turner, style, Color.White, Modifier.size(400.dp, 600.dp)) { i ->
                remember { made[i] = (made[i] ?: 0) + 1; Any() }
                Box(Modifier.fillMaxSize().background(Color(0xFF202020 + i * 0x080808)))
            }
        }
        compose.waitForIdle()
        assertEquals(mapOf(4 to 1, 5 to 1, 6 to 1), made)
        // a tap's turn on, a finger's turn on, and back again: the pages on show and ready are kept
        compose.runOnIdle { turner.go(1) }
        compose.waitForIdle()
        assertEquals(6, turner.page)
        compose.runOnIdle { turner.dragStart(true, 300f); turner.dragBy(Offset(-300f, 0f)) }
        compose.waitForIdle()
        compose.runOnIdle { turner.dragEnd(Offset(-300f, 0f), -2000f) }
        compose.waitForIdle()
        assertEquals(7, turner.page)
        compose.runOnIdle { turner.go(-1) }
        compose.waitForIdle()
        assertEquals(6, turner.page)
        // only page 5, which had gone out of reach (two back) and came back into it, was drawn again
        assertEquals(mapOf(4 to 1, 5 to 2, 6 to 1, 7 to 1, 8 to 1), made)
    }

    @Test fun curl() = turns(PageTurn.CURL)
    @Test fun slide() = turns(PageTurn.SLIDE)
    @Test fun fade() = turns(PageTurn.FADE)
}
