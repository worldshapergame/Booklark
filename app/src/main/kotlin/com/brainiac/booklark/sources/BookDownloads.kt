package com.brainiac.booklark.sources

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.meta.TitleGuess
import com.brainiac.booklark.data.Importer
import com.brainiac.booklark.data.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** A book to download into the library, with what the catalogue said of it (for a file that doesn't say). */
data class DownloadRequest(
    val url: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val language: String? = null,
    /** The format the catalogue gave, if any. */
    val format: BookFormat? = null,
    /** The library folder it goes into; null for the top. */
    val folder: Long? = null,
    /** The catalogue it came from, for its sign-in. */
    val catalog: String? = null,
    /** Extra headers a web page's download needs (the browser's User-Agent, the page as the referrer). */
    val headers: Map<String, String> = emptyMap(),
    /** From Booklark's browser: its cookies go with each address the download is sent to, as the browser's would. */
    val browser: Boolean = false,
)

/** Books being downloaded into the library, and the job doing it. */
class BookDownloads(private val context: Context) {
    private val work by lazy { WorkManager.getInstance(context) }
    private val prefs by lazy { context.getSharedPreferences("downloads", Context.MODE_PRIVATE) }
    private val dismissed = MutableStateFlow(prefs.getStringSet(DISMISSED, emptySet()).orEmpty())

    /** A download, as far as it has got. */
    data class Download(
        val id: UUID, val title: String, val state: State, val done: Long = 0, val total: Long = -1,
        val book: Long? = null, val message: String? = null,
    ) {
        enum class State { WAITING, RUNNING, DONE, FAILED }
    }

    /** Starts downloading [r] (nothing new when it is being downloaded already). */
    fun start(r: DownloadRequest) {
        val request = OneTimeWorkRequestBuilder<BookDownloadWorker>()
            .setInputData(BookDownloadWorker.input(r))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(TAG)
            .addTag(TITLE_TAG + r.title.take(80))
            .build()
        work.enqueueUniqueWork(name(r.url), ExistingWorkPolicy.KEEP, request)
    }

    fun stop(id: UUID) { work.cancelWorkById(id) }

    /** Stops showing a download that ended. */
    fun dismiss(id: UUID) {
        val now = dismissed.value + id.toString()
        prefs.edit().putStringSet(DISMISSED, now).apply()
        dismissed.value = now
    }

    /** The downloads running or waiting, and those that failed and haven't been dismissed: for the library's banner. */
    fun showing(): Flow<List<Download>> = if (!WorkManager.isInitialized()) flowOf(emptyList()) else
        combine(work.getWorkInfosByTagFlow(TAG), dismissed) { infos, gone ->
            infos.filter { !it.state.isFinished || it.state == WorkInfo.State.FAILED && it.id.toString() !in gone }.map(::download)
        }

    /** The download of [url], if one was started: for its book's sheet. */
    fun of(url: String): Flow<Download?> = if (!WorkManager.isInitialized()) flowOf(null) else
        work.getWorkInfosForUniqueWorkFlow(name(url)).map { infos -> infos.lastOrNull()?.let(::download) }

    private fun download(i: WorkInfo) = Download(
        id = i.id,
        title = i.progress.getString(BookDownloadWorker.TITLE) ?: i.outputData.getString(BookDownloadWorker.TITLE)
            ?: i.tags.firstOrNull { it.startsWith(TITLE_TAG) }?.removePrefix(TITLE_TAG) ?: "a book",
        state = when (i.state) {
            WorkInfo.State.RUNNING -> Download.State.RUNNING
            WorkInfo.State.SUCCEEDED -> Download.State.DONE
            WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> Download.State.FAILED
            else -> Download.State.WAITING
        },
        done = i.progress.getLong(BookDownloadWorker.DONE, 0),
        total = i.progress.getLong(BookDownloadWorker.TOTAL, -1),
        book = i.outputData.getLong(BookDownloadWorker.BOOK, -1).takeIf { it >= 0 },
        message = if (i.state == WorkInfo.State.CANCELLED) "Stopped" else i.outputData.getString(BookDownloadWorker.MESSAGE),
    )

    companion object {
        const val TAG = "book-download"
        const val TITLE_TAG = "title:"
        private const val DISMISSED = "dismissed"
        fun name(url: String) = "book-download:" + MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Downloads one book file, going on from where an earlier try stopped when the site allows it. A web page in place
 * of the book (a sign-in, an error, a "click here" page) is refused, as is a file larger than the phone has room for.
 */
class BookDownloader(private val client: CatalogClient, private val maxSize: Long = 2L shl 30) {
    class Got(val url: String, val disposition: String?, val type: String?)

    /** Why a download stopped: [lasting] when trying again won't help. */
    class Refused(message: String, val lasting: Boolean) : IOException(message)

    suspend fun fetch(
        url: String, part: File, headers: Map<String, String>, login: Login?, cookies: CookieJar? = null, progress: (Long, Long) -> Unit,
    ): Got = withContext(Dispatchers.IO) {
        part.parentFile?.mkdirs()
        val have = if (part.isFile) part.length() else 0L
        val address = client.secured(url) ?: throw Refused("That isn't a web address", lasting = true)
        val request = Request.Builder().url(address)
            .headers(Headers.Builder().apply { for ((k, v) in headers) add(k, v) }.build())
            .apply {
                if (have > 0) header("Range", "bytes=$have-")
                if (login != null && address.host.equals(login.host, true)) header("Authorization", okhttp3.Credentials.basic(login.user, login.password))
            }
            .build()
        val http = if (cookies != null) client.client.newBuilder().cookieJar(cookies).build() else client.client
        val response = try { http.newCall(request).await() } catch (e: IOException) {
            throw Refused("The download couldn't connect: ${e.message ?: "no connection"}", lasting = false)
        }
        response.use { r ->
            val host = r.request.url.host
            when {
                r.code == 416 -> { part.delete(); throw Refused("The download had to start again", lasting = false) }
                r.code == 401 || r.code == 403 -> throw Refused("$host wants you to sign in before this can be downloaded", lasting = true)
                r.code == 404 || r.code == 410 -> throw Refused("The file isn't on $host any more", lasting = true)
                r.code == 429 || r.code >= 500 -> throw Refused("$host is busy (${r.code})", lasting = false)
                !r.isSuccessful -> throw Refused("$host refused the download (${r.code})", lasting = true)
            }
            val type = r.body.contentType()?.let { "${it.type}/${it.subtype}" }
            if (type == "text/html" || type == "application/xhtml+xml") {
                throw Refused("$host gave a web page instead of the book: it may want you to sign in, or to press a button on its page first", lasting = true)
            }
            val resumed = r.code == 206 && r.header("Content-Range")?.startsWith("bytes $have-") == true
            val start = if (resumed) have else 0L
            val length = r.body.contentLength()
            val total = if (length >= 0) start + length else -1L
            if (total > maxSize) throw Refused("The file is too large (${total shr 20} MB) to be a book", lasting = true)
            val free = part.parentFile?.usableSpace ?: Long.MAX_VALUE
            if (length > 0 && free < length * 2 + SPARE) throw Refused("Not enough space on the phone for this book (${length shr 20} MB)", lasting = true)
            var done = start
            try {
                FileOutputStream(part, resumed).use { out ->
                    r.body.byteStream().use { input ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done > maxSize) throw Refused("The file is too large to be a book", lasting = true)
                            progress(done, total)
                        }
                    }
                }
            } catch (e: Refused) {
                part.delete(); throw e
            } catch (e: IOException) {
                throw Refused("The download was cut off; it goes on from there when tried again", lasting = false)
            }
            if (total >= 0 && done < total) throw Refused("The download was cut off; it goes on from there when tried again", lasting = false)
            if (looksLikePage(part)) {
                part.delete()
                throw Refused("$host gave a web page instead of the book: it may want you to sign in, or to press a button on its page first", lasting = true)
            }
            Got(r.request.url.toString(), r.header("Content-Disposition"), type)
        }
    }

    /** Whether a file is an HTML page rather than a book, from its first bytes. */
    private fun looksLikePage(f: File): Boolean {
        val head = f.inputStream().use { inp -> ByteArray(512).let { b -> val n = inp.read(b); if (n <= 0) ByteArray(0) else b.copyOf(n) } }
        val text = String(head, Charsets.ISO_8859_1).trimStart('\uFEFF', '\u00EF', '\u00BB', '\u00BF', ' ', '\n', '\r', '\t').lowercase()
        return text.startsWith("<!doctype html") || text.startsWith("<html") || (text.startsWith("<?xml") && "<html" in text)
    }

    companion object {
        private const val SPARE = 50L shl 20
    }
}

/** Downloaded books put into the library. */
object DownloadedBooks {
    /**
     * Imports [file] into [folder] under [name], and gives it what the catalogue knows where the file doesn't say:
     * its title as written (when the file has none and it was made from the name), author and language. Returns the
     * book's id (the one already in the library, when it is there). Throws [BookDownloader.Refused] when Booklark
     * can't open it.
     */
    suspend fun add(
        importer: Importer, library: LibraryRepository, file: File, name: String,
        title: String, authors: List<String>, language: String?, folder: Long?,
    ): Long {
        val before = importer.state.value.failed.size
        val id = importer.importFile(file, name, folder)
        if (id == null) {
            val why = importer.state.value.failed.drop(before).lastOrNull()?.substringAfter(": ", "")
            throw BookDownloader.Refused("Booklark couldn't open the file it downloaded" + (why?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""), lasting = true)
        }
        library.book(id)?.let { book ->
            var b = book
            if (b.title == TitleGuess.fromFileName(name) && title.isNotBlank()) b = b.copy(title = title.trim())
            if (b.author.isNullOrBlank() && authors.isNotEmpty()) b = b.copy(author = authors.joinToString(", "))
            if (b.language.isNullOrBlank() && !language.isNullOrBlank()) b = b.copy(language = language)
            if (b != book) library.update(b)
        }
        return id
    }
}
