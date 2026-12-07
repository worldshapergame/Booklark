package com.brainiac.booklark

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.speech.Listening
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.library.OcrSection
import com.brainiac.booklark.ui.reader.ListenBar
import com.brainiac.booklark.ui.reader.RecognitionDialog
import com.brainiac.booklark.ui.reader.fetchingNote
import com.brainiac.booklark.ui.reader.firstLanguage
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.vision.OcrPacks
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/**
 * Reading aloud a book whose pages are pictures of text: what the listener is asked, the text recognition models on
 * the Voices and models screen, and what the bar over the page says while the text is downloaded or recognised.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class RecognitionShots {
    @get:Rule val compose = createComposeRule()
    private val russian = OcrPacks.scriptFor("ru")!!

    @Test fun askedWhenAPageIsAPicture() {
        var read: String? = null
        var notNow = false
        compose.setContent {
            BooklarkTheme {
                RecognitionDialog(null, "ru", wifiOnly = true, missing = { listOfNotNull(OcrPacks.TEXT, OcrPacks.scriptFor(it)) },
                    onRead = { read = it }, onNotNow = { notNow = true })
            }
        }
        compose.onNodeWithText("Russian").assertExists()
        compose.onNodeWithText("That needs text recognition downloaded once", substring = true).assertExists()
        captureScreenRoboImage("build/shots/recognition_asked.png")
        compose.onNodeWithText("Download and read").performClick()
        assertEquals("ru", read)
        compose.onNodeWithText("Not now").performClick()
        assertEquals(true, notNow)
    }

    @Test fun anotherLanguageCanBeChosen() {
        var read: String? = null
        compose.setContent {
            BooklarkTheme { RecognitionDialog(null, null, wifiOnly = false, missing = { emptyList() }, onRead = { read = it }, onNotNow = {}) }
        }
        compose.onNodeWithText("Text recognition is downloaded already.").assertExists()
        compose.onNodeWithText("English").performClick()
        compose.onNodeWithText("Greek").performScrollTo().performClick()
        compose.onNodeWithText("Read").performClick()
        assertEquals("el", read)
    }

    @Test fun theModelsOnTheVoicesScreen() {
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    OcrSection(
                        state = {
                            when (it) {
                                OcrPacks.TEXT -> VoiceModels.State.Ready(null)
                                russian -> VoiceModels.State.Fetching(3_100_000, russian.size)
                                else -> VoiceModels.State.Absent(0)
                            }
                        },
                        onDownload = {}, onStop = {}, onDelete = {}, onLicence = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Downloaded").assertExists()
        compose.onNodeWithText("Downloading", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/shots/recognition_models.png")
    }

    private fun bar(l: Listening, fetching: String? = null, name: String) {
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) {
                    ListenBar(l, 1f, {}, {}, {}, {}, {}, {}, {}, fetching = fetching)
                }
            }
        }
        compose.onRoot().captureRoboImage("build/shots/$name.png")
    }

    private fun listening(playing: Boolean = true) =
        Listening(1, "Этнолингвистика текста", null, playing = playing, waiting = true, utterance = null)

    @Test fun recognisingAPage() {
        bar(listening().copy(recognising = 8), name = "recognition_bar_recognising")
        compose.onNodeWithText("Recognising the text of page 9…").assertExists()
    }

    @Test fun waitingForTheModels() {
        val needs = Recognition.Needed(8, "ru", listOf(OcrPacks.TEXT, russian))
        bar(listening(playing = false).copy(needs = needs, fetching = true), "Downloading text recognition: 12 MB of 46 MB", "recognition_bar_fetching")
        compose.onNodeWithText("Downloading text recognition: 12 MB of 46 MB").assertExists()
    }

    @Test fun stoppedAtAPicture() {
        bar(listening(playing = false).copy(needs = Recognition.Needed(8, null, emptyList())), name = "recognition_bar_needs")
        compose.onNodeWithText("This page is a picture of text").assertExists()
    }

    @Test fun howFarTheDownloadHasGot() {
        val packs = listOf(OcrPacks.TEXT, russian)
        val total = packs.sumOf { it.size }
        assertNull(fetchingNote(emptyList(), packs))
        assertNull(fetchingNote(listOf(VoiceModels.State.Ready(null), null), packs))
        val half = fetchingNote(listOf(VoiceModels.State.Ready(null), VoiceModels.State.Fetching(0, russian.size)), packs)!!
        assertEquals("Downloading text recognition: ${com.brainiac.booklark.ui.library.size(OcrPacks.TEXT.size)} of " +
            com.brainiac.booklark.ui.library.size(total), half)
        assertEquals("Waiting for Wi-Fi to download text recognition (${com.brainiac.booklark.ui.library.size(total)})",
            fetchingNote(listOf(VoiceModels.State.Waiting(0, wifi = true, again = false), VoiceModels.State.Absent(0)), packs))
        assertEquals("Text recognition couldn't be downloaded: No space left",
            fetchingNote(listOf(VoiceModels.State.Failed("No space left", 0), VoiceModels.State.Absent(0)), packs))
    }

    @Test fun theLanguageFirstOffered() {
        val was = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ITALIAN)
            assertEquals("ru", firstLanguage("ru-RU", "de"))
            assertEquals("de", firstLanguage(null, "de"))
            assertEquals("de", firstLanguage("xx", "de_AT"))
            // nothing known to be recognisable: the phone's language
            assertEquals("it", firstLanguage(null, null))
            // no recogniser reads Vietnamese's tone marks
            assertEquals("it", firstLanguage("vi", null))
            Locale.setDefault(Locale.forLanguageTag("haw"))
            assertEquals("en", firstLanguage(null, null))
        } finally {
            Locale.setDefault(was)
        }
    }

    @Test fun theBarIsPutAwayAndReadingGoesOn() {
        var hidden = false
        var toggled = false
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) {
                    ListenBar(listening().copy(waiting = false), 1f, { toggled = true }, {}, {}, {}, {}, {}, { hidden = true })
                }
            }
        }
        compose.onNodeWithContentDescription("Stop reading aloud").assertDoesNotExist()
        compose.onNodeWithContentDescription("Hide these controls").performClick()
        assertTrue(hidden)
        assertFalse("hiding the bar doesn't pause or stop reading", toggled)
    }
}
