package com.brainiac.booklark.sources

import android.util.Base64
import com.brainiac.booklark.core.sources.BookFilter
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.CatalogException
import com.brainiac.booklark.core.sources.CatalogMix
import com.brainiac.booklark.core.sources.CatalogPage
import com.brainiac.booklark.core.sources.Gutenberg
import com.brainiac.booklark.core.sources.InternetArchive
import com.brainiac.booklark.core.sources.OpenLibrary
import com.brainiac.booklark.core.sources.Opds
import com.brainiac.booklark.translation.GeminiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.util.UUID

/** A place to find books: one of the free catalogues Booklark knows, or an OPDS catalogue the reader added. */
data class Catalog(
    val id: String,
    val name: String,
    val kind: Kind,
    /** An added catalogue's address. */
    val url: String? = null,
    /** An added catalogue's user name, when it asks for a sign-in. */
    val user: String? = null,
) {
    enum class Kind { ALL, GUTENBERG, ARCHIVE, OPEN_LIBRARY, STANDARD_EBOOKS, OPDS }

    /** Added by the reader (and so can be removed). */
    val own get() = kind == Kind.OPDS

    companion object {
        /** Every catalogue that can be searched, searched at once. */
        val ALL = Catalog("all", "All", Kind.ALL)
        val GUTENBERG = Catalog("gutenberg", "Project Gutenberg", Kind.GUTENBERG)
        val ARCHIVE = Catalog("archive", "Internet Archive", Kind.ARCHIVE)
        val OPEN_LIBRARY = Catalog("openlibrary", "Open Library", Kind.OPEN_LIBRARY)
        val STANDARD_EBOOKS = Catalog("standardebooks", "Standard Ebooks", Kind.STANDARD_EBOOKS)
        val BUILT_IN = listOf(GUTENBERG, STANDARD_EBOOKS, ARCHIVE, OPEN_LIBRARY)

        /** Standard Ebooks' full catalogue, for its patrons (their e-mail as the user name, no password). */
        const val STANDARD_EBOOKS_OPDS = "https://standardebooks.org/feeds/opds"
        const val STANDARD_EBOOKS_NEW = "https://standardebooks.org/feeds/atom/new-releases"
    }
}

/**
 * The catalogues, and reading them: their first pages, searches, sections, and a book's full entry. Added catalogues
 * are kept outside backups, with their passwords sealed by the phone's Keystore.
 */
