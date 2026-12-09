package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat
import java.io.File
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The catalogues' answers, read from trimmed copies of real ones (Open Library's and OPDS 2's follow their documents). */
class SourcesTest {
    private val fixtures = File(System.getProperty("fixtures"), "sources")
    private fun bytes(name: String) = File(fixtures, name).readBytes()

    @Test fun gutenbergSearchGivesSectionsAndBooksWithCovers() {
        val page = Gutenberg.tidy(Opds.parse(bytes("gutenberg-search.xml"), "https://www.gutenberg.org/ebooks/search.opds/?query=alice"))
        assertEquals("Books: alice", page.title)
        assertEquals("https://www.gutenberg.org/ebooks/search.opds/?query=alice&start_index=26", page.next)
        assertEquals("https://www.gutenberg.org/catalog/osd-books.xml", page.searchDescription)
        assertEquals(listOf("Authors", "Subjects", "Alice's Adventures in Wonderland", "The Enchanted April", "Through the Looking-Glass", "Anthem"), page.entries.map { it.title })
        // every entry leads to another page: none is a book with files yet
        assertTrue(page.entries.none { it.isBook })
        val authors = page.entries[0]
        assertEquals("https://www.gutenberg.org/ebooks/authors/search.opds/?query=alice", authors.section)
        assertNull(authors.thumbnail, "a data: picture isn't kept")
        assertEquals("148 author names match your search.", authors.summary)
        assertFalse(Gutenberg.isBookPage(authors.section!!))
        val alice = page.entries[2]
        assertEquals("https://www.gutenberg.org/ebooks/11.opds", alice.section)
        assertTrue(Gutenberg.isBookPage(alice.section!!))
        assertEquals("https://www.gutenberg.org/cache/epub/11/pg11.cover.small.jpg", alice.thumbnail)
        assertEquals("https://www.gutenberg.org/cache/epub/11/pg11.cover.medium.jpg", alice.cover)
        assertEquals(listOf("Lewis Carroll"), alice.authors)
        assertNull(alice.summary)
    }

    @Test fun gutenbergBookPageIsOneBookWithEveryFile() {
        val page = Opds.parse(bytes("gutenberg-book.xml"), "https://www.gutenberg.org/ebooks/11.opds")
        assertEquals(2, page.entries.size)
        val book = assertNotNull(Opds.singleBook(page))
        assertEquals("Alice's Adventures in Wonderland", book.title)
        assertEquals(listOf("Lewis Carroll"), book.authors)
        assertEquals("en", book.language)
        assertEquals("https://www.gutenberg.org/cache/epub/11/pg11.cover.medium.jpg", book.cover)
        assertEquals("https://www.gutenberg.org/cache/epub/11/pg11.cover.small.jpg", book.thumbnail)
        assertTrue(book.summary!!.contains("White Rabbit"))
        // EPUBs first, the illustrated before the plain; then Kindle's newer files before its older ones
        assertEquals(
            listOf(
                "https://www.gutenberg.org/ebooks/11.epub3.images",
                "https://www.gutenberg.org/ebooks/11.epub.images",
                "https://www.gutenberg.org/ebooks/11.epub.noimages",
                "https://www.gutenberg.org/ebooks/11.kf8.images",
                "https://www.gutenberg.org/ebooks/11.kindle.images",
                "https://www.gutenberg.org/ebooks/11.kindle.noimages",
            ),
            book.files.map { it.url },
        )
        assertEquals(listOf(BookFormat.EPUB, BookFormat.EPUB, BookFormat.EPUB, BookFormat.AZW3, BookFormat.MOBI, BookFormat.MOBI), book.files.map { it.format })
        assertEquals(189249L, book.files[0].size)
        assertEquals("EPUB3 (E-readers incl. Send-to-Kindle)", book.files[0].label)
        // related lists (by the author, on the subject) don't make a book a section
        assertTrue(book.isBook)
    }

