package com.brainiac.booklark.voices

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random

/**
 * Supertone's Supertonic 3 speaking on this device through ONNX Runtime, from the model in [dir] (as [Packs.SUPERTONIC_3]
 * puts it there). The steps are those of Supertone's own code (MIT licence): how long the text takes, the text read,
 * noise turned into speech over a few steps, and the speech made into sound.
 *
 * One call at a time: the caller keeps it to one thread.
 */
class Supertonic(private val dir: File, threads: Int = defaultThreads()) : AutoCloseable {
    // no telemetry to Microsoft (the app also sets ORT_DISABLE_TELEMETRY before ONNX Runtime starts)
    private val env = OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val json = Json { ignoreUnknownKeys = true }

    val sampleRate: Int
    private val baseChunk: Int
    private val compress: Int
    private val latentDim: Int
    private val indexer: IntArray

    private val duration = session("onnx/duration_predictor.onnx")
    private val encoder = session("onnx/text_encoder.onnx")
    private val estimator = session("onnx/vector_estimator.onnx")
    private val vocoder = session("onnx/vocoder.onnx")
    private val styles = HashMap<String, Style>()

    init {
        val cfg = json.parseToJsonElement(File(dir, "onnx/tts.json").readText()).jsonObject
        val ae = cfg["ae"]!!.jsonObject
        val ttl = cfg["ttl"]!!.jsonObject
        sampleRate = ae["sample_rate"]!!.jsonPrimitive.int
        baseChunk = ae["base_chunk_size"]!!.jsonPrimitive.int
        compress = ttl["chunk_compress_factor"]!!.jsonPrimitive.int
        latentDim = ttl["latent_dim"]!!.jsonPrimitive.int
        indexer = json.parseToJsonElement(File(dir, "onnx/unicode_indexer.json").readText()).jsonArray
            .let { a -> IntArray(a.size) { a[it].jsonPrimitive.int } }
    }

    private fun session(path: String) = env.createSession(File(dir, path).path, options)

    /** A voice's style: who is speaking. */
    private class Style(val ttl: OnnxTensor, val dp: OnnxTensor) : AutoCloseable {
        override fun close() { ttl.close(); dp.close() }
    }

    private fun style(name: String): Style = styles.getOrPut(name) {
        require(name in VOICES) { "No Supertonic voice $name" }
        val o = json.parseToJsonElement(File(dir, "voice_styles/$name.json").readText()).jsonObject
        Style(tensor(o["style_ttl"]!!.jsonObject), tensor(o["style_dp"]!!.jsonObject))
    }

    private fun tensor(o: JsonObject): OnnxTensor {
        val dims = o["dims"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }.toLongArray()
        val flat = FloatArray(dims.fold(1L) { a, b -> a * b }.toInt())
        var i = 0
        fun walk(e: kotlinx.serialization.json.JsonElement) {
            if (e is JsonArray) e.forEach(::walk) else flat[i++] = e.jsonPrimitive.content.toFloat()
        }
        walk(o["data"]!!)
        check(i == flat.size) { "A voice style is the wrong size" }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), dims)
    }

    /** Speech: [samples] at [sampleRate], and where each stretch of the text said begins and ends in them. */
    class Speech(val samples: FloatArray, val rate: Int, val parts: List<Part>)

    /** Letters [range] of the text are heard in samples [first] until [first] + [frames]. */
    data class Part(val range: IntRange, val first: Int, val frames: Int)

    /**
     * [text] said in [language] (one of [SupertonicText.LANGUAGES]) by [voice] (one of [VOICES]), [speed] times its pace
     * (0.7 to 2), denoised over [steps] steps (more is better and slower). [random] makes the starting noise: fixed, it
     * makes the same speech each time.
     */
    fun speak(text: String, language: String, voice: String, speed: Float = 1.05f, steps: Int = 8, random: Random = Random()): Speech {
        val st = style(voice)
        val pace = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val chunks = SupertonicText.chunks(text, SupertonicText.maxChunk(language))
        val pieces = ArrayList<FloatArray>()
        val parts = ArrayList<Part>()
        var at = 0
        val gap = (sampleRate * GAP_SECONDS).toInt()
        for ((k, r) in chunks.withIndex()) {
            val wav = infer(text.substring(r.first, r.last + 1), language, st, pace, steps, random)
            if (k > 0) { pieces += FloatArray(gap); at += gap }
            parts += Part(r, at, wav.size)
            pieces += wav
            at += wav.size
        }
        val out = FloatArray(at)
        var o = 0
        for (p in pieces) { p.copyInto(out, o); o += p.size }
        return Speech(out, sampleRate, parts)
    }

    private fun infer(text: String, language: String, st: Style, speed: Float, steps: Int, random: Random): FloatArray {
        val ids = SupertonicText.ids(SupertonicText.prepare(text, language), indexer)
        val n = ids.size
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, n.toLong())).use { textIds ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(n) { 1f }), longArrayOf(1, 1, n.toLong())).use { textMask ->
                val seconds = duration.run(mapOf("text_ids" to textIds, "style_dp" to st.dp, "text_mask" to textMask)).use { r ->
                    (r[0] as OnnxTensor).floatBuffer.get(0)
                } / speed
                val samples = (seconds * sampleRate).toInt().coerceAtLeast(1)
                val chunk = baseChunk * compress
                val frames = (samples + chunk - 1) / chunk
                val dims = latentDim * compress
                encoder.run(mapOf("text_ids" to textIds, "style_ttl" to st.ttl, "text_mask" to textMask)).use { encoded ->
                    val textEmb = encoded[0] as OnnxTensor
                    // every latent frame is speech: the mask is all ones for a single stretch
                    val noise = FloatArray(dims * frames) { random.nextGaussian().toFloat() }
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(frames) { 1f }), longArrayOf(1, 1, frames.toLong())).use { latentMask ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(steps.toFloat())), longArrayOf(1)).use { total ->
                            var xt = OnnxTensor.createTensor(env, FloatBuffer.wrap(noise), longArrayOf(1, dims.toLong(), frames.toLong()))
                            var held: OrtSession.Result? = null
                            try {
                                for (step in 0 until steps) {
                                    OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(step.toFloat())), longArrayOf(1)).use { current ->
                                        val r = estimator.run(mapOf(
                                            "noisy_latent" to xt, "text_emb" to textEmb, "style_ttl" to st.ttl,
                                            "latent_mask" to latentMask, "text_mask" to textMask,
                                            "current_step" to current, "total_step" to total,
                                        ))
                                        // the step's result is the next step's input; what it came from can go
                                        if (held == null) xt.close() else held!!.close()
                                        held = r
                                        xt = r[0] as OnnxTensor
                                    }
                                }
                                return vocoder.run(mapOf("latent" to xt)).use { r ->
                                    val b = (r[0] as OnnxTensor).floatBuffer
                                    FloatArray(minOf(samples, b.remaining())).also { b.get(it) }
                                }
                            } finally {
                                if (held == null) xt.close() else held!!.close()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        styles.values.forEach { it.close() }
        styles.clear()
        duration.close(); encoder.close(); estimator.close(); vocoder.close()
        options.close()
    }

    companion object {
        /** The voices: five women's, five men's. */
        val VOICES = listOf("F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5")
        const val MIN_SPEED = 0.7f
        const val MAX_SPEED = 2f
        /** The quiet between stretches of one long sentence. */
        const val GAP_SECONDS = 0.15f

        fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}
