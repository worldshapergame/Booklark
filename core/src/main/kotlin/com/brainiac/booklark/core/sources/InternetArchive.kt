package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder

/**
 * The Internet Archive's free texts, through its public search and item APIs. Books it only lends are left out of
 * the search; one met another way (through Open Library) is marked [CatalogEntry.borrowable] and handed to
 * archive.org's own pages, never downloaded.
 */
object InternetArchive {
    const val SITE = "https://archive.org"
    const val ROWS = 30
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * The search address for [words] (books matching by title or author) narrowed by [filter] where the Archive can
     * do it, in the filter's orders (most read first when it has none). With no words, the filter alone is searched.
     */
    fun searchUrl(words: String, page: Int = 1, rows: Int = ROWS, filter: BookFilter = BookFilter()): String {
        val parts = ArrayList<String>()
        val terms = words.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { escape(it) }
        if (terms.isNotEmpty()) parts += "(title:($terms) OR creator:($terms))"
        parts += "mediatype:texts"
        val author = filter.author.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (author.isNotEmpty()) parts += "creator:(${author.joinToString(" AND ") { escape(it) }})"
        if (filter.genres.isNotEmpty()) parts += filter.genres.joinToString(" OR ", "(", ")") { g ->
            val yes = "subject:(${g.words.joinToString(" OR ") { quote(it) }})"
            if (g.not.isNotEmpty()) "($yes AND NOT subject:(${g.not.joinToString(" OR ") { quote(it) }}))" else yes
        }
        if (filter.languages.isNotEmpty()) parts += "language:(" + filter.languages.flatMap { listOf(it) + LanguageCodes.names(it) }.distinct().joinToString(" OR ") { quote(it) } + ")"
        range(filter.yearFrom?.toLong(), filter.yearTo?.toLong())?.let { parts += "year:$it" }
        range(filter.pagesFrom?.toLong(), filter.pagesTo?.toLong())?.let { parts += "imagecount:$it" }
        filter.stars?.let { parts += "avg_rating:[${it - 0.05} TO 5]" }
        serverFormats(filter)?.let { parts += "format:(${it.joinToString(" OR ")})" }
        parts += "NOT collection:(inlibrary OR printdisabled OR lendinglibrary) AND NOT access-restricted-item:true"
        val q = parts.joinToString(" AND ")
        val fields = listOf("identifier", "title", "creator", "language", "year", "date", "subject", "imagecount", "avg_rating", "num_reviews", "downloads", "publicdate", "format")
        val sorts = filter.order.mapNotNull { sortOf(it) }.distinct().ifEmpty { listOf("downloads desc") }
        return "$SITE/advancedsearch.php?q=${enc(q)}" + fields.joinToString("") { "&fl%5B%5D=$it" } +
            sorts.joinToString("") { "&sort%5B%5D=${enc(it)}" } + "&rows=$rows&page=$page&output=json"
    }

    /**
     * The parts of [filter] the Archive's search checks itself; null when it has nothing for the filter (it only
     * lends through its own site, so a search for books to borrow isn't for it).
     */
    fun checks(filter: BookFilter): Set<Facet>? {
        if (filter.access == Access.BORROW) return null
        return buildSet {
            add(Facet.ACCESS); add(Facet.AUTHOR); add(Facet.GENRE); add(Facet.LANGUAGE); add(Facet.YEAR); add(Facet.PAGES); add(Facet.RATING)
            if (serverFormats(filter) != null) add(Facet.FORMAT)
        }
    }

    /** The Archive's names for the kinds of file wanted, when it names them all (its list says which it has). */
    private fun serverFormats(filter: BookFilter): List<String>? {
        if (filter.formats.isEmpty()) return null
        return filter.formats.map { k -> when (k) { FormatKind.EPUB -> "EPUB"; FormatKind.PDF -> "PDF"; FormatKind.DJVU -> "DjVu"; else -> return null } }
    }

    private fun sortOf(o: Order): String? = when (o) {
        Order.POPULAR -> "downloads desc"
        Order.RATED -> "avg_rating desc"
        Order.NEWEST -> "year desc"
        Order.OLDEST -> "year asc"
        Order.TITLE -> "titleSorter asc"
        Order.AUTHOR -> "creatorSorter asc"
        Order.MOST_PAGES -> "imagecount desc"
        Order.FEWEST_PAGES -> "imagecount asc"
        // the whole item's size (scans, text, every copy): the nearest the search has to the download's
        Order.LARGEST -> "item_size desc"
        Order.SMALLEST -> "item_size asc"
        Order.ADDED -> "publicdate desc"
    }

