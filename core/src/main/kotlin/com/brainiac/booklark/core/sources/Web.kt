package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** What the browser's address bar leads to. */
object WebAddress {
    const val SEARCH = "https://duckduckgo.com/?q="

    /**
     * The page for what was typed: an address (over https, whatever it said), or a search for words. Null for
     * nothing typed. Other kinds of address (file:, javascript:, content:) are searched for as words, never opened.
     */
    fun of(typed: String): String? {
        val t = typed.trim()
        if (t.isEmpty()) return null
        if (t.any { it.isWhitespace() }) return search(t)
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(t)?.groupValues?.get(1)?.lowercase()
        val address = when {
            scheme == "https" || scheme == "http" -> secure(t)
            scheme != null && !t.startsWith("$scheme://") && t.substringAfter(':').takeWhile { it.isDigit() }.isNotEmpty() -> secure("https://$t") // host:port
            scheme != null -> null
            '.' in t -> secure("https://$t")
            else -> null
        }
        return address ?: search(t)
    }

    fun search(words: String) = SEARCH + URLEncoder.encode(words.trim(), "UTF-8")

    /**
     * An http or https address as https (the app never sends anything in the clear), or null for anything else. A
     * user name in the address ("site.com@elsewhere.net", a phishing trick) is dropped.
     */
    fun secure(url: String): String? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = u.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val port = if (u.port == -1 || u.port == 80 || u.port == 443) "" else ":${u.port}"
        val path = u.rawPath?.ifEmpty { "/" } ?: "/"
        return "https://$host$port$path" + (u.rawQuery?.let { "?$it" } ?: "") + (u.rawFragment?.let { "#$it" } ?: "")
    }
}

/** Where a link the browser is asked to follow goes. */
sealed interface WebRoute {
    /** The page goes there itself. */
    data object Stay : WebRoute
    /** Asked for in the clear: the same address over https instead. */
    data class Secure(val url: String) : WebRoute
    /** Another app's kind of link (mail, phone, a store, an app's own scheme): handed over only if the reader agrees. */
    data class Outside(val url: String) : WebRoute
    /** Files on the phone and app content: never opened from a web page. */
    data object Refuse : WebRoute

    companion object {
        fun of(url: String): WebRoute = when (url.substringBefore(':').lowercase()) {
            "https", "about", "data", "blob", "javascript" -> Stay
            "http" -> WebAddress.secure(url)?.let(::Secure) ?: Refuse
            "file", "content", "chrome", "view-source" -> Refuse
            else -> if (':' in url) Outside(url) else Stay
        }
    }
}

/** Books borrowed from the Internet Archive: read on archive.org's own pages, never kept by Booklark. */
object ArchiveLoans {
    /** The Archive's two kinds of loan: browsing for an hour, or two weeks. */
    const val HOUR = 3_600_000L
    const val FORTNIGHT = 14 * 24 * HOUR

    private val details = Regex("^https://(?:www\\.)?archive\\.org/details/([^/?#]+)", RegexOption.IGNORE_CASE)

    /** The item an archive.org page is about (its details page, or its reader at some page), or null. */
    fun itemOf(url: String?): String? {
        val m = url?.let { details.find(it) } ?: return null
        val id = runCatching { URLDecoder.decode(m.groupValues[1].replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
        // a person's page is "@name"; the others are items (collections among them, told apart by the item itself)
        return id.takeIf { it.isNotBlank() && !it.startsWith("@") }
    }

    /** Where an item is read: its page, with the Archive's reader one page at a time. */
    fun readerOf(id: String) = InternetArchive.pageOf(id) + "/mode/1up"
}

/** A file a web page offers for download, and whether it is a book Booklark opens. */
sealed interface WebFile {
    val name: String

    data class Book(override val name: String, val format: BookFormat) : WebFile
    /** Not a kind of book Booklark reads. */
    data class Other(override val name: String) : WebFile
    /** Made inside the page (blob: and data: addresses): there is nothing to fetch again outside it. */
    data class InPage(override val name: String) : WebFile

    companion object {
        /** What a download is, from its address, the name the site sends with it and its type. */
        fun of(url: String, disposition: String?, type: String?): WebFile {
            val scheme = url.substringBefore(':').lowercase()
            val path = runCatching { URI(url).path }.getOrNull()?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            val given = BookLinks.fromDisposition(disposition) ?: path ?: "download"
            if (scheme == "blob" || scheme == "data") return InPage(given)
            val format = BookLinks.formatOf(type, given)
            return if (format == null) Other(given) else Book(BookLinks.fileName(url, format, disposition), format)
        }
    }
}
