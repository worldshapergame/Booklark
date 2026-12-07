package com.brainiac.booklark.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer

/** ONNX Runtime set up once for the vision models: telemetry off, at most [threads] threads a model. */
internal class Onnx(threads: Int) : AutoCloseable {
    val env: OrtEnvironment = OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        // PaddlePaddle's exports carry constants nothing uses, which ONNX Runtime warns about at length on loading
        setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
    }

    fun open(model: File): Model {
        if (!model.isFile) throw java.io.FileNotFoundException("No model at $model")
        return Model(env, env.createSession(model.path, options))
    }

    override fun close() = options.close()
}

/** A model with one picture in and one array of numbers out, as all of PaddleOCR's are. */
internal class Model(private val env: OrtEnvironment, private val session: OrtSession) : AutoCloseable {
    private val input = session.inputNames.first()

    /** The model run on [data] shaped as [shape]: the numbers it gives back and their shape. */
    fun run(data: FloatArray, shape: LongArray): Pair<FloatArray, LongArray> =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { x ->
            session.run(mapOf(input to x)).use { result ->
                val out = result[0] as OnnxTensor
                val buf = out.floatBuffer
                FloatArray(buf.remaining()).also { buf.get(it) } to out.info.shape
            }
        }

    override fun close() = session.close()
}

/**
 * [pictures], all [w]×[h], as the planes of numbers a model takes: each colour (in [order], "RGB" or "BGR") made
 * (v / 255 - mean) / std, with the mean and std given in that same order.
 */
internal fun planes(pictures: List<Raster>, w: Int, h: Int, order: String, mean: FloatArray, std: FloatArray): FloatArray {
    val plane = w * h
    val out = FloatArray(pictures.size * 3 * plane)
    val shifts = IntArray(3) { c -> when (order[c]) { 'R' -> 16; 'G' -> 8; else -> 0 } }
    for ((n, p) in pictures.withIndex()) {
        require(p.width == w && p.height == h)
        val base = n * 3 * plane
        for (c in 0 until 3) {
            val s = shifts[c]
            val k = 1f / (255f * std[c])
            val m = mean[c] / std[c]
            val o = base + c * plane
            for (i in 0 until plane) out[o + i] = (p.pixels[i] shr s and 0xFF) * k - m
        }
    }
    return out
}

internal val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
internal val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
