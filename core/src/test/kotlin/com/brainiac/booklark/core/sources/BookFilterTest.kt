package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat
import java.io.File
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Filters and orders: what each catalogue is asked for, and what is decided here from what books' entries say. */
class BookFilterTest {
    private val fixtures = File(System.getProperty("fixtures"), "sources")

    private fun book(
        id: String, title: String = id, author: String? = null, language: String? = null, year: Int? = null,
        pages: Int? = null, rating: Double? = null, ratings: Int? = null, subjects: List<String> = emptyList(),
        files: List<BookFile> = emptyList(), formats: Set<BookFormat> = emptySet(), lent: Boolean = false,
        added: String? = null, checked: Set<Facet> = emptySet(),
    ) = CatalogEntry(
        id, title, listOfNotNull(author), language, year, files = files, borrowable = lent, subjects = subjects, pages = pages,
        rating = rating, ratings = ratings, formats = formats, added = added, checked = checked,
    )

    private fun file(format: BookFormat, size: Long?) = BookFile("https://x/${format.name}", null, format, size)

    private fun q(url: String) = URLDecoder.decode(url.substringAfter("q=").substringBefore('&'), "UTF-8")

    @Test fun eachPartNarrowsTheList() {
        val f = BookFilter(
            author = "Tolkien", genres = setOf(Genre.FANTASY), languages = setOf("es"), yearFrom = 1930, yearTo = 1960,
            pagesFrom = 100, pagesTo = 400, stars = 4,
        )
        val hobbit = book("h", author = "J. R. R. Tolkién", language = "es", year = 1937, pages = 310, rating = 4.3,
            subjects = listOf("Fantasy fiction, English", "Middle Earth (Imaginary place)"))
        assertTrue(f.verdict(hobbit).matches)
        assertTrue(f.verdict(hobbit.copy(authors = listOf("C. S. Lewis"))).out)
        assertTrue(f.verdict(hobbit.copy(language = "en")).out)
        assertTrue(f.verdict(hobbit.copy(year = 1999)).out)
        assertTrue(f.verdict(hobbit.copy(pages = 1200)).out)
        assertTrue(f.verdict(hobbit.copy(rating = 3.2)).out)
        assertTrue(f.verdict(hobbit.copy(subjects = listOf("Science fiction"))).out)
        // what an entry doesn't say is unsure, not out; what its catalogue checked itself is taken as met
        val bare = hobbit.copy(year = null, pages = null)
        assertEquals(setOf(Facet.YEAR, Facet.PAGES), f.verdict(bare).unknown)
        assertFalse(f.verdict(bare).out)
        assertTrue(f.verdict(bare.copy(checked = setOf(Facet.YEAR, Facet.PAGES))).matches)
        // an open end
        assertTrue(BookFilter(yearFrom = 1900).verdict(book("a", year = 2020)).matches)
        assertTrue(BookFilter(yearTo = 1900).verdict(book("a", year = 2020)).out)
    }

    @Test fun genresAreWholeWordsOfOneSubject() {
        val science = BookFilter(genres = setOf(Genre.SCIENCE))
        assertTrue(science.verdict(book("p", subjects = listOf("Physics -- Textbooks"))).matches)
        // science fiction isn't science; an art subject isn't "Arthur"
        assertTrue(science.verdict(book("s", subjects = listOf("Science fiction, American"))).out)
        assertTrue(science.verdict(book("b", subjects = listOf("Science fiction", "Astronomy -- Popular works"))).matches)
        assertTrue(BookFilter(genres = setOf(Genre.ART)).verdict(book("k", subjects = listOf("Arthurian romances"))).out)
        // any of the kinds chosen
        val either = BookFilter(genres = setOf(Genre.POETRY, Genre.PLAYS))
        assertTrue(either.verdict(book("d", subjects = listOf("English drama -- 17th century"))).matches)
        assertTrue(either.verdict(book("n", subjects = listOf("Novels"))).out)
        assertEquals(setOf(Facet.GENRE), either.verdict(book("x")).unknown)
    }

