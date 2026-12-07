package com.brainiac.booklark

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.library.LicenceAgreement
import com.brainiac.booklark.ui.library.SUPERTONIC_LICENCE
import com.brainiac.booklark.ui.library.VoicesScreen
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.ui.library.PiperSection
import com.brainiac.booklark.voices.Packs
import com.brainiac.booklark.voices.PiperCatalog
import com.brainiac.booklark.voices.PiperVoice
import com.brainiac.booklark.voices.SupertonicSpeed
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Voices and models screen in each state of a download, and the licence shown before one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class VoicesShots {
    @get:Rule val compose = createComposeRule()
    private val pack = Packs.SUPERTONIC_3

    private fun show(state: VoiceModels.State, name: String, wifiOnly: Boolean = true, onDownload: () -> Unit = {}, onStop: () -> Unit = {}) {
        compose.setContent { BooklarkTheme { VoicesScreen(pack, state, wifiOnly, {}, onDownload = onDownload, onStop = onStop) } }
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun notDownloaded() {
        var asked = false
        show(VoiceModels.State.Absent(0), "voices", onDownload = { asked = true })
        compose.onNodeWithText("Download (401 MB)").performClick()
        assertTrue(asked)
        compose.onNodeWithText("Italian", substring = true).assertExists()
    }

    @Test fun downloading() {
        var stopped = false
        show(VoiceModels.State.Fetching(152_000_000, pack.size), "voices_downloading", onStop = { stopped = true })
        compose.onNodeWithText("Downloading: 152 MB of 401 MB").assertExists()
        compose.onNodeWithText("Stop").performClick()
        assertTrue(stopped)
    }

    @Test fun waitingForWifi() {
        show(VoiceModels.State.Waiting(40_000_000, wifi = true, again = false), "voices_waiting")
        compose.onNodeWithText("Waiting for Wi-Fi").assertExists()
    }

    @Test fun stoppedPartWay() {
        show(VoiceModels.State.Absent(210_000_000), "voices_stopped")
        compose.onNodeWithText("Stopped at 210 MB of 401 MB").assertExists()
        compose.onNodeWithText("Go on").assertExists()
    }

    @Test fun ready() {
        show(VoiceModels.State.Ready(SupertonicSpeed(withEight = 3.2, withFour = 5.8)), "voices_ready")
        compose.onNodeWithText("Ready. On this phone it speaks 3.2 times as fast as you listen.").assertExists()
    }

    @Test fun readyWithFewerSteps() {
        show(VoiceModels.State.Ready(SupertonicSpeed(withEight = 1.1, withFour = 2.1)), "voices_ready_quick")
        compose.onNodeWithText("quicker", substring = true).assertExists()
    }

    @Test fun tooSlow() {
        show(VoiceModels.State.Ready(SupertonicSpeed(withEight = 0.4, withFour = 0.8)), "voices_too_slow")
        compose.onNodeWithText("Too slow on this phone", substring = true).assertExists()
    }

    @Test fun failed() {
        show(VoiceModels.State.Failed("Not enough space: Supertonic 3 needs 451 MB free, and the phone has 120 MB", 0), "voices_failed")
        compose.onNodeWithText("Try again").assertExists()
    }

    @Test fun theLicenceComesFirst() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val text = context.assets.open(SUPERTONIC_LICENCE).use { it.readBytes().toString(Charsets.UTF_8) }
        var agreed = 0
        compose.setContent { BooklarkTheme { LicenceAgreement(pack, text, {}, { agreed++ }, {}) } }
        compose.onNodeWithText("Supertonic 3's licence").assertExists()
        compose.onNodeWithText("(g) To impersonate", substring = true).assertExists()
        captureScreenRoboImage("build/shots/voices_licence.png")
        compose.onNodeWithText("Agree and download").performClick()
        assertEquals(1, agreed)
    }

    // ---- Piper's voices ----

    private val catalog = PiperCatalog.BUILT_IN

    private fun piper(open: String?, name: String, states: Map<String, VoiceModels.State> = emptyMap(), installed: Set<String> = emptySet(),
                      onOpen: (String?) -> Unit = {}, onDownload: (PiperVoice) -> Unit = {}, onCredit: (PiperVoice) -> Unit = {}) {
        compose.setContent {
            BooklarkTheme {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    PiperSection(catalog, installed, open, onOpen, state = { states[it.key] ?: VoiceModels.State.Absent(0) },
                        onDownload = onDownload, onCredit = onCredit)
                }
            }
        }
        // the open language's voices in view
        if (open != null) compose.onAllNodesWithText("Licence and credit").onLast().performScrollTo()
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun piperLanguages() {
        var opened: String? = null
        piper(null, "voices_piper", installed = setOf("piper-it_IT-paola-medium"), onOpen = { opened = it })
        compose.onNodeWithText("Piper voices").assertExists()
        compose.onNodeWithText("Catalan (Spain)").assertExists()
        compose.onNodeWithText("3 voices · 1 downloaded").assertExists()
        compose.onNodeWithText("Italian (Italy)").performScrollTo().performClick()
        assertEquals("it_IT", opened)
    }

    @Test fun piperVoicesOfALanguage() {
        var downloading: PiperVoice? = null
        var credited: PiperVoice? = null
        piper("it_IT", "voices_piper_italian", mapOf(
            "it_IT-paola-medium" to VoiceModels.State.Ready(SupertonicSpeed(14.2, 14.2)),
            "it_IT-serena-medium" to VoiceModels.State.Fetching(9_000_000, catalog.voice("it_IT-serena-medium")!!.size),
        ), installed = setOf("piper-it_IT-paola-medium"), onDownload = { downloading = it }, onCredit = { credited = it })
        compose.onNodeWithText("Suggested").assertExists()
        compose.onNodeWithText("Ready. On this phone it speaks 14.2 times as fast as you listen.").assertExists()
        compose.onNodeWithText("Medium quality · 63 MB · CC0").assertExists()
        compose.onNodeWithText("Downloading: 9 MB of 63 MB").assertExists()
        // the best voice first
        compose.onAllNodesWithText("Licence and credit").onFirst().performScrollTo().performClick()
        assertEquals("it_IT-serena-high", credited?.key)
        compose.onNodeWithText("Download (114 MB)").performScrollTo().performClick()
        assertEquals("it_IT-serena-high", downloading?.key)
    }
}
