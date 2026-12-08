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

    /** The search address for [words], books matching by title or author, most read first. */
    fun searchUrl(words: String, page: Int = 1, rows: Int = ROWS): String {
        val terms = words.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { escape(it) }
        val q = "(title:($terms) OR creator:($terms)) AND mediatype:texts" +
            " AND NOT collection:(inlibrary OR printdisabled OR lendinglibrary) AND NOT access-restricted-item:true"
        val fields = listOf("identifier", "title", "creator", "language", "year", "date")
        return "$SITE/advancedsearch.php?q=${enc(q)}" + fields.joinToString("") { "&fl%5B%5D=$it" } +
            "&sort%5B%5D=${enc("downloads desc")}&rows=$rows&page=$page&output=json"
    }

    /** A search's answer; [words] and [page] say where the next page is. */
    fun parseSearch(bytes: ByteArray, words: String, page: Int = 1, rows: Int = ROWS): CatalogPage {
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
            )
        }
        val next = if (page * rows < found) searchUrl(words, page + 1, rows) else null
        return CatalogPage("Internet Archive", entries, next)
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

    fun searchUrl(words: String, page: Int = 1, limit: Int = LIMIT): String =
        "$SITE/search.json?q=${URLEncoder.encode(words.trim(), "UTF-8")}" +
            "&fields=key,title,author_name,language,first_publish_year,cover_i,ebook_access,ia&has_fulltext=true&limit=$limit&page=$page"

    /**
     * A search's answer. Books anyone may read point at their Internet Archive item, to download; books that are
     * lent are [CatalogEntry.borrowable] and open on archive.org; the rest (for print-disabled readers only, or no
     * copy at all) are left out.
     */
    fun parseSearch(bytes: ByteArray, words: String, page: Int = 1, limit: Int = LIMIT): CatalogPage {
        val root = runCatching { json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as JsonObject }.getOrNull()
            ?: throw CatalogException("Open Library's answer couldn't be read")
        val found = (root["numFound"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val entries = (root["docs"] as? JsonArray).orEmpty().mapNotNull { d ->
            val doc = d as? JsonObject ?: return@mapNotNull null
            val title = str(doc["title"]) ?: return@mapNotNull null
            val ia = list(doc["ia"]).firstOrNull() ?: return@mapNotNull null
            val access = str(doc["ebook_access"])
            if (access != "public" && access != "borrowable") return@mapNotNull null
            val cover = (doc["cover_i"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
            CatalogEntry(
                id = str(doc["key"]) ?: ia,
                title = title,
                authors = Authors.tidy(list(doc["author_name"])),
                language = LanguageCodes.code(list(doc["language"]).firstOrNull()),
                year = (doc["first_publish_year"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull(),
                cover = cover?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" } ?: InternetArchive.coverOf(ia),
                thumbnail = cover?.let { "https://covers.openlibrary.org/b/id/$it-S.jpg" } ?: InternetArchive.coverOf(ia),
                details = if (access == "public") InternetArchive.itemUrl(ia) else null,
                page = InternetArchive.pageOf(ia),
                borrowable = access == "borrowable",
            )
        }
        val next = if (page * limit < found) searchUrl(words, page + 1, limit) else null
        return CatalogPage("Open Library", entries, next)
    }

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
            summary = if (e.authors.isEmpty() && e.summary?.let { '\n' !in it && it.length < 120 } == true) null else e.summary)
    })

    /** Whether [url] is a book's own page in Gutenberg's catalogue (its list entries lead there). */
    fun isBookPage(url: String) = book.matches(url)
}