    @Test fun filesDecideFormatSizeAndBorrowing() {
        val small = BookFilter(sizeTo = 1_000_000)
        val epub = book("e", files = listOf(file(BookFormat.EPUB, 400_000), file(BookFormat.PDF, 9_000_000)))
        assertTrue(small.verdict(epub).matches)
        // the size of the best file of the kinds wanted
        assertTrue(small.copy(formats = setOf(FormatKind.PDF)).verdict(epub).out)
        assertEquals(9_000_000, small.copy(formats = setOf(FormatKind.PDF)).sizeOf(epub))
        assertEquals(setOf(Facet.SIZE), small.verdict(book("unknown")).unknown)
        // a list's named formats tell before the files are known; a lent book has nothing to download
        val kindle = BookFilter(formats = setOf(FormatKind.KINDLE))
        assertTrue(kindle.verdict(book("g", formats = Gutenberg.FORMATS)).matches)
        assertTrue(kindle.verdict(book("i", formats = setOf(BookFormat.PDF, BookFormat.DJVU))).out)
        assertTrue(kindle.verdict(book("l", lent = true)).out)
        assertTrue(small.verdict(book("l", lent = true)).out)
        assertTrue(BookFilter(access = Access.BORROW).verdict(book("l", lent = true)).matches)
        assertTrue(BookFilter(access = Access.BORROW).verdict(epub).out)
        assertTrue(BookFilter(access = Access.DOWNLOAD).verdict(epub).matches)
    }

    @Test fun ordersInTurnWithUnknownsLast() {
        val list = listOf(
            book("a", title = "The Zebra", author = "Ann Smith", year = 1900, pages = 50),
            book("b", title = "Apple", author = "Bob Jones", year = 2000, pages = 300),
            book("c", title = "A Mango", author = "Cy Jones", year = 1900, pages = 300),
            book("d", title = "Lemon", author = "Di Adams"),
        )
        assertEquals(listOf("b", "a", "c", "d"), BookFilter(order = listOf(Order.NEWEST)).sort(list).map { it.id })
        assertEquals(listOf("a", "c", "b", "d"), BookFilter(order = listOf(Order.OLDEST)).sort(list).map { it.id })
        // the second order decides where the first ties
        assertEquals(listOf("c", "a", "b", "d"), BookFilter(order = listOf(Order.OLDEST, Order.MOST_PAGES)).sort(list).map { it.id })
        assertEquals(listOf("b", "c", "a", "d"), BookFilter(order = listOf(Order.MOST_PAGES, Order.NEWEST)).sort(list).map { it.id })
        // titles without their articles, authors by surname
        assertEquals(listOf("b", "d", "c", "a"), BookFilter(order = listOf(Order.TITLE)).sort(list).map { it.id })
        assertEquals(listOf("d", "b", "c", "a"), BookFilter(order = listOf(Order.AUTHOR)).sort(list).map { it.id })
        // each catalogue's own popularity: the list as it came
        assertEquals(listOf("a", "b", "c", "d"), BookFilter(order = listOf(Order.POPULAR)).sort(list).map { it.id })
        // one reader's five stars don't beat four hundred readers' four
        val rated = listOf(book("one", rating = 5.0, ratings = 1), book("many", rating = 4.3, ratings = 400), book("none"))
        assertEquals(listOf("many", "one", "none"), BookFilter(order = listOf(Order.RATED)).sort(rated).map { it.id })
        val sized = listOf(book("s", files = listOf(file(BookFormat.EPUB, 10))), book("l", files = listOf(file(BookFormat.EPUB, 99))), book("u"))
        assertEquals(listOf("l", "s", "u"), BookFilter(order = listOf(Order.LARGEST)).sort(sized).map { it.id })
        assertEquals(listOf("s", "l", "u"), BookFilter(order = listOf(Order.SMALLEST)).sort(sized).map { it.id })
    }

