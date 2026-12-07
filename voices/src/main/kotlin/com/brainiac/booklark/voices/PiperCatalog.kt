package com.brainiac.booklark.voices

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

/** A speaker of a Piper voice that has several: its [name] in the voice and the [id] the model knows it by. */
@Serializable
data class PiperSpeaker(val name: String, val id: Int)

/** A file of a Piper voice, at [path] in rhasspy/piper-voices. */
@Serializable
data class PiperFile(val path: String, val size: Long, val sha256: String)

/**
 * A Piper voice the app offers: [key] as rhasspy/piper-voices names it ("it_IT-paola-medium"), the [language] it
 * speaks ("it_IT"), its [quality], the espeak-ng voice its phonemes come from ([espeak]), its [speakers] (empty for a
 * voice of one speaker) and what its model card says of its [licences] and the [base] it was finetuned from (one of
 * [baseVoices], each also offered).
 */
@Serializable
data class PiperVoice(
    val key: String,
    val name: String,
    val language: String,
    val quality: String,
    val espeak: String,
    val sampleRate: Int,
    val speakers: List<PiperSpeaker> = emptyList(),
    val files: List<PiperFile>,
    val licences: List<String>,
    val base: String? = null,
    val baseVoices: List<String> = emptyList(),
    val dataset: String? = null,
) {
    val model: String get() = files.first { it.path.endsWith(".onnx") }.path
    val config: String get() = files.first { it.path.endsWith(".onnx.json") }.path
    val card: String get() = files.first { it.path.endsWith("MODEL_CARD") }.path
    val size: Long get() = files.sumOf { it.size }

    /** The language as a BCP-47 tag ("it-IT"). */
    val tag: String get() = language.replace('_', '-')
}

/**
 * The Piper voices the app offers, pinned to one revision of rhasspy/piper-voices. Made by `gradle :voices:piperCatalog`
 * (PiperCatalogTool), which reads every voice's model card and keeps only those [PiperLicences] allows.
 */
@Serializable
data class PiperCatalog(
    val revision: String,
    val voices: List<PiperVoice>,
    /** Where the voices are downloaded from (another only in tests). */
    @Transient val host: String = HOST,
) {
    fun voice(key: String) = voices.firstOrNull { it.key == key }

    /** The download of [voice], checked file by file like every model. */
    fun pack(voice: PiperVoice) = ModelPack(
        id = PACK_PREFIX + voice.key,
        name = "${title(voice.name)} (Piper)",
        base = "${host}rhasspy/piper-voices/resolve/$revision/",
        files = voice.files.map { ModelFile(it.path, it.size, it.sha256) },
        licence = voice.licences.first(),
        licenceFile = voice.card,
    )

    /** Where [voice]'s files are, to be looked at. */
    fun page(voice: PiperVoice) = "${host}rhasspy/piper-voices/tree/$revision/${voice.model.substringBeforeLast('/')}"

    /**
     * Who made [voice], and under what licence: its own (and its training data's), and that of the voice it was
     * finetuned from, as Creative Commons Attribution asks.
     */
    fun credit(voice: PiperVoice): String = buildString {
        val language = java.util.Locale.forLanguageTag(voice.tag).getDisplayName(java.util.Locale.ENGLISH)
        append("${title(voice.name)}, a Piper voice speaking $language (${voice.quality.replace('_', ' ')} quality)\n")
        append("Licence: ${voice.licences.joinToString("; ")}\n")
        voice.dataset?.let { append("Trained on: $it\n") }
        voice.base?.let { base ->
            append("Finetuned from ${base.trim().trimEnd('.')}")
            val licences = voice.baseVoices.mapNotNull(::voice).flatMap { it.licences }.distinct()
            if (licences.isNotEmpty()) append(", under ${licences.joinToString("; ")}")
            append('\n')
        }
        append("Model: ${page(voice)}")
    }

    /** Every voice's [credit]. */
    fun credits(): String = voices.joinToString("\n\n", transform = ::credit)

    companion object {
        const val PACK_PREFIX = "piper-"
        const val RESOURCE = "/piper-voices.json"
        const val HOST = "https://huggingface.co/"

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): PiperCatalog = json.decodeFromString(serializer(), text)

        /** The catalog the app was built with. */
        val BUILT_IN: PiperCatalog by lazy {
            val stream = PiperCatalog::class.java.getResourceAsStream(RESOURCE) ?: error("$RESOURCE is missing")
            parse(stream.bufferedReader().use { it.readText() })
        }

        /** "thorsten_emotional" as "Thorsten emotional". */
        fun title(name: String) = name.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}