    private fun range(from: Long?, to: Long?): String? =
        if (from == null && to == null) null else "[${from ?: "*"} TO ${to ?: "*"}]"

    private fun quote(s: String) = if (s.any { !it.isLetterOrDigit() }) "\"" + s.replace("\"", "") + "\"" else s

    /** A search's answer; [words], [page] and [filter] say where the next page is. */
    fun parseSearch(bytes: ByteArray, words: String, page: Int = 1, rows: Int = ROWS, filter: BookFilter = BookFilter()): CatalogPage {
        val root = obj(bytes)
        val response = root["response"] as? JsonObject ?: throw CatalogException("The Internet Archive's answer couldn't be read")
        val found = (response["numFound"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val entries = (response["docs"] as? JsonArray).orEmpty().mapNotNull { d ->
            val doc = d as? JsonObject ?: return@mapNotNull null
            val id = str(doc["identifier"]) ?: return@mapNotNull null
            CatalogEntry(
                id = id,
                title = str(doc["title"]) ?: id,
                authors = Authors.tidy(list(doc["creator"])),
                language = LanguageCodes.code(list(doc["language"]).firstOrNull()),
                year = (str(doc["year"]) ?: str(doc["date"]))?.let(Opds::year),
                cover = coverOf(id),
                thumbnail = coverOf(id),
                details = itemUrl(id),
                page = pageOf(id),
                subjects = list(doc["subject"]).flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotEmpty() },
                pages = str(doc["imagecount"])?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 },
                rating = str(doc["avg_rating"])?.toDoubleOrNull()?.takeIf { it > 0 },
                ratings = str(doc["num_reviews"])?.toDoubleOrNull()?.toInt(),
                popularity = str(doc["downloads"])?.toDoubleOrNull()?.toLong(),
                added = str(doc["publicdate"])?.take(10),
                formats = list(doc["format"]).mapNotNull { formatNamed(it) }.toSet(),
            )
        }
        val next = if (page * rows < found) searchUrl(words, page + 1, rows, filter) else null
        return CatalogPage("Internet Archive", entries, next)
    }

    /** What a format the Archive's list names is, among those an item's page offers (see [fileKind]). */
    private fun formatNamed(name: String): BookFormat? {
        val n = name.lowercase()
        return when {
            n == "epub" -> BookFormat.EPUB
            n.endsWith("pdf") -> BookFormat.PDF
            n == "djvu" -> BookFormat.DJVU
            n == "comic book zip" || n == "cbz" -> BookFormat.CBZ
            n == "comic book rar" || n == "cbr" -> BookFormat.CBR
            n == "mobi" || n == "mobipocket" || n == "kindle" -> BookFormat.MOBI
            n == "fb2" -> BookFormat.FB2
            else -> null
        }
    }

    fun itemUrl(id: String) = "$SITE/metadata/${seg(id)}"
    fun pageOf(id: String) = "$SITE/details/${seg(id)}"
    fun coverOf(id: String) = "$SITE/services/img/${seg(id)}"

