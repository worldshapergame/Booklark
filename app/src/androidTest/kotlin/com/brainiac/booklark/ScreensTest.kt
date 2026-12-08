package com.brainiac.booklark

import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The app's own screens on the phone. CI runs the emulator tests on the release build, as R8 leaves it, and the other
 * tests show only the library: a part of the reader R8 cut away would end the app here.
 */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph

    @Test fun aBookOpensInTheReaderAndStays() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-screens").apply { deleteRecursively(); mkdirs() }
        val epub = Fixtures.distinctEpub(File(dir, "screens.epub"))
        val id = graph.importer.importFile(epub, "screens.epub", null)!!
        val before = graph.library.book(id)!!.lastOpened
        val open = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_BOOK, id)
        ActivityScenario.launch<MainActivity>(open).use { shown ->
            // the reader marks the book opened once MuPDF has it
            withTimeout(30_000) { while (graph.library.book(id)?.lastOpened == before) delay(200) }
            // its pages laid out and drawn, its controls made
            delay(4_000)
            assertEquals(Lifecycle.State.RESUMED, shown.state)
            val screen = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull("no screenshot", screen)
            val colours = HashSet<Int>()
            for (y in 0 until screen.height step 9) for (x in 0 until screen.width step 9) colours += screen.getPixel(x, y)
            assertTrue("the page shows nothing (${colours.size} colours)", colours.size > 8)
        }
    }
}
