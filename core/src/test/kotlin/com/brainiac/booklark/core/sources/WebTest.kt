package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WebTest {
    private val fixtures = File(System.getProperty("fixtures"), "sources")

    @Test fun theAddressBarOpensAddressesOverHttpsAndSearchesWords() {
        assertEquals("https://standardebooks.org/", WebAddress.of("standardebooks.org"))
        assertEquals("https://www.gutenberg.org/ebooks/1342", WebAddress.of("  www.gutenberg.org/ebooks/1342 "))
        assertEquals("https://archive.org/details/x?q=a%20b#p", WebAddress.of("http://archive.org/details/x?q=a%20b#p"))
        assertEquals("https://example.com:8443/opds", WebAddress.of("example.com:8443/opds"))
        assertEquals("https://example.com/", WebAddress.of("HTTP://Example.COM:80"))
        assertEquals(WebAddress.SEARCH + "pride+and+prejudice+epub", WebAddress.of("pride and prejudice epub"))
        assertEquals(WebAddress.SEARCH + "gutenberg", WebAddress.of("gutenberg"))
        // other kinds of address are never opened from the bar
        assertEquals(WebAddress.SEARCH + "javascript%3Aalert%281%29", WebAddress.of("javascript:alert(1)"))
        assertEquals(WebAddress.SEARCH + "file%3A%2F%2F%2Fsdcard%2Fa.epub", WebAddress.of("file:///sdcard/a.epub"))
        assertNull(WebAddress.of("   "))
    }

    @Test fun pagesAreAskedForOverHttpsOnly() {
        assertEquals("https://www.gutenberg.org/files/11/11-0.txt", WebAddress.secure("http://www.gutenberg.org/files/11/11-0.txt"))
        assertEquals("https://site.test/a%20b.epub", WebAddress.secure("https://site.test/a%20b.epub"))
        assertEquals("https://elsewhere.net/login", WebAddress.secure("https://archive.org@elsewhere.net/login"))
        assertNull(WebAddress.secure("ftp://site.test/a.epub"))
        assertNull(WebAddress.secure("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(WebAddress.secure("not an address"))
    }

    @Test fun linksStayOverHttpsOrLeaveOnlyWhenAsked() {
        assertEquals(WebRoute.Stay, WebRoute.of("https://standardebooks.org/ebooks"))
        assertEquals(WebRoute.Secure("https://www.gutenberg.org/ebooks/11"), WebRoute.of("http://www.gutenberg.org/ebooks/11"))
        assertEquals(WebRoute.Outside("mailto:help@site.test"), WebRoute.of("mailto:help@site.test"))
        assertEquals(WebRoute.Outside("intent://scan/#Intent;scheme=zxing;end"), WebRoute.of("intent://scan/#Intent;scheme=zxing;end"))
        assertEquals(WebRoute.Refuse, WebRoute.of("file:///data/data/com.brainiac.booklark/databases/library.db"))
        assertEquals(WebRoute.Refuse, WebRoute.of("content://com.brainiac.booklark.files/x"))
        assertEquals(WebRoute.Stay, WebRoute.of("about:blank"))
    }

    @Test fun archivePagesNameTheirItem() {
        assertEquals("alicesadventures00carr", ArchiveLoans.itemOf("https://archive.org/details/alicesadventures00carr"))
        assertEquals("annotatedalice00carr", ArchiveLoans.itemOf("https://archive.org/details/annotatedalice00carr/page/n5/mode/2up"))
        assertEquals("annotatedalice00carr", ArchiveLoans.itemOf("https://www.archive.org/details/annotatedalice00carr?q=rabbit#top"))
        assertEquals("a b", ArchiveLoans.itemOf("https://archive.org/details/a%20b"))
        assertNull(ArchiveLoans.itemOf("https://archive.org/details/@reader"))
        assertNull(ArchiveLoans.itemOf("https://archive.org/search?query=alice"))
        assertNull(ArchiveLoans.itemOf("https://archive.org.evil.test/details/x"))
        assertNull(ArchiveLoans.itemOf("http://archive.org/details/x"))
        assertNull(ArchiveLoans.itemOf(null))
        assertEquals("https://archive.org/details/annotatedalice00carr/mode/1up", ArchiveLoans.readerOf("annotatedalice00carr"))
        assertEquals(14 * 24 * ArchiveLoans.HOUR, ArchiveLoans.FORTNIGHT)
    }

    @Test fun aDownloadIsABookByItsTypeNameOrAddress() {
        assertEquals(WebFile.Book("pg1342-images-3.epub", BookFormat.EPUB),
            WebFile.of("https://www.gutenberg.org/cache/epub/1342/pg1342-images-3.epub", null, "application/epub+zip"))
        // the name the site sends counts over the address
        assertEquals(WebFile.Book("Pride and Prejudice.azw3", BookFormat.AZW3),
            WebFile.of("https://books.test/get?id=5", "attachment; filename=\"Pride and Prejudice.azw3\"", "application/octet-stream"))
        assertEquals(WebFile.Book("Mansfield Park.epub", BookFormat.EPUB),
            WebFile.of("https://books.test/get?id=6", "attachment; filename*=UTF-8''Mansfield%20Park.epub", null))
        // a type that says what it is gets its extension
        assertEquals(WebFile.Book("download.pdf", BookFormat.PDF), WebFile.of("https://books.test/download", null, "application/pdf"))
        assertEquals(WebFile.Book("Little Nemo.cbz", BookFormat.CBZ), WebFile.of("https://comics.test/Little%20Nemo.cbz", null, "application/zip"))
        assertEquals(WebFile.Other("setup.apk"), WebFile.of("https://apps.test/setup.apk", null, "application/vnd.android.package-archive"))
        assertEquals(WebFile.Other("page.epub"), WebFile.of("https://books.test/page.epub", null, "text/html"))
        assertEquals(WebFile.Other("photo.jpg"), WebFile.of("https://books.test/photo.jpg", null, "image/jpeg"))
        assertEquals(WebFile.InPage("book.epub"), WebFile.of("blob:https://books.test/5f2c", "attachment; filename=book.epub", "application/epub+zip"))
        assertEquals(WebFile.InPage("download"), WebFile.of("data:application/pdf;base64,JVBERi0=", null, "application/pdf"))
    }

    @Test fun onlyTextsCanBeLoans() {
        val book = File(fixtures, "archive-item.json").readBytes()
        assertEquals("alicesadventures00carr", assertNotNull(InternetArchive.parseLoanable(book)).id)
        val collection = """{"metadata":{"identifier":"inlibrary","mediatype":"collection","title":"Books to Borrow"},"files":[]}"""
        assertNull(InternetArchive.parseLoanable(collection.toByteArray()))
        val film = """{"metadata":{"identifier":"a_film","mediatype":"movies","title":"A film"},"files":[]}"""
        assertNull(InternetArchive.parseLoanable(film.toByteArray()))
        assertNull(InternetArchive.parseLoanable("{}".toByteArray()))
    }
}