    @Test fun singleBookOnlyForOneTitle() {
        val page = Opds.parse(bytes("standardebooks-new.xml"), "https://standardebooks.org/feeds/atom/new-releases")
        assertNull(Opds.singleBook(page))
        val sections = Opds.parse(bytes("gutenberg-search.xml"), Gutenberg.START)
        assertNull(Opds.singleBook(sections))
    }

    @Test fun standardEbooksFeed() {
        val page = Opds.parse(bytes("standardebooks-new.xml"), "https://standardebooks.org/feeds/atom/new-releases")
        assertEquals("Standard Ebooks - Newest Ebooks", page.title)
        assertEquals("https://standardebooks.org/opensearch", page.searchDescription)
        assertEquals(listOf("When We Were Very Young", "The Italian"), page.entries.map { it.title })
        val milne = page.entries[0]
        assertEquals(listOf("A. A. Milne"), milne.authors)
        assertEquals("A collection of children’s poems dedicated to and prominently featuring the author’s son.", milne.summary)
        assertEquals("https://standardebooks.org/ebooks/a-a-milne/when-we-were-very-young/downloads/cover-thumbnail.jpg", milne.thumbnail)
        assertEquals("https://standardebooks.org/ebooks/a-a-milne/when-we-were-very-young", milne.page)
        // the recommended EPUB first, the advanced next, Kobo's kepub last of the EPUBs; then the AZW3; the XHTML page left out
        val names = milne.files.map { it.url.substringAfterLast('/').substringBefore('?') }
        assertEquals(
            listOf("a-a-milne_when-we-were-very-young.epub", "a-a-milne_when-we-were-very-young_advanced.epub", "a-a-milne_when-we-were-very-young.kepub.epub", "a-a-milne_when-we-were-very-young.azw3"),
            names,
        )
        assertEquals(BookFormat.AZW3, milne.files.last().format, "an .azw3 file sent as Mobipocket")
        assertEquals(322111L, milne.files[0].size)
    }

    @Test fun openSearchTemplate() {
        val template = assertNotNull(Opds.searchTemplate(bytes("standardebooks-opensearch.xml"), "https://standardebooks.org/opensearch"))
        // the OPDS one is preferred, and the counts the app doesn't choose are given
        assertEquals("https://standardebooks.org/feeds/opds/all?query={searchTerms}&per-page=30&page=1", template)
        assertEquals("https://standardebooks.org/feeds/opds/all?query=jane+austen&per-page=30&page=1", Opds.searchUrl(template, " jane austen "))
        val relative = """<OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/"><Url type="application/atom+xml" template="/search?q={searchTerms}&amp;p={startPage?}"/></OpenSearchDescription>"""
        assertEquals("https://books.example/search?q={searchTerms}&p=", Opds.searchTemplate(relative.toByteArray(), "https://books.example/opds/osd.xml"))
        val htmlOnly = """<OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/"><Url type="text/html" template="/s?q={searchTerms}"/></OpenSearchDescription>"""
        assertNull(Opds.searchTemplate(htmlOnly.toByteArray(), "https://books.example/"))
        assertNull(Opds.searchTemplate("not xml".toByteArray(), "https://books.example/"))
    }

    @Test fun opds2Catalogue() {
        val page = Opds.parse(bytes("opds2-catalog.json"), "https://home.example/opds/v2/catalog")
        assertEquals("Home library", page.title)
        assertEquals("https://home.example/opds/v2/catalog?page=2", page.next)
        assertEquals("https://home.example/opds/v2/search?query={searchTerms}", page.searchTemplate)
        // the book for sale is left out; the group's book comes after the page's own
        assertEquals(listOf("New books", "Authors", "Moby-Dick", "Little Nemo"), page.entries.map { it.title })
        assertEquals("https://home.example/opds/v2/new", page.entries[0].section)
        val moby = page.entries[2]
        assertEquals(listOf("Herman Melville"), moby.authors)
        assertEquals("en", moby.language)
        assertEquals(1851, moby.year)
        assertEquals("The voyage of the Pequod .", moby.summary)
        assertEquals("https://home.example/covers/1.jpg", moby.cover)
        assertEquals("https://home.example/covers/1-small.jpg", moby.thumbnail)
        assertEquals(listOf(BookFormat.EPUB, BookFormat.PDF), moby.files.map { it.format })
        assertEquals("https://home.example/books/1/moby-dick.epub", moby.files[0].url)
        val nemo = page.entries[3]
        assertEquals("Little Nemo", nemo.title, "a title in several languages: the first")
        assertEquals(listOf("Winsor McCay"), nemo.authors)
        assertEquals(BookFormat.CBZ, nemo.files.single().format)
    }

