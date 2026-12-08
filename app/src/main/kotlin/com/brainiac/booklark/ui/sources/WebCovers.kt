package com.brainiac.booklark.ui.sources

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.brainiac.booklark.sources.await
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.FileSystem
import java.io.IOException

/**
 * Catalogues' covers, fetched over the app's own connection (as Booklark, kept in its cover cache). Coil's own
 * network module isn't in the app; this is all the covers need.
 */
class WebCovers(private val client: OkHttpClient) : Fetcher.Factory<Uri> {
    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "https") return null
        return object : Fetcher {
            override suspend fun fetch(): FetchResult {
                val response = client.newCall(Request.Builder().url(data.toString()).build()).await()
                response.use { r ->
                    if (!r.isSuccessful) throw IOException("The cover's site answered ${r.code}")
                    val buffer = Buffer()
                    val source = r.body.source()
                    while (source.read(buffer, 1L shl 16) != -1L) if (buffer.size > MAX) throw IOException("The cover is too large")
                    return SourceFetchResult(ImageSource(buffer, FileSystem.SYSTEM), r.body.contentType()?.let { "${it.type}/${it.subtype}" }, DataSource.NETWORK)
                }
            }
        }
    }

    private companion object {
        const val MAX = 8L shl 20
    }
}
