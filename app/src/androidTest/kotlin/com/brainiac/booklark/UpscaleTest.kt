package com.brainiac.booklark

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.vision.Ncnn
import com.brainiac.booklark.vision.Raster
import com.brainiac.booklark.vision.Upscaler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Making pictures larger on the phone: the library built for it loads, both models come with the app, and a
 * picture comes back four and twice as large, on the GPU when the emulator offers a real one, else on the CPU. How
 * long it took is logged.
 */
@RunWith(AndroidJUnit4::class)
class UpscaleTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun picturesComeBackLargerOnThePhone() {
        Ncnn.load()
        Log.i(TAG, "GPU: ${Ncnn.gpu() ?: "none, the CPU"}")
        // a page's corner: dark strokes on paper
        val picture = Raster(96, 64, IntArray(96 * 64) { i -> if ((i % 96) / 6 % 3 == 0 && (i / 96) % 16 < 10) 0xFF202020.toInt() else 0xFFF4F0E6.toInt() })
        for (kind in Upscaler.Kind.entries) {
            val param = context.assets.open("upscale/${kind.file}.param").use { it.readBytes() }
            val weights = context.assets.open("upscale/${kind.file}.bin").use { it.readBytes() }
            Upscaler.open(param, weights, kind).use { upscaler ->
                val started = System.nanoTime()
                val four = upscaler.upscale(picture)
                Log.i(TAG, "$kind on the ${if (upscaler.onGpu) "GPU" else "CPU"}: %.2f s".format((System.nanoTime() - started) / 1e9))
                assertEquals(384, four.width)
                assertEquals(256, four.height)
                val two = upscaler.upscale(picture, factor = 2)
                assertEquals(192, two.width)
                // the paper stays paper, the strokes stay dark
                assertTrue(Integer.toHexString(four[300, 250]), (four[300, 250] and 0xFF) > 200)
                assertTrue(Integer.toHexString(four[8, 8]), (four[8, 8] and 0xFF) < 80)
            }
        }
    }

    private companion object {
        const val TAG = "UpscaleTest"
    }
}
