package com.worldshaper.bookworm

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.worldshaper.bookworm.mods.Manifest
import com.worldshaper.bookworm.mods.ModSetting
import com.worldshaper.bookworm.mods.Mods
import com.worldshaper.bookworm.ui.library.AddModDialog
import com.worldshaper.bookworm.ui.library.ModPage
import com.worldshaper.bookworm.ui.library.ModsScreen
import com.worldshaper.bookworm.ui.theme.BookwormTheme
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Mods screen, a mod's page, and what is shown before a mod is added. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class ModsShots {
    @get:Rule val compose = createComposeRule()

    private val voices = Manifest(
        "cloud-voices", "Cloud Voices", "2.1", "A. Maker", "Natural voices from an online service, in 40 languages.", 1,
        hosts = listOf("speech.example.com", "*.cdn.example.com"),
        settings = listOf(
            ModSetting("region", "Region", ModSetting.CHOICE, JsonPrimitive("Europe"), options = listOf("Europe", "Americas", "Asia")),
            ModSetting("version", "Service version", ModSetting.TEXT, JsonPrimitive("4.2.0"), help = "As the service names it", pattern = "\\d+(\\.\\d+){2}"),
            ModSetting("rate", "Sample rate", ModSetting.NUMBER, JsonPrimitive(24000), min = 8000.0, max = 48000.0),
            ModSetting("short", "Shorter pauses", ModSetting.SWITCH, JsonPrimitive(false)),
        ),
    )
    private val beeps = Manifest("beeps", "Beeps", "1.0", description = "Every word as a beep. For testing.", api = 1)
    private val entries = listOf(
        Mods.Entry(voices, enabled = true, running = true, problem = null, settings = mapOf("region" to JsonPrimitive("Asia")), size = 48_000, voices = true),
        Mods.Entry(beeps, enabled = true, running = false, problem = "main.lua:12: attempt to call a nil value (global 'beep')", settings = emptyMap(), size = 2_000, voices = false),
    )

    @Test fun modsScreen() {
        var opened: String? = null
        compose.setContent { BookwormTheme { ModsScreen(entries, {}, {}, { opened = it }, { _, _ -> }) } }
        compose.onRoot().captureRoboImage("build/shots/mods.png")
        compose.onNodeWithText("Beeps").performClick()
        assertEquals("beeps", opened)
    }

    @Test fun noModsYet() {
        compose.setContent { BookwormTheme { ModsScreen(emptyList(), {}, {}, {}, { _, _ -> }) } }
        compose.onNodeWithText("No mods yet").assertExists()
        compose.onRoot().captureRoboImage("build/shots/mods_empty.png")
    }

    @Test fun modPage() {
        val log = "12:01:07 loaded: 412 voices\n12:03:40 speak: the service answered 503, trying again\n"
        var changed: Pair<String, JsonPrimitive>? = null
        compose.setContent { BookwormTheme { ModPage(entries[0], log, {}, {}, { k, v -> changed = k to v }, {}, {}) } }
        compose.onRoot().captureRoboImage("build/shots/mod_page.png")
        compose.onNodeWithText("Shorter pauses").performClick()
        assertEquals("short" to JsonPrimitive(true), changed)
        // (the editor for text and numbers, a dialog with a text field, is left out: under Robolectric a text field
        // in a dialog never lets Compose go idle)
    }

    @Test fun addingAMod() {
        compose.setContent { BookwormTheme { AddModDialog(voices, null, {}, {}) } }
        compose.onNodeWithText("Add Cloud Voices?").assertExists()
        compose.onNodeWithText("speech.example.com").assertExists()
        compose.onRoot().captureRoboImage("build/shots/mod_add.png")
    }

    @Test fun updatingAModThatWantsAnotherHost() {
        val older = entries[0].copy(manifest = voices.copy(version = "2.0", hosts = listOf("speech.example.com")))
        compose.setContent { BookwormTheme { AddModDialog(voices, older, {}, {}) } }
        compose.onNodeWithText("Update Cloud Voices?").assertExists()
        compose.onNodeWithText("new").assertExists()
        compose.onRoot().captureRoboImage("build/shots/mod_update.png")
    }

    @Test fun aModWithoutInternet() {
        compose.setContent { BookwormTheme { AddModDialog(beeps, null, {}, {}) } }
        compose.onNodeWithText("It doesn't use the internet.").assertExists()
    }
}
