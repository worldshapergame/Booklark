package com.brainiac.booklark.translate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Gemini refused or couldn't be reached: [message] says so in words for the reader. */
open class GeminiException(message: String, val status: Int = 0, cause: Throwable? = null) : IOException(message, cause)

/**
 * Google's Gemini API, with the reader's own [key] (sent only to [base], in a header). Nothing calls it without a key:
 * it is made only once the reader has given one.
 *
 * Busy answers (429, 5xx) are tried again after the pause Gemini asks for, or a growing one; [pause] waits (a test
 * waits for nothing).
 */
class Gemini(
    client: OkHttpClient,
    private val key: String,
    base: String = "https://generativelanguage.googleapis.com/",
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val tries: Int = 4,
) {
    // A long book's section can take Gemini a minute to write.
    private val client = client.newBuilder().readTimeout(150, TimeUnit.SECONDS).callTimeout(180, TimeUnit.SECONDS).build()
    private val base = base.toHttpUrl()

    /** A model the key may use: its [id] ("gemini-2.5-flash"), [name] to show, and how much it reads and writes at once. */
    data class Model(val id: String, val name: String, val input: Int, val output: Int)

    /** The models this key may write text with, the [suggested] one first. */
    fun models(): List<Model> {
        val out = ArrayList<Model>()
        var token: String? = null
        do {
            val url = base.newBuilder().addPathSegments("v1beta/models").addQueryParameter("pageSize", "1000")
                .apply { token?.let { addQueryParameter("pageToken", it) } }.build()
            val page = call(Request.Builder().url(url).get(), null)
            for (m in page.array("models")) {
                val o = m as? JsonObject ?: continue
                val id = o.string("name")?.removePrefix("models/") ?: continue
                val methods = o.array("supportedGenerationMethods").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                if ("generateContent" !in methods || !writes(id)) continue
                out += Model(id, o.string("displayName") ?: id, (o["inputTokenLimit"] as? JsonPrimitive)?.intOrNull ?: 0,
                    (o["outputTokenLimit"] as? JsonPrimitive)?.intOrNull ?: 0)
            }
            token = page.string("nextPageToken")?.takeIf { it.isNotEmpty() }
        } while (token != null)
        val first = suggested(out)
        return out.sortedWith(compareBy<Model> { it != first }.thenByDescending { version(it.id) }.thenBy { it.id })
    }

    /**
     * What [model] answers to [prompt] under [system], as JSON fitting [schema]: null when it gave no answer (it
     * refused the passage, or stopped before the end).
     */
    fun ask(model: String, system: String, prompt: String, schema: JsonObject): String? {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", prompt) } }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            }
        }
        val url = base.newBuilder().addPathSegments("v1beta/models").addPathSegment("$model:generateContent").build()
        val answer = call(Request.Builder().url(url).post(body.toString().toRequestBody(JSON)), model)
        val candidate = answer.array("candidates").firstOrNull() as? JsonObject ?: return null
        if (candidate.string("finishReason").let { it != null && it != "STOP" }) return null
        val parts = (candidate["content"] as? JsonObject)?.array("parts") ?: return null
        // what it thought on the way isn't the answer
        return parts.mapNotNull { it as? JsonObject }.filter { (it["thought"] as? JsonPrimitive)?.booleanOrNull != true }
            .mapNotNull { it.string("text") }.joinToString("").takeIf { it.isNotBlank() }
    }

    private fun call(request: Request.Builder, model: String?): JsonObject {
        request.header("x-goog-api-key", key)
        var problem: GeminiException? = null
        for (attempt in 0 until tries) {
            if (attempt > 0) pause(wait(problem, attempt) ?: throw problem!!)
            val (code, text) = try {
                client.newCall(request.build()).execute().use { it.code to it.body.string() }
            } catch (e: IOException) {
                problem = GeminiException("Gemini couldn't be reached (${e.message ?: e.javaClass.simpleName}).", 0, e)
                continue
            }
            if (code in 200..299) {
                val json = try { Json.parseToJsonElement(text) } catch (e: IllegalArgumentException) {
                    throw GeminiException("Gemini's answer couldn't be read.", code, e)
                }
                return json as? JsonObject ?: throw GeminiException("Gemini's answer couldn't be read.", code)
            }
            problem = refusal(code, text, model)
            if (code != 429 && code !in 500..599) throw problem
        }
        throw problem!!
    }

    /** How long to wait before trying again after [problem], or null when waiting won't help. */
    private fun wait(problem: GeminiException?, attempt: Int): Long? {
        val asked = (problem as? Busy)?.retry
        if (asked != null) return asked.takeIf { it <= MAX_WAIT }
        return 2000L shl (attempt - 1)
    }

    /** A refusal that may pass: Gemini is busy, or the key's quota is used up for now ([retry]: how long it asked for). */
    private class Busy(message: String, status: Int, val retry: Long?) : GeminiException(message, status)

    private fun refusal(code: Int, text: String, model: String?): GeminiException {
        val error = try { (Json.parseToJsonElement(text) as? JsonObject)?.get("error") as? JsonObject } catch (e: IllegalArgumentException) { null }
        val message = error?.string("message").orEmpty()
        val status = error?.string("status").orEmpty()
        val details = error?.array("details").orEmpty().mapNotNull { it as? JsonObject }
        val reason = details.firstNotNullOfOrNull { it.string("reason") }.orEmpty()
        val retry = details.firstNotNullOfOrNull { it.string("retryDelay") }?.let(::seconds)
        return when {
            reason == "API_KEY_INVALID" || message.contains("API key not valid", ignoreCase = true) ->
                GeminiException("Gemini refused the key: check it in Voices and models.", code)
            code == 400 && status == "FAILED_PRECONDITION" && message.contains("location", ignoreCase = true) ->
                GeminiException("Gemini's API isn't offered where you are.", code)
            code == 403 -> GeminiException("Gemini refused the key (it may not be allowed to use the Gemini API).", code)
            code == 404 && model != null -> GeminiException("Gemini has no model “$model” now: choose another in Voices and models.", code)
            code == 429 -> Busy("Gemini's limit for this key was reached; try again later.", code, retry)
            code in 500..599 -> Busy("Gemini isn't answering right now ($code).", code, null)
            message.isNotEmpty() -> GeminiException("Gemini: $message", code)
            else -> GeminiException("Gemini refused ($code).", code)
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** The longest pause asked for that is waited out; a longer one (a day's quota) gives up. */
        private const val MAX_WAIT = 60_000L

        /** "37s", "1.5s" in milliseconds. */
        private fun seconds(s: String): Long? = s.removeSuffix("s").toDoubleOrNull()?.let { (it * 1000).toLong() }

        /** Models that write text (not pictures, speech, embeddings or a live session). */
        private fun writes(id: String): Boolean =
            id.startsWith("gemini") && NOT_TEXT.none { id.contains(it) }

        private val NOT_TEXT = listOf("image", "tts", "audio", "live", "embedding", "robotics", "computer-use", "veo", "imagen")

        /** "gemini-2.5-flash" → 2.5. */
        private fun version(id: String): Double = Regex("""^gemini-(\d+(?:\.\d+)?)""").find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

        /** The model offered first: the newest stable Flash (quick, cheap, and good at translating), else the newest. */
        fun suggested(models: List<Model>): Model? =
            models.filter { STABLE_FLASH.matches(it.id) }.maxByOrNull { version(it.id) }
                ?: models.filter { "flash" in it.id && "lite" !in it.id }.maxByOrNull { version(it.id) }
                ?: models.maxByOrNull { version(it.id) }

        private val STABLE_FLASH = Regex("""gemini-\d+(?:\.\d+)?-flash""")

        private fun JsonObject.string(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.array(name: String): JsonArray = get(name) as? JsonArray ?: JsonArray(emptyList())
    }
}

/**
 * Gemini as the translator off the phone: passages go to [model] with the book's [glossary] (only its terms that
 * they have), and come back checked: as many answers as passages, each a string. An answer that doesn't fit is asked
 * again in halves, down to one passage, which then comes back null (the phone's models translate it).
 *
 * Without [gemini] (switched off, or no key) it isn't asked: what it translated before is still read from the cache.
 */
class GeminiRemote(
    private val gemini: Gemini?,
    val model: String,
    private val glossary: List<Term> = emptyList(),
    private val language: (String) -> String = ::languageName,
) : Remote {
    override val key: String = "gemini:$model"

    /** Each passage's translation depends on the glossary's terms it has (so changing others keeps it). */
    override fun keyOf(text: String): String = ":" + glossaryKey(terms(listOf(text)))

    override val asks: Boolean get() = gemini != null

    /** Its model and whole glossary: what a book translated all through with it was translated with. */
    val id: String get() = "$key:" + glossaryKey(glossary)

    override fun translate(texts: List<String>, from: String?, to: String, html: Boolean, before: List<String>): List<String?> {
        if (gemini == null) throw IOException("Gemini isn't set up")
        val out = arrayOfNulls<String>(texts.size)
        fill(texts, 0, texts.size, from, to, html, before, out)
        return out.toList()
    }

    private fun fill(texts: List<String>, start: Int, end: Int, from: String?, to: String, html: Boolean, before: List<String>, out: Array<String?>) {
        val part = texts.subList(start, end)
        val answers = once(part, from, to, html, before)
        if (answers != null) {
            for ((k, a) in answers.withIndex()) out[start + k] = a.takeIf { it.isNotBlank() }
            return
        }
        if (end - start == 1) return
        val mid = (start + end) / 2
        fill(texts, start, mid, from, to, html, before, out)
        fill(texts, mid, end, from, to, html, texts.subList(maxOf(start, mid - before.size.coerceAtLeast(1)), mid), out)
    }

    private fun once(part: List<String>, from: String?, to: String, html: Boolean, before: List<String>): List<String>? {
        val reply = gemini!!.ask(model, system(from, to, html, terms(part)), prompt(part, before), schema(part.size)) ?: return null
        val array = try { Json.parseToJsonElement(reply) as? JsonArray } catch (e: IllegalArgumentException) { null } ?: return null
        if (array.size != part.size) return null
        return array.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
    }

    /** The glossary's terms that [part] has. */
    private fun terms(part: List<String>): List<Term> {
        if (glossary.isEmpty()) return emptyList()
        val text = part.joinToString("\n").lowercase()
        return glossary.filter { it.term.isNotBlank() && text.contains(it.term.lowercase()) }
    }

    internal fun system(from: String?, to: String, html: Boolean, terms: List<Term>): String = buildString {
        val target = language(to)
        val source = from?.let(language)
        append("You translate a book")
        if (source != null) append(" from ").append(source)
        append(" into ").append(target).append(".\n")
        append("You are given a JSON array of passages, in the order they come in the book. Answer with a JSON array of ")
        append("exactly as many strings: the translation of each passage, in the same order. Never merge, split, leave out ")
        append("or add passages.\n")
        append("Translate faithfully and naturally, as a literary translator would: keep the meaning, tone, register and ")
        append("style, every sentence, and the names and numbers. Add no notes or explanations.\n")
        if (html) {
            append("The passages have tags such as <b x=\"1\">…</b>, <i x=\"2\">…</i> and <img x=\"3\">, standing for the ")
            append("book's markup (emphasis, links, notes' numbers, pictures). Keep every tag exactly as written, with ")
            append("its x number, around the words that translate the words it was around; keep tags with nothing ")
            append("between them where they belong in the sentence. Add no other tags. Keep &amp;, &lt; and &gt; as ")
            append("they are.\n")
        }
        append("A passage already in ").append(target).append(", or with nothing to translate, comes back as it is.\n")
        if (terms.isNotEmpty()) {
            append("Translate these names and terms this way all through:\n")
            for (t in terms) append("- ").append(t.term).append(" → ").append(t.translation).append('\n')
        }
    }

    internal fun prompt(part: List<String>, before: List<String>): String = buildString {
        if (before.isNotEmpty()) {
            append("The book just before these passages (to follow on from; not to translate):\n")
            for (b in before) append(b).append('\n')
            append('\n')
        }
        append("Passages (").append(part.size).append("):\n")
        append(buildJsonArray { part.forEach { add(it) } }.toString())
    }

    private fun schema(n: Int): JsonObject = buildJsonObject {
        put("type", "ARRAY")
        putJsonObject("items") { put("type", "STRING") }
        put("minItems", n)
        put("maxItems", n)
    }

    /**
     * Names and terms for a glossary: those of [sample] (some of a book's text, in [from]) a reader would want kept the
     * same all through, each with how it goes into [to]. Empty when Gemini gave none.
     */
    fun suggest(sample: String, from: String?, to: String, most: Int = 40): List<Term> {
        val gemini = gemini ?: throw IOException("Gemini isn't set up")
        val target = language(to)
        val system = buildString {
            append("You help translate a book")
            from?.let { append(" from ").append(language(it)) }
            append(" into ").append(target).append(". From the text given, list up to ").append(most)
            append(" names and terms that must be translated the same way all through the book: people's and places' ")
            append("names, invented words, titles, and recurring terms. For each give how it is written in the text and ")
            append("how it should be written in ").append(target).append(" (a name usually stays as it is, or takes its ")
            append("usual ").append(target).append(" form). Leave out common words.")
        }
        val schema = buildJsonObject {
            put("type", "ARRAY")
            putJsonObject("items") {
                put("type", "OBJECT")
                putJsonObject("properties") {
                    putJsonObject("term") { put("type", "STRING") }
                    putJsonObject("translation") { put("type", "STRING") }
                }
                putJsonArray("required") { add("term"); add("translation") }
            }
            put("maxItems", most)
        }
        val reply = gemini.ask(model, system, sample, schema) ?: return emptyList()
        val array = try { Json.parseToJsonElement(reply) as? JsonArray } catch (e: IllegalArgumentException) { null } ?: return emptyList()
        return array.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val term = (o["term"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val translation = (o["translation"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            Term(term, translation).takeIf { term.isNotEmpty() && translation.isNotEmpty() }
        }.distinctBy { it.term.lowercase() }.take(most)
    }

    companion object {
        /** [code]'s language in English, its script too where it tells ("Chinese (Traditional)"). */
        fun languageName(code: String): String = when (code) {
            "zh_hant", "zh", "hbs", "nb" -> TranslationCatalog.name(code)
            else -> Locale.forLanguageTag(code.replace('_', '-')).getDisplayName(Locale.ENGLISH).ifEmpty { code }
        }

        /** A short fingerprint of [glossary], so translations made with another glossary aren't taken from the cache. */
        fun glossaryKey(glossary: List<Term>): String {
            if (glossary.isEmpty()) return "-"
            val md = MessageDigest.getInstance("SHA-256")
            for (t in glossary.sortedBy { it.term }) {
                md.update(t.term.toByteArray(Charsets.UTF_8)); md.update(0)
                md.update(t.translation.toByteArray(Charsets.UTF_8)); md.update(1)
            }
            return md.digest().take(8).joinToString("") { "%02x".format(it) }
        }
    }
}
