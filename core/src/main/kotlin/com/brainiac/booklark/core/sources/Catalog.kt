package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat

/** A file of a book that a catalogue offers to download. */
data class BookFile(
    val url: String,
    /** The type the catalogue gives, if any (`application/epub+zip`...). */
    val type: String?,
    /** What Booklark makes of it: null when the app can't open it (an HTML page, an audiobook...). */
    val format: BookFormat?,
    val size: Long? = null,
    /** The catalogue's own name for this file ("EPUB3 (E-readers incl. Send-to-Kindle)"), if it has one. */
    val label: String? = null,
)

/** A book a catalogue lists, or one of its sections. */
data class CatalogEntry(
    val id: String,
    val title: String,
    val authors: List<String> = emptyList(),
    /** Its language as an ISO 639-1 code where one exists ("en"), else as the catalogue gives it. */
    val language: String? = null,
    val year: Int? = null,
    val summary: String? = null,
    val cover: String? = null,
    val thumbnail: String? = null,
    /** The files that can be downloaded, best first ([BookLinks.best]). */
    val files: List<BookFile> = emptyList(),
    /** Where the rest of it is when a list only names it (Gutenberg's search; an Internet Archive item's files). */
    val details: String? = null,
    /** A section of the catalogue: another page to open ("Authors", "Popular"). */
    val section: String? = null,
    /** Its page on the web, to read more about it or to borrow it. */
    val page: String? = null,
    /** Lent rather than given: borrowed on the library's own site, never downloaded by the app. */
    val borrowable: Boolean = false,
    /** Which catalogue it came from, when a list mixes several (the app's id for it). */
    val source: String? = null,
    /** The subjects a library filed it under ("Fantasy fiction", "Juvenile fiction"). */
    val subjects: List<String> = emptyList(),
    /** How many pages it has, when the catalogue knows (a scan's page count, a printed edition's length). */
    val pages: Int? = null,
    /** Readers' average rating, out of five, and how many rated it. */
    val rating: Double? = null,
    val ratings: Int? = null,
    /** How many have downloaded or shelved it, in the catalogue's own count (not comparable between catalogues). */
    val popularity: Long? = null,
    /** When the catalogue added it, as an ISO date ("2018-01-31"). */
    val added: String? = null,
    /** The kinds of file it is known to have before its [files] are listed (a list that names them). */
    val formats: Set<BookFormat> = emptySet(),
    /** The parts of a [BookFilter] the catalogue itself checked this book against (so they are taken as met). */
    val checked: Set<Facet> = emptySet(),
) {
    val isBook get() = section == null
}

/**
 * Lists from several catalogues made one, as a search of them all gives them: taken in turn (each one's first, then
 * each one's second...), with each book once. Of a book found twice, the first stays, unless it is only lent and the
 * other can be downloaded.
 */
object CatalogMix {
    fun mix(lists: List<List<CatalogEntry>>, have: List<CatalogEntry> = emptyList()): List<CatalogEntry> {
        val out = have.toMutableList()
        val at = HashMap<String, Int>()
        have.forEachIndexed { i, e -> at.putIfAbsent(key(e), i) }
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) for (list in lists) {
            val e = list.getOrNull(i) ?: continue
            val k = key(e)
            val there = at[k]
            if (there == null) { at[k] = out.size; out += e }
            else if (out[there].borrowable && !e.borrowable) out[there] = e
        }
        return out
    }

    /**
     * What makes two entries the same book: the title without its subtitle, and the first author's surname, letters
     * only. A section with no author (a catalogue's "More", "Authors") is only itself.
     */
    fun key(e: CatalogEntry): String {
        val title = plain(e.title.split(':', ';', '=').first().substringBefore(" / ")).removePrefix("the ").removePrefix("a ").removePrefix("an ")
        if (title.isBlank() || (!e.isBook && e.details == null && e.authors.isEmpty())) return "#" + (e.section ?: e.id)
        val author = e.authors.firstOrNull()?.let { plain(Authors.name(it)).split(' ').lastOrNull { w -> w !in suffixes } }.orEmpty()
        return "$title|$author"
    }

    private val suffixes = setOf("jr", "sr", "ii", "iii", "iv")

    private fun plain(s: String) = java.text.Normalizer.normalize(s.replace("&", " and "), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}

