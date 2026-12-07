package com.brainiac.booklark

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.audiobook.AudiobookRequest
import com.brainiac.booklark.audiobook.MadeAudiobook
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.ListenPrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * On a real Android, with its own encoders: a book made into an M4B audiobook with its chapters and cover, and into an
 * MP4 video for YouTube, each read back by Android's own media reader; and made in the background, then listed.
 */
@RunWith(AndroidJUnit4::class)
class AudiobookTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph
    private val dir = File(app.cacheDir, "fixtures-audiobook")
    private lateinit var book: BookEntity
    private lateinit var before: ListenPrefs

    @Before fun setUp() = runBlocking<Unit> {
        graph.mods.ready()
        graph.mods.install(graph.mods.open(ByteArrayInputStream(Fixtures.humMod(msPerLetter = 6))))
        before = graph.settings.listen.first()
        graph.settings.updateListen { it.copy(voice = "hum:hum", speed = 1f, detect = false) }
        dir.deleteRecursively(); dir.mkdirs()
        val f = Fixtures.chaptersEpub(File(dir, "three.epub"))
        val id = graph.importer.importFile(f, "three.epub", null)!!
        book = graph.library.book(id)!!
    }

    @After fun tearDown() = runBlocking<Unit> {
        graph.library.deleteBooks(listOf(book.id))
        graph.settings.updateListen { before }
        graph.mods.remove("hum")
        graph.audiobooks.list().filter { it.book == book.id }.forEach { graph.audiobooks.delete(it) }
        dir.deleteRecursively()
    }

    private fun make(video: Boolean, out: File): MadeAudiobook = runBlocking {
        var last = 0f
        graph.audiobookMaker.make(book, 0, Int.MAX_VALUE, video, null, out) { p -> assertTrue("progress goes on", p.fraction >= last); last = p.fraction }
    }

    @Test fun anAudiobookWithItsChaptersAndCover() {
        val out = File(dir, "three.m4b")
        val made = make(video = false, out)
        assertEquals(listOf("One", "Two", "Three"), made.chapters.map { it.title })
        assertEquals(0L, made.chapters[0].startMs)
        assertTrue("${made.chapters}", made.chapters.zipWithNext().all { (a, b) -> b.startMs > a.startMs + 1000 })
        assertEquals("Hum", made.voice)

        val ex = MediaExtractor().apply { setDataSource(out.path) }
        val audio = (0 until ex.trackCount).map(ex::getTrackFormat).single { it.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        assertEquals(MediaFormat.MIMETYPE_AUDIO_AAC, audio.getString(MediaFormat.KEY_MIME))
        assertEquals(44_100, audio.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(1, audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val durationMs = audio.getLong(MediaFormat.KEY_DURATION) / 1000
        assertTrue("$durationMs ms against ${made.durationMs}", abs(durationMs - made.durationMs) < 250)
        ex.release()

        retrieve(out) { m ->
            assertEquals("Three Chapters", m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            assertEquals("Ada Lane", m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
            assertEquals("yes", m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            assertNotNull("the cover", m.embeddedPicture)
        }
        assertTrue("the hum is heard", loudest(out) > 2000)
    }

    @Test fun aVideoForYouTube() {
        val out = File(dir, "three.mp4")
        val made = make(video = true, out)
        val ex = MediaExtractor().apply { setDataSource(out.path) }
        val formats = (0 until ex.trackCount).map(ex::getTrackFormat)
        val video = formats.single { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, video.getString(MediaFormat.KEY_MIME))
        assertEquals(1280, video.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(720, video.getInteger(MediaFormat.KEY_HEIGHT))
        assertTrue(formats.any { it.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC })
        val videoMs = video.getLong(MediaFormat.KEY_DURATION) / 1000
        assertTrue("$videoMs ms of pictures for ${made.durationMs} of sound", abs(videoMs - made.durationMs) < 1100)
        ex.release()

        retrieve(out) { m ->
            assertEquals("yes", m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
            // a picture decodes: the card, dark around the words
            val frame = m.getFrameAtTime(1_500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            assertNotNull("a picture", frame)
            frame!!
            assertEquals(1280, frame.width)
            val corner = frame.getPixel(8, 8)
            assertTrue("dark background: ${Integer.toHexString(corner)}", (corner shr 16 and 0xFF) < 60)
            val bright = (0 until frame.height step 2).sumOf { y -> (640 until 1280 step 2).count { x -> (frame.getPixel(x, y) shr 16 and 0xFF) > 200 } }
            assertTrue("the title is drawn: $bright", bright > 400)
        }
    }

    @Test fun madeInTheBackgroundAndListed() = runBlocking<Unit> {
        // Android lets work show its notification while the app is on screen
        val shown = ActivityScenario.launch(MainActivity::class.java)
        try {
            graph.audiobooks.make(AudiobookRequest(book.id, book.title, 0, Int.MAX_VALUE, video = false, part = null))
            val list = withTimeoutOrNull(120_000) { graph.audiobooks.made.first { l -> l.any { it.book == book.id } } }
            assertNotNull("made and listed (${graph.audiobooks.jobs.first()})", list)
            val a = list!!.first { it.book == book.id }
            assertTrue(a.name.endsWith(".m4b"))
            assertTrue(graph.audiobooks.file(a).length() == a.size && a.size > 10_000)
            assertEquals(3, a.chapters.size)
            assertTrue(a.description, a.description.contains("Read aloud by a machine voice (Hum)"))
            assertEquals("Three Chapters, by Ada Lane (audiobook)", a.sharedTitle)
        } finally {
            shown.close()
        }
    }

    private fun retrieve(file: File, check: (MediaMetadataRetriever) -> Unit) {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(file.path)
            check(m)
        } finally {
            m.release()
        }
    }

    /** The loudest sample in the first seconds of [file]'s sound, decoded by the phone. */
    private fun loudest(file: File): Int {
        val ex = MediaExtractor().apply { setDataSource(file.path) }
        val t = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        ex.selectTrack(t)
        val f = ex.getTrackFormat(t)
        val dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
        dec.configure(f, null, null, 0)
        dec.start()
        val info = MediaCodec.BufferInfo()
        var max = 0
        var samples = 0
        var fed = false
        try {
            while (samples < 44_100 * 4) {
                if (!fed) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    val pcm = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (pcm.hasRemaining()) { max = maxOf(max, abs(pcm.get().toInt())); samples++ }
                    dec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            dec.stop(); dec.release(); ex.release()
        }
        return max
    }
}