    @Test fun borrowedAndBoughtEntries() {
        val feed = """<?xml version="1.0"?>
            <feed xmlns="http://www.w3.org/2005/Atom"><title>Lending</title>
            <entry><id>1</id><title>On loan</title><link rel="http://opds-spec.org/acquisition/borrow" type="text/html" href="/borrow/1"/></entry>
            <entry><id>2</id><title>For sale</title><link rel="http://opds-spec.org/acquisition/buy" type="application/epub+zip" href="/buy/2"/></entry>
            <entry><id>3</id><title>Free</title><link rel="http://opds-spec.org/acquisition/open-access" type="application/epub+zip" href="/f/3.epub"/></entry>
            <entry><id>4</id><title>Audio only</title><link rel="http://opds-spec.org/acquisition" type="audio/mpeg" href="/f/4.mp3"/></entry>
            </feed>""".trimIndent()
        val page = Opds.parse(feed.toByteArray(), "https://lib.example/opds")
        assertEquals(listOf("On loan", "Free", "Audio only"), page.entries.map { it.title })
        val loan = page.entries[0]
        assertTrue(loan.borrowable)
        assertTrue(loan.files.isEmpty())
        assertEquals("https://lib.example/borrow/1", loan.page)
        assertEquals("https://lib.example/f/3.epub", page.entries[1].files.single().url)
        // a book the app can't open is listed, with nothing to download
        assertTrue(page.entries[2].isBook)
        assertTrue(page.entries[2].files.isEmpty())
    }

    @Test fun webPagesAreNotCatalogues() {
        val html = "<!DOCTYPE html><html><body>Sign in</body></html>"
        assertEquals("This address gives a web page, not a catalogue", assertFailsWith<CatalogException> { Opds.parse(html.toByteArray(), "https://x.example/") }.message)
        val xhtml = """<html xmlns="http://www.w3.org/1999/xhtml"><body/></html>"""
        assertFailsWith<CatalogException> { Opds.parse(xhtml.toByteArray(), "https://x.example/") }
        assertFailsWith<CatalogException> { Opds.parse("{not json".toByteArray(), "https://x.example/") }
    }

    @Test fun addressesStayOnTheWeb() {
        assertEquals("https://a.example/b/c.epub", Opds.resolve("https://a.example/b/feed", "c.epub"))
        assertEquals("https://a.example/My%20Book.epub", Opds.resolve("https://a.example/b/", "/My Book.epub"))
        assertNull(Opds.resolve("https://a.example/", "javascript:alert(1)"))
        assertNull(Opds.resolve("https://a.example/", "file:///etc/passwd"))
        assertEquals(1851, Opds.year("1851-10-18"))
        assertEquals(1911, Opds.year("1911"))
        assertNull(Opds.year("n.d."))
    }

