package com.brainiac.booklark

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.reading.ReaderCss
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.library.TranslationLanguage
import com.brainiac.booklark.ui.library.TranslationSection
import com.brainiac.booklark.ui.reader.OriginalDialog
import com.brainiac.booklark.ui.reader.SelectionAction
import com.brainiac.booklark.ui.reader.SelectionBar
import com.brainiac.booklark.ui.reader.TranslateDialog
import com.brainiac.booklark.ui.reader.TranslateState
import com.brainiac.booklark.ui.reader.Translated
import com.brainiac.booklark.ui.reader.TranslatedDialog
import com.brainiac.booklark.ui.reader.TranslatingChip
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.voices.ModelPack
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Translating a book while reading it: the Translate dialog (what is downloaded, the job's progress, how the book is
 * shown), the chip over the page, a passage translated or its original looked up, and the models on the Voices and
 * models screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class TranslationShots {
    @get:Rule val compose = createComposeRule()
    private val catalog = TranslationCatalog.BUILT_IN
    private val enIt = catalog.pack(catalog.model("en", "it")!!)
    private val itEn = catalog.pack(catalog.model("it", "en")!!)
    private val enDe = catalog.pack(catalog.model("en", "de")!!)
    private val targets = listOf("it", "de", "en", "es", "fr")

    private fun dialog(state: TranslateState, onShow: (Translator.Layout?) -> Unit = {}, onStop: () -> Unit = {}, onTarget: (String) -> Unit = {}) {
        compose.setContent { BooklarkTheme { TranslateDialog(state, onTarget, onShow, onStop, onDismiss = {}) } }
    }

    @Test fun askedWhatToDownloadFirst() {
        var shown: Translator.Layout? = null
        dialog(TranslateState("en", targets, "it", null, listOf(enIt), wifiOnly = true, job = null), onShow = { shown = it })
        compose.onNodeWithText("Translate this book").assertExists()
        compose.onNodeWithText("needs ${enIt.name} downloaded once", substring = true).assertExists()
        compose.onNodeWithText("over Wi-Fi", substring = true).assertExists()
        captureScreenRoboImage("build/shots/translate_dialog.png")
        compose.onNodeWithText("Side by side").performClick()
        assertEquals(Translator.Layout.SIDE_BY_SIDE, shown)
    }

    @Test fun anotherLanguageIsPicked() {
        var picked: String? = null
        dialog(TranslateState("en", targets, "it", null, emptyList(), wifiOnly = false, job = null), onTarget = { picked = it })
        compose.onNodeWithText("From English, on this phone", substring = true).assertExists()
        compose.onNodeWithText("Italian").performClick()
        compose.onNodeWithText("German").performClick()
        assertEquals("de", picked)
    }

    @Test fun whileItIsTranslated() {
        var stopped = false
        val job = Translations.Progress(1, "it", Translations.Phase.TRANSLATING, 0.42f, version = 3)
        dialog(
            TranslateState("en", targets, "it", Translations.Choice("it", Translator.Layout.SIDE_BY_SIDE), emptyList(), true, job),
            onStop = { stopped = true },
        )
        compose.onNodeWithText("42% translated").assertExists()
        captureScreenRoboImage("build/shots/translate_dialog_working.png")
        compose.onNodeWithText("Stop").performClick()
        assertTrue(stopped)
    }

    @Test fun languagesWithoutModelsSaySo() {
        var shown: Translator.Layout? = Translator.Layout.TRANSLATED
        dialog(TranslateState("eu", targets, "it", null, missing = null, wifiOnly = true, job = null), onShow = { shown = it })
        compose.onNodeWithText("There are no models to translate Basque into Italian.").assertExists()
        compose.onNodeWithText("Translated").assertExists()
        compose.onNodeWithText("Side by side").assertExists()
        compose.onNodeWithText("Original").performClick()
        assertNull(shown)
        captureScreenRoboImage("build/shots/translate_dialog_none.png")
    }

    @Test fun theChipOverThePage() {
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3)).padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
                    TranslatingChip(Translations.Progress(1, "it", Translations.Phase.TRANSLATING, 0.18f), onClick = {})
                }
            }
        }
        compose.onNodeWithText("Italian · 18% translated", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/shots/translate_chip.png")
    }

    @Test fun aTranslatedBooksSelectionLooksUpTheOriginal() {
        var action: SelectionAction? = null
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFF7F1E3)).padding(top = 80.dp), contentAlignment = Alignment.TopCenter) {
                    SelectionBar({}, { action = it }, translated = true)
                }
            }
        }
        compose.onNodeWithContentDescription("Read aloud from here").assertDoesNotExist()
        compose.onNodeWithContentDescription("Underline").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/shots/translate_selection_bar.png")
        compose.onNodeWithContentDescription("The original").performClick()
        assertEquals(SelectionAction.ORIGINAL, action)
    }

    @Test fun theOriginalOfAPassage() {
        compose.setContent {
            BooklarkTheme {
                OriginalDialog("Il mare era calmo quella mattina.", "The sea was calm that morning.", looking = false, onCopy = {}, onDismiss = {})
            }
        }
        compose.onNodeWithText("The sea was calm that morning.").assertExists()
        captureScreenRoboImage("build/shots/translate_original.png")
    }

    @Test fun aPassageTranslatedHere() {
        compose.setContent {
            BooklarkTheme {
                TranslatedDialog(
                    Translated.Done("Der Hafen lag still im Morgenlicht.", "de", "en", "The harbour lay still in the morning light."),
                    onCopy = {}, onDownload = {}, onOtherApp = {}, onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("German → English").assertExists()
        compose.onNodeWithText("Other app").assertExists()
        captureScreenRoboImage("build/shots/translate_passage.png")
    }

    @Test fun aPassageWhoseModelsArentHere() {
        var asked: List<ModelPack>? = null
        compose.setContent {
            BooklarkTheme {
                TranslatedDialog(Translated.Needs("Buongiorno a tutti", "it", "en", listOf(itEn)), onCopy = {}, onDownload = { asked = it }, onOtherApp = null, onDismiss = {})
            }
        }
        compose.onNodeWithText("needs ${itEn.name} downloaded once", substring = true).assertExists()
        captureScreenRoboImage("build/shots/translate_passage_needs.png")
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf(itEn), asked)
    }

    @Test fun theModelsOnTheVoicesScreen() {
        var open by mutableStateOf<String?>("translation:it")
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    TranslationSection(
                        catalog, installed = setOf(itEn.id), open, { open = it },
                        state = {
                            when (it) {
                                itEn -> VoiceModels.State.Ready(null)
                                enIt -> VoiceModels.State.Fetching(12_400_000, enIt.size)
                                else -> VoiceModels.State.Absent(0)
                            }
                        },
                        onDownload = {}, onStop = {}, onDelete = {}, onLicence = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Italian → English · ", substring = true).assertExists()
        compose.onNodeWithText("Downloading", substring = true).performScrollTo()
        compose.onNodeWithText("English → Azerbaijani only", substring = true).assertExists()
        compose.onNodeWithText("Downloaded: Italian").assertExists()
        compose.onRoot().captureRoboImage("build/shots/translate_models.png")
    }

    @Test fun everyLanguageHasItsModels() {
        val languages = TranslationLanguage.all(catalog)
        assertTrue(languages.size >= 50)
        assertTrue("English is the pivot, not a language of its own", languages.none { it.code == "en" })
        val italian = languages.single { it.code == "it" }
        assertEquals(itEn, italian.into)
        assertEquals(enIt, italian.outOf)
        assertTrue(languages.single { it.code == "de" }.outOf == enDe)
        assertEquals(languages.sortedBy { it.name.lowercase() }, languages)
    }

    @Test fun theReaderStylesTheTranslationsItIsGiven() {
        assertEquals(Translator.SIDE_CLASS, ReaderCss.TRANSLATION_CLASS)
    }
}
