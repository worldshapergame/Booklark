package com.brainiac.booklark

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.brainiac.booklark.data.LibraryPlace
import com.brainiac.booklark.data.LibraryPlaces
import com.brainiac.booklark.ui.library.BooksPlaceSheet
import com.brainiac.booklark.ui.library.BooksWhere
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the books are kept: the dialog that shows it and moves them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class BooksPlaceShots {
    @get:Rule val compose = createComposeRule()

    private val folders = mapOf(
        LibraryPlace.INSIDE to null,
        LibraryPlace.DOCUMENTS to "/storage/emulated/0/Documents/Booklark",
        LibraryPlace.DOWNLOAD to "/storage/emulated/0/Download/Booklark",
    )

    @Test fun insideBooklarkWithDocumentsChosen() {
        var moved: LibraryPlace? = null
        compose.setContent {
            BooklarkTheme { BooksPlaceSheet(BooksWhere(LibraryPlace.INSIDE, 214, 3_400_000_000), null, folders, { moved = it }, {}, {}) }
        }
        compose.onNodeWithText("Your 214 books (3.4 GB) are inside Booklark, where only it sees them.").assertExists()
        compose.onNodeWithText("Move them").assertDoesNotExist()
        compose.onNodeWithText("Documents › Booklark").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/library_books_place.png")
        compose.onNodeWithText("Move them").performClick()
        assertEquals(LibraryPlace.DOCUMENTS, moved)
    }

    @Test fun inDocumentsWhileMoving() {
        var opened: String? = null
        compose.setContent {
            BooklarkTheme {
                BooksPlaceSheet(BooksWhere(LibraryPlace.DOCUMENTS, 214, 3_400_000_000), LibraryPlaces.Moving(LibraryPlace.DOCUMENTS, 57, 214), folders, {}, { opened = it }, {})
            }
        }
        compose.onNodeWithText("57 of 214. They can be read meanwhile.").assertExists()
        compose.onNodeWithText("Open in Files", substring = true).performClick()
        assertEquals("/storage/emulated/0/Documents/Booklark", opened)
        captureScreenRoboImage("build/shots/library_books_place_moving.png")
    }
}
