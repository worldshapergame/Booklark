package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.convert.Xml
import com.brainiac.booklark.core.convert.Xml.at
import com.brainiac.booklark.core.convert.Xml.child
import com.brainiac.booklark.core.convert.Xml.kids
import com.brainiac.booklark.core.convert.Xml.name
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.w3c.dom.Element
import java.net.URI
import java.net.URLEncoder

/**
 * Reads OPDS catalogues, the feeds book sites and home servers (Calibre, Kavita, Komga...) offer to reading apps:
 * OPDS 1 (Atom) and OPDS 2 (JSON), and the OpenSearch descriptions that say how to search them.
 */
object Opds {
    private const val ACQUISITION = "http://opds-spec.org/acquisition"
    private const val IMAGE = "http://opds-spec.org/image"
    private const val THUMBNAIL = "http://opds-spec.org/image/thumbnail"

    /** A catalogue page, from its bytes and the address it came from (relative links are resolved against it). */
    fun parse(bytes: ByteArray, base: String): CatalogPage {
        val text = String(bytes, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (text.startsWith("{")) return parseJson(text, base)
        val root = runCatching { Xml.parse(bytes).documentElement }.getOrNull()
            ?: throw CatalogException(if (text.startsWith("<!") || text.startsWith("<html", true)) "This address gives a web page, not a catalogue" else "This catalogue page couldn't be read")
        return when (root.name) {
            "feed" -> parseFeed(root, base)
            "entry" -> CatalogPage(null, listOfNotNull(entry(root, base)))
            else -> throw CatalogException("This address gives a web page, not a catalogue")
        }
    }

    /** The search address an OpenSearch description gives, with `{searchTerms}` where the words go. */
    fun searchTemplate(bytes: ByteArray, base: String): String? {
        val root = runCatching { Xml.parse(bytes).documentElement }.getOrNull() ?: return null
        val urls = root.kids.filter { it.name == "Url" }.mapNotNull { u -> u.at("template")?.let { (u.at("type") ?: "") to it } }
            .filter { "{searchTerms}" in it.second }
        val pick = urls.firstOrNull { "opds-catalog" in it.first } ?: urls.firstOrNull { "atom+xml" in it.first }
            ?: urls.firstOrNull { "opds+json" in it.first } ?: return null
        // optional parameters ({startPage?}) are left out, the required ones the app doesn't choose are given
        // OpenSearch's usual values; the address is made absolute
        val filled = pick.second.replace(Regex("\\{[^}]+\\?}"), "").replace(Regex("\\{([^}]+)}")) { m ->
            when (m.groupValues[1].substringAfter(':')) {
                "searchTerms" -> m.value
                "count" -> "30"
                "startPage", "startIndex" -> "1"
                "language" -> "*"
                "inputEncoding", "outputEncoding" -> "UTF-8"
                else -> ""
            }
        }
        return resolve(base, filled)
    }

    /** [template] with the words of [query] in place of `{searchTerms}`. */
    fun searchUrl(template: String, query: String): String =
        template.replace("{searchTerms}", URLEncoder.encode(query.trim(), "UTF-8"))

    /**
     * When a page holds a single book in several editions (Gutenberg gives each book's page as one entry with
     * pictures and one without), that book, with the files of all of them; otherwise null.
     */
    fun singleBook(page: CatalogPage): CatalogEntry? {
        val books = page.entries
        if (books.isEmpty() || books.any { !it.isBook || it.files.isEmpty() && !it.borrowable }) return null
        val key = books.first().title.lowercase().filter { it.isLetterOrDigit() }
        if (books.any { it.title.lowercase().filter { c -> c.isLetterOrDigit() } != key }) return null
        val first = books.first()
        return first.copy(
            files = BookLinks.best(books.flatMap { it.files }),
            authors = books.firstNotNullOfOrNull { it.authors.ifEmpty { null } } ?: emptyList(),
            language = books.firstNotNullOfOrNull { it.language },
            year = books.firstNotNullOfOrNull { it.year },
            summary = books.firstNotNullOfOrNull { it.summary },
            cover = books.firstNotNullOfOrNull { it.cover },
            thumbnail = books.firstNotNullOfOrNull { it.thumbnail },
            page = books.firstNotNullOfOrNull { it.page },
            borrowable = books.all { it.borrowable },
            subjects = books.flatMap { it.subjects }.distinct(),
            pages = books.firstNotNullOfOrNull { it.pages },
        )
    }

    // --- OPDS 1 (Atom) ---

    private fun parseFeed(feed: Element, base: String): CatalogPage {
        var next: String? = null
        var description: String? = null
        var template: String? = null
        for (l in feed.kids.filter { it.name == "link" }) {
            val href = l.at("href") ?: continue
            val type = l.at("type").orEmpty()
            when (l.at("rel")) {
                "next" -> next = resolve(base, href)
                "search" -> when {
                    "opensearchdescription" in type -> description = resolve(base, href)
                    "{searchTerms}" in href -> template = resolve(base, href)
                }
            }
        }
        val entries = feed.kids.filter { it.name == "entry" }.mapNotNull { entry(it, base) }
        return CatalogPage(text(feed.child("title")), entries, next, description, template)
    }

    private fun entry(e: Element, base: String): CatalogEntry? {
        val title = text(e.child("title")) ?: return null
        val files = ArrayList<BookFile>()
        var borrowable = false
        var cover: String? = null
        var thumbnail: String? = null
        var section: String? = null
        var page: String? = null
        for (l in e.kids.filter { it.name == "link" }) {
            val href = l.at("href")?.takeIf { !it.startsWith("data:") } ?: continue
            val rel = l.at("rel").orEmpty()
            val type = l.at("type")
            val url = resolve(base, href) ?: continue
            when {
                rel == "$ACQUISITION/borrow" -> { borrowable = true; page = page ?: url }
                rel == "$ACQUISITION/buy" || rel == "$ACQUISITION/subscribe" || rel == "$ACQUISITION/sample" || rel == "preview" -> {}
                rel.startsWith(ACQUISITION) || rel == "enclosure" ->
                    files += BookFile(url, type, BookLinks.formatOf(type, url), l.at("length")?.toLongOrNull()?.takeIf { it > 0 }, l.at("title"))
                rel == IMAGE || rel == "x-stanza-cover-image" -> cover = url
                rel == THUMBNAIL || rel == "x-stanza-cover-image-thumbnail" -> thumbnail = url
                rel == "alternate" && (type == "text/html" || type == "application/xhtml+xml") -> page = page ?: url
                isCatalog(type) && rel != "related" && rel != "self" && rel != "start" && rel != "up" -> section = section ?: url
            }
        }
        // Standard Ebooks gives its covers as Media RSS thumbnails
        e.kids.firstOrNull { it.name == "thumbnail" }?.at("url")?.let { thumbnail = thumbnail ?: resolve(base, it) }
        val found = BookLinks.best(files)
        val isBook = found.isNotEmpty() || borrowable || files.isNotEmpty()
        return CatalogEntry(
            id = text(e.child("id")) ?: section ?: title,
            title = title,
            authors = Authors.tidy(e.kids.filter { it.name == "author" }.mapNotNull { text(it.child("name")) }),
            language = LanguageCodes.code(e.kids.firstOrNull { it.name == "language" }?.textContent),
            year = e.kids.firstOrNull { it.name == "issued" }?.textContent?.let(::year),
            summary = text(e.child("summary")) ?: content(e.child("content")),
            cover = cover ?: thumbnail,
            thumbnail = thumbnail ?: cover,
            files = found,
            section = if (isBook) null else section,
            page = page,
            borrowable = borrowable && found.isEmpty(),
            subjects = categories(e),
            pages = e.kids.firstOrNull { it.name == "extent" }?.textContent?.let(::pagesIn),
        ).takeIf { isBook || section != null }
    }

    /**
     * An entry's subjects: its categories, but not library shelf marks (LCC's "PR") or what kind of thing it is
     * ("Text"), which say nothing of what it is about.
     */
    private fun categories(e: Element): List<String> = e.kids.filter { it.name == "category" }.mapNotNull { c ->
        val scheme = c.at("scheme").orEmpty()
        if ("LCC" in scheme || "DCMIType" in scheme) return@mapNotNull null
        (c.at("label")?.takeIf { it.isNotBlank() } ?: c.at("term"))?.trim()?.takeIf { it.isNotEmpty() }
    }.distinct()

    /** The pages in an extent ("245 pages", "xii, 245 p."): the largest number before "p", if any. */
    internal fun pagesIn(extent: String): Int? =
        Regex("(\\d+)\\s*(?:p\\b|p\\.|pages?|pp)", RegexOption.IGNORE_CASE).findAll(extent).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()

    private fun isCatalog(type: String?) = type != null && ("application/atom+xml" in type || "opds" in type)

    /** An entry's content as plain text: Gutenberg puts the author there in its lists, and a description elsewhere. */
    private fun content(c: Element?): String? {
        c ?: return null
        val raw = when (c.at("type")) {
            "xhtml" -> c.kids.joinToString("\n") { k -> blocks(k) }
            "html" -> c.textContent.replace(Regex("(?i)<(br|/p|/div|/li)[^>]*>"), "\n").replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
            else -> c.textContent
        }
        return raw.lines().map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n").ifBlank { null }
    }

    /** The text of an XHTML element, a line per paragraph. */
    private fun blocks(e: Element): String {
        val kids = e.kids
        return if (kids.any { it.name in setOf("p", "div", "li") }) kids.joinToString("\n") { blocks(it) } else e.textContent.replace(Regex("\\s+"), " ").trim()
    }

    private fun text(e: Element?): String? = e?.textContent?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

    // --- OPDS 2 (JSON) ---

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parseJson(text: String, base: String): CatalogPage {
        val root = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw CatalogException("This catalogue page couldn't be read")
        var next: String? = null
        var template: String? = null
        for (l in links(root["links"])) {
            val href = str(l["href"]) ?: continue
            val rels = rels(l)
            if ("next" in rels) next = resolve(base, href)
            if ("search" in rels) template = resolve(base, opds2Template(href))
        }
        val entries = ArrayList<CatalogEntry>()
        fun collect(o: JsonObject) {
            for (n in links(o["navigation"])) {
                val href = str(n["href"]) ?: continue
                val url = resolve(base, href) ?: continue
                entries += CatalogEntry(id = url, title = str(n["title"]) ?: continue, section = url)
            }
            for (p in (o["publications"] as? JsonArray).orEmpty()) publication(p as? JsonObject ?: continue, base)?.let { entries += it }
        }
        collect(root)
        for (g in (root["groups"] as? JsonArray).orEmpty()) (g as? JsonObject)?.let { collect(it) }
        val title = str((root["metadata"] as? JsonObject)?.get("title"))
        return CatalogPage(title, entries, next, null, template)
    }

    private fun publication(p: JsonObject, base: String): CatalogEntry? {
        val m = p["metadata"] as? JsonObject ?: return null
        val title = str(m["title"]) ?: return null
        val files = ArrayList<BookFile>()
        var borrowable = false
        var page: String? = null
        for (l in links(p["links"])) {
            val href = str(l["href"]) ?: continue
            val url = resolve(base, href) ?: continue
            val type = str(l["type"])
            val rels = rels(l)
            when {
                rels.any { it == "$ACQUISITION/borrow" } -> { borrowable = true; page = page ?: url }
                rels.any { it == "$ACQUISITION/buy" || it == "$ACQUISITION/subscribe" || it == "$ACQUISITION/sample" || it == "preview" } -> {}
                rels.any { it.startsWith(ACQUISITION) } -> files += BookFile(url, type, BookLinks.formatOf(type, url), null, str(l["title"]))
                "alternate" in rels && type?.contains("html") == true -> page = page ?: url
            }
        }
        val images = links(p["images"]).mapNotNull { i -> str(i["href"])?.let { resolve(base, it) }?.let { it to (i["width"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() } }
        val found = BookLinks.best(files)
        val language = when (val l = m["language"]) { is JsonArray -> str(l.firstOrNull()); else -> str(l) }
        return CatalogEntry(
            id = str(m["identifier"]) ?: found.firstOrNull()?.url ?: title,
            title = title,
            authors = Authors.tidy(contributors(m["author"])),
            language = LanguageCodes.code(language),
            year = str(m["published"])?.let(::year),
            summary = str(m["description"])?.replace(Regex("<[^>]+>"), " ")?.replace(Regex("\\s+"), " ")?.trim(),
            cover = images.maxByOrNull { it.second ?: 0 }?.first,
            thumbnail = images.minByOrNull { it.second ?: Int.MAX_VALUE }?.first,
            files = found,
            page = page,
            borrowable = borrowable && found.isEmpty(),
            subjects = subjects(m["subject"]),
            pages = (m["numberOfPages"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it > 0 },
        ).takeIf { found.isNotEmpty() || borrowable || files.isNotEmpty() }
    }

    /** OPDS 2's search link is a URI template ("…/search{?query}"); the rest of the app speaks OpenSearch. */
    private fun opds2Template(href: String): String = when {
        "{searchTerms}" in href -> href
        "{?query}" in href -> href.replace("{?query}", "?query={searchTerms}")
        "{&query}" in href -> href.replace("{&query}", "&query={searchTerms}")
        else -> href
    }

    /** OPDS 2's subjects: names, or objects with a name. */
    private fun subjects(e: JsonElement?): List<String> = when (e) {
        null -> emptyList()
        is JsonArray -> e.flatMap { subjects(it) }
        is JsonObject -> listOfNotNull(str(e["name"]))
        else -> listOfNotNull(str(e))
    }

    private fun contributors(e: JsonElement?): List<String> = when (e) {
        null -> emptyList()
        is JsonArray -> e.flatMap { contributors(it) }
        is JsonObject -> listOfNotNull(str(e["name"]))
        else -> listOfNotNull(str(e))
    }

    private fun links(e: JsonElement?): List<JsonObject> = (e as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun rels(l: JsonObject): List<String> = when (val r = l["rel"]) {
        is JsonArray -> r.mapNotNull { str(it) }
        null -> emptyList()
        else -> listOfNotNull(str(r))
    }

    private fun str(e: JsonElement?): String? = when (e) {
        is JsonPrimitive -> e.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        // a title given in several languages ({"en": "...", "fr": "..."}): the first
        is JsonObject -> e.values.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
        else -> null
    }

    // --- shared ---

    internal fun year(s: String): Int? = Regex("^\\s*(-?\\d{3,4})").find(s)?.groupValues?.get(1)?.toIntOrNull()

    /** [href] made absolute against [base]; null for addresses that aren't web addresses (javascript:, data:...). */
    internal fun resolve(base: String, href: String): String? {
        // a search template's braces ({searchTerms}) aren't allowed in a URI: they are kept aside while resolving
        val h = href.trim().replace(" ", "%20").replace("{", "%7B").replace("}", "%7D")
        val r = runCatching { URI(base).resolve(h) }.getOrNull() ?: return null
        return r.toString().replace("%7B", "{").replace("%7D", "}").takeIf { r.scheme == "http" || r.scheme == "https" }
    }
}
