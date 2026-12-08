package com.brainiac.booklark.sources

import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.sources.CatalogException
import com.brainiac.booklark.translation.GeminiSettings
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/** Asking catalogues for pages, downloading books, and keeping added catalogues, against a local server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourcesClientTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<Pair<Long, RecordedRequest>>()
    private val routes = HashMap<String, (RecordedRequest) -> MockResponse>()

    @Before fun up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += System.nanoTime() / 1_000_000 to request
                val path = request.url.encodedPath
                return routes[path]?.invoke(request) ?: MockResponse.Builder().code(404).body("no").build()
            }
        }
        server.start()
    }

    @After fun down() { server.close() }

    private fun ok(body: String, type: String = "application/atom+xml") = MockResponse.Builder().addHeader("Content-Type", type).body(body).build()

    /** Every address, whatever its site, answered by the local server (as the sites the catalogues name would). */
    private val toServer = OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        val to = server.url(r.url.encodedPath).newBuilder().encodedQuery(r.url.encodedQuery).build()
        // answered as if by the site itself: links in the page are relative to its own address
        chain.proceed(r.newBuilder().url(to).header("X-Site", r.url.host).build()).newBuilder().request(r).build()
    }.build()

    private fun client(gap: Long = 0) = CatalogClient(OkHttpClient(), "Booklark/test", gap = gap, secure = false)

    private val feed = """<?xml version="1.0"?>
        <feed xmlns="http://www.w3.org/2005/Atom"><title>Home Shelf</title>
        <link rel="search" type="application/opensearchdescription+xml" href="/osd.xml"/>
        <entry><id>1</id><title>Moby-Dick</title><author><name>Melville, Herman</name></author>
        <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/books/1.epub"/></entry>
        </feed>""".trimIndent()

    @Test fun identifiesItselfAndKeepsPagesAWhile() = runBlocking {
        routes["/opds"] = { ok(feed) }
        val c = client()
        val url = server.url("/opds").toString()
        val first = c.get(url)
        c.get(url)
        assertEquals("a page asked again within minutes comes from memory", 1, seen.size)
        assertEquals("Booklark/test", seen[0].second.headers["User-Agent"])
        assertTrue(seen[0].second.headers["Accept"]!!.startsWith("application/atom+xml;profile=opds-catalog"))
        assertEquals(url, first.url)
        assertEquals(feed, String(first.bytes))
        c.get(url, fresh = true)
        assertEquals(2, seen.size)
    }

    @Test fun asksEachSiteAtMostOnceASecond() = runBlocking {
        routes["/a"] = { ok(feed) }
        routes["/b"] = { ok(feed) }
        val c = client(gap = 400)
        c.get(server.url("/a").toString())
        c.get(server.url("/b").toString())
        assertEquals(2, seen.size)
        assertTrue("the second request waited its turn", seen[1].first - seen[0].first >= 380)
    }

    @Test fun saysWhatWentWrong() = runBlocking {
        routes["/locked"] = { MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Basic realm=\"x\"").build() }
        routes["/busy"] = { MockResponse.Builder().code(503).build() }
        val c = client()
        fun message(block: suspend () -> Unit) = runCatching { runBlocking { block() } }.exceptionOrNull()?.let { (it as CatalogException).message }
        assertTrue(message { c.get(server.url("/locked").toString()) }!!.contains("asks for a sign-in"))
        assertTrue(message { c.get(server.url("/locked").toString(), Login(server.hostName, "me", "pw")) }!!.contains("didn't accept the user name and password"))
        assertTrue(message { c.get(server.url("/gone").toString()) }!!.contains("isn't on"))
        assertTrue(message { c.get(server.url("/busy").toString()) }!!.contains("busy"))
        assertTrue(message { c.get("not an address") }!!.contains("isn't a web address"))
    }

    @Test fun signInGoesOnlyToItsOwnSite() = runBlocking {
        routes["/opds"] = { ok(feed) }
        val c = client()
        c.get(server.url("/opds").toString(), Login(server.hostName, "reader", "pw"))
        assertEquals(okhttp3.Credentials.basic("reader", "pw"), seen.last().second.headers["Authorization"])
        c.get(server.url("/opds").toString(), Login("elsewhere.example", "reader", "pw"), fresh = true)
        assertNull(seen.last().second.headers["Authorization"])
    }

    @Test fun plainAddressesAreAskedForSecurely() {
        val c = CatalogClient(OkHttpClient(), "Booklark/test")
        assertEquals("https://www.gutenberg.org/ebooks/11.opds", c.secured("http://www.gutenberg.org/ebooks/11.opds").toString())
        assertEquals("https://books.example:8443/opds", c.secured("http://books.example:8443/opds").toString())
        assertEquals("https://books.example/opds", c.secured(" https://books.example/opds ").toString())
        assertNull(c.secured("ftp://books.example/x"))
        assertNull(c.secured("javascript:alert(1)"))
    }

    // --- downloads ---

    private val book = Random(7).nextBytes(100_000).also { it[0] = 'P'.code.toByte(); it[1] = 'K'.code.toByte() }

    private fun file(bytes: ByteArray, type: String = "application/epub+zip") =
        MockResponse.Builder().addHeader("Content-Type", type).addHeader("Content-Disposition", "attachment; filename=\"moby-dick.epub\"").body(Buffer().write(bytes)).build()

    @Test fun downloadsABook() = runBlocking {
        routes["/books/1.epub"] = { file(book) }
        val part = File(tmp.root, "d/1.part")
        var last = 0L to 0L
        val got = BookDownloader(client()).fetch(server.url("/books/1.epub").toString(), part, mapOf("Referer" to "https://books.example/"), null) { d, t -> last = d to t }
        assertArrayEquals(book, part.readBytes())
        assertEquals(book.size.toLong() to book.size.toLong(), last)
        assertEquals("attachment; filename=\"moby-dick.epub\"", got.disposition)
        assertEquals("application/epub+zip", got.type)
        assertEquals("https://books.example/", seen.last().second.headers["Referer"])
        assertEquals("Booklark/test", seen.last().second.headers["User-Agent"])
    }

    @Test fun aDownloadFromTheBrowserTakesEachSitesOwnCookies() = runBlocking {
        // the page's link answers with a redirect to a file server elsewhere, as archive.org's do
        val other = if (server.hostName == "127.0.0.1") "localhost" else "127.0.0.1"
        val fileUrl = server.url("/files/1.epub").newBuilder().host(other).build()
        routes["/download/1"] = {
            MockResponse.Builder().code(302).addHeader("Location", fileUrl.toString()).addHeader("Set-Cookie", "seen=1; Path=/").build()
        }
        routes["/files/1.epub"] = { file(book) }
        val jar = mapOf(server.hostName to "session=abc; loan-1=yes", other to "files=xyz")
        val kept = CopyOnWriteArrayList<Pair<String, String>>()
        val cookies = WebCookies(object : WebCookies.Store {
            override fun get(url: String) = jar[url.toHttpUrl().host]
            override fun put(url: String, setCookie: String) { kept += url.toHttpUrl().host to setCookie }
        })
        val browser = "Mozilla/5.0 (Linux; Android 15; wv) AppleWebKit/537.36 Chrome/140.0 Mobile Safari/537.36"
        val part = File(tmp.root, "web/1.part")
        BookDownloader(client()).fetch(
            server.url("/download/1").toString(), part, mapOf("User-Agent" to browser, "Referer" to "https://archive.org/details/one"), null, cookies,
        ) { _, _ -> }
        assertArrayEquals(book, part.readBytes())
        val asked = seen.single { it.second.url.encodedPath == "/download/1" }.second
        val fetched = seen.single { it.second.url.encodedPath == "/files/1.epub" }.second
        assertEquals("session=abc; loan-1=yes", asked.headers["Cookie"])
        assertEquals("only the file server's own cookies go to it", "files=xyz", fetched.headers["Cookie"])
        assertEquals("the browser's User-Agent, not Booklark's", browser, asked.headers["User-Agent"])
        assertEquals(browser, fetched.headers["User-Agent"])
        assertEquals("a cookie set on the way is kept for the browser", listOf(server.hostName), kept.map { it.first })
        assertTrue(kept.single().second.startsWith("seen=1"))
    }

    @Test fun goesOnFromWhereItStopped() = runBlocking {
        routes["/books/1.epub"] = { r ->
            val from = r.headers["Range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            if (from == null) file(book) else MockResponse.Builder().code(206).addHeader("Content-Type", "application/epub+zip")
                .addHeader("Content-Range", "bytes $from-${book.size - 1}/${book.size}").body(Buffer().write(book.copyOfRange(from, book.size))).build()
        }
        val part = File(tmp.root, "1.part").apply { writeBytes(book.copyOf(30_000)) }
        BookDownloader(client()).fetch(server.url("/books/1.epub").toString(), part, emptyMap(), null) { _, _ -> }
        assertEquals("bytes=30000-", seen.last().second.headers["Range"])
        assertArrayEquals(book, part.readBytes())
    }

    @Test fun startsAgainWhenTheSiteWontGoOn() = runBlocking {
        routes["/books/1.epub"] = { file(book) }
        val part = File(tmp.root, "1.part").apply { writeBytes(ByteArray(30_000) { 9 }) }
        BookDownloader(client()).fetch(server.url("/books/1.epub").toString(), part, emptyMap(), null) { _, _ -> }
        assertArrayEquals("the whole file came again, written over what was there", book, part.readBytes())
    }

    @Test fun refusesWebPagesInPlaceOfBooks() = runBlocking {
        routes["/page"] = { ok("<!DOCTYPE html><html><body>Please sign in</body></html>", "text/html; charset=utf-8") }
        routes["/disguised"] = { file("\n<!DOCTYPE html>\n<html><body>Click to download</body></html>".toByteArray(), "application/octet-stream") }
        for (path in listOf("/page", "/disguised")) {
            val part = File(tmp.root, "p.part")
            val e = runCatching { runBlocking { BookDownloader(client()).fetch(server.url(path).toString(), part, emptyMap(), null) { _, _ -> } } }.exceptionOrNull()
            assertTrue(path, e is BookDownloader.Refused && e.lasting && e.message!!.contains("web page instead of the book"))
            assertFalse("nothing of it is kept", part.exists())
        }
    }

    @Test fun triesAgainOnlyWhenThatCanHelp() = runBlocking {
        routes["/busy"] = { MockResponse.Builder().code(503).build() }
        routes["/locked"] = { MockResponse.Builder().code(403).build() }
        fun refusal(path: String, max: Long = 2L shl 30) = runCatching {
            runBlocking { BookDownloader(client(), max).fetch(server.url(path).toString(), File(tmp.root, "x.part"), emptyMap(), null) { _, _ -> } }
        }.exceptionOrNull() as BookDownloader.Refused
        assertFalse(refusal("/busy").lasting)
        assertTrue(refusal("/missing").lasting)
        assertTrue(refusal("/locked").message!!.contains("sign in"))
        routes["/big"] = { file(book) }
        assertTrue(refusal("/big", max = 1000).message!!.contains("too large"))
    }

    // --- catalogues ---

    /** Seals by turning the bytes around behind a mark: enough to show the password isn't kept as it was given. */
    private class FakeSealer : GeminiSettings.Sealer {
        override fun seal(plain: ByteArray) = byteArrayOf(42) + plain.reversedArray()
        override fun open(sealed: ByteArray) = sealed.drop(1).toByteArray().reversedArray()
        override fun forget() {}
    }

    private fun catalogs(dir: File = File(tmp.root, "catalogs")) =
        Catalogs(dir, CatalogClient(toServer, "Booklark/test", gap = 0, secure = false), FakeSealer())

    @Test fun addsAnOpdsCatalogueWithItsSignIn() = runBlocking {
        routes["/opds"] = { ok(feed) }
        routes["/osd.xml"] = {
            ok("""<OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/"><Url type="application/atom+xml" template="/search?q={searchTerms}"/></OpenSearchDescription>""", "application/opensearchdescription+xml")
        }
        routes["/search"] = { ok(feed) }
        val dir = File(tmp.root, "catalogs")
        val catalogs = catalogs(dir)
        val added = catalogs.add("home.example/opds", "reader", "s3cret")
        assertEquals("Home Shelf", added.name)
        assertTrue(added.own)
        assertEquals("the address was tried as a secure one", "home.example", seen.first().second.headers["X-Site"])
        assertTrue(catalogs.list.value.contains(added))
        assertFalse("the password isn't kept as it was typed", File(dir, "catalogs.json").readText().contains("s3cret"))
        assertEquals("s3cret", catalogs.login(added)!!.password)
        assertEquals("reader", catalogs.login(added)!!.user)
        assertTrue(catalogs.canSearch(added))
        val found = catalogs.search(added, "moby dick")
        assertEquals("moby dick", seen.last().second.url.queryParameter("q"))
        assertEquals(listOf("Herman Melville"), found.entries.single().authors)
        assertEquals(BookFormat.EPUB, found.entries.single().files.single().format)

        // kept for next time, and forgotten when removed
        val again = catalogs(dir)
        assertEquals(added, again.get(added.id))
        again.remove(added)
        assertNull(again.get(added.id))
        assertEquals(Catalog.BUILT_IN, again.list.value)
    }

    @Test fun aWebPageIsNotACatalogue() = runBlocking {
        routes["/site"] = { ok("<!DOCTYPE html><html><body>Hello</body></html>", "text/html") }
        val e = runCatching { runBlocking { catalogs().add("https://site.example/site", null, null) } }.exceptionOrNull()
        assertEquals("This address gives a web page, not a catalogue", e?.message)
        assertEquals(Catalog.BUILT_IN, catalogs().list.value)
    }

    @Test fun searchesTheArchiveAPageAtATime() = runBlocking {
        routes["/advancedsearch.php"] = { r ->
            val page = r.url.queryParameter("page")!!.toInt()
            ok("""{"response":{"numFound":31,"docs":[{"identifier":"item$page","title":"Item $page","creator":["Carroll, Lewis"]}]}}""", "application/json")
        }
        routes["/metadata/item1"] = {
            ok("""{"metadata":{"identifier":"item1","title":"item1 scan"},"files":[{"name":"item1.pdf","format":"Text PDF","source":"derivative","size":"1000"}]}""", "application/json")
        }
        val catalogs = catalogs()
        val first = catalogs.search(Catalog.ARCHIVE, "alice")
        assertEquals("archive.org", seen.last().second.headers["X-Site"])
        assertEquals(listOf("Item 1"), first.entries.map { it.title })
        val next = first.next!!
        val second = catalogs.page(Catalog.ARCHIVE, next)
        assertEquals("2", seen.last().second.url.queryParameter("page"))
        assertEquals(listOf("Item 2"), second.entries.map { it.title })
        assertNull("30 a page: 31 found make two pages", second.next)
        val book = catalogs.details(Catalog.ARCHIVE, first.entries.single())
        assertEquals("the list's title is kept", "Item 1", book.title)
        assertEquals(listOf("Lewis Carroll"), book.authors)
        assertEquals("https://archive.org/download/item1/item1.pdf", book.files.single().url)
    }

    @Test fun gutenbergListsLeadToBooks() = runBlocking {
        routes["/ebooks/search.opds/"] = {
            ok("""<feed xmlns="http://www.w3.org/2005/Atom"><title>Books: alice</title>
                <entry><id>https://www.gutenberg.org/ebooks/11.opds</id><title>Alice's Adventures in Wonderland</title><content type="text">Lewis Carroll</content>
                <link type="application/atom+xml;profile=opds-catalog" rel="subsection" href="/ebooks/11.opds"/></entry></feed>""")
        }
        routes["/ebooks/11.opds"] = {
            ok("""<feed xmlns="http://www.w3.org/2005/Atom"><title>Alice</title>
                <entry><id>urn:gutenberg:11:3</id><title>Alice's Adventures in Wonderland</title><author><name>Carroll, Lewis</name></author>
                <link type="application/epub+zip" rel="http://opds-spec.org/acquisition" href="https://www.gutenberg.org/ebooks/11.epub3.images"/></entry></feed>""")
        }
        val catalogs = catalogs()
        val found = catalogs.search(Catalog.GUTENBERG, "alice")
        val alice = found.entries.single()
        assertEquals("www.gutenberg.org", seen.last().second.headers["X-Site"])
        assertEquals("alice", seen.last().second.url.queryParameter("query"))
        assertTrue(catalogs.leadsToBook(Catalog.GUTENBERG, alice))
        assertEquals(listOf("Lewis Carroll"), alice.authors)
        assertEquals("https://www.gutenberg.org/cache/epub/11/pg11.cover.small.jpg", alice.thumbnail)
        val book = catalogs.details(Catalog.GUTENBERG, alice)
        assertEquals("https://www.gutenberg.org/ebooks/11.epub3.images", book.files.single().url)
        assertEquals("pg11.cover.medium.jpg", book.cover!!.substringAfterLast('/'))
    }

    private fun site(r: Pair<Long, RecordedRequest>) = r.second.headers["X-Site"]

    @Test fun searchesThemAllAtOnce() = runBlocking {
        routes["/ebooks/search.opds/"] = {
            ok("""<feed xmlns="http://www.w3.org/2005/Atom"><title>Books: alice</title>
                <entry><id>https://www.gutenberg.org/ebooks/authors/search/?query=alice</id><title>Authors</title>
                <link type="application/atom+xml;profile=opds-catalog" rel="subsection" href="/ebooks/authors/search.opds/?query=alice"/></entry>
                <entry><id>https://www.gutenberg.org/ebooks/11.opds</id><title>Alice's Adventures in Wonderland</title><content type="text">Lewis Carroll</content>
                <link type="application/atom+xml;profile=opds-catalog" rel="subsection" href="/ebooks/11.opds"/></entry>
                <entry><id>https://www.gutenberg.org/ebooks/12.opds</id><title>Through the Looking-Glass</title><content type="text">Lewis Carroll</content>
                <link type="application/atom+xml;profile=opds-catalog" rel="subsection" href="/ebooks/12.opds"/></entry></feed>""")
        }
        routes["/advancedsearch.php"] = { r ->
            val docs = if (r.url.queryParameter("page") == "1") {
                """{"identifier":"alice00carr","title":"Alice's adventures in Wonderland","creator":["Carroll, Lewis, 1832-1898"]},
                   {"identifier":"snark00carr","title":"The hunting of the snark","creator":"Carroll, Lewis"}"""
            } else """{"identifier":"sylvie00carr","title":"Sylvie and Bruno","creator":"Carroll, Lewis"}"""
            ok("""{"response":{"numFound":31,"docs":[$docs]}}""", "application/json")
        }
        routes["/search.json"] = { r ->
            val docs = if (r.url.queryParameter("page") == "1") {
                """{"key":"/works/OL1W","title":"Alice's Adventures in Wonderland","author_name":["Lewis Carroll"],"ia":["alice00lent"],"ebook_access":"borrowable"},
                   {"key":"/works/OL2W","title":"The Annotated Alice","author_name":["Lewis Carroll","Martin Gardner"],"ia":["annotated00"],"ebook_access":"borrowable"}"""
            } else """{"key":"/works/OL3W","title":"Sylvie and Bruno","author_name":["Lewis Carroll"],"ia":["sylvie00lent"],"ebook_access":"borrowable"},
                      {"key":"/works/OL4W","title":"A Tangled Tale","author_name":["Lewis Carroll"],"ia":["tangled00"],"ebook_access":"public"}"""
            ok("""{"numFound":25,"docs":[$docs]}""", "application/json")
        }
        val catalogs = catalogs()
        assertTrue(catalogs.canSearch(Catalog.ALL))
        val found = catalogs.search(Catalog.ALL, "alice")
        assertEquals("Standard Ebooks isn't asked", setOf("www.gutenberg.org", "archive.org", "openlibrary.org"), seen.map(::site).toSet())
        // each one's first, then each one's second; Alice once (Gutenberg's, not the scan or the lent copy); no "Authors"
        assertEquals(
            listOf(
                "Alice's Adventures in Wonderland" to "gutenberg", "Through the Looking-Glass" to "gutenberg",
                "The hunting of the snark" to "archive", "The Annotated Alice" to "openlibrary",
            ),
            found.entries.map { it.title to it.source },
        )
        // its next page goes on with the two that have more, Gutenberg isn't asked again
        val more = catalogs.page(Catalog.ALL, found.next!!)
        assertEquals(1, seen.count { site(it) == "www.gutenberg.org" })
        assertEquals("2", seen.last { site(it) == "archive.org" }.second.url.queryParameter("page"))
        assertEquals("2", seen.last { site(it) == "openlibrary.org" }.second.url.queryParameter("page"))
        assertEquals(listOf("Sylvie and Bruno" to "archive", "A Tangled Tale" to "openlibrary"), more.entries.map { it.title to it.source })
        assertNull("the archive's 31 make two pages; Open Library's 25 too", more.next)
        // a book of the list is opened by its own catalogue
        val alice = found.entries.first()
        assertTrue(catalogs.leadsToBook(catalogs.get(alice.source)!!, alice))
    }

    @Test fun aCatalogueThatFailsLeavesTheOthers() = runBlocking {
        routes["/advancedsearch.php"] = { ok("""{"response":{"numFound":1,"docs":[{"identifier":"item1","title":"Item 1"}]}}""", "application/json") }
        val found = catalogs().search(Catalog.ALL, "item")
        assertEquals(listOf("Item 1" to "archive"), found.entries.map { it.title to it.source })
        assertNull(found.next)
        routes.clear()
        val e = runCatching { runBlocking { catalogs().search(Catalog.ALL, "item") } }.exceptionOrNull()
        assertTrue("when none answers, that's said: $e", e is CatalogException && !e.message.isNullOrBlank())
    }

    @Test fun standardEbooksIsBrowsedNotSearched() {
        val catalogs = catalogs()
        assertFalse(catalogs.canSearch(Catalog.STANDARD_EBOOKS))
        assertTrue(catalogs.canSearch(Catalog.GUTENBERG))
        assertTrue(catalogs.canSearch(Catalog.ARCHIVE))
        assertNull(runBlocking { catalogs.start(Catalog.OPEN_LIBRARY) })
    }
}
