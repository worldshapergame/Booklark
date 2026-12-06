package com.worldshaper.bookworm.core.meta

/** What the app learns about a book from inside the file. Any field may be missing. */
data class BookMeta(
    val title: String? = null,
    val author: String? = null,
    val language: String? = null,
    val series: String? = null,
    val seriesIndex: Float? = null,
    /** Path of the cover image inside the container (EPUB), if it names one. */
    val coverPath: String? = null,
)

/** Reads an EPUB's package document (OPF) for title, authors, language, series and cover. */
object EpubMeta {
    /** The OPF path named by META-INF/container.xml. */
    fun opfPath(containerXml: String): String? =
        Regex("""<rootfile\b[^>]*\bfull-path\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(containerXml)?.groupValues?.get(1)

    /** Parses the OPF found at [opfPath]; the cover path comes back relative to the EPUB's root. */
    fun parse(opf: String, opfPath: String): BookMeta {
        val base = opfPath.substringBeforeLast('/', "")
        fun first(tag: String) = Regex("""<(?:dc:)?$tag\b[^>]*>(.*?)</(?:dc:)?$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(opf)?.groupValues?.get(1)?.let(::xmlText)?.takeIf { it.isNotBlank() }
        val creators = Regex("""<dc:creator\b([^>]*)>(.*?)</dc:creator>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(opf).map { it.groupValues[1] to xmlText(it.groupValues[2]) }.filter { it.second.isNotBlank() }.toList()
        // authors first: those marked as such (EPUB 2 opf:role="aut"), or all of them when none are marked
        val authors = creators.filter { Regex("""role\s*=\s*["']aut["']""").containsMatchIn(it.first) }.ifEmpty { creators }.map { it.second }
        val metas = Regex("""<meta\b([^>]*?)/?>(?:(.*?)</meta>)?""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(opf).toList()
        fun attr(attrs: String, name: String) = Regex("""\b$name\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)
        var series: String? = null
        var seriesIndex: Float? = null
        var coverId: String? = null
        for (m in metas) {
            val a = m.groupValues[1]
            when (attr(a, "name")?.lowercase()) {
                "calibre:series" -> series = attr(a, "content")?.let(::xmlText)
                "calibre:series_index" -> seriesIndex = attr(a, "content")?.toFloatOrNull()
                "cover" -> coverId = attr(a, "content")
            }
            if (attr(a, "property") == "belongs-to-collection" && series == null) series = xmlText(m.groupValues[2])
            if (attr(a, "property") == "group-position" && seriesIndex == null) seriesIndex = m.groupValues[2].trim().toFloatOrNull()
        }
        val items = Regex("""<item\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(opf).map { it.groupValues[1] }.toList()
        val coverHref = items.firstOrNull { attr(it, "properties")?.split(' ')?.contains("cover-image") == true }?.let { attr(it, "href") }
            ?: coverId?.let { id -> items.firstOrNull { attr(it, "id") == id }?.let { attr(it, "href") } }
            ?: items.firstOrNull { (attr(it, "id") ?: "").contains("cover", true) && (attr(it, "media-type") ?: "").startsWith("image/") }?.let { attr(it, "href") }
        return BookMeta(
            title = first("title"),
            author = authors.takeIf { it.isNotEmpty() }?.joinToString(", "),
            language = first("language")?.lowercase(),
            series = series?.takeIf { it.isNotBlank() },
            seriesIndex = seriesIndex,
            coverPath = coverHref?.let { resolve(base, java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8")) },
        )
    }

    private fun resolve(base: String, href: String): String {
        val parts = ArrayList<String>()
        for (p in (if (base.isEmpty()) href else "$base/$href").split('/')) {
            when (p) { "", "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); else -> parts.add(p) }
        }
        return parts.joinToString("/")
    }

    fun xmlText(s: String): String = s.replace(Regex("<[^>]+>"), "")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { String(Character.toChars(it.groupValues[1].toInt())) }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { String(Character.toChars(it.groupValues[1].toInt(16))) }
        .replace("&amp;", "&").replace(Regex("\\s+"), " ").trim()
}

/** Picks a sensible title and author from the file's metadata and its name. */
object TitleGuess {
    private val junkTitle = Regex(
        """^(untitled|unknown|title|document|book|microsoft word\s*-.*|.*\.(docx?|pdf|indd|qxd|tex|dvi|rtf|odt)|\d+|[a-f0-9-]{16,})$""",
        RegexOption.IGNORE_CASE,
    )
    // tags download sites and scanners add to file names
    private val nameJunk = Regex("""\s*([\(\[](z-?lib(rary)?\.org|z-library|libgen(\.\w+)?|annas?-archive|pdfdrive|ebook|retail|scan(ned)?|ocr|epub|pdf|mobi|v\d+)[\)\]])""", RegexOption.IGNORE_CASE)

    fun isJunk(title: String?): Boolean = title == null || title.isBlank() || title.length < 2 || junkTitle.matches(title.trim())

    /** A readable title from a file name: no extension, no download-site tags, underscores as spaces. */
    fun fromFileName(name: String): String {
        var s = name.substringBeforeLast('.').let { if (it.isEmpty()) name else it }
        s = nameJunk.replace(s, "")
        s = s.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        return s.ifEmpty { name }
    }

    /** "Author - Title" (the usual download name) split in two, or null when the name is not shaped like that. */
    fun splitAuthorTitle(cleanName: String): Pair<String, String>? {
        val m = Regex("""^(.{2,60}?)\s+[-–—]\s+(.{2,})$""").matchEntire(cleanName) ?: return null
        val (a, t) = m.destructured
        // an author is a few capitalised words, maybe with initials or "&"/"and"
        return if (Regex("""^([\p{Lu}][\p{L}.'’-]*\s*,?\s*(&|and)?\s*){1,6}$""").matches(a.trim())) a.trim() to t.trim() else null
    }

    fun choose(meta: BookMeta, fileName: String): Pair<String, String?> {
        val clean = fromFileName(fileName)
        val split = splitAuthorTitle(clean)
        val title = meta.title?.takeUnless(::isJunk) ?: split?.second ?: clean
        val author = meta.author?.takeUnless { it.isBlank() || it.equals("unknown", true) } ?: split?.first
        return title to author
    }
}
