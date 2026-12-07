package com.brainiac.booklark.voices

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fetches a model into the folder given, checked file by file as the app checks it, for the speech tests to run with:
 * Supertonic 3 (`gradle :voices:fetchSupertonic -Pinto=dir`, for SupertonicTest) or a Piper voice from the catalog
 * (`gradle :voices:fetchPiper -Pinto=dir [-Pvoice=it_IT-paola-medium]`, for PiperTest). Nothing is fetched when it is
 * already there.
 */
fun main(args: Array<String>) = runBlocking {
    val dir = File(args.firstOrNull() ?: error("Where to?"))
    val pack = when (val id = args.getOrNull(1)?.takeIf { it.isNotBlank() }) {
        null, Packs.SUPERTONIC_3.id -> Packs.SUPERTONIC_3
        else -> PiperCatalog.BUILT_IN.voice(id.removePrefix(PiperCatalog.PACK_PREFIX))?.let(PiperCatalog.BUILT_IN::pack)
            ?: error("No model called $id")
    }
    val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    var told = -1L
    ModelDownloader(client).fetch(pack, dir) { done, total ->
        val step = done * 10 / total
        if (step != told) { told = step; println("${pack.name}: ${done shr 20} of ${total shr 20} MB") }
    }
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
}