    @Test fun internetArchiveSearch() {
        val url = InternetArchive.searchUrl("alice wonderland")
        val q = URLDecoder.decode(url.substringAfter("q=").substringBefore('&'), "UTF-8")
        assertEquals(
            "(title:(alice wonderland) OR creator:(alice wonderland)) AND mediatype:texts AND NOT collection:(inlibrary OR printdisabled OR lendinglibrary) AND NOT access-restricted-item:true",
            q,
        )
        assertTrue("rows=30&page=1&output=json" in url)
        val special = URLDecoder.decode(InternetArchive.searchUrl("C++ 1984:").substringAfter("q=").substringBefore('&'), "UTF-8")
        assertTrue("title:(C\\+\\+ 1984\\:)" in special, special)

        val page = InternetArchive.parseSearch(bytes("archive-search.json"), "alice wonderland")
        assertEquals(5, page.entries.size)
        val first = page.entries[0]
        assertEquals("aliceinwonderlan00carriala", first.id)
        assertEquals(listOf("Lewis Carroll", "Georgie Gregg"), first.authors)
        assertEquals("en", first.language)
        assertEquals(1921, first.year)
        assertEquals("https://archive.org/services/img/aliceinwonderlan00carriala", first.cover)
        assertEquals("https://archive.org/metadata/aliceinwonderlan00carriala", first.details)
        assertEquals("https://archive.org/details/aliceinwonderlan00carriala", first.page)
        assertEquals("en", page.entries[1].language, "a language given by name")
        // a press with a date isn't a person
        assertEquals(listOf("Emily Prime Delafield", "Lewis Carroll", "Daniel Berkeley Updike"), page.entries[2].authors)
        assertEquals(listOf("Lewis Carroll", "Sir John Tenniel"), page.entries[3].authors)
        assertEquals(listOf("J.C. Gorham"), page.entries[4].authors)
        assertNull(page.entries[4].year)
        assertEquals(InternetArchive.searchUrl("alice wonderland", 2), page.next)
        assertNull(InternetArchive.parseSearch(bytes("archive-search.json"), "alice wonderland", page = 6).next)
    }

    @Test fun internetArchiveItem() {
        val item = assertNotNull(InternetArchive.parseItem(bytes("archive-item.json")))
        assertEquals(listOf("Lewis Carroll", "Sir John Tenniel"), item.authors)
        assertEquals("en", item.language)
        assertEquals(1911, item.year)
        assertEquals("292 p., [16] leaves of plates : 22 cm", item.summary)
        assertFalse(item.borrowable)
        // the scan with its text first, then the plain scan, the EPUB made from the scan's text, the DjVu;
        // pictures, metadata and the bare text left out
        assertEquals(
            listOf("alicesadventures00carr.pdf", "alicesadventures00carr_bw.pdf", "alicesadventures00carr.epub", "alicesadventures00carr.djvu"),
            item.files.map { it.url.substringAfterLast('/') },
        )
        assertEquals(listOf("PDF with text", "PDF", "EPUB (made from the scan's text)", "DjVu"), item.files.map { it.label })
        assertEquals("https://archive.org/download/alicesadventures00carr/alicesadventures00carr.pdf", item.files[0].url)
        assertEquals(20579155L, item.files[0].size)
        assertEquals("https://archive.org/download/an%20item/sub%20dir/a%2Bb.pdf", InternetArchive.downloadUrl("an item", "sub dir/a+b.pdf"))

        val lent = """{"metadata":{"identifier":"lent1","title":"A Lent Book","access-restricted-item":"true"},
            "files":[{"name":"lent1.pdf","format":"Text PDF","source":"derivative","private":"true"}]}"""
        val loan = assertNotNull(InternetArchive.parseItem(lent.toByteArray()))
        assertTrue(loan.borrowable)
        assertTrue(loan.files.isEmpty())
        assertEquals("https://archive.org/details/lent1", loan.page)
        assertNull(InternetArchive.parseItem("{}".toByteArray()), "no such item")
        val uploaded = """{"metadata":{"identifier":"up"},"files":[
            {"name":"up_text.epub","source":"derivative","format":"EPUB"},
            {"name":"Up.epub","source":"original","format":"EPUB"},
            {"name":"up.pdf","source":"original","format":"Text PDF"}]}"""
        assertEquals(listOf("Up.epub", "up.pdf", "up_text.epub"), InternetArchive.parseItem(uploaded.toByteArray())!!.files.map { it.url.substringAfterLast('/') })
        assertFailsWith<CatalogException> { InternetArchive.parseSearch("<html/>".toByteArray(), "x") }
    }

