package com.brainiac.booklark.voices

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import kotlin.math.abs

/** A clause espeak-ng made of a text: its [phonemes] (IPA), the punctuation that ended it, and whether a sentence ends. */
data class EspeakClause(val phonemes: String, val end: Char?, val endsSentence: Boolean)

/** espeak-ng, as the app has it: the clauses of [text] in espeak-ng's [voice] ("it", "en-us"). */
fun interface Phonemizer {
    fun clauses(voice: String, text: String): List<EspeakClause>
}

/** What a Piper voice's `.onnx.json` says about it, as Piper 1.9 reads it (piper1-gpl, config.py). */
class PiperConfig(
    val sampleRate: Int,
    val espeakVoice: String,
    val phonemeType: String,
    val ids: Map<String, IntArray>,
    val vowelClusters: Set<List<String>>,
    val speakers: Int,
    val defaultSpeaker: Int,
    val noiseScale: Float,
    val lengthScale: Float,
    val noiseW: Float,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): PiperConfig {
            val o = json.parseToJsonElement(text).jsonObject
            val inference = o["inference"] as? JsonObject
            fun inf(key: String, default: Float) = inference?.get(key)?.jsonPrimitive?.float ?: default
            return PiperConfig(
                sampleRate = o["audio"]!!.jsonObject["sample_rate"]!!.jsonPrimitive.int,
                espeakVoice = o["espeak"]!!.jsonObject["voice"]!!.jsonPrimitive.content,
                phonemeType = o["phoneme_type"]?.jsonPrimitive?.content ?: "espeak",
                ids = o["phoneme_id_map"]!!.jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.int }.toIntArray() },
                vowelClusters = (o["vowel_clusters"] as? JsonArray).orEmpty()
                    .map { c -> c.jsonArray.map { it.jsonPrimitive.content } }.toSet(),
                speakers = o["num_speakers"]?.jsonPrimitive?.int ?: 1,
                defaultSpeaker = o["default_speaker_id"]?.jsonPrimitive?.int ?: 0,
                noiseScale = inf("noise_scale", 0.667f),
                lengthScale = inf("length_scale", 1f),
                noiseW = inf("noise_w", 0.8f),
            )
        }
    }
}

/**
 * Text to Piper's phoneme ids, as piper1-gpl 1.9 does it (phonemize_espeak.py, phoneme_ids.py): each espeak-ng clause
 * without its language-switch marks, with the punctuation that ended it (and a space after a comma, colon or
 * semicolon), split into Unicode code points after canonical decomposition, the voice's vowel clusters joined into
 * one, grouped into sentences; then BOS, each phoneme followed by the pad, EOS.
 */
object PiperPhonemes {
    private val LANGUAGE_SWITCH = Regex("""\([^)]+\)""")

    fun sentences(clauses: List<EspeakClause>, clusters: Set<List<String>>): List<List<String>> {
        val all = ArrayList<List<String>>()
        var sentence = ArrayList<String>()
        for (c in clauses) {
            var p = LANGUAGE_SWITCH.replace(c.phonemes, "")
            if (c.end != null) p += c.end
            if (c.end == ',' || c.end == ':' || c.end == ';') p += " "
            sentence.addAll(codePoints(Normalizer.normalize(p, Normalizer.Form.NFD)))
            if (c.endsSentence) {
                all += merge(sentence, clusters)
                sentence = ArrayList()
            }
        }
        if (sentence.isNotEmpty()) all += merge(sentence, clusters)
        return all
    }

    private fun codePoints(s: String): List<String> {
        val out = ArrayList<String>(s.length)
        var i = 0
        while (i < s.length) {
            val n = Character.charCount(s.codePointAt(i))
            out += s.substring(i, i + n)
            i += n
        }
        return out
    }

    /** Adjacent phonemes that make one of [clusters] become one, the longest first (`_merge_known_vowel_clusters`). */
    private fun merge(phones: List<String>, clusters: Set<List<String>>): List<String> {
        if (clusters.isEmpty()) return phones
        val longest = clusters.maxOf { it.size }
        val out = ArrayList<String>(phones.size)
        var i = 0
        while (i < phones.size) {
            var match: List<String>? = null
            for (n in minOf(longest, phones.size - i) downTo 2) {
                val candidate = phones.subList(i, i + n)
                if (candidate in clusters) { match = candidate; break }
            }
            if (match != null) { out += match.joinToString(""); i += match.size } else { out += phones[i]; i++ }
        }
        return out
    }

    /** The ids of [phonemes]; ones the voice doesn't know are left out, as Piper leaves them out. */
    fun ids(phonemes: List<String>, ids: Map<String, IntArray>): LongArray {
        val out = ArrayList<Long>(phonemes.size * 2 + 3)
        val pad = ids.getValue(PAD)
        fun add(a: IntArray) { for (x in a) out += x.toLong() }
        add(ids.getValue(BOS))
        add(pad)
        for (p in phonemes) {
            val id = ids[p] ?: continue
            add(id)
            add(pad)
        }
        add(ids.getValue(EOS))
        return out.toLongArray()
    }

