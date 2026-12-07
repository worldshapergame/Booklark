package com.brainiac.booklark.audiobook

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import com.brainiac.booklark.core.audiobook.Avc
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One piece of what an encoder made: its bytes, when it is heard or seen (in microseconds), and whether a picture stands on its own. */
internal class Encoded(val data: ByteArray, val timeUs: Long, val key: Boolean)

/**
 * AAC-LC, mono, at [rate] samples a second, through the phone's own encoder. PCM goes in with [write]; what comes out
 * goes to [out], a frame of 1024 samples at a time.
 */
internal class AacEncoder(val rate: Int, bitrate: Int, private val out: (Encoded) -> Unit) : Closeable {
    private val codec = MediaCodec.createEncoderByType(MIME)
    private val info = MediaCodec.BufferInfo()
    private var given = 0L
    private var ended = false

    /** How the decoder is to be set up (AudioSpecificConfig): the encoder's own when it says, else worked out. */
    var config: ByteArray = config(rate)
        private set

    init {
        val f = MediaFormat.createAudioFormat(MIME, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Throwable) {
            codec.release()
            throw e
        }
    }

    fun write(pcm: ShortArray) {
        var at = 0
        while (at < pcm.size) {
            val i = codec.dequeueInputBuffer(WAIT_US)
            if (i < 0) { drain(); continue }
            val buf = codec.getInputBuffer(i)!!
            buf.clear()
            val n = minOf(buf.remaining() / 2, pcm.size - at)
            buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, at, n)
            codec.queueInputBuffer(i, 0, n * 2, given * 1_000_000L / rate, 0)
            given += n
            at += n
            drain()
        }
    }

    /** Ends the sound: what the encoder still holds comes out. */
    fun finish() {
        while (true) {
            val i = codec.dequeueInputBuffer(WAIT_US)
            if (i < 0) { drain(); continue }
            codec.queueInputBuffer(i, 0, 0, given * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            break
        }
        while (!ended) drain(WAIT_US)
    }

    private fun drain(wait: Long = 0) {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, wait)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> codec.outputFormat.getByteBuffer("csd-0")?.let { config = bytes(it) }
                o >= 0 -> {
                    val buf = codec.getOutputBuffer(o)!!
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (config && info.size > 0) this.config = bytes(buf, info.offset, info.size)
                    else if (info.size > 0) out(Encoded(bytes(buf, info.offset, info.size), info.presentationTimeUs, true))
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { ended = true; return }
                }
            }
        }
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
    }

    companion object {
        const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
        private const val WAIT_US = 10_000L
        private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

        /** The AudioSpecificConfig of AAC-LC at [rate] with [channels] channels. */
        fun config(rate: Int, channels: Int = 1): ByteArray {
            val index = RATES.indexOf(rate)
            require(index >= 0) { "AAC has no rate $rate" }
            val v = (2 shl 11) or (index shl 7) or (channels shl 3)
            return byteArrayOf((v ushr 8).toByte(), v.toByte())
        }
    }
}

/**
 * H.264 pictures of [width]×[height] at one a second, a picture that stands on its own every ten, through the phone's
 * encoder: still cards, so the pictures between those cost almost nothing. Baseline profile, so pictures come out in
 * the order they went in.
 */
internal class AvcEncoder(val width: Int, val height: Int, private val out: (Encoded) -> Unit) : Closeable {
    private val codec = MediaCodec.createEncoderByType(MIME)
    private val info = MediaCodec.BufferInfo()
    private var ended = false
    var sps: ByteArray? = null
        private set
    var pps: ByteArray? = null
        private set

