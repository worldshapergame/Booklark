package com.brainiac.booklark

import android.content.ComponentCallbacks2
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Models let go of when Android asks for memory back: which asks count, and which models are at rest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrimmingTest {
    @Test fun aModelRestsAfterHalfAMinuteUnused() {
        assertFalse(Trimmable.rested(lastUse = 100_000, now = 100_000))
        assertFalse(Trimmable.rested(lastUse = 100_000, now = 129_999))
        assertTrue(Trimmable.rested(lastUse = 100_000, now = 130_000))
        // never used
        assertTrue(Trimmable.rested(lastUse = 0, now = 40_000))
    }

    @Suppress("DEPRECATION")
    @Test fun outOfSightOrShortOfMemoryAsksForModels() {
        assertFalse(Trimmable.asksForModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        for (level in listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE, ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
        )) assertTrue("level $level", Trimmable.asksForModels(level))
    }

    @Suppress("DEPRECATION")
    @Test fun picturesForDrawingGoOnlyOnceTheAppIsInTheBackground() {
        assertFalse(Trimmable.asksForPictures(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertFalse(Trimmable.asksForPictures(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(Trimmable.asksForPictures(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(Trimmable.asksForPictures(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test fun askingMakesNothingNew() {
        val app = ApplicationProvider.getApplicationContext<BooklarkApp>()
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        // translation and enhancement weren't used, so trimming doesn't make them to let them go
        assertFalse(app.graph.translationsMade.isInitialized())
        assertFalse(app.graph.enhancementMade.isInitialized())
    }
}
