package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.enhance.CopyPlan
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.ui.reader.CompareDialog
import com.brainiac.booklark.ui.reader.EnhanceDialog
import com.brainiac.booklark.ui.reader.EnhanceState
import com.brainiac.booklark.ui.reader.EnhancingChip
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.vision.Upscaler
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Enhancing a book's pictures while reading it: the dialog (which model, what it runs on, compare and forget, saving
 * an enhanced copy), the chip over a page being done, and the before-and-after view.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class EnhanceShots {
    @get:Rule val compose = createComposeRule()

    private fun dialog(
        state: EnhanceState, onChoose: (Upscaler.Kind?) -> Unit = {}, onCompare: () -> Unit = {}, onForget: () -> Unit = {},
        onSaveCopy: () -> Unit = {}, onStopCopy: () -> Unit = {}, onClean: (Boolean) -> Unit = {}, onCopyModel: (Upscaler.Kind) -> Unit = {},
    ) {
        compose.setContent {
            BooklarkTheme { EnhanceDialog(state, onChoose, onCompare, onForget, onDismiss = {}, onSaveCopy, onStopCopy, onClean, onCopyModel) }
        }
    }

    @Test fun offAtFirstOnTheGraphicsChip() {
        val chosen = ArrayList<Upscaler.Kind?>()
        val cleaned = ArrayList<Boolean>()
        dialog(EnhanceState(null, "Adreno (TM) 740"), onChoose = { chosen += it }, onClean = { cleaned += it })
        compose.onNodeWithText("Enhance pages").assertExists()
        compose.onNodeWithText("graphics chip, Adreno (TM) 740", substring = true).assertExists()
        compose.onNodeWithText("Compare").assertDoesNotExist()
        compose.onNodeWithText("Forget").assertDoesNotExist()
        captureScreenRoboImage("build/shots/enhance_dialog.png")
        compose.onNodeWithText("Faithful").performClick()
        compose.onNodeWithText("Sharp").performClick()
        compose.onNodeWithText("Off").performClick()
        assertEquals(listOf(Upscaler.Kind.FAITHFUL, Upscaler.Kind.SHARP, null), chosen)
        // cleaning the pages up: one tap, at once
        compose.onNodeWithText("Clean and sharpen").performClick()
        assertEquals(listOf(true), cleaned)
    }

    @Test fun pagesCleanedUpWithNothingMadeLarger() {
        val cleaned = ArrayList<Boolean>()
        dialog(EnhanceState(null, "Adreno (TM) 740", canCompare = true, cleaned = true), onClean = { cleaned += it })
        compose.onNodeWithText("This page, before and after").assertExists()
        captureScreenRoboImage("build/shots/enhance_dialog_clean.png")
        compose.onNodeWithText("Clean and sharpen").performClick()
        assertEquals(listOf(false), cleaned)
    }

    @Test fun onWithPicturesToCompareOnTheProcessor() {
        var compared = 0
        var forgot = 0
        dialog(EnhanceState(Upscaler.Kind.FAITHFUL, "", canCompare = true, stored = 23_400_000), onCompare = { compared++ }, onForget = { forgot++ })
        compose.onNodeWithText("processor", substring = true).assertExists()
        compose.onNodeWithText("for this book", substring = true).assertExists()
        captureScreenRoboImage("build/shots/enhance_dialog_on.png")
        compose.onNodeWithText("Compare").performClick()
        compose.onNodeWithText("Forget").performClick()
        assertEquals(1, compared)
        assertEquals(1, forgot)
    }

    @Test fun savingAnEnhancedCopyOfAPdf() {
        var saved = 0
        dialog(EnhanceState(Upscaler.Kind.FAITHFUL, "Adreno (TM) 740", copyKind = CopyPlan.Kind.PDF, estimate = 148_000_000), onSaveCopy = { saved++ })
        compose.onNodeWithText("Save an enhanced copy").performScrollTo()
        compose.onNodeWithText("its text, links and contents as they are", substring = true).assertExists()
        compose.onNodeWithText("Up to about", substring = true).assertExists()
        captureScreenRoboImage("build/shots/enhance_copy.png")
        compose.onNodeWithText("Save").performClick()
        assertEquals(1, saved)
    }

    @Test fun aCopyHasItsOwnModelEvenWithNoneWhileReading() {
        val models = ArrayList<Upscaler.Kind>()
        var saved = 0
        dialog(EnhanceState(null, "", copyKind = CopyPlan.Kind.COMIC, estimate = 0), onCopyModel = { models += it }, onSaveCopy = { saved++ })
        compose.onNodeWithText("comic book (CBZ)", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("sharp enough already", substring = true).assertExists()
        // the copy's model chips: the radio button's "Sharp" comes first, the chip after it
        compose.onAllNodesWithText("Sharp")[1].performScrollTo().performClick()
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(listOf(Upscaler.Kind.SHARP), models)
        assertEquals(1, saved)
        captureScreenRoboImage("build/shots/enhance_copy_model.png")
    }

    @Test fun noCopyOfFlowingText() {
        dialog(EnhanceState(Upscaler.Kind.FAITHFUL, ""))
        compose.onNodeWithText("Save an enhanced copy").assertDoesNotExist()
    }

    @Test fun aCopyBeingMadeAndMade() {
        var stopped = 0
        val running = Enhancement.Copy(1, Upscaler.Kind.FAITHFUL, CopyPlan.Kind.PDF, Enhancement.Phase.ENHANCING, 0.42f)
        val state = mutableStateOf(EnhanceState(Upscaler.Kind.FAITHFUL, "Adreno (TM) 740", copyKind = CopyPlan.Kind.PDF, estimate = 148_000_000, copy = running))
        compose.setContent { BooklarkTheme { EnhanceDialog(state.value, {}, {}, {}, onDismiss = {}, onSaveCopy = {}, onStopCopy = { stopped++ }) } }
        compose.onNodeWithText("Stop").performScrollTo()
        compose.onNodeWithText("42% of its pages done").assertExists()
        compose.onNodeWithText("Save").assertDoesNotExist()
        captureScreenRoboImage("build/shots/enhance_copy_running.png")
        compose.onNodeWithText("Stop").performClick()
        assertEquals(1, stopped)

        state.value = state.value.copy(copy = running.copy(phase = Enhancement.Phase.DONE, share = 1f, name = "Scan (enhanced).pdf", place = "Downloads", made = 2))
        compose.onNodeWithText("Saved as “Scan (enhanced).pdf” in Downloads, and put in your library.").performScrollTo().assertExists()
        captureScreenRoboImage("build/shots/enhance_copy_done.png")

        state.value = state.value.copy(copy = running.copy(phase = Enhancement.Phase.FAILED, problem = "None of its pictures needed enhancing: they are sharp enough already"))
        compose.onNodeWithText("sharp enough already", substring = true).assertExists()
        compose.onNodeWithText("Save").assertIsEnabled()
    }

    @Test fun notOnThisPhone() {
        val chosen = ArrayList<Upscaler.Kind?>()
        dialog(EnhanceState(null, null, unavailable = true), onChoose = { chosen += it })
        compose.onNodeWithText("can't run on this phone", substring = true).assertExists()
        // the models can't be chosen; off still can
        compose.onNodeWithText("Faithful").performClick()
        compose.onNodeWithText("Off").performClick()
        assertEquals(listOf<Upscaler.Kind?>(null), chosen)
        captureScreenRoboImage("build/shots/enhance_dialog_unavailable.png")
    }

    @Test fun theChipOverThePage() {
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3)).padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
                    EnhancingChip(0.42f, onClick = {})
                }
            }
        }
        compose.onNodeWithText("Enhancing this page's pictures · 42%").assertExists()
        compose.onRoot().captureRoboImage("build/shots/enhance_chip.png")
    }

    @Test fun beforeAndAfter() {
        compose.setContent { BooklarkTheme { CompareDialog(load = { w, h -> shots(w, h) }, onDismiss = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Enhanced")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Before").assertExists()
        captureScreenRoboImage("build/shots/enhance_before_after.png")
    }

    @Test fun nothingToCompareYet() {
        compose.setContent { BooklarkTheme { CompareDialog(load = { _, _ -> null }, onDismiss = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Nothing on this page has been enhanced", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** A line of a poor scan, enlarged smoothly (before) and drawn sharp (after), filling [w]×[h]. */
    private fun shots(w: Int, h: Int): Pair<ImageBitmap, ImageBitmap> {
        fun draw(scale: Float): Bitmap {
            val b = Bitmap.createBitmap((w / scale).toInt(), (h / scale).toInt(), Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(0xFFF4EFE2.toInt())
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF222222.toInt(); typeface = Typeface.SERIF; textSize = 52f / scale }
            var y = 200f / scale
            val lines = listOf(
                "It was the best of times, it was", "the worst of times, it was the age", "of wisdom, it was the age of",
                "foolishness, it was the epoch of", "belief, it was the epoch of", "incredulity, it was the season of",
                "Light, it was the season of", "Darkness, it was the spring of", "hope, it was the winter of despair,",
                "we had everything before us, we", "had nothing before us, we were all", "going direct to Heaven, we were",
                "all going direct the other way –", "in short, the period was so far", "like the present period, that",
                "some of its noisiest authorities", "insisted on its being received,", "for good or for evil, in the",
                "superlative degree of comparison", "only.",
            )
            for (line in lines) {
                c.drawText(line, 40f / scale, y, p)
                y += 96f / scale
            }
            return if (scale == 1f) b else Bitmap.createScaledBitmap(b, w, h, true)
        }
        return draw(4f).asImageBitmap() to draw(1f).asImageBitmap()
    }
}
