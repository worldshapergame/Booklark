package com.brainiac.booklark.sources

import com.brainiac.booklark.core.sources.CatalogException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A sign-in for one site: sent to that site only. */
data class Login(val host: String, val user: String, val password: String)

/** A page as it came, with the address it came from in the end (after redirects), which its links are relative to. */
class Fetched(val url: String, val bytes: ByteArray, val type: String?)

/**
 * Asks catalogues for their pages: as Booklark (an honest User-Agent), at most one request a second to each site
 * (what Open Library asks of apps that don't say more about themselves), pages kept a few minutes so going back
 * doesn't ask again, and a catalogue's sign-in sent only to its own site.
 */
class CatalogClient(
    http: OkHttpClient,
    userAgent: String,
    /** The least time between two requests to one site, in milliseconds. */
    private val gap: Long = 1000,
    /** How long a page is kept, in milliseconds. */
    private val keep: Long = 5 * 60_000,
    /** Only secure addresses (plain ones are tried as secure): false only for tests' local servers. */
    private val secure: Boolean = true,
) {
    val client: OkHttpClient = http.newBuilder()
        // Booklark's own name, unless the request carries the browser's (a download handed over by a web page)
        .addInterceptor { chain ->
            val r = chain.request()
            chain.proceed(if (r.header("User-Agent") == null) r.newBuilder().header("User-Agent", userAgent).build() else r)
        }
        .build()

    private val locks = ConcurrentHashMap<String, Mutex>()
    private val last = ConcurrentHashMap<String, Long>()
    private val cache = object : LinkedHashMap<String, Pair<Long, Fetched>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, Fetched>>?) = size > 40
    }

    private fun now() = System.nanoTime() / 1_000_000

    /** Waits for [host]'s turn, then does [block]. */
    suspend fun <T> paced(host: String, block: suspend () -> T): T = locks.getOrPut(host) { Mutex() }.withLock {
        val wait = (last[host] ?: Long.MIN_VALUE / 2) + gap - now()
        if (wait > 0) delay(wait)
        try { block() } finally { last[host] = now() }
    }

    /** The page at [url], from the last few minutes' pages unless [fresh]. Throws [CatalogException] saying what went wrong. */
    suspend fun get(url: String, login: Login? = null, fresh: Boolean = false): Fetched {
        val address = secured(url) ?: throw CatalogException("That isn't a web address")
        val key = "${login?.user.orEmpty()}@$url"
        if (!fresh) synchronized(cache) { cache[key] }?.let { (at, page) -> if (now() - at < keep) return page }
        val host = address.host
        val request = Request.Builder().url(address).header("Accept", ACCEPT)
            .apply { if (login != null && login.host.equals(host, true)) header("Authorization", Credentials.basic(login.user, login.password)) }
            .build()
        val page = paced(host) {
            val response = try { client.newCall(request).await() } catch (e: IOException) {
                throw CatalogException("$host couldn't be reached. Check the connection and try again.")
            }
            response.use { r -> withContext(Dispatchers.IO) { read(r, host, login != null) } }
        }
        synchronized(cache) { cache[key] = now() to page }
        return page
    }

    /**
     * [url] as Booklark asks for it: a plain http address is asked for over https (Android refuses plain connections,
     * and most sites answer both); null when it isn't a web address.
     */
    fun secured(url: String): HttpUrl? {
        val u = url.trim().toHttpUrlOrNull() ?: return null
        return if (secure && !u.isHttps) u.newBuilder().scheme("https").port(if (u.port == 80) 443 else u.port).build() else u
    }

    /** Forgets the pages kept (a catalogue removed, or its sign-in changed). */
    fun forget() = synchronized(cache) { cache.clear() }

    private fun read(r: Response, host: String, signedIn: Boolean): Fetched {
        when {
            r.code == 401 || r.code == 403 -> throw CatalogException(
                if (signedIn) "$host didn't accept the user name and password" else "$host asks for a sign-in: add this catalogue with its user name and password",
            )
            r.code == 404 || r.code == 410 -> throw CatalogException("That page isn't on $host (any more)")
            r.code == 429 || r.code == 503 -> throw CatalogException("$host is busy: try again in a minute")
            !r.isSuccessful -> throw CatalogException("$host answered with an error (${r.code})")
        }
        val body = r.body
        val length = body.contentLength()
        if (length > MAX) throw CatalogException("This page is too large to be a catalogue's")
        val bytes = try {
            body.source().use { src ->
                val buffer = okio.Buffer()
                while (src.read(buffer, 1L shl 16) != -1L) if (buffer.size > MAX) throw CatalogException("This page is too large to be a catalogue's")
                buffer.readByteArray()
            }
        } catch (e: IOException) {
            throw CatalogException("$host stopped answering. Try again.")
        }
        return Fetched(r.request.url.toString(), bytes, body.contentType()?.toString())
    }

    companion object {
        /** Catalogues first, then anything (a server that only knows its own types). */
        const val ACCEPT = "application/atom+xml;profile=opds-catalog, application/opds+json, application/atom+xml, application/json;q=0.9, */*;q=0.5"
        private const val MAX = 16L shl 20
    }
}

/** Runs a call without blocking a thread, cancelling it when the coroutine is. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (c.isActive) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            if (c.isActive) c.resume(response) else response.close()
        }
    })
}