class Catalogs(
    private val dir: File,
    val client: CatalogClient,
    private val sealer: GeminiSettings.Sealer,
) {
    @Serializable
    private data class Saved(val id: String, val name: String, val url: String, val user: String? = null, val password: String? = null, val search: String? = null)

    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(dir, "catalogs.json")
    private val lock = Any()

    private val _list = MutableStateFlow(Catalog.BUILT_IN + saved().map { it.catalog() })
    val list: StateFlow<List<Catalog>> = _list

    private fun Saved.catalog() = Catalog(id, name, Catalog.Kind.OPDS, url, user)

    private fun saved(): List<Saved> = synchronized(lock) {
        runCatching { json.decodeFromString<List<Saved>>(file.readText()) }.getOrDefault(emptyList())
    }

    private fun write(list: List<Saved>) = synchronized(lock) {
        dir.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(json.encodeToString(list))
        if (!part.renameTo(file)) { part.delete(); throw CatalogException("The catalogue couldn't be kept") }
        _list.value = Catalog.BUILT_IN + list.map { it.catalog() }
    }

    fun get(id: String?): Catalog? = _list.value.firstOrNull { it.id == id }

    /** The filter and orders last used in Find books, kept while the app runs. */
    @Volatile var lastFilter = BookFilter()

    /** Whether [catalog] can be asked for books by a filter alone, with no words. */
    fun canBrowse(catalog: Catalog) = catalog.kind == Catalog.Kind.ALL || catalog.kind == Catalog.Kind.GUTENBERG ||
        catalog.kind == Catalog.Kind.ARCHIVE || catalog.kind == Catalog.Kind.OPEN_LIBRARY

    /** The sign-in for [catalog]'s site, if it has one. */
    fun login(catalog: Catalog): Login? {
        val user = catalog.user ?: return null
        val host = catalog.url?.toHttpUrlOrNull()?.host ?: return null
        val sealed = saved().firstOrNull { it.id == catalog.id }?.password
        val password = sealed?.let { runCatching { String(sealer.open(Base64.decode(it, Base64.NO_WRAP)), Charsets.UTF_8) }.getOrNull() } ?: ""
        return Login(host, user, password)
    }

    /** Whether [catalog] can be searched (Standard Ebooks' search is for its patrons, through their own catalogue). */
    fun searchable(catalog: Catalog) = catalog.kind != Catalog.Kind.STANDARD_EBOOKS

    /** What [catalog] shows before anything is searched; null when it has nothing to show but a search. */
    suspend fun start(catalog: Catalog): CatalogPage? = when (catalog.kind) {
        Catalog.Kind.GUTENBERG -> page(catalog, GUTENBERG_START).copy(title = "Most downloaded")
        Catalog.Kind.STANDARD_EBOOKS -> page(catalog, Catalog.STANDARD_EBOOKS_NEW).copy(title = "Newest books")
        Catalog.Kind.OPDS -> page(catalog, catalog.url!!)
        Catalog.Kind.ALL, Catalog.Kind.ARCHIVE, Catalog.Kind.OPEN_LIBRARY -> null
    }

    /**
     * The books [catalog] finds for [words], narrowed by [filter]: the catalogues that can are asked for the parts
     * they know (their books carry which in [CatalogEntry.checked]); the rest is decided where the list is shown,
     * from what each book's entry says. With no words, the filter alone is searched where the catalogue can do that ([canBrowse]).
     */
    suspend fun search(catalog: Catalog, words: String, filter: BookFilter = BookFilter()): CatalogPage = when (catalog.kind) {
        Catalog.Kind.ALL -> together(_list.value.filter { canSearch(it) && (words.isNotBlank() || canBrowse(it)) }.map { it to null }, words, filter)
        Catalog.Kind.GUTENBERG -> gutenberg(Gutenberg.searchUrl(words, filter), filter)
        Catalog.Kind.ARCHIVE -> archive(words, 1, filter)
        Catalog.Kind.OPEN_LIBRARY -> openLibrary(words, 1, filter)
        Catalog.Kind.STANDARD_EBOOKS -> throw CatalogException("Searching Standard Ebooks is for its patrons")
        Catalog.Kind.OPDS ->
            if (words.isBlank()) throw CatalogException("This catalogue is searched by words: type what you're looking for")
            else page(catalog, Opds.searchUrl(searchTemplate(catalog), words))
    }

    /**
     * A page [catalog] links to: a section, or the next page of a list (for a search, the address it gave, with the
     * [filter] it was searched with).
     */
    suspend fun page(catalog: Catalog, url: String, filter: BookFilter = BookFilter()): CatalogPage {
        url.toHttpUrlOrNull()?.takeIf { it.host == INVALID && it.queryParameter(ALL_MORE) != null }?.let { u ->
            return together(_list.value.mapNotNull { c -> u.queryParameter(c.id)?.let { c to it } }, null, filter)
        }
        Regex("[?&]__booklark_(archive|openlibrary)=([^&]*)&page=(\\d+)").find(url)?.let { m ->
            val words = java.net.URLDecoder.decode(m.groupValues[2], "UTF-8")
            val n = m.groupValues[3].toInt()
            return if (m.groupValues[1] == "archive") archive(words, n, filter) else openLibrary(words, n, filter)
        }
        if (catalog.kind == Catalog.Kind.GUTENBERG && url.startsWith(Gutenberg.SEARCH.substringBefore('?'))) return gutenberg(url, filter)
        val got = client.get(url, login(catalog))
        val page = withContext(Dispatchers.Default) { Opds.parse(got.bytes, got.url) }
        return if (catalog.kind == Catalog.Kind.GUTENBERG) Gutenberg.tidy(page) else page
    }

    /** A page of Gutenberg's search, its books marked with what the search checked of [filter]. */
    private suspend fun gutenberg(url: String, filter: BookFilter): CatalogPage {
        val checks = Gutenberg.checks(filter) ?: return CatalogPage(null, emptyList())
        val got = client.get(url)
        val page = Gutenberg.tidy(withContext(Dispatchers.Default) { Opds.parse(got.bytes, got.url) })
        // one language asked for is every book's language
        val language = filter.languages.singleOrNull()
        return page.copy(entries = page.entries.map { e ->
            if (!leadsToBook(Catalog.GUTENBERG, e)) e else e.copy(checked = checks, language = e.language ?: language)
        })
    }

    /**
     * The whole of [entry], to show it and download it: an Internet Archive item's files, or the book page a list
     * only links to (Gutenberg's lists; a catalogue's short entries). The entry itself when it is complete already.
     */
    suspend fun details(catalog: Catalog, entry: CatalogEntry): CatalogEntry {
        entry.details?.let { url ->
            val got = client.get(url)
            val item = withContext(Dispatchers.Default) { InternetArchive.parseItem(got.bytes) }
                ?: throw CatalogException("The Internet Archive has no such item any more")
            // the list's own title and authors are often tidier than the item's
            return item.copy(title = entry.title.ifBlank { item.title }, authors = item.authors.ifEmpty { entry.authors }, year = entry.year ?: item.year)
                .keeping(entry)
        }
        val section = entry.section ?: return entry
        val page = page(catalog, section)
        val book = Opds.singleBook(page) ?: throw CatalogException("This is a list, not a book")
        return book.copy(
            cover = book.cover ?: entry.cover, thumbnail = book.thumbnail ?: entry.thumbnail,
            authors = book.authors.ifEmpty { entry.authors },
        ).keeping(entry)
    }

    /** A book's whole entry with what only its list said kept (readers' counts, ratings, what a search checked). */
    private fun CatalogEntry.keeping(list: CatalogEntry) = copy(
        language = language ?: list.language,
        subjects = subjects.ifEmpty { list.subjects }, pages = pages ?: list.pages, rating = rating ?: list.rating,
        ratings = ratings ?: list.ratings, popularity = popularity ?: list.popularity, added = added ?: list.added,
        formats = formats + list.formats, checked = list.checked, source = list.source,
    )

    /** Whether opening [entry] shows a book rather than another list. */
    fun leadsToBook(catalog: Catalog, entry: CatalogEntry): Boolean = entry.isBook || entry.details != null ||
        (catalog.kind == Catalog.Kind.GUTENBERG && entry.section?.let(Gutenberg::isBookPage) == true) ||
        entry.section?.let { s -> "type=entry" in s } == true

    /**
     * Adds the OPDS catalogue at [address], checking it first (and with it its name and how to search it). Throws
     * [CatalogException] saying why when it can't be read.
     */
    suspend fun add(address: String, user: String?, password: String?): Catalog {
        var url = address.trim()
        if (!url.contains("://")) url = "https://$url"
        val host = url.toHttpUrlOrNull()?.host ?: throw CatalogException("That isn't a web address")
        val login = user?.trim()?.takeIf { it.isNotEmpty() }?.let { Login(host, it, password.orEmpty()) }
        val got = client.get(url, login, fresh = true)
        val page = withContext(Dispatchers.Default) { Opds.parse(got.bytes, got.url) }
        if (page.entries.isEmpty() && page.searchTemplate == null && page.searchDescription == null) throw CatalogException("This catalogue is empty")
        val template = page.searchTemplate ?: page.searchDescription?.let { d ->
            runCatching { client.get(d, login).let { Opds.searchTemplate(it.bytes, it.url) } }.getOrNull()
        }
        val name = page.title?.takeIf { it.isNotBlank() } ?: host
        val sealed = login?.password?.takeIf { it.isNotEmpty() }?.let { Base64.encodeToString(sealer.seal(it.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP) }
        val saved = Saved(UUID.randomUUID().toString(), name.take(60), got.url, login?.user, sealed, template)
        withContext(Dispatchers.IO) { write(saved() + saved) }
        client.forget()
        return saved.catalog()
    }

    /** Removes an added catalogue (its sign-in with it). */
    suspend fun remove(catalog: Catalog) = withContext(Dispatchers.IO) {
        write(saved().filter { it.id != catalog.id })
        client.forget()
    }

    /** Whether an added catalogue says how to search it. */
    fun canSearch(catalog: Catalog): Boolean = when (catalog.kind) {
        Catalog.Kind.OPDS -> saved().firstOrNull { it.id == catalog.id }?.search != null
        else -> searchable(catalog)
    }

    private fun searchTemplate(catalog: Catalog): String =
        saved().firstOrNull { it.id == catalog.id }?.search ?: throw CatalogException("This catalogue can't be searched")

    private suspend fun archive(words: String, n: Int, filter: BookFilter): CatalogPage {
        val checks = InternetArchive.checks(filter) ?: return CatalogPage("Internet Archive", emptyList())
        val got = client.get(InternetArchive.searchUrl(words, n, filter = filter))
        val page = withContext(Dispatchers.Default) { InternetArchive.parseSearch(got.bytes, words, n, filter = filter) }
        return page.copy(entries = page.entries.map { it.copy(checked = checks) }, next = page.next?.let { more("archive", words, n + 1) })
    }

    private suspend fun openLibrary(words: String, n: Int, filter: BookFilter): CatalogPage {
        val checks = OpenLibrary.checks(filter)
        val got = client.get(OpenLibrary.searchUrl(words, n, filter = filter))
        val page = withContext(Dispatchers.Default) { OpenLibrary.parseSearch(got.bytes, words, n, filter = filter) }
        return page.copy(entries = page.entries.map { it.copy(checked = checks) }, next = page.next?.let { more("openlibrary", words, n + 1) })
    }

    /** The next page of a search that isn't OPDS, as an address [page] knows again. */
    private fun more(kind: String, words: String, n: Int) =
        "https://$INVALID/?__booklark_$kind=${java.net.URLEncoder.encode(words, "UTF-8")}&page=$n"

    /**
     * A search of several catalogues at once ([words]), or the next pages of one ([sources] with the address of each
     * one's next page): asked together, each given [TOGETHER_WAIT] to answer, and made one list with each book's
     * catalogue named (books only). Catalogues that fail are left out; only when all of them fail is that an error. Its next page
     * is an address [page] knows again, holding each catalogue's own next page.
     */
    private suspend fun together(sources: List<Pair<Catalog, String?>>, words: String?, filter: BookFilter): CatalogPage = coroutineScope {
        val answers = sources.map { (c, next) ->
            async {
                try {
                    Result.success(withTimeout(TOGETHER_WAIT) { if (next != null) page(c, next, filter) else search(c, words!!, filter) })
                } catch (e: TimeoutCancellationException) {
                    Result.failure(CatalogException("${c.name} took too long to answer"))
                } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
            }
        }.awaitAll()
        val got = sources.zip(answers).mapNotNull { (s, r) -> r.getOrNull()?.let { s.first to it } }
        if (got.isEmpty()) throw answers.firstNotNullOfOrNull { it.exceptionOrNull() } ?: CatalogException("There is no catalogue to search")
        // books only: a catalogue's own ways on ("Authors", "Subjects") belong to it, not to a list of them all
        val entries = CatalogMix.mix(got.map { (c, p) -> p.entries.filter { leadsToBook(c, it) }.map { it.copy(source = c.id) } })
        val nexts = got.mapNotNull { (c, p) -> p.next?.let { c to it } }
        val next = if (nexts.isEmpty()) null else "https://$INVALID/".toHttpUrl().newBuilder().addQueryParameter(ALL_MORE, "1")
            .apply { nexts.forEach { (c, url) -> addQueryParameter(c.id, url) } }.build().toString()
        CatalogPage(null, entries, next)
    }

    companion object {
        /** How long a search of them all waits for each catalogue. */
        const val TOGETHER_WAIT = 20_000L
        private const val INVALID = "booklark.invalid"
        private const val ALL_MORE = "__booklark_all"

        /** Gutenberg's most downloaded books, the page its catalogue starts with. */
        const val GUTENBERG_START = "https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads"
    }
}
