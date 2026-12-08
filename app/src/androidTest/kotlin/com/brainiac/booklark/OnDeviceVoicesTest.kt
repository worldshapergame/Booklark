package com.brainiac.booklark

import android.content.pm.PackageManager
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import com.brainiac.booklark.speech.SpeechUnavailable
import com.brainiac.booklark.speech.SupertonicVoices
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.voices.OrtSessions
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.FloatBuffer

/**
 * On a real Android: ONNX Runtime, which runs the on-device voices, loads (its native library is fit for the phone),
 * sends nothing to Microsoft, and doesn't start with the app; it is Booklark's own build, with only the operators our
 * models use; and with no model downloaded, the voices say so plainly.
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

    // one node each, from four floats "x" to "y" (voices/src/test/resources/onnx, as the JVM tests use them)
    @Test fun theAppCarriesBooklarksOwnOnnxRuntime() {
        assertArrayEquals(floatArrayOf(0f, 2f, 0f, 4f), run("relu", floatArrayOf(-1f, 2f, -3f, 4f)), 0f)
        val e = runCatching { run("abs", floatArrayOf(-1f, 2f, -3f, 4f)) }.exceptionOrNull()
        assertEquals("Maven's ONNX Runtime, with every operator, was packaged: $e",
            OrtException.OrtErrorCode.ORT_NOT_IMPLEMENTED, (e as? OrtException)?.code)
    }

    private fun run(model: String, x: FloatArray): FloatArray {
        val env = OrtEnvironment.getEnvironment()
        val file = File(app.cacheDir, "$model.onnx")
        InstrumentationRegistry.getInstrumentation().context.assets.open("onnx/$model.onnx").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return OrtSessions(env, threads = 1).use { sessions ->
            sessions.open(file.path).use { session ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(x.size.toLong())).use { input ->
                    session.run(mapOf("x" to input)).use { result ->
                        val out = (result[0] as OnnxTensor).floatBuffer
                        FloatArray(out.remaining()).also { out.get(it) }
                    }
                }
            }
        }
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
