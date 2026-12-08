package com.brainiac.booklark

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.brainiac.booklark.ui.library.AboutInfo
import com.brainiac.booklark.ui.library.AboutScreen
import com.brainiac.booklark.ui.theme.BooklarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The About screen, from the assets the build really makes: the licence list, the notices, the commit. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class AboutTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun listsEverythingTheAppIsBuiltWith() {
        val info = AboutInfo.load(context)
        val names = info.credits.map { it.name }
        assertTrue(names.toString(), names.any { it.startsWith("CLD2") } && "libarchive" in names)
        val mupdf = info.credits.single { it.name.contains("fitz", ignoreCase = true) || it.name.contains("mupdf", ignoreCase = true) }
        assertEquals("AGPL-3.0", mupdf.licence)
        assertEquals(AboutInfo.LICENCE_TEXT, mupdf.text)
        // every licence can be read in the app
        assertEquals("without a licence text", emptyList<String>(), info.credits.filter { it.text == null && it.inline == null }.map { it.name })
        for (c in info.credits) c.text?.let { context.assets.open(it).close() }
        assertTrue(info.notices, info.notices.contains("Apache Commons Compress"))
        assertTrue(info.credits.none { it.name.contains("ML Kit", ignoreCase = true) || it.name.contains("junrar", ignoreCase = true) })
        // ONNX Runtime with its own copyright and the notices of what it contains; the voice model with its licence
        val ort = info.credits.single { it.name == "onnx-runtime" }
        assertEquals("licenses/onnxruntime-android.txt", ort.text)
        val ortText = context.assets.open(ort.text!!).use { it.readBytes().toString(Charsets.UTF_8) }
        assertTrue(ortText.contains("Copyright (c) Microsoft Corporation") && ortText.contains("protobuf"))
        val voices = info.credits.single { it.name.startsWith("Supertonic 3") }
        assertEquals("OpenRAIL-M", voices.licence)
        // Piper: espeak-ng (native, GPL), Piper's own code (GPL) and each voice's makers, with what it was finetuned from
        val espeak = info.credits.single { it.name.startsWith("eSpeak NG") }
        assertEquals("GPL-3.0-or-later", espeak.licence)
        val piper = info.credits.single { it.name.startsWith("Piper,") }
        assertEquals(AboutInfo.GPL_TEXT, piper.text)
        assertTrue(context.assets.open(piper.text!!).use { it.readBytes().toString(Charsets.UTF_8) }.contains("GNU GENERAL PUBLIC LICENSE"))
        val piperVoices = info.credits.single { it.name.startsWith("Piper voices") }
        assertTrue(piperVoices.inline!!.contains("Paola, a Piper voice speaking Italian (Italy)"))
        assertTrue(piperVoices.inline!!.contains("hifi_tts_92"))
        // the text recognition models and the code ours follows, both Apache-2.0
        val ocr = info.credits.single { it.name.startsWith("PaddleOCR text recognition models") }
        assertEquals("Apache-2.0", ocr.licence)
        assertEquals("licenses/Apache-2.0.txt", ocr.text)
        assertEquals("licenses/Apache-2.0.txt", info.credits.single { it.name == "PaddleOCR, by PaddlePaddle" }.text)
        // translation: Mozilla's models (MPL-2.0), its translator, Marian and the code they carry, each with its own text
        val translations = info.credits.single { it.name == "Firefox Translations models, by Mozilla" }
        assertEquals("MPL-2.0", translations.licence)
        assertEquals("licenses/MPL-2.0.txt", translations.text)
        val bergamot = info.credits.single { it.name.startsWith("Firefox Translations (Bergamot") }
        assertTrue(context.assets.open(bergamot.text!!).use { it.readBytes().toString(Charsets.UTF_8) }.contains("Mozilla Public License Version 2.0"))
        for (name in listOf("Marian NMT", "SentencePiece", "intgemm", "ruy", "cpuinfo", "simd_utils", "ssplit-cpp", "PCRE2", "yaml-cpp (in Marian)")) {
            assertTrue(name, info.credits.any { it.name.startsWith(name) && it.text != null })
        }
        // making pictures larger: Real-ESRGAN's models (BSD-3-Clause, with their copyright), and ncnn and glslang to run them
        val esrgan = info.credits.single { it.name.startsWith("Real-ESRGAN models") }
        assertEquals("BSD-3-Clause", esrgan.licence)
        assertTrue(context.assets.open(esrgan.text!!).use { it.readBytes().toString(Charsets.UTF_8) }.contains("Copyright (c) 2021, Xintao Wang"))
        for (name in listOf("ncnn", "glslang")) assertTrue(name, info.credits.any { it.name.startsWith(name) && it.text != null })
        // the source code of exactly this build
        assertTrue(info.commit, info.commit.length >= 7)
        assertEquals("${AboutInfo.REPOSITORY}/tree/${info.commit}", info.sourceUrl)
    }

    @Test fun aboutScreen() {
        val info = AboutInfo.load(context).copy(version = "1.0", commit = "4f2a9c1e07b3d5a8c6e1f0b9a7d3c2e1f4a5b6c7")
        compose.setContent { BooklarkTheme { AboutScreen(info) {} } }
        compose.onRoot().captureRoboImage("build/shots/about.png")
        compose.onNodeWithText("Published by Brainiac").assertExists()
        compose.onNodeWithText("Licence").performClick()
        // the text is read from the assets in the background
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("GNU AFFERO GENERAL PUBLIC LICENSE", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().captureRoboImage("build/shots/about_licence.png")
    }
}
