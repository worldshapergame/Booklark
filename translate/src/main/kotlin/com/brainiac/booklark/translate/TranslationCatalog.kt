package com.brainiac.booklark.translate

import com.brainiac.booklark.voices.ModelFile
import com.brainiac.booklark.voices.ModelPack
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

/**
 * A file of a translation model as Mozilla serves it: packed with gzip at [path] under [TranslationCatalog.base],
 * [download] bytes; [size] and [sha256] are those of what it unpacks to.
 */
@Serializable
data class TranslationFile(
    /** What it is to the engine: [MODEL], [SHORTLIST], [VOCAB], or [SOURCE_VOCAB] and [TARGET_VOCAB] apart. */
    val kind: String,
    val path: String,
    val size: Long,
    val sha256: String,
    val download: Long,
) {
    /** Its name in the model's folder: the server's, unpacked. */
    val name: String get() = path.substringAfterLast('/').removeSuffix(".gz")

    companion object {
        const val MODEL = "model"
        const val SHORTLIST = "shortlist"
        const val VOCAB = "vocab"
        const val SOURCE_VOCAB = "srcvocab"
        const val TARGET_VOCAB = "trgvocab"
    }
}

/**
 * One of Mozilla's Firefox Translations models (MPL-2.0): it translates [from] one language [to] another, each named
 * by Mozilla's code ("en", "zh_hant", "hbs" for Serbo-Croatian), one of them always English.
 */
@Serializable
data class TranslationModel(
    val from: String,
    val to: String,
    /** "base-memory" (about 30 to 45 MB) or "tiny" (about 17 MB). */
    val architecture: String,
    /** Mozilla's release status: "Release", or "Release Android" where phones get their own. */
    val status: String,
    val files: List<TranslationFile>,
    /** How well it did on Flores-200 (COMET-22, 0 to 1), when Mozilla measured it. */
    val comet: Double? = null,
) {
    val pair: String get() = "$from-$to"

    /** Its id as a model pack. */
    val id: String get() = TranslationCatalog.PACK_PREFIX + pair

    fun file(kind: String): TranslationFile? = files.firstOrNull { it.kind == kind }

    /** What makes this model this model: its pair and its weights. */
    val key: String get() = pair + ":" + (file(TranslationFile.MODEL)?.sha256?.take(16) ?: "")
}

/**
 * How text gets from one language to another: [models] in turn, one when Mozilla has the pair, or two through English
 * (none when [from] and [to] are the same language). [from] and [to] are Mozilla's codes.
 */
data class Route(val from: String, val to: String, val models: List<TranslationModel>) {
    /** What the translations along it depend on: each model's [TranslationModel.key]. */
    val key: String get() = models.joinToString("+") { it.key }
}

/**
 * The translation models the app offers: Mozilla's released ones, one per pair (the phones' own where Firefox for
 * Android has one), from Mozilla's registry. Made by `gradle :translate:translationCatalog` (TranslationCatalogTool).
 */
@Serializable
data class TranslationCatalog(
    /** When Mozilla's registry was made. */
    val generated: String,
    /** Where the files are, ending in '/'. */
    val base: String,
    val models: List<TranslationModel>,
) {
    private val byPair: Map<String, TranslationModel> by lazy { models.associateBy { it.pair } }

    fun model(from: String, to: String): TranslationModel? = byPair["$from-$to"]

    fun model(id: String): TranslationModel? = models.firstOrNull { it.id == id }

    /**
     * How to translate from the language tagged [from] into the one tagged [to] (BCP-47 tags, as the app names
     * languages): an empty route when they are one language, null when there are no models for it.
     */
    fun route(from: String, to: String): Route? {
        val sources = codes(from)
        val targets = codes(to)
        if (sources.isEmpty() || targets.isEmpty()) return null
        if (sources.first() == targets.first()) return Route(sources.first(), targets.first(), emptyList())
        for (s in sources) for (t in targets) model(s, t)?.let { return Route(s, t, listOf(it)) }
        if (ENGLISH in sources || ENGLISH in targets) return null
        val first = sources.firstNotNullOfOrNull { s -> model(s, ENGLISH) } ?: return null
        val second = targets.firstNotNullOfOrNull { t -> model(ENGLISH, t) } ?: return null
        return Route(first.from, second.to, listOf(first, second))
    }

    /** The languages it translates into, as BCP-47 tags: English and every language English goes into. */
    val targets: List<String> by lazy { (listOf(ENGLISH) + models.filter { it.from == ENGLISH }.map { it.to }).distinct().map(::tag) }

    /** The languages it translates from, as BCP-47 tags. */
    val sources: List<String> by lazy { (listOf(ENGLISH) + models.filter { it.to == ENGLISH }.map { it.from }).distinct().map(::tag) }

    /** [model]'s download, checked file by file like every model. */
    fun pack(model: TranslationModel) = ModelPack(
        id = model.id,
        name = "${name(model.from)} to ${name(model.to)}",
        base = base,
        files = model.files.map { ModelFile(it.name, it.size, it.sha256, from = base + it.path, gzip = it.download) },
        licence = "MPL-2.0",
        licenceFile = null,
    )

    companion object {
        const val PACK_PREFIX = "tr-"
        const val RESOURCE = "/translation-models.json"
        const val ENGLISH = "en"

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): TranslationCatalog = json.decodeFromString(serializer(), text)

        /** The catalog the app was built with. */
        val BUILT_IN: TranslationCatalog by lazy {
            val stream = TranslationCatalog::class.java.getResourceAsStream(RESOURCE) ?: error("$RESOURCE is missing")
            parse(stream.bufferedReader().use { it.readText() })
        }

        /**
         * Mozilla's codes for the language tagged [tag], the closest first: Chinese in traditional characters is
         * "zh_hant"; Croatian, Serbian and Bosnian are also "hbs", Serbo-Croatian, which Mozilla translates into
         * English as one; Norwegian is "no" or "nb". Withdrawn codes ("iw", "in") are understood.
         */
        fun codes(tag: String): List<String> {
            val locale = Locale.forLanguageTag(tag.replace('_', '-'))
            val language = when (val l = locale.language.lowercase(Locale.ROOT)) {
                "iw" -> "he"
                "in" -> "id"
                "ji" -> "yi"
                "fil" -> "tl"
                else -> l
            }
            return when (language) {
                "" -> emptyList()
                "zh" -> {
                    val traditional = locale.script.equals("Hant", ignoreCase = true) ||
                        (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
                    listOf(if (traditional) "zh_hant" else "zh")
                }
                "hr", "sr", "bs" -> listOf(language, "hbs")
                "sh" -> listOf("hbs", "hr", "sr")
                "cnr" -> listOf("hbs", "sr")
                "nb" -> listOf("nb", "no")
                "no" -> listOf("no", "nb")
                else -> listOf(language)
            }
        }

        /** A BCP-47 tag for Mozilla's [code]. */
        fun tag(code: String): String = when (code) {
            "zh_hant" -> "zh-Hant"
            "hbs" -> "sh"
            else -> code
        }

        /** [code]'s language in English ("Italian", "Chinese (Traditional)", "Serbo-Croatian"). */
        fun name(code: String): String = when (code) {
            "zh_hant" -> "Chinese (Traditional)"
            "zh" -> "Chinese (Simplified)"
            "hbs" -> "Serbo-Croatian"
            "nb" -> "Norwegian Bokmål"
            else -> Locale.forLanguageTag(tag(code)).getDisplayLanguage(Locale.ENGLISH).ifEmpty { code }
        }
    }
}