    @Test fun openLibrarySearch() {
        val url = OpenLibrary.searchUrl("alice in wonderland")
        assertTrue(url.startsWith("https://openlibrary.org/search.json?q=alice+in+wonderland+ebook_access%3A%28public+OR+borrowable%29&fields="), url)
        assertTrue("has_fulltext=true" in url)
        val page = OpenLibrary.parseSearch(bytes("openlibrary-search.json"), "alice in wonderland")
        // the print-disabled copy and the one with no copy are left out
        assertEquals(listOf("Alice's Adventures in Wonderland", "The Annotated Alice", "Alice, No Cover"), page.entries.map { it.title })
        val free = page.entries[0]
        assertFalse(free.borrowable)
        assertEquals("https://archive.org/metadata/alicesadventures00carr", free.details)
        assertEquals("https://covers.openlibrary.org/b/id/1001-M.jpg", free.cover)
        assertEquals("https://covers.openlibrary.org/b/id/1001-S.jpg", free.thumbnail)
        assertEquals("en", free.language)
        assertEquals(1865, free.year)
        val lent = page.entries[1]
        assertTrue(lent.borrowable)
        assertNull(lent.details)
        assertEquals("https://archive.org/details/annotatedalice00carr", lent.page)
        assertEquals(listOf("Lewis Carroll", "Martin Gardner"), lent.authors)
        assertEquals("https://archive.org/services/img/alicenocover00carr", page.entries[2].cover)
        assertEquals(OpenLibrary.searchUrl("alice in wonderland", 2), page.next)
        assertNull(OpenLibrary.parseSearch(bytes("openlibrary-search.json"), "alice in wonderland", page = 3).next)
    }

    @Test fun formatsFromTypesAndNames() {
        assertEquals(BookFormat.EPUB, BookLinks.formatOf("application/epub+zip", "https://x/a"))
        assertEquals(BookFormat.PDF, BookLinks.formatOf("application/pdf; charset=binary", "https://x/a"))
        assertEquals(BookFormat.AZW3, BookLinks.formatOf("application/x-mobipocket-ebook", "https://x/b.azw3?x=1"))
        assertEquals(BookFormat.MOBI, BookLinks.formatOf("application/x-mobipocket-ebook", "https://x/b.mobi"))
        assertNull(BookLinks.formatOf("text/html", "https://x/book.epub"), "an HTML page is never a book")
        assertEquals(BookFormat.EPUB, BookLinks.formatOf(null, "https://x/11.epub3.images"))
        assertEquals(BookFormat.FB2, BookLinks.formatOf("application/octet-stream", "https://x/book.fb2"))
        assertEquals(BookFormat.CBZ, BookLinks.formatOf(null, "https://x/c.cbz#p"))
        assertNull(BookLinks.formatOf(null, "https://x/page.html"))
        assertNull(BookLinks.formatOf(null, "https://x/cover.jpg"))
        assertNull(BookLinks.formatOf("audio/mpeg", "https://x/a.mp3"))
    }

    @Test fun fileNames() {
        assertEquals("Alice's Adventures in Wonderland.epub", BookLinks.fileName("https://www.gutenberg.org/ebooks/11.epub3.images", BookFormat.EPUB, null, "Alice's Adventures in Wonderland"))
        assertEquals("AC_DC_ a story.pdf", BookLinks.fileName("https://x/1", BookFormat.PDF, null, "AC/DC: a story"))
        assertEquals("11.epub3.images.epub", BookLinks.fileName("https://www.gutenberg.org/ebooks/11.epub3.images", BookFormat.EPUB))
        assertEquals("pg11-images-3.epub", BookLinks.fileName("https://www.gutenberg.org/ebooks/11.epub3.images", BookFormat.EPUB, "attachment; filename=pg11-images-3.epub"))
        assertEquals("My Book.pdf", BookLinks.fileName("https://x/dl?id=4", BookFormat.PDF, "attachment; filename=\"My Book\""))
        assertEquals("a b.epub", BookLinks.fileName("https://x/a%20b.epub?t=1", BookFormat.EPUB))
        assertEquals("book", BookLinks.fileName("https://x/", null))
        val long = BookLinks.fileName("https://x/1", BookFormat.EPUB, null, "A".repeat(300))
        assertEquals(120, long.length)
        assertTrue(long.endsWith(".epub"))
    }