    @Test fun ordersToggleAndReplaceTheirOpposite() {
        var f = BookFilter().toggle(Order.NEWEST).toggle(Order.MOST_PAGES)
        assertEquals(listOf(Order.NEWEST, Order.MOST_PAGES), f.order)
        f = f.toggle(Order.OLDEST)
        assertEquals(listOf(Order.MOST_PAGES, Order.OLDEST), f.order)
        assertEquals(listOf(Order.OLDEST), f.toggle(Order.MOST_PAGES).order)
        assertTrue(BookFilter(order = listOf(Order.TITLE)).isEmpty)
        assertFalse(BookFilter(order = listOf(Order.TITLE)).isDefault)
        assertEquals(setOf(Facet.LANGUAGE), BookFilter(languages = setOf("fr"), stars = 3).without(Facet.RATING).facets)
    }

    @Test fun internetArchiveIsAskedForWhatItKnows() {
        val f = BookFilter(
            author = "lewis carroll", genres = setOf(Genre.FANTASY, Genre.SCIENCE), languages = setOf("fr"), yearFrom = 1850,
            pagesTo = 300, stars = 4, formats = setOf(FormatKind.EPUB, FormatKind.PDF), order = listOf(Order.OLDEST, Order.MOST_PAGES),
        )
        val url = InternetArchive.searchUrl("", 1, filter = f)
        assertEquals(
            "mediatype:texts AND creator:(lewis AND carroll) AND (subject:(fantasy) OR (subject:(science OR physics OR chemistry OR biology OR astronomy OR mathematics) AND NOT subject:(\"science fiction\")))" +
                " AND language:(fr OR fre OR fra OR French) AND year:[1850 TO *] AND imagecount:[* TO 300] AND avg_rating:[3.95 TO 5] AND format:(EPUB OR PDF)" +
                " AND NOT collection:(inlibrary OR printdisabled OR lendinglibrary) AND NOT access-restricted-item:true",
            q(url),
        )
        assertTrue("&sort%5B%5D=year+asc&sort%5B%5D=imagecount+desc&" in url, url)
        assertTrue("fl%5B%5D=imagecount" in url && "fl%5B%5D=subject" in url)
        assertEquals(Facet.entries.toSet() - Facet.SIZE, InternetArchive.checks(f))
        // a kind of file it doesn't name is checked here, from the formats its list gives
        assertFalse(Facet.FORMAT in InternetArchive.checks(f.copy(formats = setOf(FormatKind.EPUB, FormatKind.COMICS)))!!)
        assertNull(InternetArchive.checks(BookFilter(access = Access.BORROW)))

        val json = """{"response":{"numFound":40,"docs":[{"identifier":"oz","title":"The Land of Oz","creator":"Baum, L. Frank",
            "year":"1904","subject":["Fantasy; Oz (Imaginary place)"],"imagecount":294,"avg_rating":4.5,"num_reviews":2,
            "downloads":2983,"publicdate":"2011-12-19T19:20:28Z","format":["Abbyy GZ","Text PDF","EPUB","DjVuTXT","DjVu"]}]}}"""
        val page = InternetArchive.parseSearch(json.toByteArray(), "", 1, filter = f)
        val oz = page.entries.single()
        assertEquals(listOf("Fantasy", "Oz (Imaginary place)"), oz.subjects)
        assertEquals(294, oz.pages)
        assertEquals(4.5, oz.rating)
        assertEquals(2, oz.ratings)
        assertEquals(2983L, oz.popularity)
        assertEquals("2011-12-19", oz.added)
        assertEquals(setOf(BookFormat.PDF, BookFormat.EPUB, BookFormat.DJVU), oz.formats)
        assertEquals(InternetArchive.searchUrl("", 2, filter = f), page.next)
    }

