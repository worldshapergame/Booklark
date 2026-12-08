package com.brainiac.booklark

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.translate.Gemini
import com.brainiac.booklark.translate.Term
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.GeminiSettings
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.library.GeminiCard
import com.brainiac.booklark.ui.library.GeminiCardState
import com.brainiac.booklark.ui.reader.GlossaryFields
import com.brainiac.booklark.ui.reader.TranslateDialog
import com.brainiac.booklark.ui.reader.TranslateState
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Gemini with the reader's own key: the key checked against Gemini (a test server here), kept sealed out of backups and
 * forgotten; books sent to it only with a key, let go for a while when it fails, and translated again when the glossary
 * changes; and the screens: the key's card, the Translate dialog with Gemini, the glossary.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class GeminiShots {
    @get:Rule val compose = createComposeRule()

    private lateinit var server: MockWebServer
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun up() { server = MockWebServer().apply { start() } }
    @After fun down() { server.close() }

    /** Seals by flipping bits (Robolectric has no Keystore), and counts how often it was told to forget. */
    private class FakeSealer : GeminiSettings.Sealer {
        var forgot = 0
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
        override fun forget() { forgot++ }
    }

    private fun settings(sealer: GeminiSettings.Sealer = FakeSealer()) =
        GeminiSettings(context, OkHttpClient(), sealer, server.url("/").toString())

    private fun model(id: String) =
        """{"name":"models/$id","displayName":"${id.replace("gemini-", "Gemini ").replace("-flash", " Flash").replace("-pro", " Pro")}",""" +
            """"inputTokenLimit":1048576,"outputTokenLimit":65536,"supportedGenerationMethods":["generateContent","countTokens"]}"""

    private fun models() = MockResponse.Builder().addHeader("Content-Type", "application/json")
        .body("""{"models":[${model("gemini-2.5-pro")},${model("gemini-2.5-flash")}]}""").build()

    private fun refused() = MockResponse.Builder().code(400).addHeader("Content-Type", "application/json").body(
        """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT",""" +
            """"details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID"}]}}""",
    ).build()

    private val book = BookEntity(
        1, null, "The Grey Sea", "Ann Shore", format = "EPUB", fileName = "a.epub", openName = "a.epub", originalName = "a.epub",
        size = 1, contentHash = "gemini-test-book",
    )

    private fun translations(gemini: GeminiSettings) =
        Translations(context, VoiceModels(context, OkHttpClient()), Storage(context), CoroutineScope(SupervisorJob()), gemini)

    @Test fun aKeyIsCheckedThenKeptSealedOutOfBackups() = runBlocking {
        server.enqueue(models())
        val s = settings()
        assertFalse(s.state.value.hasKey)
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.5-pro"), s.save("  AIza-test-key ").map { it.id })
        assertEquals("AIza-test-key", server.takeRequest().headers["x-goog-api-key"])
        val now = s.state.value
        assertTrue(now.hasKey && now.on && now.active)
        assertEquals("the newest stable Flash is chosen", "gemini-2.5-flash", now.model)
        // sealed, in the folder backups leave out
        val file = File(context.noBackupFilesDir, "gemini/key")
        assertTrue(file.isFile)
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("AIza"))
        assertEquals("AIza-test-key", s.key())
        // and read back as it was by the next start
        val again = settings().state.value
        assertEquals(listOf(true, true, "gemini-2.5-flash"), listOf(again.hasKey, again.on, again.model))
        assertEquals(now.models, again.models)
    }

    @Test fun aRefusedKeyIsntKept() = runBlocking {
        server.enqueue(refused())
        val s = settings()
        val e = runCatching { s.save("wrong") }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals("Gemini refused the key: check it in Voices and models.", e!!.message)
        assertFalse(s.state.value.hasKey)
        assertFalse(File(context.noBackupFilesDir, "gemini/key").exists())
        assertNull(s.key())
    }

    @Test fun forgettingTheKeyForgetsItAll() = runBlocking {
        server.enqueue(models())
        val sealer = FakeSealer()
        val s = settings(sealer)
        s.save("AIza-test-key")
        s.forget()
        assertFalse(s.state.value.hasKey)
        assertNull(s.state.value.model)
        assertNull(s.key())
        assertEquals(1, sealer.forgot)
    }

    @Test fun booksGoToGeminiOnlyWithAKeyAndAGlossaryChangedMeansTranslatingAgain() = runBlocking {
        val gemini = settings()
        val t = translations(gemini)
        assertNull("no key: nothing to ask", t.remote(book, "it"))
        assertEquals(Translations.MODELS, t.engineId(book, "it"))
        assertFalse(t.geminiTranslates)

        server.enqueue(models())
        gemini.save("AIza-test-key")
        val remote = t.remote(book, "it")!!
        assertTrue(remote.asks)
        assertEquals("gemini:gemini-2.5-flash", remote.key)
        assertTrue(t.geminiTranslates)

        t.setGlossary(book, "it", listOf(Term(" Frodo ", "Frodo"), Term("the Shire", "la Contea"), Term("", "x"), Term("frodo", "again")))
        assertEquals(listOf(Term("Frodo", "Frodo"), Term("the Shire", "la Contea")), t.glossary(book, "it"))
        val id = t.engineId(book, "it")
        assertTrue(id, id.startsWith("gemini:gemini-2.5-flash:"))

        // translated all through by the models alone isn't by Gemini
        t.markFinished(book, "it", Translations.MODELS)
        assertFalse(t.finished(book, "it"))
        t.markFinished(book, "it", id)
        assertTrue(t.finished(book, "it"))
        // nor with another glossary
        t.setGlossary(book, "it", listOf(Term("Frodo", "Frodo")))
        assertFalse(t.finished(book, "it"))

        // switched off: Gemini isn't asked, but what it translated of the book still shows
        gemini.setOn(false)
        val off = t.remote(book, "it")!!
        assertFalse(off.asks)
        assertEquals("gemini:gemini-2.5-flash", off.key)
        assertTrue("the models' book is the book now", t.finished(book, "it"))
        // and a book Gemini never translated has none
        assertNull(t.remote(book.copy(contentHash = "another"), "it"))
        assertEquals("only the key's check went to Gemini", 1, server.requestCount)
    }

    @Test fun geminiFailingIsLetGoForAWhileUnlessItsSettingsChange() = runBlocking {
        val gemini = settings()
        val t = translations(gemini)
        server.enqueue(models())
        gemini.save("AIza-test-key")
        server.enqueue(refused())
        val e = runCatching { t.remote(book, "it")!!.translate(listOf("Hello."), "en", "it", html = false) }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals("Gemini refused the key: check it in Voices and models.", t.geminiProblem())
        assertFalse(t.geminiTranslates)
        assertFalse("not asked again for now", t.remote(book, "it")!!.asks)
        // a model chosen (or a new key) tries again
        gemini.setModel("gemini-2.5-pro")
        assertNull(t.geminiProblem())
        assertTrue(t.remote(book, "it")!!.asks)
    }

    private val shown = listOf(
        Gemini.Model("gemini-2.5-flash", "Gemini 2.5 Flash", 1048576, 65536),
        Gemini.Model("gemini-2.5-pro", "Gemini 2.5 Pro", 1048576, 65536),
    )

    @Test fun theCardAsksForAKey() {
        var saved: String? = null
        compose.setContent {
            BooklarkTheme { GeminiCard(GeminiCardState(false, true, null, emptyList()), onSave = { saved = it }, onModel = {}, onOn = {}, onForget = {}) }
        }
        compose.onNodeWithText("Gemini API key").performTextInput("AIza-test-key")
        compose.onRoot().captureRoboImage("build/shots/gemini_key.png")
        compose.onNodeWithText("Gemini API key").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("\u2022".repeat(13))))
        compose.onNodeWithText("Save and check").performClick()
        assertEquals("AIza-test-key", saved)
    }

    @Test fun theCardWithAKey() {
        var on: Boolean? = null
        compose.setContent {
            BooklarkTheme {
                GeminiCard(GeminiCardState(true, true, "gemini-2.5-flash", shown), onSave = {}, onModel = {}, onOn = { on = it }, onForget = {})
            }
        }
        compose.onNodeWithText("Gemini 2.5 Flash").assertExists()
        compose.onNodeWithText("Books you translate are sent to Google").assertExists()
        compose.onRoot().captureRoboImage("build/shots/gemini_ready.png")
        compose.onNode(isToggleable()).assertIsOn().performClick()
        assertEquals(false, on)
    }

    @Test fun theCardSaysWhyAKeyWasRefused() {
        compose.setContent {
            BooklarkTheme {
                GeminiCard(
                    GeminiCardState(false, true, null, emptyList(), problem = "Gemini refused the key: check it in Voices and models."),
                    onSave = {}, onModel = {}, onOn = {}, onForget = {},
                )
            }
        }
        compose.onNodeWithText("Gemini refused the key: check it in Voices and models.").assertExists()
        compose.onRoot().captureRoboImage("build/shots/gemini_refused.png")
    }

    @Test fun theCardSwitchedOff() {
        compose.setContent {
            BooklarkTheme { GeminiCard(GeminiCardState(true, false, "gemini-2.5-flash", shown), onSave = {}, onModel = {}, onOn = {}, onForget = {}) }
        }
        compose.onNode(isToggleable()).assertIsOff()
        compose.onNodeWithText("Only the models on this phone translate").assertExists()
    }

    @Test fun theDialogSaysTheBookGoesToGoogle() {
        var glossary = false
        compose.setContent {
            BooklarkTheme {
                TranslateDialog(
                    TranslateState(
                        "en", listOf("it", "de"), "it", Translations.Choice("it", Translator.Layout.TRANSLATED), emptyList(), wifiOnly = true,
                        job = Translations.Progress(
                            1, "it", Translations.Phase.DONE, 1f,
                            note = "Gemini's limit for this key was reached; try again later. The models on this phone translated the rest.",
                        ),
                        gemini = "Gemini 2.5 Flash", glossary = 3,
                    ),
                    onTarget = {}, onShow = {}, onStop = {}, onDismiss = {}, onGlossary = { glossary = true },
                )
            }
        }
        compose.onNodeWithText("the book's text is sent to Google", substring = true).assertExists()
        compose.onNodeWithText("3 names and terms kept the same all through").assertExists()
        compose.onNodeWithText("The models on this phone translated the rest.", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/shots/translate_gemini.png")
        compose.onNodeWithText("Edit").performClick()
        assertTrue(glossary)
    }

    /**
     * The glossary's terms, by hand and from Gemini. (Shown in a card rather than its dialog: in a dialog's window a text
     * field keeps Compose from coming to rest under Robolectric, as in [ScanShots.theBookMade].)
     */
    @Test fun theGlossaryTakesTermsByHandAndFromGemini() {
        var saved: List<Term>? = null
        val list = mutableStateListOf(Term("Frodo", "Frodo"), Term("the Shire", "la Contea"))
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).padding(24.dp), contentAlignment = Alignment.Center) {
                    Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
                        Column(Modifier.padding(24.dp)) {
                            Text("Glossary", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.height(16.dp))
                            GlossaryFields(
                                "it", list,
                                onSuggest = { listOf(Term("Gandalf", "Gandalf"), Term("frodo", "Frodo Baggins"), Term("Rivendell", "Gran Burrone")) },
                            )
                            Row(Modifier.align(Alignment.End)) {
                                TextButton({}) { Text("Cancel") }
                                TextButton({ saved = list.toList() }) { Text("Save") }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("Suggest from the book").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Rivendell").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Gemini added 2: change any you would translate otherwise.").assertExists()
        compose.onNodeWithContentDescription("Delete Gandalf").performClick()
        compose.onNodeWithText("Name or term in the book").performTextInput("Mordor")
        compose.onNodeWithText("In Italian").performTextInput("Mordor")
        compose.onNodeWithText("Add").performClick()
        compose.onRoot().captureRoboImage("build/shots/gemini_glossary.png")
        compose.onNodeWithText("Save").performClick()
        assertEquals(
            listOf(Term("Frodo", "Frodo"), Term("the Shire", "la Contea"), Term("Rivendell", "Gran Burrone"), Term("Mordor", "Mordor")),
            saved,
        )
    }
}
