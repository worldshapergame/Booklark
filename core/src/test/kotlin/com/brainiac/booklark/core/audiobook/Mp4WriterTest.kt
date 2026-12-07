package com.brainiac.booklark.core.audiobook

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class Mp4WriterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fixtures = File(System.getProperty("fixtures"), "audiobook")

    /** AAC frames from an ADTS stream, and the AudioSpecificConfig its headers describe. */
    private class Aac(val frames: List<ByteArray>, val config: ByteArray, val rate: Int, val channels: Int)

    private fun adts(f: File): Aac {
        val b = f.readBytes()
        val frames = ArrayList<ByteArray>()
        var i = 0
        var profile = 0; var index = 0; var channels = 0
        while (i + 7 <= b.size) {
            check((b[i].toInt() and 0xFF) == 0xFF && (b[i + 1].toInt() and 0xF0) == 0xF0) { "not ADTS at $i" }
            val noCrc = b[i + 1].toInt() and 1 == 1
            profile = (b[i + 2].toInt() and 0xC0 ushr 6) + 1
            index = b[i + 2].toInt() and 0x3C ushr 2
            channels = (b[i + 2].toInt() and 1 shl 2) or (b[i + 3].toInt() and 0xC0 ushr 6)
            val length = (b[i + 3].toInt() and 3 shl 11) or (b[i + 4].toInt() and 0xFF shl 3) or (b[i + 5].toInt() and 0xE0 ushr 5)
            val header = if (noCrc) 7 else 9
            frames += b.copyOfRange(i + header, i + length)
            i += length
        }
        val config = byteArrayOf((profile shl 3 or (index ushr 1)).toByte(), (index and 1 shl 7 or (channels shl 3)).toByte())
        return Aac(frames, config, intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)[index], channels)
    }

    private fun png(): ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(60, 90, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

    /** The boxes of an MP4 file, by path ("moov/trak/mdia/hdlr"), each with its body. */
    private fun boxes(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        val containers = setOf("moov", "trak", "mdia", "minf", "stbl", "udta", "ilst", "dinf", "tref", "gmhd")
        fun walk(from: Int, to: Int, path: String) {
            var i = from
            while (i + 8 <= to) {
                val bb = ByteBuffer.wrap(bytes, i, 16.coerceAtMost(bytes.size - i))
                var size = bb.int.toLong() and 0xFFFFFFFFL
                val type = String(bytes, i + 4, 4, Charsets.ISO_8859_1)
                var header = 8
                if (size == 1L) { size = ByteBuffer.wrap(bytes, i + 8, 8).long; header = 16 }
                val p = if (path.isEmpty()) type else "$path/$type"
                out += p to bytes.copyOfRange(i + header, (i + size).toInt())
                when {
                    type in containers -> walk(i + header, (i + size).toInt(), p)
                    type == "meta" -> walk(i + header + 4, (i + size).toInt(), p)
                    path.endsWith("ilst") -> walk(i + header, (i + size).toInt(), p)
                }
                i += size.toInt()
            }
        }
        walk(0, bytes.size, "")
        return out
    }

    private fun ffprobe(f: File): String? {
        val probe = System.getenv("BOOKLARK_FFPROBE")?.takeIf { it.isNotEmpty() } ?: return null
        val p = ProcessBuilder(probe, "-v", "error", "-show_format", "-show_streams", "-show_chapters", "-of", "flat", f.absolutePath).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, p.exitValue(), text)
        return text
    }

    /** ffmpeg decodes all of [f] without a complaint (and [f] is kept in BOOKLARK_AUDIOBOOK_OUT, to look at). */
    private fun decodes(f: File) {
        System.getenv("BOOKLARK_AUDIOBOOK_OUT")?.takeIf { it.isNotEmpty() }?.let { f.copyTo(File(it, f.name), overwrite = true) }
        val probe = System.getenv("BOOKLARK_FFPROBE")?.takeIf { it.isNotEmpty() } ?: return
        val ffmpeg = File(File(probe).parentFile, "ffmpeg").takeIf { it.canExecute() }?.path ?: return
        val p = ProcessBuilder(ffmpeg, "-v", "error", "-i", f.absolutePath, "-f", "null", "-").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, p.exitValue(), text)
        assertEquals("", text.trim(), "ffmpeg complained")
    }

    private fun value(flat: String, key: String): String? =
        flat.lineSequence().firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.trim('"')

    @Test fun anAudiobookWithChaptersAndItsDetails() {
        val aac = adts(File(fixtures, "tone.aac"))
        assertEquals(44100, aac.rate)
        assertEquals(1, aac.channels)
        val f = tmp.newFile("book.m4b")
        val cover = png()
        Mp4Writer(f, video = false).apply {
            val a = audio(aac.rate, aac.channels, aac.config, 48_000)
            for (frame in aac.frames) a.write(frame, duration = 1024)
            finish(
                Mp4Meta(
                    "The Orchard", author = "A. Writer", genre = "Audiobook", comment = AudiobookText.disclosure("Paola (Piper)"),
                    tool = "Booklark", cover = cover, language = "it", audiobook = true,
                ),
                listOf(Chapter(300, "Opening"), Chapter(1000, "Chapter One"), Chapter(1800, "Chapter Two — àèé")),
            )
        }
        val bytes = f.readBytes()
        val b = boxes(bytes)
        fun body(path: String) = b.filter { it.first == path }.map { it.second }
        assertEquals("M4B ", String(body("ftyp").single(), 0, 4))
        assertEquals(2, body("moov/trak").size, "the sound and the chapters")
        val handlers = body("moov/trak/mdia/hdlr").map { String(it, 8, 4) }
        assertEquals(listOf("soun", "text"), handlers)
        // every frame is in the index, and the sound points at its chapters
        val stsz = ByteBuffer.wrap(body("moov/trak/mdia/minf/stbl/stsz").first())
        stsz.int; stsz.int
        assertEquals(aac.frames.size, stsz.int)
        assertEquals(2, ByteBuffer.wrap(body("moov/trak/tref/chap").single()).int)
        // the language, as MP4 packs it
        val mdhd = ByteBuffer.wrap(body("moov/trak/mdia/mdhd").first())
        mdhd.position(20)
        assertEquals(Mp4Writer.packLanguage("ita"), mdhd.short.toInt() and 0xFFFF)
        // Nero's chapter list: three, the first moved to the start
        val chpl = ByteBuffer.wrap(body("moov/udta/chpl").single())
        chpl.position(8)
        assertEquals(3, chpl.get().toInt())
        assertEquals(0L, chpl.long)
        // the details
        val title = body("moov/udta/meta/ilst/©nam/data").single()
        assertEquals("The Orchard", String(title, 8, title.size - 8))
        val covr = body("moov/udta/meta/ilst/covr/data").single()
        assertEquals(14, ByteBuffer.wrap(covr).int, "a PNG")
        assertTrue(covr.copyOfRange(8, covr.size).contentEquals(cover))
        assertEquals(2, body("moov/udta/meta/ilst/stik/data").single()[8].toInt(), "an audiobook")

        ffprobe(f)?.let { flat ->
            assertEquals("aac", value(flat, "streams.stream.0.codec_name"))
            assertEquals("44100", value(flat, "streams.stream.0.sample_rate"))
            assertEquals("The Orchard", value(flat, "format.tags.title"))
            assertEquals("A. Writer", value(flat, "format.tags.artist"))
            val duration = value(flat, "format.duration")!!.toDouble()
            assertEquals(aac.frames.size * 1024 / 44100.0, duration, 0.05)
            assertEquals("Opening", value(flat, "chapters.chapter.0.tags.title"))
            assertEquals("0.000000", value(flat, "chapters.chapter.0.start_time"))
            assertEquals("1.000000", value(flat, "chapters.chapter.1.start_time"))
            assertEquals("Chapter Two — àèé", value(flat, "chapters.chapter.2.tags.title"))
            assertTrue(flat.contains("comment=\"Read aloud by a machine voice"), flat)
        }
        decodes(f)
    }

    @Test fun aVideoOfCardsWithTheSound() {
        val aac = adts(File(fixtures, "tone.aac"))
        val units = Avc.units(File(fixtures, "cards.h264").readBytes())
        val sps = units.first { Avc.type(it) == 7 }
        val pps = units.first { Avc.type(it) == 8 }
        // one picture a frame (a slice each), with the extra information x264 adds before the first
        val frames = units.filter { Avc.type(it) == 1 || Avc.type(it) == 5 }
        assertEquals(6, frames.size)
        val f = tmp.newFile("book.mp4")
        Mp4Writer(f, video = true).apply {
            val v = video(320, 180, sps, pps)
            val a = audio(aac.rate, aac.channels, aac.config, 48_000)
            // interleaved as an app would write them: a card a second, the sound as it comes
            var frame = 0
            for ((i, x) in aac.frames.withIndex()) {
                a.write(x, duration = 1024)
                val ms = (i + 1) * 1024 * 1000L / aac.rate
                while (frame < frames.size && frame * 1000L <= ms) {
                    v.write(Avc.frame(listOf(frames[frame])), duration = 1000, sync = Avc.type(frames[frame]) == 5)
                    frame++
                }
            }
            // the pictures go on a little after the sound
            while (frame < frames.size) { v.write(Avc.frame(listOf(frames[frame])), duration = 1000, sync = Avc.type(frames[frame]) == 5); frame++ }
            finish(Mp4Meta("The Orchard", author = "A. Writer"), listOf(Chapter(0, "Opening"), Chapter(1500, "Chapter One")))
        }
        val b = boxes(f.readBytes())
        assertEquals("isom", String(b.first { it.first == "ftyp" }.second, 0, 4))
        assertEquals(listOf("vide", "soun", "text"), b.filter { it.first == "moov/trak/mdia/hdlr" }.map { String(it.second, 8, 4) })
        // key frames every three
        val stss = ByteBuffer.wrap(b.single { it.first == "moov/trak/mdia/minf/stbl/stss" }.second)
        stss.int
        assertEquals(2, stss.int)
        assertEquals(1, stss.int)
        assertEquals(4, stss.int)

        ffprobe(f)?.let { flat ->
            assertEquals("h264", value(flat, "streams.stream.0.codec_name"))
            assertEquals("320", value(flat, "streams.stream.0.width"))
            assertEquals("6", value(flat, "streams.stream.0.nb_frames"))
            assertEquals("aac", value(flat, "streams.stream.1.codec_name"))
            assertEquals("Chapter One", value(flat, "chapters.chapter.1.tags.title"))
        }
        decodes(f)
    }

    @Test fun startCodesAndLengths() {
        val annexB = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 3, 0, 0, 0, 1, 0x65, 4, 5, 0, 0)
        val units = Avc.units(annexB)
        assertEquals(listOf(listOf(0x67, 1, 2), listOf(0x68, 3), listOf(0x65, 4, 5)), units.map { u -> u.map { it.toInt() } })
        assertEquals(listOf(7, 8, 5), units.map(Avc::type))
        // parameter sets stay in the header; the picture gets its length
        assertEquals(listOf(0, 0, 0, 3, 0x65, 4, 5), Avc.frame(units).map { it.toInt() })
        assertEquals(Mp4Writer.packLanguage("und"), Mp4Writer.packLanguage("?!"))
        assertNotNull(Mp4Writer.packLanguage("eng"))
    }
}