    init {
        fun format(baseline: Boolean) = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, 1)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEY_EVERY_S)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            if (baseline) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                // 3.1 goes up to 1280×720; 4, to 1920×1080
                setInteger(MediaFormat.KEY_LEVEL, if (width * height > 1280 * 720) MediaCodecInfo.CodecProfileLevel.AVCLevel4 else MediaCodecInfo.CodecProfileLevel.AVCLevel31)
            }
        }
        try {
            // some encoders refuse a profile they would have used anyway: then their own choice
            try {
                codec.configure(format(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                codec.reset()
                codec.configure(format(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            codec.start()
        } catch (e: Throwable) {
            codec.release()
            throw e
        }
    }

    /** [card] shown from [timeUs] on. */
    fun write(card: Yuv, timeUs: Long) {
        while (true) {
            val i = codec.dequeueInputBuffer(WAIT_US)
            if (i < 0) { drain(); continue }
            val image = codec.getInputImage(i)
            if (image != null) card.into(image) else card.intoNv12(codec.getInputBuffer(i)!!)
            codec.queueInputBuffer(i, 0, width * height * 3 / 2, timeUs, 0)
            break
        }
        drain()
    }

    fun finish() {
        while (true) {
            val i = codec.dequeueInputBuffer(WAIT_US)
            if (i < 0) { drain(); continue }
            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            break
        }
        while (!ended) drain(WAIT_US)
    }

    private fun drain(wait: Long = 0) {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, wait)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    f.getByteBuffer("csd-0")?.let { parameters(bytes(it)) }
                    f.getByteBuffer("csd-1")?.let { parameters(bytes(it)) }
                }
                o >= 0 -> {
                    val data = bytes(codec.getOutputBuffer(o)!!, info.offset, info.size)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (config) parameters(data)
                    else if (data.isNotEmpty()) out(Encoded(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0))
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { ended = true; return }
                }
            }
        }
    }

    /** The sequence and picture parameter sets, wherever the encoder puts them. */
    private fun parameters(annexB: ByteArray) {
        for (u in Avc.units(annexB)) when (Avc.type(u)) {
            7 -> sps = u
            8 -> pps = u
        }
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
    }

    companion object {
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val WAIT_US = 10_000L
        /** For pages whose type should be sharp: a still picture costs little of it, so a page read slowly costs little. */
        private const val BITRATE = 1_000_000
        const val KEY_EVERY_S = 10
    }
}

/**
 * A picture as video takes it: Y'CbCr 4:2:0 in BT.709's limited range, worked out once for a card that is shown for
 * many seconds. It goes into whichever layout the encoder's input has (planar, or the two kinds of semi-planar).
 */
internal class Yuv(val width: Int, val height: Int, val y: ByteArray, val u: ByteArray, val v: ByteArray) {
    private val cw = width / 2
    private val ch = height / 2
    private var uvRows: ByteArray? = null
    private var vuRows: ByteArray? = null

    fun into(image: Image) {
        val planes = image.planes
        plane(planes[0], y, width, height)
        val pu = planes[1]
        val pv = planes[2]
        when {
            pu.pixelStride == 1 && pv.pixelStride == 1 -> { plane(pu, u, cw, ch); plane(pv, v, cw, ch) }
            pu.pixelStride == 2 && pv.pixelStride == 2 && pu.rowStride == pv.rowStride -> when (order(pu.buffer, pv.buffer)) {
                // Cb and Cr side by side: each row in one go, through the plane that comes first
                NV12 -> interleaved(pu.buffer, pv.buffer, pu.rowStride, uvRows ?: rows(u, v).also { uvRows = it }, v)
                NV21 -> interleaved(pv.buffer, pu.buffer, pv.rowStride, vuRows ?: rows(v, u).also { vuRows = it }, u)
                else -> { each(pu, u); each(pv, v) }
            }
            else -> { each(pu, u); each(pv, v) }
        }
    }

    /** Into a plain buffer, as NV12 (for an encoder that offers no image to fill). */
    fun intoNv12(buf: ByteBuffer) {
        buf.clear()
        buf.put(y)
        buf.put(uvRows ?: rows(u, v).also { uvRows = it })
    }

