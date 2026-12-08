package com.brainiac.booklark.translate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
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
import java.util.zip.GZIPInputStream

/**
 * Makes the app's list of translation models (`gradle :translate:translationCatalog [-Pinto=file]`) from Mozilla's
 * registry, the list Firefox itself downloads from: for each pair, the model Firefox for Android uses ("Release
 * Android"), else the released one ("Release"; the larger where two are). Models only for nightly builds or for desktop
 * computers are left out.
 *
 * Each file is pinned by the size it downloads at (from the server) and by the size and SHA-256 of what it unpacks to:
 * Mozilla's for the model, and for the shortlist and vocabularies worked out here by fetching and unpacking them.
 */
fun main(args: Array<String>) {
    val out = File(args.getOrNull(0) ?: error("Where to?"))
    val client = OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS).build()
    val json = Json { ignoreUnknownKeys = true }
    val registry = json.parseToJsonElement(String(get(client, REGISTRY))).jsonObject
    val base = registry["baseUrl"]!!.jsonPrimitive.content.trimEnd('/') + "/"
    val generated = registry["generated"]!!.jsonPrimitive.content
    println("Mozilla's registry of $generated")

    val chosen = registry["models"]!!.jsonObject.entries.sortedBy { it.key }.mapNotNull { (pair, list) ->
        val candidates = list.jsonArray.map { it.jsonObject }.filter { it.text("releaseStatus") in STATUSES }
        val best = candidates.sortedWith(compareBy({ STATUSES.indexOf(it.text("releaseStatus")) }, { ARCHITECTURES.indexOf(it.text("architecture")).let { a -> if (a < 0) 99 else a } }))
            .firstOrNull()
        if (best == null) println("  $pair: no released model") else if (candidates.size > 1) println("  $pair: ${best.text("releaseStatus")} ${best.text("architecture")} of ${candidates.size}")
        best
    }

    val pool = Executors.newFixedThreadPool(8)
    val models = chosen.map { m ->
        pool.submit(Callable {
            val files = m["files"]!!.jsonObject.entries.map { (kind, f) ->
                val o = f.jsonObject
                val path = o.text("path")!!
                val url = base + path
                val download = size(client, url)
                val (size, sha) = if (kind == "model") {
                    o["uncompressedSize"]!!.jsonPrimitive.long to o.text("uncompressedHash")!!
                } else {
                    unpacked(client, url)
                }
                TranslationFile(KINDS[kind] ?: error("$path: a file of a kind not known: $kind"), path, size, sha, download)
            }.sortedBy { KINDS.values.indexOf(it.kind) }
            val comet = m["metrics"]?.jsonObject?.get("flores200-plus")?.jsonObject?.get("comet22")?.jsonPrimitive?.doubleOrNull
            TranslationModel(m.text("sourceLanguage")!!, m.text("targetLanguage")!!, m.text("architecture")!!, m.text("releaseStatus")!!, files, comet)
        })
    }.map { it.get() }
    pool.shutdown()

    val catalog = TranslationCatalog(generated, base, models)
    val text = Json { prettyPrint = true; encodeDefaults = false }.encodeToString(TranslationCatalog.serializer(), catalog)
    out.parentFile?.mkdirs()
    out.writeText(text + "\n")
    println("${models.size} models: ${models.count { it.from == "en" }} out of English, ${models.count { it.to == "en" }} into it, " +
        "${models.sumOf { it.files.sumOf { f -> f.download } } shr 20} MB to download in all")
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
}

private const val REGISTRY = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json"
private val STATUSES = listOf("Release Android", "Release")
private val ARCHITECTURES = listOf("base-memory", "base", "tiny")
private val KINDS = linkedMapOf(
    "model" to TranslationFile.MODEL,
    "lexicalShortlist" to TranslationFile.SHORTLIST,
    "vocab" to TranslationFile.VOCAB,
    "srcVocab" to TranslationFile.SOURCE_VOCAB,
    "trgVocab" to TranslationFile.TARGET_VOCAB,
)

private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

private fun get(client: OkHttpClient, url: String): ByteArray = client.newCall(Request.Builder().url(url).build()).execute().use {
    check(it.isSuccessful) { "$url: ${it.code}" }
    it.body.bytes()
}

/** The size of the file at [url] as it is sent. */
private fun size(client: OkHttpClient, url: String): Long =
    client.newCall(Request.Builder().url(url).head().header("Accept-Encoding", "identity").build()).execute().use {
        check(it.isSuccessful) { "$url: ${it.code}" }
        it.header("Content-Length")?.toLongOrNull() ?: error("$url: no length")
    }

/** The size and SHA-256 of what the gzip file at [url] unpacks to. */
private fun unpacked(client: OkHttpClient, url: String): Pair<Long, String> =
    client.newCall(Request.Builder().url(url).header("Accept-Encoding", "identity").build()).execute().use { response ->
        check(response.isSuccessful) { "$url: ${response.code}" }
        val md = MessageDigest.getInstance("SHA-256")
        var count = 0L
        GZIPInputStream(response.body.byteStream(), 1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                count += n
            }
        }
        count to md.digest().joinToString("") { "%02x".format(it) }
    }