/** A page of a catalogue: a list of books or sections, perhaps with more to come. */
data class CatalogPage(
    val title: String?,
    val entries: List<CatalogEntry>,
    /** The address of the next page, if the list goes on. */
    val next: String? = null,
    /** An OpenSearch description to fetch for the search address. */
    val searchDescription: String? = null,
    /** A search address with `{searchTerms}` where the words go. */
    val searchTemplate: String? = null,
)

/** A catalogue's answer that isn't what was asked for (an error page, a sign-in page). */
class CatalogException(message: String) : Exception(message)

/** Authors as libraries catalogue them ("Carroll, Lewis, 1832-1898"), as a reader would write them ("Lewis Carroll"). */
object Authors {
    private val roles = setOf(
        "ill", "ill.", "illus", "illustrator", "author", "joint author", "editor", "ed", "ed.", "tr", "tr.", "trans",
        "translator", "compiler", "comp", "contributor", "writer of introduction", "author of introduction", "creator",
    )

    fun tidy(names: List<String>): List<String> = names.map { name(it) }.filter { it.isNotEmpty() }.distinct()

    private val suffixes = setOf("jr", "sr", "ii", "iii", "iv")

    fun name(s: String): String {
        val parts = s.split(',').map { it.trim() }
            .filter { p -> p.isNotEmpty() && p.none { it.isDigit() } && p.lowercase().trimEnd('.') !in roles }
        if (parts.size < 2) return parts.firstOrNull()?.replace(Regex("\\s+"), " ").orEmpty()
        // "King, Martin Luther, Jr." is Martin Luther King Jr.; "Tenniel, John, Sir" is Sir John Tenniel
        val (after, before) = parts.drop(1).partition { it.lowercase().trimEnd('.') in suffixes }
        return (before.reversed() + parts[0] + after).joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }
}

/** Choosing among a book's files and naming them. */
object BookLinks {
    /** Types a catalogue may give for files, with the format each one is. */
    private val types = mapOf(
        "application/epub+zip" to BookFormat.EPUB,
        "application/kepub+zip" to BookFormat.EPUB,
        "application/pdf" to BookFormat.PDF,
        "application/x-mobipocket-ebook" to BookFormat.MOBI,
        "application/x-mobi8-ebook" to BookFormat.AZW3,
        "application/vnd.amazon.ebook" to BookFormat.AZW3,
        "application/x-fictionbook+xml" to BookFormat.FB2,
        "application/x-fictionbook" to BookFormat.FB2,
        "application/fb2+zip" to BookFormat.FB2,
        "application/vnd.comicbook+zip" to BookFormat.CBZ,
        "application/x-cbz" to BookFormat.CBZ,
        "application/vnd.comicbook-rar" to BookFormat.CBR,
        "application/x-cbr" to BookFormat.CBR,
        "application/x-cb7" to BookFormat.CB7,
        "image/vnd.djvu" to BookFormat.DJVU,
        "image/x-djvu" to BookFormat.DJVU,
        "application/oxps" to BookFormat.XPS,
        "application/vnd.ms-xpsdocument" to BookFormat.XPS,
        "text/plain" to BookFormat.TXT,
        "application/rtf" to BookFormat.RTF,
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to BookFormat.DOCX,
        "application/vnd.oasis.opendocument.text" to BookFormat.ODT,
    )

    /** How good a format is to read here: books laid out for the screen first, then pages, then plain text. */
    private val rank = listOf(
        BookFormat.EPUB, BookFormat.AZW3, BookFormat.MOBI, BookFormat.FB2, BookFormat.PDF, BookFormat.DJVU,
        BookFormat.CBZ, BookFormat.CBR, BookFormat.CB7, BookFormat.CBT, BookFormat.XPS, BookFormat.DOCX,
        BookFormat.ODT, BookFormat.RTF, BookFormat.TXT,
    )