    /** An item, with its files best first, from the metadata API. Null when there is no such item. */
    fun parseItem(bytes: ByteArray): CatalogEntry? {
        val root = obj(bytes)
        val m = root["metadata"] as? JsonObject ?: return null
        val id = str(m["identifier"]) ?: return null
        val lent = str(m["access-restricted-item"]).equals("true", true)
        val files = if (lent) emptyList() else (root["files"] as? JsonArray).orEmpty().mapNotNull { f ->
            val o = f as? JsonObject ?: return@mapNotNull null
            val name = str(o["name"]) ?: return@mapNotNull null
            if (str(o["private"]).equals("true", true)) return@mapNotNull null
            val original = str(o["source"]) == "original"
            val kind = fileKind(str(o["format"]).orEmpty(), name, original) ?: return@mapNotNull null
            Ranked(BookFile(downloadUrl(id, name), null, kind.format, str(o["size"])?.toLongOrNull(), kind.label), kind.rank, original)
        }.sortedWith(compareBy<Ranked> { it.rank }.thenBy { if (it.original) 0 else 1 }).map { it.file }
        return CatalogEntry(
            id = id,
            title = str(m["title"]) ?: id,
            authors = Authors.tidy(list(m["creator"])),
            language = LanguageCodes.code(list(m["language"]).firstOrNull()),
            year = (str(m["year"]) ?: str(m["date"]))?.let(Opds::year),
            summary = list(m["description"]).joinToString("\n").replace(Regex("(?i)<br\\s*/?>|</p>"), "\n").replace(Regex("<[^>]+>"), "")
                .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n").ifBlank { null },
            cover = coverOf(id),
            thumbnail = coverOf(id),
            files = files,
            page = pageOf(id),
            borrowable = lent,
            subjects = list(m["subject"]).flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotEmpty() },
            pages = str(m["imagecount"])?.toIntOrNull()?.takeIf { it > 0 },
        )
    }

    /**
     * An item that can be a loan: a text (a book), not a collection, a film or a recording. Null for anything else,
     * or for no such item.
     */
    fun parseLoanable(bytes: ByteArray): CatalogEntry? {
        val m = obj(bytes)["metadata"] as? JsonObject ?: return null
        val type = str(m["mediatype"])?.lowercase()
        if (type != null && type != "texts") return null
        return parseItem(bytes)
    }

    private class Ranked(val file: BookFile, val rank: Int, val original: Boolean)
    private class Kind(val format: BookFormat, val rank: Int, val label: String)

    /**
     * The files worth offering, in order. A scanned book's PDF with its recognised text keeps the pages as printed,
     * so it comes before the EPUB the Archive makes from that text, which loses the layout and keeps its mistakes;
     * an EPUB someone uploaded is the real thing and comes first.
     */
    private fun fileKind(format: String, name: String, original: Boolean): Kind? {
        val n = name.lowercase()
        return when {
            n.endsWith(".epub") -> if (original) Kind(BookFormat.EPUB, 0, "EPUB") else Kind(BookFormat.EPUB, 3, "EPUB (made from the scan's text)")
            format == "Text PDF" || format == "Additional Text PDF" -> Kind(BookFormat.PDF, 1, "PDF with text")
            n.endsWith(".pdf") -> Kind(BookFormat.PDF, 2, "PDF")
            n.endsWith(".djvu") -> Kind(BookFormat.DJVU, 4, "DjVu")
            n.endsWith(".cbz") || n.endsWith(".cbr") -> Kind(BookFormat.fromExtension(n)!!, 2, "Comic")
            n.endsWith(".mobi") || n.endsWith(".azw3") -> Kind(BookFormat.fromExtension(n)!!, 1, "Kindle")
            n.endsWith(".fb2") -> Kind(BookFormat.FB2, 1, "FB2")
            else -> null
        }
    }

    /** The address of one of an item's files: each part of its name encoded (names have spaces and slashes). */
    fun downloadUrl(id: String, name: String) = "$SITE/download/${seg(id)}/" + name.split('/').joinToString("/") { seg(it) }

    /** Lucene's special characters, escaped, so a search for "C++" or "1984:" means what it says. */
    private fun escape(word: String) = word.replace(Regex("""([+\-&|!(){}\[\]^"~*?:\\/])"""), "\\\\$1")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun seg(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun obj(bytes: ByteArray): JsonObject =
        runCatching { json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as JsonObject }.getOrNull()
            ?: throw CatalogException("The Internet Archive's answer couldn't be read")

    private fun str(e: JsonElement?): String? = when (e) {
        is JsonPrimitive -> e.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        is JsonArray -> e.firstNotNullOfOrNull { str(it) }
        else -> null
    }

    private fun list(e: JsonElement?): List<String> = when (e) {
        is JsonArray -> e.mapNotNull { str(it) }
        else -> listOfNotNull(str(e))
    }
}

