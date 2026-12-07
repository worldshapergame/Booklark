package com.brainiac.booklark

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

/**
 * On a real Android: sound made the way the narrator makes it (16-bit mono PCM, streamed to one track marked as
 * speech) is played out. Nothing else is involved (no screen, media session or audio focus), so when reading aloud
 * fails this tells whether the phone's sound itself is to blame.
 */
@RunWith(AndroidJUnit4::class)
class SpeakerTest {
    @Test fun aToneIsPlayedOut() {
        val rate = 16_000
        val tone = ShortArray(rate * 2) { (sin(2 * PI * 440 * it / rate) * 8000).toInt().toShort() }
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(min, rate / 3 * 2))
            .build()
        try {
            Log.i(TAG, "playing")
            track.play()
            var i = 0
            val until = System.currentTimeMillis() + 10_000
            while (i < tone.size && System.currentTimeMillis() < until) {
                val w = track.write(tone, i, minOf(2048, tone.size - i), AudioTrack.WRITE_NON_BLOCKING)
                if (w < 0) break
                i += w
                if (w == 0) Thread.sleep(15)
            }
            Log.i(TAG, "written $i of ${tone.size}")
            while (track.playbackHeadPosition < tone.size * 9 / 10 && System.currentTimeMillis() < until) Thread.sleep(50)
            Log.i(TAG, "heard ${track.playbackHeadPosition} of ${tone.size}")
            assertTrue("all of it written ($i of ${tone.size})", i == tone.size)
            assertTrue("played out (${track.playbackHeadPosition} of ${tone.size})", track.playbackHeadPosition >= tone.size * 9 / 10)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private companion object {
        const val TAG = "SpeakerTest"
    }
}
