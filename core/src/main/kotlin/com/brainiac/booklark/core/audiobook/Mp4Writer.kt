package com.brainiac.booklark.core.audiobook

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/** A chapter of an audiobook: where it begins, in milliseconds, and its title. */
data class Chapter(val startMs: Long, val title: String)

/**
 * What an audiobook file says about itself: its title, author, and so on. [comment] says how it was made (a machine
 * voice), [cover] is a JPEG or PNG. [audiobook] marks it as one (iTunes' media kind), for players that sort by it.
 */
data class Mp4Meta(
    val title: String,
    val author: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val year: String? = null,
    val comment: String? = null,
    val description: String? = null,
    val tool: String? = null,
    val cover: ByteArray? = null,
    val language: String? = null,
    val audiobook: Boolean = false,
)

/**
 * Writes an MP4 file (an M4B audiobook, or an MP4 video): AAC audio, H.264 video if any, and chapters, both as Nero's
 * chapter list (`chpl`, which most players read) and as a QuickTime chapter track (which Apple's players read).
 * Samples go to the file as they come, a second or so at a time per track; the index (`moov`) is written at the end,
 * with 64-bit offsets when the file grows past 4 GB.
 */
class Mp4Writer(file: File, private val video: Boolean) : Closeable {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private val tracks = ArrayList<Track>()
    private var mdatStart = 0L
    private var closed = false

    /** A track and its samples: sizes, durations (in its own timescale), the sync ones, and the chunks they are in. */
    abstract inner class Track internal constructor(val timescale: Int) {
        internal val id = tracks.size + 1
        internal val sizes = Ints()
        internal val durations = Ints()
        internal val sync = Ints()
        internal val chunkOffsets = Longs()
        internal val chunkCounts = Ints()
        private val pending = ByteArrayOutputStream()
        private var pendingCount = 0
        private var pendingTime = 0L
        internal var total = 0L

        /** One sample of [duration] (in this track's timescale), a sync sample (one that can be started from) if [sync]. */
        fun write(data: ByteArray, offset: Int = 0, length: Int = data.size, duration: Int, sync: Boolean = true) {
            check(!closed) { "already finished" }
            require(duration >= 0)
            pending.write(data, offset, length)
            sizes += length
            durations += duration
            if (sync) this.sync += sizes.size
            total += duration
            pendingCount++
            pendingTime += duration
            if (pendingTime >= timescale || pending.size() >= CHUNK_BYTES) flush()
        }

        internal fun flush() {
            if (pendingCount == 0) return
            chunkOffsets += out.filePointer
            chunkCounts += pendingCount
            out.write(pending.toByteArray())
            pending.reset()
            pendingCount = 0
            pendingTime = 0
        }

        internal abstract fun handler(): String
        internal abstract fun sampleEntry(): ByteArray
        internal open fun mediaHeader(): ByteArray = ByteArray(0)
    }

    /** AAC: [config] is the AudioSpecificConfig (an encoder's first, "codec config" output). 1024 samples a frame. */
    inner class Audio internal constructor(val rate: Int, private val channels: Int, private val config: ByteArray, private val bitrate: Int) : Track(rate) {
        override fun handler() = "soun"
        override fun mediaHeader() = box("smhd", full(0, 0), ByteArray(4))
        override fun sampleEntry(): ByteArray {
            val b = Bytes()
            b.zeros(6); b.u16(1) // data reference
            b.zeros(8) // version, revision, vendor
            b.u16(channels); b.u16(16); b.u16(0); b.u16(0)
            b.u32(rate.toLong() shl 16)
            b.raw(esds())
            return box("mp4a", b.bytes())
        }

        private fun esds(): ByteArray {
            val maxSize = sizes.max()
            val decoderInfo = descriptor(0x05, config)
            val decoderConfig = Bytes().apply {
                u8(0x40) // MPEG-4 audio
                u8(0x15) // audio stream
                u24(maxSize.toLong()); u32(bitrate.toLong()); u32(bitrate.toLong())
                raw(decoderInfo)
            }.bytes()
            val es = Bytes().apply { u16(0); u8(0); raw(descriptor(0x04, decoderConfig)); raw(descriptor(0x06, byteArrayOf(2))) }.bytes()
            return box("esds", full(0, 0), descriptor(0x03, es))
        }
    }

