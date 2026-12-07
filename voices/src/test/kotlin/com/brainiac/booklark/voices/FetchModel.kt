package com.brainiac.booklark.voices

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fetches Supertonic 3 into the folder given (`gradle :voices:fetchSupertonic -Pinto=dir`), checked file by file as
 * the app checks it, for the speech tests (SupertonicTest) to run with. Nothing is fetched when it is already there.
 */
fun main(args: Array<String>) = runBlocking {
    val dir = File(args.firstOrNull() ?: error("Where to?"))
    val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    val pack = Packs.SUPERTONIC_3
    var told = -1L
    ModelDownloader(client).fetch(pack, dir) { done, total ->
        val step = done * 10 / total
        if (step != told) { told = step; println("${pack.name}: ${done shr 20} of ${total shr 20} MB") }
    }
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
}
