package com.brainiac.booklark

import android.content.pm.PackageManager
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.onnxruntime.OrtEnvironment
import com.brainiac.booklark.speech.SpeechUnavailable
import com.brainiac.booklark.speech.SupertonicVoices
import com.brainiac.booklark.speech.VoiceModels
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On a real Android: ONNX Runtime, which runs the on-device voices, loads (its native library is fit for the phone),
 * sends nothing to Microsoft, and doesn't start with the app; and with no model downloaded, the voices say so plainly.
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceVoicesTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp

    @Test fun onnxRuntimeLoadsWithItsTelemetryOff() {
        assertEquals("1", Os.getenv(BooklarkApp.NO_TELEMETRY))
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS)
        val providers = info.providers.orEmpty().map { it.name }
        assertFalse(providers.toString(), providers.any { it.contains("onnxruntime", ignoreCase = true) })
        val env = OrtEnvironment.getEnvironment()
        assertTrue(env.version, env.version.startsWith("1.32"))
        env.setTelemetry(false)
    }

    @Test fun withoutTheModelThereAreNoVoices() = runBlocking {
        val models = VoiceModels(app, OkHttpClient(), File(app.cacheDir, "no-models").apply { deleteRecursively() })
        val engine = SupertonicVoices(models)
        assertTrue(engine.voices().isEmpty())
        val e = runCatching { engine.say("Good evening.", SupertonicVoices.VOICES.first(), 1f, 1f) }.exceptionOrNull()
        assertTrue(e.toString(), e is SpeechUnavailable && e.engineDown)
        engine.close()
    }

    @Test fun theAppsModelsAreKeptOutOfBackups() {
        assertTrue(app.graph.models.root.path.startsWith(app.noBackupFilesDir.path))
    }
}
