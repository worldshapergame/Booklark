package com.brainiac.booklark.vision

import com.brainiac.booklark.voices.ModelDownloader
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fetches text recognition models for the tests, checked file by file as the app checks them, each into a folder of
 * its own named by its id under the folder given: the main pack ([OcrPacks.TEXT]) and any others named after it
 * (`gradle :vision:fetchOcr -Pinto=dir [-Ppacks=ocr-eslav,ocr-flatten]`). Nothing is fetched when it is already there.
 */
fun main(args: Array<String>) = runBlocking {
    val dir = File(args.firstOrNull() ?: error("Where to?"))
    val more = args.drop(1).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
    val packs = listOf(OcrPacks.TEXT) + more.map { id -> OcrPacks.ALL.firstOrNull { it.id == id } ?: error("No model called $id") }
    val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    val downloader = ModelDownloader(client)
    for (pack in packs.distinct()) {
        var told = -1L
        downloader.fetch(pack, File(dir, pack.id)) { done, total ->
            val step = done * 10 / total
            if (step != told) { told = step; println("${pack.name}: ${done shr 20} of ${total shr 20} MB") }
        }
    }
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
}