    /** H.264, as length-prefixed NAL units ([Avc.frame] turns an encoder's output into one), of [width] × [height]. */
    inner class Video internal constructor(val width: Int, val height: Int, private val sps: ByteArray, private val pps: ByteArray, timescale: Int) : Track(timescale) {
        override fun handler() = "vide"
        override fun mediaHeader() = box("vmhd", full(0, 1), ByteArray(8))
        override fun sampleEntry(): ByteArray {
            val b = Bytes()
            b.zeros(6); b.u16(1)
            b.zeros(16)
            b.u16(width); b.u16(height)
            b.u32(0x00480000); b.u32(0x00480000) // 72 dpi
            b.u32(0); b.u16(1)
            val name = "Booklark".toByteArray()
            b.u8(name.size); b.raw(name); b.zeros(31 - name.size)
            b.u16(0x18); b.u16(0xFFFF)
            b.raw(box("avcC", avcC()))
            return box("avc1", b.bytes())
        }

        private fun avcC(): ByteArray {
            val b = Bytes()
            b.u8(1); b.u8(sps[1].toInt() and 0xFF); b.u8(sps[2].toInt() and 0xFF); b.u8(sps[3].toInt() and 0xFF)
            b.u8(0xFF) // 4-byte lengths
            b.u8(0xE1); b.u16(sps.size); b.raw(sps)
            b.u8(1); b.u16(pps.size); b.raw(pps)
            // the high profiles carry their chroma format and bit depths: 4:2:0, 8 bits
            if ((sps[1].toInt() and 0xFF) in HIGH_PROFILES) { b.u8(0xFC or 1); b.u8(0xF8); b.u8(0xF8); b.u8(0) }
            return b.bytes()
        }
    }

    /** The chapters as a QuickTime text track: a sample a chapter, its title. */
    private inner class ChapterTrack : Track(1000) {
        override fun handler() = "text"
        override fun mediaHeader(): ByteArray {
            val gmin = box("gmin", full(0, 0), Bytes().apply { u16(0x40); u16(0x8000); u16(0x8000); u16(0x8000); u16(0); u16(0) }.bytes())
            val text = box("text", Bytes().apply { u32(0x10000); u32(0); u32(0); u32(0); u32(0x10000); u32(0); u32(0); u32(0); u32(0x40000000) }.bytes())
            return box("gmhd", gmin, text)
        }
        override fun sampleEntry(): ByteArray {
            val b = Bytes()
            b.zeros(6); b.u16(1)
            b.u32(1); b.u8(0); b.u8(0); b.u32(0) // display flags, justification, background
            b.zeros(8) // text box
            b.u32(0); b.u16(1); b.u8(0); b.u8(0); b.u32(0) // style
            b.raw(box("ftab", Bytes().apply { u16(1); u16(1); u8(0) }.bytes()))
            return box("text", b.bytes())
        }
    }

    init {
        val brands = if (video) listOf("isom", "iso2", "avc1", "mp41") else listOf("M4B ", "M4A ", "mp42", "isom")
        out.write(box("ftyp", (if (video) "isom" else "M4B ").toByteArray(), int(if (video) 0x200 else 0), brands.joinToString("").toByteArray()))
        // the media data, its size (64 bits) filled in at the end
        mdatStart = out.filePointer
        out.write(int(1)); out.write("mdat".toByteArray()); out.write(ByteArray(8))
    }

    fun audio(rate: Int, channels: Int, config: ByteArray, bitrate: Int): Audio = Audio(rate, channels, config, bitrate).also { tracks += it }

    fun video(width: Int, height: Int, sps: ByteArray, pps: ByteArray, timescale: Int = 1000): Video =
        Video(width, height, sps, pps, timescale).also { tracks += it }

