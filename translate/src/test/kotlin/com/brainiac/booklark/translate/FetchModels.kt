package com.brainiac.booklark.translate

import com.brainiac.booklark.voices.ModelDownloader
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fetches translation models into the folder given, each into a folder named by its pack id and checked as the app
 * checks it, for the tests that translate for real (`gradle :translate:fetchModels -Pinto=dir [-Ppairs=en-it,it-en]`,
 * then BOOKLARK_TRANSLATE=dir). Nothing is fetched that is already there.
 */
fun main(args: Array<String>) = runBlocking {
    val dir = File(args.firstOrNull() ?: error("Where to?"))
    val catalog = TranslationCatalog.BUILT_IN
    val pairs = args.getOrNull(1)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: listOf("en-it", "it-en", "en-de")
    val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    val downloader = ModelDownloader(client)
    for (pair in pairs) {
        val model = catalog.model(TranslationCatalog.PACK_PREFIX + pair) ?: error("No model for $pair")
        val pack = catalog.pack(model)
        var told = -1L
        downloader.fetch(pack, File(dir, pack.id)) { done, total ->
            val step = done * 4 / total
            if (step != told) { told = step; println("${pack.name}: ${done shr 20} of ${total shr 20} MB") }
        }
    }
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
}
