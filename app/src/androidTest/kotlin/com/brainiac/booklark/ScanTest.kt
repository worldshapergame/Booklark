package com.brainiac.booklark

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.brainiac.booklark.core.scan.ScanSession
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.scan.ScanStore
import com.brainiac.booklark.scan.ScanWorker
import com.brainiac.booklark.scan.PageCamera
import com.brainiac.booklark.scan.Scanner
import com.brainiac.booklark.vision.OcrPacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.coroutines.resume

/**
 * On a real Android: photos of pages lying on a desk become a book in the chosen folder, called what its first page
 * says, with the pages' text found where it is written; pages added later make the book longer, and only they are
 * read. And the camera itself: its frames are looked at, and a photo is taken.
 */
@RunWith(AndroidJUnit4::class)
class ScanTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph

    private val texts = listOf(
        "The lark rose over the wet field and sang as it climbed into the light above the hedges, and the farmer stopped his " +
            "work to listen. Every morning in spring the same bird returned to the same field, and the children of the village " +
            "learned to wait for its song before they walked to school along the river.",
        "Swallows arrive later, when the evenings are warm and insects gather above the water. They build their nests of mud " +
            "under the eaves of barns and stables, and the same pair may come back to the same nest for many summers, mending " +
            "it with fresh clay carried from the banks of the pond.",
        "In winter the robin stays, singing even in the frost, and defends its garden against every other robin. Gardeners " +
            "know it as a companion, for it follows the spade and waits for worms turned up from the cold soil, bold enough to " +
            "perch on the handle of a fork left standing.",
    )

    /** A page of a book: a heading on the first, then lines of [text] in a serif type, as a printed page at 150 dots an inch. */
    private fun page(heading: String?, text: String): Bitmap {
        val b = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(248, 246, 240))
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 25, 25); typeface = Typeface.SERIF; textSize = 38f }
        var y = 220f
        if (heading != null) {
            val big = Paint(ink).apply { textSize = 96f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD) }
            c.drawText(heading, (1240 - big.measureText(heading)) / 2, 300f, big)
            y = 480f
        }
        var line = ""
        fun put() { c.drawText(line, 130f, y, ink); y += 60f; line = "" }
        for (w in text.split(" ")) {
            val next = if (line.isEmpty()) w else "$line $w"
            if (line.isNotEmpty() && ink.measureText(next) > 980f) { put(); line = w } else line = next
        }
        if (line.isNotEmpty()) put()
        return b
    }

    /** [page] photographed lying on a wooden desk, from a little to one side, written as a JPEG to [file]. */
    private fun photo(page: Bitmap, file: File, lean: Float) {
        val b = Bitmap.createBitmap(2000, 2600, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(116, 78, 48))
        val grain = Paint().apply { color = Color.rgb(98, 64, 38); strokeWidth = 5f }
        for (y in 0 until 2600 step 31) c.drawLine(0f, y.toFloat(), 2000f, y + 60f, grain)
        val m = Matrix()
        m.setPolyToPoly(
            floatArrayOf(0f, 0f, 1240f, 0f, 1240f, 1754f, 0f, 1754f), 0,
            floatArrayOf(330f + lean, 300f, 1690f - lean, 330f, 1760f, 2310f, 250f, 2280f), 0, 4,
        )
        c.drawBitmap(page, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
    }

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 3 }.toSet()

    /** Makes the scan in [dir] into its book, as "Make the book" does, and waits for it: the book's id. */
    private suspend fun make(dir: File): Long {
        graph.scans.make(dir, "", wifiOnly = false)
        val done = withTimeoutOrNull(600_000) {
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow("scan:${dir.name}")
                .first { l -> l.isNotEmpty() && l.all { it.state.isFinished } }
        }
        assertNotNull("the book is made in time", done)
        val info = done!!.last()
        assertEquals("made: ${info.outputData.getString(ScanWorker.MESSAGE)}", WorkInfo.State.SUCCEEDED, info.state)
        return info.outputData.getLong(ScanWorker.BOOK, -1L).also { assertTrue(it > 0) }
    }

    @Test fun photosOfPagesBecomeABookAndPagesCanBeAddedLater() = runBlocking<Unit> {
        val store = graph.scans.store
        store.draft.deleteRecursively()
        val folder = graph.library.createFolder(null, "Scanned birds")
        var id = -1L
        try {
            // three photos, as taken; the job downloads what reads English first
            var session = ScanSession(language = "en", folder = folder)
            withContext(Dispatchers.IO) {
                store.draft.mkdirs()
                for ((i, t) in texts.withIndex()) {
                    val f = File(store.draft, "photo-$i.jpg")
                    photo(page(if (i == 0) "Field Notes" else null, t), f, lean = 40f * i)
                    session = session.added(f.name)
                }
                store.save(store.draft, session)
            }
            val aside = withContext(Dispatchers.IO) { store.setAside() }
            id = make(aside)
            assertTrue(graph.models.installed(OcrPacks.TEXT))

            val book = graph.library.book(id)!!
            assertEquals("its first page's heading", "Field Notes", book.title)
            assertEquals(folder, book.folderId)
            assertEquals("en", book.language)
            assertTrue("its scan is kept with it", store.hasScan(id))
            MuBook.open(graph.storage, book).use { mu ->
                assertEquals(3, mu.pageCount())
                for ((i, t) in texts.withIndex()) {
                    val read = words(mu.text(i, keep = false).text)
                    val expected = words(t)
                    Log.i(TAG, "page $i: ${read.size} words, ${expected.count { it in read }} of ${expected.size} expected")
                    assertTrue("page $i's text is found where it is written", expected.count { it in read } >= expected.size * 0.85)
                }
            }

            // a page added later: the book grows by one, the pages read before aren't read again
            val dir = store.ofBook(id)
            val readBefore = withContext(Dispatchers.IO) { dir.listFiles()!!.filter { it.name.endsWith(".json") && it.name != ScanStore.SESSION }.associate { it.name to it.lastModified() } }
            assertEquals(3, readBefore.size)
            withContext(Dispatchers.IO) {
                var s = store.load(dir)!!
                File(dir, ScanStore.BEFORE).writeText(s.toJson())
                val f = File(dir, "photo-more.jpg")
                photo(page(null, EXTRA), f, lean = -30f)
                s = s.added(f.name)
                store.save(dir, s)
            }
            assertEquals(id, make(dir))
            val again = graph.library.book(id)!!
            assertEquals("Field Notes", again.title)
            MuBook.open(graph.storage, again).use { mu ->
                assertEquals(4, mu.pageCount())
                val read = words(mu.text(3, keep = false).text)
                assertTrue("the new page's text", words(EXTRA).count { it in read } >= words(EXTRA).size * 0.85)
            }
            withContext(Dispatchers.IO) {
                for ((name, at) in readBefore) assertEquals("$name isn't read again", at, File(dir, name).lastModified())
                assertTrue("nothing kept to go back to", !File(dir, ScanStore.BEFORE).exists())
            }
        } finally {
            if (id > 0) graph.library.deleteBooks(listOf(id))
            graph.library.deleteFolders(listOf(folder), keepBooks = false)
            store.draft.deleteRecursively()
        }
        assertTrue("the book's scan goes with it", !store.hasScan(id))
    }

    /**
     * The phone's own camera (the emulator's pretend one): what it sees is looked at, and a photo is taken. The camera
     * is shown on a screen as in the app: CameraX's controller binds nothing until a preview is attached to it. The
     * screen is Booklark's own, with the preview put in its place: a bare ComponentActivity is only declared in debug
     * builds (Compose's test manifest), and these tests also run on the release build.
     */
    @Test fun theCameraIsLookedThroughAndTakesAPhoto() = runBlocking<Unit> {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        val camera = withContext(Dispatchers.Main) { PageCamera(app) }
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            try {
                screen.onActivity { activity ->
                    val preview = PreviewView(activity).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
                    activity.setContentView(preview)
                    camera.controller.bindToLifecycle(activity)
                    preview.controller = camera.controller
                }
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { k -> camera.controller.initializationFuture.addListener({ k.resume(Unit) }, Runnable::run) }
                }
                val has = withContext(Dispatchers.Main) { camera.controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }
                assumeTrue("this phone has a camera at the back", has)
                val seen = withTimeoutOrNull(60_000) { camera.seen.first { it != null } }
                assertNotNull("frames are looked at", seen)
                val file = File(app.cacheDir, "camera-test.jpg").apply { delete() }
                val taken = withTimeoutOrNull(60_000) {
                    withContext(Dispatchers.Main) {
                        suspendCancellableCoroutine<String?> { k -> camera.take(file, { k.resume(null) }, { k.resume(it) }) }
                    }
                }
                assertEquals("a photo is taken", null, taken)
                val size = Scanner.size(file)
                assertNotNull("it is a picture", size)
                Log.i(TAG, "photo ${size!!.first}×${size.second}, focal ${withContext(Dispatchers.Main) { camera.focal(size.first, size.second) }}")
                assertTrue(size.first * size.second >= 640 * 480)
                file.delete()
            } finally {
                withContext(Dispatchers.Main) {
                    camera.controller.unbind()
                    camera.close()
                }
            }
        }
    }

    private companion object {
        const val TAG = "ScanTest"
        const val EXTRA = "The heron stands in the shallows without moving for an hour, then strikes at a fish faster than the " +
            "eye can follow. It nests high in the trees with others of its kind, and the colony grows noisy in the early " +
            "spring when the young are hungry."
    }
}