    private const val PAD = "_"
    private const val BOS = "^"
    private const val EOS = "$"
}

/**
 * A Piper voice (a VITS model, made by Piper's makers and its community) speaking on this device through ONNX Runtime:
 * the voice's [model] and its [config] (`.onnx.json`), with phonemes from [phonemizer]. Each sentence is spoken on its
 * own and brought to full loudness, as Piper does.
 *
 * One call at a time: the caller keeps it to one thread.
 */
class Piper(model: File, config: File, private val phonemizer: Phonemizer, threads: Int = Supertonic.defaultThreads()) : AutoCloseable {
    val config: PiperConfig = PiperConfig.parse(config.readText())

    init {
        require(this.config.phonemeType == "espeak") { "This voice needs phonemes from ${this.config.phonemeType}, not espeak-ng" }
    }

    // no telemetry to Microsoft (the app also sets ORT_DISABLE_TELEMETRY before ONNX Runtime starts)
    private val env = OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val session = env.createSession(model.path, options)
    private val takesSpeaker = "sid" in session.inputNames

    val sampleRate: Int get() = config.sampleRate

    /** [text]'s sentences, as phonemes. */
    fun phonemes(text: String): List<List<String>> =
        PiperPhonemes.sentences(phonemizer.clauses(config.espeakVoice, text), config.vowelClusters)

    /**
     * [text] said by [speaker] (for a voice of several) [speed] times its pace ([MIN_SPEED] to [MAX_SPEED]). Where its
     * sentences can be found in the text, each is a part of the speech of its own.
     */
    fun speak(text: String, speed: Float = 1f, speaker: Int? = null): Speech {
        val sentences = phonemes(text).filter { it.isNotEmpty() }
        val pieces = sentences.map { infer(PiperPhonemes.ids(it, config.ids), speed, speaker) }
        val out = FloatArray(pieces.sumOf { it.size })
        var at = 0
        val starts = IntArray(pieces.size)
        for ((k, p) in pieces.withIndex()) { starts[k] = at; p.copyInto(out, at); at += p.size }
        val all = text.indices
        val ranges = PiperText.sentenceRanges(text, sentences.size)
        val parts = if (ranges != null && pieces.isNotEmpty()) {
            ranges.indices.map { k -> Speech.Part(ranges[k], starts[k], pieces[k].size) }
        } else {
            listOf(Speech.Part(all, 0, out.size))
        }
        return Speech(out, sampleRate, parts)
    }

    /**
     * How many seconds of speech it makes in a second here: it says [SupertonicSpeed.SENTENCE] after a short word to
     * wake it up (the first speech after loading is slower). [clock] gives nanoseconds.
     */
    fun measure(clock: () -> Long = System::nanoTime): Double {
        speak("Ready.")
        val start = clock()
        val s = speak(SupertonicSpeed.SENTENCE)
        val took = (clock() - start).coerceAtLeast(1) / 1e9
        return s.samples.size.toDouble() / s.rate / took
    }

    private fun infer(ids: LongArray, speed: Float, speaker: Int?): FloatArray {
        val pace = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val inputs = HashMap<String, OnnxTensor>()
        try {
            inputs["input"] = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
            inputs["input_lengths"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(ids.size.toLong())), longArrayOf(1))
            val scales = floatArrayOf(config.noiseScale, config.lengthScale / pace, config.noiseW)
            inputs["scales"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(scales), longArrayOf(3))
            if (takesSpeaker && config.speakers > 1) {
                val sid = (speaker ?: config.defaultSpeaker).toLong()
                inputs["sid"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(sid)), longArrayOf(1))
            }
            return session.run(inputs).use { r ->
                val b = (r[0] as OnnxTensor).floatBuffer
                val audio = FloatArray(b.remaining()).also { b.get(it) }
                // brought to full loudness, as Piper does by default
                val peak = audio.maxOfOrNull { abs(it) } ?: 0f
                if (peak < 1e-8f) FloatArray(audio.size) else FloatArray(audio.size) { (audio[it] / peak).coerceIn(-1f, 1f) }
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    override fun close() {
        session.close()
        options.close()
    }

    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2f
    }
}

/** Where the sentences of a text are, for placing the words of each in the speech made of it. */
object PiperText {
    private val END = Regex("""[.!?…。！？]+["'”’»)\]]*(?=\s|$)""")

    /**
     * The letters of each of [count] sentences of [text], when it ends sentences where espeak-ng found them to end;
     * null when it can't tell (an abbreviation espeak-ng read as part of a sentence, say), so the speech is taken as
     * one stretch instead.
     */
    fun sentenceRanges(text: String, count: Int): List<IntRange>? {
        if (count <= 0) return null
        val ends = END.findAll(text).map { it.range.last }.filter { e -> text.substring(e + 1).any { it.isLetterOrDigit() } }.toList()
        if (ends.size != count - 1) return null
        val out = ArrayList<IntRange>(count)
        var start = 0
        for (e in ends) { out += start..e; start = e + 1 }
        out += start..text.lastIndex
        return out
    }
}
