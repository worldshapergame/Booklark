package com.brainiac.booklark.voices

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Makes the app's list of Piper voices (`gradle :voices:piperCatalog -Pinto=file [-Prevision=sha]`): reads every
 * voice's model card in rhasspy/piper-voices at one revision, keeps those whose licence allows selling (and whose base
 * voice does too, see [PiperLicences]) and that need nothing but espeak-ng for their phonemes, and pins each of their
 * files by size and SHA-256. It says why each voice left out was left out.
 */
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: error("Where to?"))
    val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    val json = Json { ignoreUnknownKeys = true }
    fun get(url: String): ByteArray = client.newCall(Request.Builder().url(url).build()).execute().use {
        check(it.isSuccessful) { "$url: ${it.code}" }
        it.body.bytes()
    }
    val repo = "https://huggingface.co/api/models/rhasspy/piper-voices"
    val revision = args.getOrNull(1)?.takeIf { it.isNotBlank() }
        ?: json.parseToJsonElement(String(get(repo))).jsonObject["sha"]!!.jsonPrimitive.content
    val raw = "https://huggingface.co/rhasspy/piper-voices/resolve/$revision/"
    println("rhasspy/piper-voices at $revision")

    val all = json.parseToJsonElement(String(get(raw + "voices.json"))).jsonObject
    val pool = Executors.newFixedThreadPool(8)
    fun <T> each(keys: Collection<String>, work: (String) -> T): Map<String, T> =
        keys.associateWith { k -> pool.submit(Callable { work(k) }) }.mapValues { it.value.get() }

    fun files(key: String) = all[key]!!.jsonObject["files"]!!.jsonObject.keys
    val cardText = each(all.keys) { key -> String(get(raw + files(key).first { it.endsWith("MODEL_CARD") })) }
    val cards = cardText.mapValues { PiperLicences.read(it.value) }

    // A finetuned voice passes only when every voice its base sentence names passes too (its own card, its own base).
    val names = all.mapValues { it.value.jsonObject["name"]!!.jsonPrimitive.content }
    fun baseVoices(key: String): List<String> {
        val base = cards[key]!!.base ?: return emptyList()
        val named = names.values.toSet().filter { n -> Regex("""(?i)(?<![\p{L}\d])${Regex.escape(n)}(?![\p{L}\d])""").containsMatchIn(base) }
        return all.keys.filter { names[it] in named && it != key }
    }
    val verdict = HashMap<String, String>()
    fun why(key: String, seen: Set<String> = emptySet()): String = verdict.getOrPut(key) {
        if (key in seen) return "its base leads back to itself"
        val card = cards[key]!!
        if (!card.allowed) return@getOrPut card.why
        if (card.base != null) {
            val bases = baseVoices(key)
            if (bases.isEmpty()) return@getOrPut "finetuned from a voice not in the collection: ${card.base}"
            bases.firstOrNull { why(it, seen + key).isNotEmpty() }?.let { return@getOrPut "its base $it is left out (${why(it)})" }
        }
        ""
    }
    val allowed = all.keys.filter { why(it).isEmpty() }

    val configs = each(allowed) { key -> get(raw + files(key).first { it.endsWith(".onnx.json") }) }
    val voices = ArrayList<PiperVoice>()
    val left = LinkedHashMap<String, String>()
    for (key in all.keys.sorted()) {
        if (key !in allowed) { left[key] = why(key); continue }
        val config = json.parseToJsonElement(String(configs[key]!!)).jsonObject
        val type = config["phoneme_type"]?.jsonPrimitive?.content ?: "espeak"
        val espeak = config["espeak"]!!.jsonObject["voice"]!!.jsonPrimitive.content
        when {
            type != "espeak" -> { left[key] = "its phonemes come from \"$type\", not espeak-ng"; continue }
            espeak == "ar" -> { left[key] = "Arabic needs Piper's own diacritics model (tashkeel)"; continue }
        }
        val info = all[key]!!.jsonObject
        val speakers = (config["speaker_id_map"] as? JsonObject).orEmpty()
            .map { PiperSpeaker(it.key, it.value.jsonPrimitive.int) }.sortedBy { it.id }
        voices += PiperVoice(
            key = key,
            name = info["name"]!!.jsonPrimitive.content,
            language = info["language"]!!.jsonObject["code"]!!.jsonPrimitive.content,
            quality = info["quality"]!!.jsonPrimitive.content,
            espeak = espeak,
            sampleRate = config["audio"]!!.jsonObject["sample_rate"]!!.jsonPrimitive.int,
            speakers = if ((config["num_speakers"]?.jsonPrimitive?.intOrNull ?: 1) > 1) speakers.take(MAX_SPEAKERS) else emptyList(),
            files = emptyList(),
            licences = cards[key]!!.licences,
            base = cards[key]!!.base,
            baseVoices = baseVoices(key),
            dataset = Regex("""(?im)^\s*[*-]\s*URL:\s*(\S+)""").find(cardText[key]!!)?.groupValues?.get(1),
        )
    }

    // Pin each file: large ones by the SHA-256 Hugging Face keeps for them, small ones by hashing what was fetched.
    val pinned = each(voices.map { it.key }) { key ->
        val folder = files(key).first().substringBeforeLast('/')
        val tree = json.parseToJsonElement(String(get("$repo/tree/$revision/$folder"))).jsonArray.associate {
            val o = it.jsonObject
            o["path"]!!.jsonPrimitive.content to o
        }
        files(key).filter { it.endsWith(".onnx") || it.endsWith(".onnx.json") || it.endsWith("MODEL_CARD") }.sorted().map { path ->
            val entry = tree[path] ?: error("$path isn't in the tree")
            val lfs = entry["lfs"]?.jsonObject
            if (lfs != null) PiperFile(path, lfs["size"]!!.jsonPrimitive.long, lfs["oid"]!!.jsonPrimitive.content)
            else {
                val bytes = if (path.endsWith(".onnx.json")) configs[key]!! else get(raw + path)
                check(bytes.size.toLong() == entry["size"]!!.jsonPrimitive.long) { "$path changed size" }
                PiperFile(path, bytes.size.toLong(), sha256(bytes))
            }
        }
    }
    pool.shutdown()
    val catalog = PiperCatalog(revision, voices.map { it.copy(files = pinned[it.key]!!) })
    out.parentFile?.mkdirs()
    out.writeText(Json { prettyPrint = true; encodeDefaults = false }.encodeToString(PiperCatalog.serializer(), catalog) + "\n")

    println("Offered: ${catalog.voices.size} voices in ${catalog.voices.map { it.language.substringBefore('_') }.toSet().size} languages")
    for ((lang, vs) in catalog.voices.groupBy { it.language.substringBefore('_') }.toSortedMap()) {
        println("  $lang: " + vs.joinToString(" ") { "${it.key.substringAfter('-')}[${it.licences.joinToString("; ").take(40)}]" })
    }
    println("Left out: ${left.size}")
    for ((key, reason) in left) println("  $key: $reason")
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
}

private const val MAX_SPEAKERS = 10

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