/** Open Library's search: books with a readable copy, which the Internet Archive gives or lends. */
object OpenLibrary {
    const val SITE = "https://openlibrary.org"
    const val LIMIT = 20
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * The search address for [words] narrowed by [filter] where Open Library can do it, in the first of the filter's
     * orders it knows. Only books with a copy to read are asked for, and with them the edition that best matches (a
     * Spanish filter finds Spanish editions, not the work's first copy).
     */
    fun searchUrl(words: String, page: Int = 1, limit: Int = LIMIT, filter: BookFilter = BookFilter()): String {
        val q = ArrayList<String>()
        if (words.isNotBlank()) q += words.trim()
        val author = filter.author.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (author.isNotEmpty()) q += "author:(${author.joinToString(" AND ") { it.replace(Regex("[()\":]"), "") }})"
        if (filter.genres.isNotEmpty()) q += "subject:(" + filter.genres.flatMap { it.words }.distinct().joinToString(" OR ") { if (' ' in it) "\"$it\"" else it } + ")"
        if (filter.languages.isNotEmpty()) q += "language:(" + filter.languages.joinToString(" OR ") { LanguageCodes.marc(it) } + ")"
        range(filter.yearFrom, filter.yearTo)?.let { q += "first_publish_year:$it" }
        range(filter.pagesFrom, filter.pagesTo)?.let { q += "number_of_pages_median:$it" }
        q += when (filter.access) {
            Access.DOWNLOAD -> "ebook_access:public"
            Access.BORROW -> "ebook_access:borrowable"
            Access.ANY -> "ebook_access:(public OR borrowable)"
        }
        val sort = filter.order.firstNotNullOfOrNull { sortOf(it) }
        return "$SITE/search.json?q=${URLEncoder.encode(q.joinToString(" "), "UTF-8")}" +
            "&fields=$FIELDS&has_fulltext=true&limit=$limit&page=$page" + (sort?.let { "&sort=$it" } ?: "")
    }

    private const val FIELDS = "key,title,author_name,language,first_publish_year,cover_i,ebook_access,ia,subject," +
        "number_of_pages_median,ratings_average,ratings_count,readinglog_count," +
        "editions,editions.key,editions.title,editions.language,editions.ia,editions.ebook_access"

    /** The parts of [filter] Open Library's search checks itself. */
    fun checks(filter: BookFilter): Set<Facet> = setOf(Facet.ACCESS, Facet.AUTHOR, Facet.GENRE, Facet.LANGUAGE, Facet.YEAR, Facet.PAGES)

    private fun sortOf(o: Order): String? = when (o) {
        Order.POPULAR -> "readinglog"
        Order.RATED -> "rating"
        Order.NEWEST -> "new"
        Order.OLDEST -> "old"
        Order.TITLE -> "title"
        else -> null
    }

    private fun range(from: Int?, to: Int?): String? = if (from == null && to == null) null else "[${from ?: "*"} TO ${to ?: "*"}]"

    /**
     * A search's answer. Books anyone may read point at their Internet Archive item, to download; books that are
     * lent are [CatalogEntry.borrowable] and open on archive.org; the rest (for print-disabled readers only, or no
     * copy at all) are left out. Where an edition matched the search, its copy, title and language are the book's.
     */
    fun parseSearch(bytes: ByteArray, words: String, page: Int = 1, limit: Int = LIMIT, filter: BookFilter = BookFilter()): CatalogPage {
        val root = runCatching { json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as JsonObject }.getOrNull()
            ?: throw CatalogException("Open Library's answer couldn't be read")
        val found = (root["numFound"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val entries = (root["docs"] as? JsonArray).orEmpty().mapNotNull { d ->
            val doc = d as? JsonObject ?: return@mapNotNull null
            val edition = ((doc["editions"] as? JsonObject)?.get("docs") as? JsonArray)?.firstOrNull() as? JsonObject
            val editionIa = edition?.let { list(it["ia"]).firstOrNull() }
            val title = (if (editionIa != null) str(edition["title"]) else null) ?: str(doc["title"]) ?: return@mapNotNull null
            val ia = editionIa ?: list(doc["ia"]).firstOrNull() ?: return@mapNotNull null
            val access = (if (editionIa != null) str(edition["ebook_access"]) else null) ?: str(doc["ebook_access"])
            if (access != "public" && access != "borrowable") return@mapNotNull null
            val cover = (doc["cover_i"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
            val language = (if (editionIa != null) list(edition["language"]).firstOrNull() else null) ?: list(doc["language"]).firstOrNull()
            CatalogEntry(
                id = str(doc["key"]) ?: ia,
                title = title,
                authors = Authors.tidy(list(doc["author_name"])),
                language = LanguageCodes.code(language),
                year = (doc["first_publish_year"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull(),
                cover = cover?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" } ?: InternetArchive.coverOf(ia),
                thumbnail = cover?.let { "https://covers.openlibrary.org/b/id/$it-S.jpg" } ?: InternetArchive.coverOf(ia),
                details = if (access == "public") InternetArchive.itemUrl(ia) else null,
                page = InternetArchive.pageOf(ia),
                borrowable = access == "borrowable",
                subjects = list(doc["subject"]).take(40),
                pages = num(doc["number_of_pages_median"])?.toInt()?.takeIf { it > 0 },
                rating = num(doc["ratings_average"])?.takeIf { it > 0 },
                ratings = num(doc["ratings_count"])?.toInt(),
                popularity = num(doc["readinglog_count"])?.toLong(),
            )
        }
        val next = if (page * limit < found) searchUrl(words, page + 1, limit, filter) else null
        return CatalogPage("Open Library", entries, next)
    }

    private fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    private fun list(e: JsonElement?): List<String> = when (e) {
        is JsonArray -> e.mapNotNull { str(it) }
        else -> listOfNotNull(str(e))
    }
}

/** Project Gutenberg, through its OPDS catalogue. */
object Gutenberg {
    const val START = "https://www.gutenberg.org/ebooks/search.opds/"
    /** Its search address (the OpenSearch description its feed points to isn't there). */
    const val SEARCH = "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}"
    private val book = Regex("^https://www\\.gutenberg\\.org/ebooks/(\\d+)\\.opds$")

    /**
     * Gutenberg's lists give each book only as a link to its page, with a stock icon and the author as its text:
     * its cover is at a known address, so the list can show it, and the text is taken as the author.
     */
    fun tidy(page: CatalogPage): CatalogPage = page.copy(entries = page.entries.map { e ->
        val n = e.section?.let { book.find(it) }?.groupValues?.get(1) ?: return@map e
        e.copy(thumbnail = e.thumbnail ?: "https://www.gutenberg.org/cache/epub/$n/pg$n.cover.small.jpg",
            cover = e.cover ?: "https://www.gutenberg.org/cache/epub/$n/pg$n.cover.medium.jpg",
            authors = e.authors.ifEmpty { listOfNotNull(e.summary?.takeIf { '\n' !in it && it.length < 120 }) },
            summary = if (e.authors.isEmpty() && e.summary?.let { '\n' !in it && it.length < 120 } == true) null else e.summary,
            formats = e.formats.ifEmpty { FORMATS })
    })

    /**
     * Its search for [words] narrowed by [filter]: authors' names, languages and subjects are what its search knows
     * ("a.carroll l.fr s.fantasy"). It has no "or" between two kinds of term, so every pairing of a wanted language
     * and subject is a search of its own, joined by "|"; a filter with too many pairings keeps each kind's first word.
     */
    fun searchUrl(words: String, filter: BookFilter = BookFilter()): String {
        val base = words.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } +
            filter.author.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { "a.$it" }
        fun subjects(all: Boolean) = filter.genres.flatMap { g -> (if (all) g.words else g.words.take(1)) }.distinct()
            .map { w -> "s." + if (' ' in w) "\"$w\"" else w }
        fun pairings(all: Boolean): List<List<String>> = listOfNotNull(
            filter.languages.takeIf { it.isNotEmpty() }?.map { "l.$it" },
            subjects(all).takeIf { it.isNotEmpty() },
        ).fold(listOf(listOf())) { acc, group -> acc.flatMap { a -> group.map { a + it } } }
        val ways = pairings(true).takeIf { it.size <= MAX_PAIRINGS } ?: pairings(false).take(MAX_PAIRINGS)
        val query = ways.joinToString(" | ") { (base + it).joinToString(" ") }
        val sort = filter.order.firstNotNullOfOrNull { o ->
            when (o) { Order.POPULAR -> "downloads"; Order.TITLE -> "title"; Order.ADDED -> "release_date"; else -> null }
        }
        return Opds.searchUrl(SEARCH, query) + (sort?.let { "&sort_order=$it" } ?: "")
    }

    private const val MAX_PAIRINGS = 12

    /** The parts of [filter] Gutenberg's search checks itself; null for books to borrow, which it doesn't lend. */
    fun checks(filter: BookFilter): Set<Facet>? =
        if (filter.access == Access.BORROW) null else setOf(Facet.ACCESS, Facet.AUTHOR, Facet.LANGUAGE, Facet.GENRE)

    /** Every Gutenberg book is made as EPUB and for Kindle, old and new. */
    val FORMATS = setOf(BookFormat.EPUB, BookFormat.AZW3, BookFormat.MOBI)

    /** Whether [url] is a book's own page in Gutenberg's catalogue (its list entries lead there). */
    fun isBookPage(url: String) = book.matches(url)
}