    /**
     * Ends the file: the chapters (from 0 ms on; the first starts at 0 whatever it says), what it says about itself,
     * and the index.
     */
    fun finish(meta: Mp4Meta, chapters: List<Chapter>) {
        check(!closed)
        bookLanguage = meta.language?.let { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrNull() }?.takeIf { it.length == 3 } ?: "und"
        val main = tracks.toList()
        require(main.isNotEmpty()) { "nothing written" }
        val totalMs = main.maxOf { it.total * 1000 / it.timescale }
        val marks = chapters.sortedBy { it.startMs }.filter { it.startMs < totalMs }
            .mapIndexed { i, c -> if (i == 0) c.copy(startMs = 0) else c }
            .distinctBy { it.startMs }
        var chapterTrack: ChapterTrack? = null
        if (marks.isNotEmpty()) {
            val t = ChapterTrack()
            for ((i, c) in marks.withIndex()) {
                val end = marks.getOrNull(i + 1)?.startMs ?: totalMs
                val text = c.title.toByteArray()
                val sample = Bytes().apply { u16(text.size); raw(text); raw(ENCD) }.bytes()
                t.write(sample, duration = (end - c.startMs).toInt())
            }
            tracks += t
            chapterTrack = t
        }
        for (t in tracks) t.flush()
        val mdatEnd = out.filePointer
        out.seek(mdatStart + 8)
        out.writeLong(mdatEnd - mdatStart)
        out.seek(mdatEnd)
        val wide = tracks.any { t -> t.chunkOffsets.size > 0 && t.chunkOffsets.last() > 0xFFFFFFFFL }
        val traks = tracks.map { t -> trak(t, totalMs, wide, chapterTrack.takeIf { t !== it }?.id) }
        out.write(box("moov", mvhd(totalMs), *traks.toTypedArray(), udta(meta, marks)))
        closed = true
        out.close()
    }

    override fun close() {
        if (!closed) { closed = true; out.close() }
    }

    // ---- the index ----

    private fun mvhd(totalMs: Long): ByteArray {
        val b = Bytes()
        val long = totalMs > 0xFFFFFFFFL
        if (long) { b.u64(0); b.u64(0); b.u32(1000); b.u64(totalMs) } else { b.u32(0); b.u32(0); b.u32(1000); b.u32(totalMs) }
        b.u32(0x00010000); b.u16(0x0100); b.zeros(10)
        b.raw(MATRIX)
        b.zeros(24)
        b.u32((tracks.size + 1).toLong())
        return box("mvhd", full(if (long) 1 else 0, 0), b.bytes())
    }

    private fun trak(t: Track, totalMs: Long, wide: Boolean, chapters: Int?): ByteArray {
        val ms = t.total * 1000 / t.timescale
        val chapter = t is ChapterTrack
        val tkhd = Bytes().apply {
            // enabled and in the movie; the chapter track is neither shown nor heard
            val long = ms > 0xFFFFFFFFL
            if (long) { u64(0); u64(0); u32(t.id.toLong()); u32(0); u64(ms) } else { u32(0); u32(0); u32(t.id.toLong()); u32(0); u32(ms) }
            zeros(8); u16(0); u16(0)
            u16(if (t is Audio) 0x0100 else 0); u16(0)
            raw(MATRIX)
            if (t is Video) { u32(t.width.toLong() shl 16); u32(t.height.toLong() shl 16) } else { u32(0); u32(0) }
        }.bytes()
        val tkhdBox = box("tkhd", full(if (ms > 0xFFFFFFFFL) 1 else 0, if (chapter) 0 else 3), tkhd)
        val tref = if (chapters != null && !chapter) box("tref", box("chap", int(chapters))) else ByteArray(0)
        val mdhd = Bytes().apply {
            val long = t.total > 0xFFFFFFFFL
            if (long) { u64(0); u64(0); u32(t.timescale.toLong()); u64(t.total) } else { u32(0); u32(0); u32(t.timescale.toLong()); u32(t.total) }
            u16(packLanguage(languageOf(t))); u16(0)
        }.bytes()
        val mdhdBox = box("mdhd", full(if (t.total > 0xFFFFFFFFL) 1 else 0, 0), mdhd)
        val name = when (t) { is Audio -> "SoundHandler"; is Video -> "VideoHandler"; else -> "ChapterHandler" }
        val hdlr = box("hdlr", full(0, 0), int(0), t.handler().toByteArray(), ByteArray(12), name.toByteArray(), byteArrayOf(0))
        val dinf = box("dinf", box("dref", full(0, 0), int(1), box("url ", full(0, 1))))
        val stbl = box("stbl", stsd(t), stts(t), stss(t), stsc(t), stsz(t), chunkOffsets(t, wide))
        val minf = box("minf", t.mediaHeader(), dinf, stbl)
        return box("trak", tkhdBox, tref, box("mdia", mdhdBox, hdlr, minf))
    }

    private var bookLanguage = "und"
    private fun languageOf(t: Track) = if (t is Video) "und" else bookLanguage

    private fun stsd(t: Track) = box("stsd", full(0, 0), int(1), t.sampleEntry())

