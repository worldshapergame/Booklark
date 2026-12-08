package com.brainiac.booklark

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.ui.update.UpdateBanner
import com.brainiac.booklark.ui.update.UpdatesScreen
import com.brainiac.booklark.update.Build
import com.brainiac.booklark.update.UpdateState
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Updates from GitHub: before a token is given, a version downloading and ready, a token GitHub no longer takes; the library's banner. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class UpdatesShots {
    @get:Rule val compose = createComposeRule()

    private val build = Build(131, "0.1.131", "abc1234", Build.Asset(1, "booklark.apk", 141_000_000), "0".repeat(64))

    private fun show(state: UpdateState, hasToken: Boolean = true, canInstall: Boolean = true, onToken: (String?) -> Unit = {}, onInstall: () -> Unit = {}) {
        compose.setContent {
            BooklarkTheme {
                UpdatesScreen(
                    state, "0.1.124", hasToken, auto = true, wifiOnly = true, canInstall = canInstall,
                    onToken = onToken, onCheck = {}, onDownload = {}, onInstall = onInstall, onAllow = {},
                    onAuto = {}, onWifiOnly = {}, onNewToken = {}, onClose = {},
                )
            }
        }
    }

    @Test fun beforeATokenIsGiven() {
        var saved: String? = null
        show(UpdateState.Idle(null), hasToken = false, onToken = { saved = it })
        compose.onNodeWithText("Open GitHub").assertExists()
        compose.onRoot().captureRoboImage("build/shots/updates_token.png")
        compose.onNodeWithText("Token").performTextInput("github_pat_11AAAAAAA0abcdefghijkl")
        compose.onNodeWithText("Save").performClick()
        assertEquals("github_pat_11AAAAAAA0abcdefghijkl", saved)
    }

    @Test fun aVersionDownloading() {
        show(UpdateState.Downloading(build, 52_000_000), canInstall = false)
        compose.onNodeWithText("Downloading version 0.1.131").assertExists()
        compose.onNodeWithText("Booklark needs your leave to install its updates. Android asks once.").assertExists()
        compose.onRoot().captureRoboImage("build/shots/updates_downloading.png")
    }

    @Test fun aVersionReady() {
        var installed = false
        show(UpdateState.Ready(build), onInstall = { installed = true })
        compose.onRoot().captureRoboImage("build/shots/updates_ready.png")
        compose.onNodeWithText("Install now").performClick()
        assertTrue(installed)
    }

    @Test fun aTokenNoLongerTaken() {
        show(UpdateState.Failed("GitHub didn't take the token: it may have run out. Make a new one and paste it here.", badToken = true))
        compose.onRoot().captureRoboImage("build/shots/updates_bad_token.png")
    }

    @Test fun theLibrarysBanner() {
        var installed = false
        compose.setContent {
            BooklarkTheme {
                Column {
                    UpdateBanner(UpdateState.Ready(build), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, { installed = true }, {})
                    UpdateBanner(UpdateState.Failed("x", badToken = true), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, {}, {})
                    UpdateBanner(UpdateState.UpToDate(0), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, {}, {})
                }
            }
        }
        compose.onNodeWithText("Version 0.1.131 of Booklark is ready").assertExists()
        compose.onRoot().captureRoboImage("build/shots/updates_banner.png")
        compose.onNodeWithText("Install").performClick()
        assertTrue(installed)
    }
}