    private fun plane(p: Image.Plane, src: ByteArray, w: Int, h: Int) {
        val buf = p.buffer
        if (p.pixelStride != 1) { each(p, src, w, h); return }
        if (p.rowStride == w) {
            buf.position(0)
            buf.put(src, 0, minOf(src.size, buf.remaining()))
            return
        }
        for (r in 0 until h) {
            buf.position(r * p.rowStride)
            buf.put(src, r * w, minOf(w, buf.remaining()))
        }
    }

    private fun each(p: Image.Plane, src: ByteArray, w: Int = cw, h: Int = ch) {
        val buf = p.buffer
        for (r in 0 until h) for (c in 0 until w) {
            val at = r * p.rowStride + c * p.pixelStride
            if (at < buf.limit()) buf.put(at, src[r * w + c])
        }
    }

    /**
     * Writes the rows of two interleaved planes through [first], the one that starts first in memory; the last sample
     * of each row may lie past [first]'s end, so it also goes in through [second].
     */
    private fun interleaved(first: ByteBuffer, second: ByteBuffer, rowStride: Int, rows: ByteArray, secondPlane: ByteArray) {
        for (r in 0 until ch) {
            val at = r * rowStride
            if (at >= first.limit()) break
            first.position(at)
            first.put(rows, r * cw * 2, minOf(cw * 2, first.limit() - at))
            val last = at + 2 * (cw - 1)
            if (last < second.limit()) second.put(last, secondPlane[r * cw + cw - 1])
        }
    }

    private fun rows(a: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(cw * ch * 2)
        for (i in 0 until cw * ch) { out[2 * i] = a[i]; out[2 * i + 1] = b[i] }
        return out
    }

    companion object {
        private const val NV12 = 1
        private const val NV21 = 2
        private const val OTHER = 0

        /** Which of two semi-planar chroma planes starts first: Cb (NV12), Cr (NV21), or neither shares memory. */
        private fun order(u: ByteBuffer, v: ByteBuffer): Int {
            if (u.limit() < 3 || v.limit() < 3) return OTHER
            val keep = u.get(1)
            fun aliases(probe: () -> Byte): Boolean {
                u.put(1, 0x55); val a = probe() == 0x55.toByte()
                u.put(1, 0x2A); val b = probe() == 0x2A.toByte()
                return a && b
            }
            val result = when {
                aliases { v.get(0) } -> NV12
                aliases { v.get(2) } -> NV21
                else -> OTHER
            }
            u.put(1, keep)
            return result
        }

        /** [bitmap] (an even width and height) in BT.709's limited range, each colour sample the mean of four pixels. */
        fun of(bitmap: Bitmap): Yuv {
            val w = bitmap.width
            val h = bitmap.height
            require(w % 2 == 0 && h % 2 == 0)
            val px = IntArray(w * h)
            bitmap.getPixels(px, 0, w, 0, 0, w, h)
            val y = ByteArray(w * h)
            val u = ByteArray(w / 2 * h / 2)
            val v = ByteArray(w / 2 * h / 2)
            for (i in px.indices) {
                val p = px[i]
                val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
                y[i] = (((47 * r + 157 * g + 16 * b + 128) shr 8) + 16).toByte()
            }
            for (cy in 0 until h / 2) for (cx in 0 until w / 2) {
                var r = 0; var g = 0; var b = 0
                for ((dx, dy) in CORNERS) {
                    val p = px[(cy * 2 + dy) * w + cx * 2 + dx]
                    r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF
                }
                r = (r + 2) / 4; g = (g + 2) / 4; b = (b + 2) / 4
                val k = cy * (w / 2) + cx
                u[k] = (((-26 * r - 86 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                v[k] = (((112 * r - 102 * g - 10 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
            }
            return Yuv(w, h, y, u, v)
        }

        private val CORNERS = listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1)
    }
}

private fun bytes(buf: ByteBuffer, offset: Int = buf.position(), size: Int = buf.remaining()): ByteArray {
    val out = ByteArray(size)
    val d = buf.duplicate()
    d.position(offset)
    d.limit(offset + size)
    d.get(out)
    return out
}