    private fun stts(t: Track): ByteArray {
        val runs = Bytes()
        var count = 0
        var i = 0
        val d = t.durations
        while (i < d.size) {
            var j = i
            while (j < d.size && d[j] == d[i]) j++
            runs.u32((j - i).toLong()); runs.u32(d[i].toLong())
            count++
            i = j
        }
        return box("stts", full(0, 0), int(count), runs.bytes())
    }

    /** Which samples can be started from; left out when all can. */
    private fun stss(t: Track): ByteArray {
        if (t !is Video || t.sync.size == t.sizes.size) return ByteArray(0)
        val b = Bytes()
        for (i in 0 until t.sync.size) b.u32(t.sync[i].toLong())
        return box("stss", full(0, 0), int(t.sync.size), b.bytes())
    }

    private fun stsc(t: Track): ByteArray {
        val b = Bytes()
        var count = 0
        for (i in 0 until t.chunkCounts.size) {
            if (i > 0 && t.chunkCounts[i] == t.chunkCounts[i - 1]) continue
            b.u32((i + 1).toLong()); b.u32(t.chunkCounts[i].toLong()); b.u32(1)
            count++
        }
        return box("stsc", full(0, 0), int(count), b.bytes())
    }

    private fun stsz(t: Track): ByteArray {
        val b = Bytes()
        for (i in 0 until t.sizes.size) b.u32(t.sizes[i].toLong())
        return box("stsz", full(0, 0), int(0), int(t.sizes.size), b.bytes())
    }

    private fun chunkOffsets(t: Track, wide: Boolean): ByteArray {
        val b = Bytes()
        for (i in 0 until t.chunkOffsets.size) if (wide) b.u64(t.chunkOffsets[i]) else b.u32(t.chunkOffsets[i])
        return box(if (wide) "co64" else "stco", full(0, 0), int(t.chunkOffsets.size), b.bytes())
    }

    // ---- what the file says about itself ----

    private fun udta(meta: Mp4Meta, chapters: List<Chapter>): ByteArray {
        val chpl = if (chapters.isEmpty()) ByteArray(0) else {
            val b = Bytes()
            b.u32(0) // reserved
            b.u8(minOf(chapters.size, 255))
            for (c in chapters.take(255)) {
                b.u64(c.startMs * 10_000) // in 100 ns
                val t = clip(c.title, 255)
                b.u8(t.size); b.raw(t)
            }
            box("chpl", full(1, 0), b.bytes())
        }
        val items = ArrayList<ByteArray>()
        fun text(key: String, value: String?) { if (!value.isNullOrBlank()) items += tag(key, 1, value.toByteArray()) }
        text("©nam", meta.title)
        text("©ART", meta.author)
        text("aART", meta.author)
        text("©alb", meta.album ?: meta.title)
        text("©gen", meta.genre)
        text("©day", meta.year)
        text("©cmt", meta.comment)
        text("desc", meta.description?.take(255))
        text("ldes", meta.description)
        text("©too", meta.tool)
        if (meta.audiobook) items += tag("stik", 21, byteArrayOf(2))
        meta.cover?.let { c ->
            val png = c.size > 4 && c[0] == 0x89.toByte() && c[1] == 'P'.code.toByte()
            items += tag("covr", if (png) 14 else 13, c)
        }
        val hdlr = box("hdlr", full(0, 0), int(0), "mdir".toByteArray(), "appl".toByteArray(), ByteArray(8), byteArrayOf(0))
        val metaBox = box("meta", full(0, 0), hdlr, box("ilst", *items.toTypedArray()))
        return box("udta", chpl, metaBox)
    }

    private fun tag(key: String, type: Int, value: ByteArray): ByteArray =
        box(key, box("data", int(type), int(0), value))

    private fun clip(s: String, max: Int): ByteArray {
        var t = s
        while (t.toByteArray().size > max) t = t.dropLast(1)
        return t.toByteArray()
    }

