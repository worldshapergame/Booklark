package com.brainiac.booklark.voices

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** For the speech tests: how loud speech is, how long, and (with BOOKLARK_SPEECH_OUT set) a WAV file to listen to. */
object SpeechFiles {
    fun rms(a: FloatArray, from: Int = 0, to: Int = a.size): Double {
        var s = 0.0
        for (i in from until to) s += a[i] * a[i]
        return sqrt(s / (to - from).coerceAtLeast(1))
    }

    fun seconds(s: Speech) = s.samples.size.toDouble() / s.rate

    fun keep(name: String, s: Speech) {
        val out = System.getenv("BOOKLARK_SPEECH_OUT")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        out.mkdirs()
        val pcm = ByteBuffer.allocate(s.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (x in s.samples) pcm.putShort((x.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(s.rate).putInt(s.rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.capacity())
        File(out, "$name.wav").writeBytes(h.array() + pcm.array())
    }
}