    /**
     * The format of a file from its type, falling back to the name at the end of its address. An HTML page is never
     * taken for a book here: catalogues use it for a book's page on the web, and a site answers a missing file with one.
     */
    fun formatOf(type: String?, url: String): BookFormat? {
        val t = type?.substringBefore(';')?.trim()?.lowercase()
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        if (t != null) {
            types[t]?.let { f ->
                // catalogues give Kindle's newer books (KF8, AZW3) the old Mobipocket type; the name tells them apart
                return if (f == BookFormat.MOBI && fromName(name) == BookFormat.AZW3) BookFormat.AZW3 else f
            }
            if (t == "text/html" || t == "application/xhtml+xml") return null
        }
        return fromName(name)
    }

    private fun fromName(name: String): BookFormat? {
        // Gutenberg names its files by what they are, after a dot: "11.epub3.images", "11.kf8.images"
        val parts = name.lowercase().split('.')
        for (p in parts.drop(1)) {
            when (p) {
                "epub", "epub3", "kepub" -> return BookFormat.EPUB
                "kf8", "azw3" -> return BookFormat.AZW3
                "kindle", "mobi" -> return BookFormat.MOBI
            }
        }
        return BookFormat.fromExtension(name)?.takeIf { it != BookFormat.HTML && it != BookFormat.IMAGE && it != BookFormat.SVG }
    }

    /**
     * The files the app can open, best first: by format, then (within EPUBs) the newer and illustrated kind before
     * the older and plain, as Gutenberg and Standard Ebooks label them.
     */
    fun best(files: List<BookFile>): List<BookFile> = files
        .filter { it.format != null }
        .distinctBy { it.url }
        .sortedWith(compareBy<BookFile> { rank.indexOf(it.format).let { r -> if (r < 0) rank.size else r } }.thenBy { variantRank(it) })

    private fun variantRank(f: BookFile): Int {
        val s = (f.label.orEmpty() + " " + f.url).lowercase()
        // Standard Ebooks' "advanced" EPUB uses CSS most readers don't know yet; its "compatible" one reads anywhere
        return when {
            "kepub" in s -> 4
            "advanced" in s -> 3
            "noimages" in s || "no images" in s -> 2
            "older" in s -> 1
            else -> 0
        }
    }

    /**
     * A file name for a download. The catalogue's title comes first (the importer takes a book's title from its
     * name when the file has none of its own), then the name the server gives, then the end of the address, each
     * ending in the format's extension when the format is known.
     */
    fun fileName(url: String, format: BookFormat?, disposition: String? = null, title: String? = null): String {
        val ext = format?.extensions?.first()
        fun withExt(name: String) = if (ext == null || BookFormat.fromExtension(name) == format) name else "$name.$ext"
        if (!title.isNullOrBlank() && ext != null) return safe("${title.trim()}.$ext")
        fromDisposition(disposition)?.let { return safe(withExt(it)) }
        val path = runCatching { java.net.URI(url).path }.getOrNull() ?: url.substringBefore('?').substringBefore('#')
        return safe(withExt(path.substringAfterLast('/').ifBlank { "book" }))
    }

    /** The name in a Content-Disposition header (RFC 6266), the UTF-8 form preferred. */
    fun fromDisposition(header: String?): String? {
        if (header == null) return null
        Regex("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(header)?.let { m ->
            val charset = m.groupValues[1].ifBlank { "UTF-8" }
            return runCatching { java.net.URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), charset) }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        Regex("filename\\s*=\\s*(\"([^\"]*)\"|([^;]+))", RegexOption.IGNORE_CASE).find(header)?.let { m ->
            return (m.groupValues[2].ifEmpty { m.groupValues[3] }).trim().takeIf { it.isNotBlank() }
        }
        return null
    }

    /** No folders (a title like "AC/DC" keeps both halves), no characters file systems refuse, and a sensible length. */
    private fun safe(name: String): String {
        val n = name.replace(Regex("[\\u0000-\\u001f<>:\"|?*/\\\\]"), "_").trim().trimStart('.')
        if (n.length <= 120) return n.ifBlank { "book" }
        val ext = n.substringAfterLast('.', "").takeIf { it.length in 1..8 }
        return if (ext != null) n.take(119 - ext.length).trimEnd() + "." + ext else n.take(120)
    }
}
