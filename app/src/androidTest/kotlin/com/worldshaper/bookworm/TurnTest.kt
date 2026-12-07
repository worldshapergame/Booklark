package com.worldshaper.bookworm

import android.graphics.RuntimeShader
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.worldshaper.bookworm.ui.reader.CurlShader
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The page-curl shader is compiled by the phone's own graphics stack, so only a real Android can check it. */
@RunWith(AndroidJUnit4::class)
class TurnTest {
    @Test fun curlShaderCompiles() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val s = RuntimeShader(CurlShader.SKSL)
        s.setFloatUniform("size", 1080f, 2000f)
        s.setFloatUniform("origin", 600f, 1500f)
        s.setFloatUniform("dir", 0.8f, 0.6f)
        s.setFloatUniform("radius", 90f)
        s.setFloatUniform("back", 0.95f, 0.9f, 0.8f)
    }
}
