package com.worldshaper.bookworm

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.worldshaper.bookworm.data.LibraryView
import com.worldshaper.bookworm.ui.library.ItemKey
import com.worldshaper.bookworm.ui.library.LibraryModel
import kotlinx.coroutines.runBlocking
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

    private val graph get() = (compose.activity.application as BookwormApp).graph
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
}
