package com.brainiac.booklark.voices

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtException.OrtErrorCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.FloatBuffer

/**
 * Which ONNX Runtime the tests run on. With BOOKLARK_ORT set (see gradle/onnxruntime-tests.gradle.kts) it is Booklark's
 * own, which has only the operators our models use: this shows it really is the one loaded, so the other model tests
 * check that build. The models are one node each, from four floats "x" to "y" at opset 15 (`onnx/relu.onnx` and
 * `onnx/abs.onnx`; the app's emulator test reads them too).
 */
class OrtBuildTest {
    private val ours = System.getProperty("onnxruntime.native.path") != null
    private val env = OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }

    @Test fun anOperatorOurModelsUseRuns() {
        assertArrayEquals(floatArrayOf(0f, 2f, 0f, 4f), run("relu", floatArrayOf(-1f, 2f, -3f, 4f)), 0f)
    }

    @Test fun oursLeavesOutOperatorsNoModelUses() {
        assumeTrue("Booklark's own ONNX Runtime isn't loaded (BOOKLARK_ORT)", ours)
        val e = runCatching { run("abs", floatArrayOf(-1f, 2f, -3f, 4f)) }.exceptionOrNull()
        assertEquals("Abs isn't in this build", OrtErrorCode.ORT_NOT_IMPLEMENTED, (e as? OrtException)?.code)
    }

    private fun run(model: String, x: FloatArray): FloatArray {
        val file = File.createTempFile(model, ".onnx").apply { deleteOnExit() }
        javaClass.getResourceAsStream("/onnx/$model.onnx")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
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
}