    @Test fun openLibraryIsAskedForItsFieldsAndMatchingEditions() {
        val f = BookFilter(
            author = "tolkien", genres = setOf(Genre.FANTASY, Genre.SCIENCE_FICTION), languages = setOf("es", "fr"),
            yearFrom = 1930, yearTo = 1960, pagesFrom = 100, access = Access.BORROW, order = listOf(Order.MOST_PAGES, Order.NEWEST),
        )
        val url = OpenLibrary.searchUrl("hobbit", 1, filter = f)
        assertEquals(
            "hobbit author:(tolkien) subject:(fantasy OR \"science fiction\") language:(spa OR fre) first_publish_year:[1930 TO 1960]" +
                " number_of_pages_median:[100 TO *] ebook_access:borrowable",
            q(url),
        )
        // the first order it knows (it can't put books in order of pages)
        assertTrue(url.endsWith("&sort=new"), url)
        assertTrue("editions.ia" in url && "number_of_pages_median" in url)
        assertEquals("ebook_access:(public OR borrowable)", q(OpenLibrary.searchUrl("", 1)))

        val json = """{"numFound":1,"docs":[{"key":"/works/OL1W","title":"The Hobbit","author_name":["J.R.R. Tolkien"],
            "language":["eng","spa"],"first_publish_year":1937,"ebook_access":"borrowable","ia":["hobbit00tolk"],
            "subject":["Fantasy fiction","Middle Earth"],"number_of_pages_median":310,"ratings_average":4.3,"ratings_count":400,
            "readinglog_count":9000,"editions":{"numFound":3,"docs":[{"key":"/books/OL2M","title":"El Hobbit","language":["spa"],
            "ia":["elhobbit0000tolk"],"ebook_access":"borrowable"}]}}]}"""
        val hobbit = OpenLibrary.parseSearch(json.toByteArray(), "hobbit", 1, filter = f).entries.single()
        assertEquals("El Hobbit", hobbit.title)
        assertEquals("es", hobbit.language)
        assertEquals("https://archive.org/details/elhobbit0000tolk", hobbit.page)
        assertTrue(hobbit.borrowable)
        assertEquals(310, hobbit.pages)
        assertEquals(4.3, hobbit.rating)
        assertEquals(listOf("Fantasy fiction", "Middle Earth"), hobbit.subjects)
        assertEquals(9000L, hobbit.popularity)
    }

    @Test fun gutenbergPairsEveryLanguageWithEverySubject() {
        val f = BookFilter(author = "verne", languages = setOf("fr", "de"), genres = setOf(Genre.ADVENTURE, Genre.SCIENCE_FICTION), order = listOf(Order.ADDED))
        val url = Gutenberg.searchUrl("mer", f)
        val query = URLDecoder.decode(url.substringAfter("query=").substringBefore('&'), "UTF-8")
        assertEquals(
            "mer a.verne l.fr s.adventure | mer a.verne l.fr s.\"science fiction\" | mer a.verne l.de s.adventure | mer a.verne l.de s.\"science fiction\"",
            query,
        )
        assertTrue(url.endsWith("&sort_order=release_date"), url)
        // too many pairings: each kind's first word only
        val many = Gutenberg.searchUrl("", BookFilter(languages = setOf("en", "fr", "de"), genres = setOf(Genre.MYSTERY, Genre.ROMANCE)))
        assertEquals(6, URLDecoder.decode(many.substringAfter("query="), "UTF-8").split(" | ").size)
        assertEquals(Gutenberg.SEARCH.replace("{searchTerms}", "alice"), Gutenberg.searchUrl("alice"))
        assertNull(Gutenberg.checks(BookFilter(access = Access.BORROW)))
    }

    @Test fun opdsCategoriesAreSubjects() {
        val page = Opds.parse(File(fixtures, "gutenberg-book.xml").readBytes(), "https://www.gutenberg.org/ebooks/11.opds")
        val alice = Opds.singleBook(page)!!
        assertTrue("Fantasy fiction" in alice.subjects, alice.subjects.toString())
        assertFalse("PR" in alice.subjects || "Text" in alice.subjects || alice.subjects.any { it.startsWith("Language and Literatures") })
        assertTrue(BookFilter(genres = setOf(Genre.FANTASY)).verdict(alice).matches)
        assertEquals(245, Opds.pagesIn("xii, 245 p. : ill."))
        assertEquals(312, Opds.pagesIn("312 pages"))
        assertNull(Opds.pagesIn("1 online resource"))
    }

    @Test fun languagesAsCataloguesWriteThem() {
        assertEquals(listOf("fre", "fra", "French"), LanguageCodes.names("fr"))
        assertEquals("eng", LanguageCodes.marc("en"))
        assertEquals("spa", LanguageCodes.marc("es"))
        assertEquals("ger", LanguageCodes.marc("de"))
    }
}