    @Test fun contentDisposition() {
        assertEquals("Ünïcode book.epub", BookLinks.fromDisposition("attachment; filename=\"fallback.epub\"; filename*=UTF-8''%C3%9Cn%C3%AFcode%20book.epub"))
        assertEquals("plain.pdf", BookLinks.fromDisposition("attachment; filename=plain.pdf"))
        assertEquals("a+b.pdf", BookLinks.fromDisposition("attachment; filename*=utf-8''a+b.pdf"))
        assertNull(BookLinks.fromDisposition("inline"))
        assertNull(BookLinks.fromDisposition(null))
    }

    @Test fun authorNames() {
        assertEquals("Lewis Carroll", Authors.name("Carroll, Lewis, 1832-1898"))
        assertEquals("Lewis Carroll", Authors.name("Lewis Carroll"))
        assertEquals("Sir John Tenniel", Authors.name("Tenniel, John, Sir, 1820-1914, ill"))
        assertEquals("Martin Luther King Jr.", Authors.name("King, Martin Luther, Jr., 1929-1968"))
        assertEquals("Aristotle", Authors.name("Aristotle"))
        assertEquals("", Authors.name("1898"))
        assertEquals(listOf("Lewis Carroll", "Sir John Tenniel"), Authors.tidy(listOf("Carroll, Lewis, 1832-1898", "Tenniel, John, Sir, 1820-1914, ill", "Carroll, Lewis")))
    }

    @Test fun languageCodes() {
        assertEquals("en", LanguageCodes.code("eng"))
        assertEquals("en", LanguageCodes.code("English"))
        assertEquals("en", LanguageCodes.code("en-US"))
        assertEquals("fr", LanguageCodes.code("fre"))
        assertEquals("fr", LanguageCodes.code("fra"))
        assertEquals("de", LanguageCodes.code("ger"))
        assertEquals("it", LanguageCodes.code("IT"))
        assertNull(LanguageCodes.code(null))
        assertNull(LanguageCodes.code(" "))
    }

    @Test fun mixingKeepsEachBookOnce() {
        fun e(title: String, author: String?, lent: Boolean = false, id: String = title) =
            CatalogEntry(id, title, listOfNotNull(author), borrowable = lent)
        val mixed = CatalogMix.mix(
            listOf(
                listOf(e("Pride and Prejudice", "Jane Austen", lent = true), e("Emma", "Jane Austen")),
                listOf(e("Pride & prejudice : a novel", "Austen, Jane, 1775-1817", id = "pp-scan"), e("Persuasion", "Austen, Jane")),
                listOf(e("The Pride and Prejudice", "Seth Grahame-Smith")),
            ),
        )
        // a lent copy gives way to one to download; a book of the same name by someone else is another book
        assertEquals(listOf("pp-scan", "The Pride and Prejudice", "Emma", "Persuasion"), mixed.map { it.id })
        // sections without an author stay apart, even of one name
        val more = CatalogEntry("a", "More", section = "https://one.test/more")
        val other = CatalogEntry("b", "More", section = "https://two.test/more")
        assertEquals(2, CatalogMix.mix(listOf(listOf(more), listOf(other))).size)
        // going on from a list already there leaves out what it has
        assertEquals(listOf("Emma", "Sense and Sensibility"), CatalogMix.mix(listOf(listOf(e("Emma", "Jane Austen", id = "x"), e("Sense and Sensibility", "Jane Austen"))), listOf(e("Emma", "Jane Austen"))).map { it.title })
    }
}
