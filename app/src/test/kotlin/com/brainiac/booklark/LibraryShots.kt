package com.brainiac.booklark

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.brainiac.booklark.data.LibraryView
import com.brainiac.booklark.ui.library.ItemKey
import com.brainiac.booklark.ui.library.LibraryModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The library as it looks with books in it. Images go to app/build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class LibraryShots {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val graph get() = (compose.activity.application as BooklarkApp).graph
    private val model get() = ViewModelProvider(compose.activity, object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T = error("the screen makes it")
    })[LibraryModel::class.java]

    private fun settle() {
        repeat(6) { compose.waitForIdle(); Thread.sleep(150) }
    }

    private fun shot(name: String) { settle(); compose.onRoot().captureRoboImage("build/shots/$name.png") }

    @Test fun library() {
        runBlocking { Samples.seed(graph.db, graph.storage) }
        shot("library_shelf")

        val fiction = runBlocking { graph.db.folders().allNow().first { it.name == "Fiction" }.id }
        compose.runOnUiThread { model.open(fiction) }
        shot("library_folder")
        compose.runOnUiThread { model.open(null) }

        runBlocking { graph.settings.setView(LibraryView.GRID) }
        shot("library_grid")
        runBlocking { graph.settings.setView(LibraryView.LIST) }
        shot("library_list")
        runBlocking { graph.settings.setView(LibraryView.SHELF) }

        val someBook = runBlocking { graph.db.books().getAll((1L..30L).toList()).first { it.title == "Copper and Salt" }.id }
        compose.runOnUiThread { model.select(ItemKey.BookKey(someBook)); model.select(ItemKey.FolderKey(fiction)) }
        settle()
        captureScreenRoboImage("build/shots/library_selection.png")
    }

    /** After Google's backup brought the library back without its files: books marked, and one tapped. */
    @Test fun notOnThisPhone() {
        runBlocking { Samples.seed(graph.db, graph.storage) }
        val books = runBlocking { graph.db.books().allNow() }
        // a book being read with its cover gone too, a book on the shelf, a book with a generated cover
        for (title in listOf("Copper and Salt", "Field Guide to Moss", "Notes on Tidal Engines")) {
            val b = books.first { it.title == title }
            graph.storage.book(b.openName).delete()
            if (title == "Copper and Salt") graph.storage.cover(b.coverFile!!).delete()
        }
        // the library looks again when it changes
        runBlocking { graph.library.setFavorite(listOf(books.first { it.title == "Winter Mathematics" }.id), true) }
        settle()
        assertEquals(3, model.missing.value.size)
        // drawn afresh, as after a restore (here the files went while their pictures were on screen)
        runBlocking { graph.settings.setView(LibraryView.GRID) }
        settle()
        runBlocking { graph.settings.setView(LibraryView.SHELF) }
        repeat(2) { settle() } // the generated covers in place of the pictures that aren't there
        shot("library_not_on_this_phone")
        runBlocking { graph.settings.setView(LibraryView.LIST) }
        shot("library_not_on_this_phone_list")
        // the list's small covers carry the mark as an icon that says what it means
        compose.onAllNodesWithContentDescription("Not on this phone")[0].assertExists()
        // the book being read, at the top
        compose.onAllNodesWithText("Not on this phone")[0].performClick()
        settle()
        captureScreenRoboImage("build/shots/library_not_on_this_phone_dialog.png")
        compose.onNodeWithText("Add the file").assertExists()
        runBlocking { graph.settings.setView(LibraryView.SHELF) }
    }
}