    companion object {
        private const val CHUNK_BYTES = 256 * 1024
        private val HIGH_PROFILES = setOf(100, 110, 122, 144)
        /** A QuickTime text sample's mark that its text is UTF-8. */
        private val ENCD = byteArrayOf(0, 0, 0, 12, 'e'.code.toByte(), 'n'.code.toByte(), 'c'.code.toByte(), 'd'.code.toByte(), 0, 0, 1, 0)
        private val MATRIX = Bytes().apply { u32(0x00010000); u32(0); u32(0); u32(0); u32(0x00010000); u32(0); u32(0); u32(0); u32(0x40000000) }.bytes()

        /** "ita" as the two bytes MP4 keeps a language in. */
        internal fun packLanguage(code: String): Int {
            val c = code.lowercase().padEnd(3, 'x').take(3)
            if (c.any { it !in 'a'..'z' }) return packLanguage("und")
            return ((c[0] - 'a' + 1) shl 10) or ((c[1] - 'a' + 1) shl 5) or (c[2] - 'a' + 1)
        }

        internal fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        private fun full(version: Int, flags: Int) = int((version shl 24) or (flags and 0xFFFFFF))

        internal fun box(type: String, vararg parts: ByteArray): ByteArray {
            val size = 8 + parts.sumOf { it.size }
            val b = ByteArrayOutputStream(size)
            b.write(int(size)); b.write(type.toByteArray(Charsets.ISO_8859_1))
            for (p in parts) b.write(p)
            return b.toByteArray()
        }

        /** An MPEG-4 descriptor: its tag, its length (in four bytes, which every reader takes), and its body. */
        private fun descriptor(tag: Int, body: ByteArray): ByteArray {
            val n = body.size
            return byteArrayOf(tag.toByte(), (0x80 or (n ushr 21 and 0x7F)).toByte(), (0x80 or (n ushr 14 and 0x7F)).toByte(), (0x80 or (n ushr 7 and 0x7F)).toByte(), (n and 0x7F).toByte()) + body
        }
    }
}

/** H.264 as an Android encoder gives it (NAL units after start codes), as MP4 wants it. */
object Avc {
    /** The NAL units of [annexB], without their start codes. */
    fun units(annexB: ByteArray, offset: Int = 0, length: Int = annexB.size - offset): List<ByteArray> {
        val end = offset + length
        val starts = ArrayList<Int>() // where each start code is
        var i = offset
        while (i + 2 < end) {
            if (annexB[i].toInt() == 0 && annexB[i + 1].toInt() == 0 && annexB[i + 2].toInt() == 1) { starts += i; i += 3 } else i++
        }
        if (starts.isEmpty()) return if (length > 0) listOf(annexB.copyOfRange(offset, end)) else emptyList()
        return starts.mapIndexed { k, at ->
            val from = at + 3
            var to = starts.getOrNull(k + 1) ?: end
            // the zeros before the next start code (a four-byte one, or padding) belong to no unit
            while (to > from && annexB[to - 1].toInt() == 0) to--
            annexB.copyOfRange(from, to)
        }.filter { it.isNotEmpty() }
    }

    fun type(unit: ByteArray) = unit[0].toInt() and 0x1F

    /** A frame's units, each after its length, leaving out parameter sets and delimiters (kept in the file's header). */
    fun frame(units: List<ByteArray>): ByteArray {
        val b = ByteArrayOutputStream()
        for (u in units) {
            if (type(u) in setOf(7, 8, 9)) continue
            b.write(Mp4Writer.int(u.size)); b.write(u)
        }
        return b.toByteArray()
    }
}

/** A growing list of ints, without boxing each. */
internal class Ints {
    private var a = IntArray(1024)
    var size = 0
        private set
    operator fun plusAssign(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun last() = a[size - 1]
    fun max(): Int { var m = 0; for (i in 0 until size) if (a[i] > m) m = a[i]; return m }
}

internal class Longs {
    private var a = LongArray(256)
    var size = 0
        private set
    operator fun plusAssign(v: Long) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun last() = a[size - 1]
}

/** Big-endian bytes, built up. */
internal class Bytes {
    private val b = ByteArrayOutputStream()
    private val d = DataOutputStream(b)
    fun u8(v: Int) = d.writeByte(v)
    fun u16(v: Int) = d.writeShort(v)
    fun u24(v: Long) { d.writeByte((v ushr 16).toInt()); d.writeShort(v.toInt()) }
    fun u32(v: Long) = d.writeInt(v.toInt())
    fun u32(v: Int) = d.writeInt(v)
    fun u64(v: Long) = d.writeLong(v)
    fun zeros(n: Int) = d.write(ByteArray(n))
    fun raw(x: ByteArray) = d.write(x)
    fun bytes(): ByteArray { d.flush(); return b.toByteArray() }
}
