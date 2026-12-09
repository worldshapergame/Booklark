package com.brainiac.booklark

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.sources.Access
import com.brainiac.booklark.core.sources.BookFile
import com.brainiac.booklark.core.sources.BookFilter
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.Facet
import com.brainiac.booklark.core.sources.FormatKind
import com.brainiac.booklark.core.sources.Genre
import com.brainiac.booklark.core.sources.Order
import com.brainiac.booklark.sources.BookDownloads
import com.brainiac.booklark.sources.Catalog
import com.brainiac.booklark.ui.sources.AddCatalogFields
import com.brainiac.booklark.ui.sources.BookSheet
import com.brainiac.booklark.ui.sources.BookView
import com.brainiac.booklark.ui.sources.DownloadBanner
import com.brainiac.booklark.ui.sources.FilterSheetContent
import com.brainiac.booklark.ui.sources.FindBooksScreen
import com.brainiac.booklark.ui.sources.FindView
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Finding books: All first (Gutenberg's favourites, then results from every catalogue, each saying where it is from),
 * a catalogue's list with covers, the Internet Archive before a search, results with a lent book and
 * one without a cover, Standard Ebooks for everyone, a problem; a book's sheet (files, folder, download), a lent
 * book's, adding a catalogue, and the library's download banner.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class, ExperimentalMaterial3Api::class)
class FindBooksShots {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Covers painted here: the title (from the address) on a cloth colour of its own. */
    internal class PaintedCovers : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
            override suspend fun fetch(): FetchResult {
                val title = java.net.URLDecoder.decode(data.toString().substringAfterLast('/').substringBeforeLast('.'), "UTF-8")
                val b = Bitmap.createBitmap(240, 360, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                val hue = ((title.hashCode() and 0x7fffffff) % 360).toFloat()
                c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.5f, 0.45f)))
                val band = Paint().apply { color = android.graphics.Color.HSVToColor(floatArrayOf((hue + 40) % 360, 0.35f, 0.85f)) }
                c.drawRect(0f, 220f, 240f, 236f, band)
                val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 30f; typeface = Typeface.SERIF }
                val layout = StaticLayout.Builder.obtain(title, 0, title.length, ink, 200).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
                c.save(); c.translate(20f, 40f); layout.draw(c); c.restore()
                return ImageFetchResult(b.asImage(), false, DataSource.MEMORY)
            }
        }
    }

    private val covers by lazy { ImageLoader.Builder(context).components { add(PaintedCovers()) }.build() }

    private fun cover(title: String) = "https://covers.test/" + java.net.URLEncoder.encode(title, "UTF-8").replace("+", "%20") + ".jpg"

    private fun book(title: String, author: String, year: Int? = null, language: String? = "en", covered: Boolean = true, lent: Boolean = false) =
        CatalogEntry(
            id = title, title = title, authors = listOf(author), language = language, year = year,
            cover = if (covered) cover(title) else null,
            files = if (lent) emptyList() else listOf(BookFile("https://books.test/$title.epub", "application/epub+zip", BookFormat.EPUB, 512_000)),
            borrowable = lent, page = "https://archive.org/details/" + title.lowercase().replace(' ', '_'),
        )

    private fun settle() {
        repeat(8) { compose.waitForIdle(); Thread.sleep(120) }
    }

    private fun screen(
        view: FindView, onPick: (Catalog) -> Unit = {}, onOpen: (CatalogEntry) -> Unit = {}, onRetry: () -> Unit = {},
        onFilter: (BookFilter) -> Unit = {}, onEditFilter: () -> Unit = {}, onShowUnsure: (Boolean) -> Unit = {},
    ) {
        compose.setContent {
            BooklarkTheme {
                FindBooksScreen(
                    view, covers, onClose = {}, onBack = {}, onPick = onPick, onRemove = {}, onQuery = {}, onSearch = {},
                    onOpen = onOpen, onMore = {}, onRetry = onRetry, onAdd = {},
                    onEditFilter = onEditFilter, onFilter = onFilter, onShowUnsure = onShowUnsure,
                )
            }
        }
        settle()
    }

    private val catalogs = listOf(Catalog.ALL) + Catalog.BUILT_IN + Catalog("own-1", "Home library", Catalog.Kind.OPDS, "https://books.home.test/opds")

    @Test fun allComesFirstAndStartsWithGutenbergsFavourites() {
        val list = listOf(
            book("Frankenstein", "Mary Wollstonecraft Shelley", 1818),
            book("Pride and Prejudice", "Jane Austen", 1813),
            book("Moby Dick; Or, The Whale", "Herman Melville", 1851),
            book("Romeo and Juliet", "William Shakespeare", 1597),
        )
        var picked: Catalog? = null
        screen(FindView(catalogs, Catalog.ALL, heading = "Most downloaded on Project Gutenberg", entries = list), onPick = { picked = it })
        compose.onNodeWithText("All").assertIsSelected()
        compose.onNodeWithText("Search every catalogue").assertExists()
        compose.onNodeWithText("1813 · English").assertExists()
        captureScreenRoboImage("build/shots/find_all.png")
        compose.onNodeWithText("Project Gutenberg").performClick()
        assertEquals(Catalog.GUTENBERG, picked)
    }

    @Test fun allSaysWhereEachBookIsFrom() {
        val list = listOf(
            book("Alice's Adventures in Wonderland", "Lewis Carroll", 1865).copy(source = "gutenberg"),
            book("Alice's Adventures Under Ground", "Lewis Carroll", 1886, covered = false).copy(source = "archive"),
            book("The Annotated Alice", "Lewis Carroll", 1960, lent = true).copy(source = "openlibrary"),
            book("Alice in Wonderland: A Play", "Alice Gerstenberg", 1915).copy(source = "own-1"),
            book("Through the Looking-Glass", "Lewis Carroll", 1871).copy(source = "gutenberg"),
        )
        screen(FindView(catalogs, Catalog.ALL, query = "alice", heading = "Found for “alice”", entries = list))
        compose.onNodeWithText("1865 · English · Project Gutenberg").assertExists()
        compose.onNodeWithText("1886 · English · Internet Archive").assertExists()
        compose.onNodeWithText("1960 · English · Lent · Open Library").assertExists()
        compose.onNodeWithText("1915 · English · Home library").assertExists()
        captureScreenRoboImage("build/shots/find_all_results.png")
    }

    @Test fun mostDownloaded() {
        val list = listOf(
            book("Frankenstein", "Mary Wollstonecraft Shelley", 1818),
            book("Pride and Prejudice", "Jane Austen", 1813),
            book("Moby Dick; Or, The Whale", "Herman Melville", 1851),
            book("Alice's Adventures in Wonderland", "Lewis Carroll", 1865),
            book("The Adventures of Sherlock Holmes", "Arthur Conan Doyle", 1892),
            book("A Tale of Two Cities", "Charles Dickens", 1859),
            book("Le Comte de Monte-Cristo", "Alexandre Dumas", 1846, "fr"),
        )
        var picked: Catalog? = null
        var opened: CatalogEntry? = null
        screen(FindView(catalogs, Catalog.GUTENBERG, heading = "Most downloaded", entries = list), onPick = { picked = it }, onOpen = { opened = it })
        compose.onNodeWithText("Most downloaded").assertExists()
        compose.onNodeWithText("1813 · English").assertExists()
        compose.onNodeWithText("1846 · French").assertExists()
        captureScreenRoboImage("build/shots/find_gutenberg.png")
        compose.onNodeWithText("Pride and Prejudice").performClick()
        assertEquals("Pride and Prejudice", opened?.title)
        compose.onNodeWithText("Standard Ebooks").performClick()
        assertEquals(Catalog.STANDARD_EBOOKS, picked)
    }

    @Test fun theArchiveBeforeASearch() {
        screen(FindView(catalogs, Catalog.ARCHIVE))
        compose.onNodeWithText("Search the Internet Archive").assertExists()
        compose.onNodeWithText("Search Internet Archive").assertExists()
        captureScreenRoboImage("build/shots/find_archive.png")
    }

    @Test fun resultsWithALentBook() {
        val list = listOf(
            book("Alice's Adventures in Wonderland", "Lewis Carroll", 1865),
            book("The Annotated Alice", "Lewis Carroll", 1960, lent = true),
            book("Through the Looking-Glass", "Lewis Carroll", 1871, covered = false),
            book("Alice in Wonderland: A Play", "Alice Gerstenberg", 1915, covered = false),
        )
        screen(FindView(catalogs, Catalog.OPEN_LIBRARY, query = "alice", heading = "Found for “alice”", entries = list))
        compose.onNodeWithText("1960 · English · Lent").assertExists()
        captureScreenRoboImage("build/shots/find_results.png")
    }

    @Test fun standardEbooksForEveryone() {
        val list = listOf(
            book("The Professor", "Charlotte Brontë", 1857),
            book("The Secret Adversary", "Agatha Christie", 1922),
            book("Kidnapped", "Robert Louis Stevenson", 1886),
        )
        screen(FindView(catalogs, Catalog.STANDARD_EBOOKS, searchable = false, heading = "Newest books", entries = list))
        compose.onNodeWithText("Searching Standard Ebooks is for its patrons", substring = true).assertExists()
        captureScreenRoboImage("build/shots/find_standard_ebooks.png")
    }

    @Test fun aProblemSaysWhatHappened() {
        var retried = 0
        screen(
            FindView(catalogs, catalogs.last(), error = "books.home.test couldn't be reached. Check the connection and try again."),
            onRetry = { retried++ },
        )
        captureScreenRoboImage("build/shots/find_problem.png")
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
    }

    /** Fantasy or science fiction in English, 200 pages or more, EPUBs, best rated first and then the longest. */
    private val picky = BookFilter(
        genres = setOf(Genre.FANTASY, Genre.SCIENCE_FICTION), languages = setOf("en"), pagesFrom = 200,
        formats = setOf(FormatKind.EPUB), order = listOf(Order.RATED, Order.MOST_PAGES),
    )

    @Test fun filteredAndInOrder() {
        val list = listOf(
            book("The Hobbit", "J. R. R. Tolkien", 1937).copy(pages = 310, rating = 4.3, source = "openlibrary"),
            book("A Princess of Mars", "Edgar Rice Burroughs", 1912).copy(pages = 326, rating = 4.1, source = "gutenberg"),
            book("The Time Machine", "H. G. Wells", 1895).copy(pages = 212, rating = 3.9, source = "archive"),
            book("The Worm Ouroboros", "E. R. Eddison", 1922, covered = false).copy(source = "gutenberg"),
            book("Lilith", "George MacDonald", 1895).copy(source = "archive"),
        )
        var changed: BookFilter? = null
        var editing = 0
        var showing: Boolean? = null
        screen(
            FindView(
                catalogs, Catalog.ALL, heading = "Matching your filters", entries = list, filter = picky,
                unsure = 2, unknown = setOf(Facet.PAGES), showUnsure = true, unsureFrom = 3,
            ),
            onFilter = { changed = it }, onEditFilter = { editing++ }, onShowUnsure = { showing = it },
        )
        compose.onNodeWithText("Filters · 4").assertExists()
        compose.onNodeWithText("Best rated, Most pages").assertExists()
        compose.onNodeWithText("1937 · English · 310 pages · ★ 4.3 · Open Library").assertExists()
        compose.onNodeWithText("2 more might match: their catalogue doesn't say how long they are.").assertExists()
        compose.onNodeWithText("Might match: not known how long they are").assertExists()
        captureScreenRoboImage("build/shots/find_filtered.png")
        compose.onNodeWithContentDescription("Take away Fantasy").performClick()
        assertEquals(picky.copy(genres = setOf(Genre.SCIENCE_FICTION)), changed)
        compose.onNodeWithText("Filters · 4").performClick()
        assertEquals(1, editing)
        compose.onNodeWithText("Hide them").performClick()
        assertEquals(false, showing)
    }

    @Test fun nothingMatchesSaysHowToGetBooksBack() {
        var changed: BookFilter? = null
        screen(
            FindView(catalogs, Catalog.GUTENBERG, heading = "Matching your filters", filter = picky.copy(stars = 5, access = Access.BORROW)),
            onFilter = { changed = it },
        )
        compose.onNodeWithText("Nothing matches these filters").assertExists()
        captureScreenRoboImage("build/shots/find_filtered_nothing.png")
        compose.onNodeWithText("Clear the filters").performClick()
        assertEquals(BookFilter(), changed)
    }

    /** The filters' sheet, drawn in place (a sheet's window never comes to rest under Robolectric). */
    private fun filters(start: BookFilter, onApply: (BookFilter) -> Unit = {}): () -> BookFilter {
        var draft by mutableStateOf(start)
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).padding(top = 40.dp), contentAlignment = Alignment.BottomCenter) {
                    Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), tonalElevation = 1.dp) {
                        Column {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BottomSheetDefaults.DragHandle() }
                            FilterSheetContent(draft, { draft = it }, { onApply(draft) }, Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        settle()
        return { draft }
    }

    @Test fun filtersAreTappedTogether() {
        var applied: BookFilter? = null
        val draft = filters(picky) { applied = it }
        compose.onNodeWithContentDescription("Order 1").assertExists()
        compose.onNodeWithContentDescription("Order 2").assertExists()
        captureScreenRoboImage("build/shots/find_filters.png")
        // newest replaces nothing; oldest then replaces newest (they're opposites)
        compose.onNodeWithText("Newest").performClick()
        compose.onNodeWithText("Oldest").performClick()
        assertEquals(listOf(Order.RATED, Order.MOST_PAGES, Order.OLDEST), draft().order)
        compose.onNodeWithText("Mystery & crime").performScrollTo().performClick()
        compose.onNodeWithText("Fantasy").performScrollTo().performClick()
        assertEquals(setOf(Genre.SCIENCE_FICTION, Genre.MYSTERY), draft().genres)
        compose.onNodeWithText("Show books").performClick()
        assertEquals(draft(), applied)
        compose.onNodeWithText("Clear all").performClick()
        assertEquals(BookFilter(), draft())
    }

    /** Every filter at once, on a tall screen. */
    @Test @Config(qualifiers = "w411dp-h3300dp-420dpi")
    fun everyFilter() {
        val draft = filters(picky.copy(yearFrom = 1900, yearTo = 1949, sizeTo = 999_999, stars = 4, access = Access.DOWNLOAD, author = "Tolkien"))
        compose.onNodeWithText("From 200 pages").assertExists()
        // the longest let go, then medium taken in: 100 to 599
        compose.onNodeWithText("Very long").performClick()
        compose.onNodeWithText("Medium").performClick()
        compose.waitForIdle()
        assertEquals(100 to 599, draft().pagesFrom to draft().pagesTo)
        compose.onNodeWithText("Every kind (34)").performClick()
        settle()
        compose.onNodeWithText("100–599 pages").assertExists()
        captureScreenRoboImage("build/shots/find_filters_all.png")
    }

    private fun sheet(view: BookView, download: BookDownloads.Download?, onFolder: () -> Unit = {}, onStop: () -> Unit = {}, onWeb: (String) -> Unit = {}) {
        compose.setContent {
            BooklarkTheme {
                var chosen by remember { mutableStateOf(0) }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.BottomCenter) {
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), tonalElevation = 1.dp) {
                        Column {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BottomSheetDefaults.DragHandle() }
                            BookSheet(
                                view, chosen, { chosen = it }, download, "Classics", covers,
                                onFolder = onFolder, onDownload = {}, onStop = onStop, onOpenBook = {}, onWeb = onWeb, onRetry = {},
                            )
                        }
                    }
                }
            }
        }
        settle()
    }

    @Test fun aBookToDownload() {
        val pride = CatalogEntry(
            "pride", "Pride and Prejudice", listOf("Jane Austen"), "en", 1813,
            summary = "Elizabeth Bennet meets the proud Mr. Darcy, and first impressions turn out to be wrong ones in Austen's best-loved novel.",
            cover = cover("Pride and Prejudice"), page = "https://standardebooks.org/ebooks/jane-austen/pride-and-prejudice",
            files = listOf(
                BookFile("https://se.test/pride.epub", "application/epub+zip", BookFormat.EPUB, 1_204_000, "Compatible epub"),
                BookFile("https://se.test/pride.kepub.epub", "application/kepub+zip", BookFormat.EPUB, 1_266_000, "Kobo kepub"),
                BookFile("https://se.test/pride.azw3", "application/x-mobi8-ebook", BookFormat.AZW3, 1_890_000, "Amazon Kindle azw3"),
            ),
        )
        var folders = 0
        var stopped = 0
        val running = BookDownloads.Download(UUID.randomUUID(), "Pride and Prejudice", BookDownloads.Download.State.RUNNING, 481_000, 1_204_000)
        sheet(BookView(pride), running, onFolder = { folders++ }, onStop = { stopped++ })
        compose.onNodeWithText("Into Classics").assertExists()
        compose.onNodeWithText("Downloading 481\u00A0kB of 1.2\u00A0MB").assertExists()
        captureScreenRoboImage("build/shots/find_book.png")
        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithText("Stop").performClick()
        assertEquals(1, folders)
        assertEquals(1, stopped)
    }

    @Test fun aLentBook() {
        val lent = book("The Annotated Alice", "Lewis Carroll", 1960, lent = true)
        var web: String? = null
        sheet(BookView(lent), null, onWeb = { web = it })
        compose.onNodeWithText("Booklark never keeps a copy", substring = true).assertExists()
        captureScreenRoboImage("build/shots/find_lent.png")
        compose.onNodeWithText("Borrow on archive.org").performClick()
        assertEquals(lent.page, web)
    }

    /** Adding a catalogue, in a card (a dialog's window never comes to rest under Robolectric). */
    @Test fun addingACatalogue() {
        var address by mutableStateOf("")
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).padding(24.dp), contentAlignment = Alignment.Center) {
                    Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
                        Column(Modifier.padding(24.dp)) {
                            Text("Add a catalogue", style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.height(16.dp))
                            AddCatalogFields(
                                address, { address = it }, "reader", {}, "secret", {}, checking = false,
                                error = "books.home.test didn't accept the user name and password",
                                onStandardEbooks = { address = Catalog.STANDARD_EBOOKS_OPDS },
                            )
                            Row(Modifier.align(Alignment.End).padding(top = 12.dp)) {
                                TextButton({}) { Text("Cancel") }
                                TextButton({}) { Text("Add") }
                            }
                        }
                    }
                }
            }
        }
        address = "https://books.home.test/opds"
        settle()
        captureScreenRoboImage("build/shots/find_add.png")
        compose.onNodeWithText("Standard Ebooks, for patrons", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(Catalog.STANDARD_EBOOKS_OPDS, address)
    }

    @Test fun theLibraryShowsDownloads() {
        val running = BookDownloads.Download(UUID.randomUUID(), "Moby Dick; Or, The Whale", BookDownloads.Download.State.RUNNING, 820_000, 1_640_000)
        val failed = BookDownloads.Download(
            UUID.randomUUID(), "The Secret Adversary", BookDownloads.Download.State.FAILED,
            message = "The file isn't on standardebooks.org any more",
        )
        var dismissed: UUID? = null
        compose.setContent {
            BooklarkTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    DownloadBanner(listOf(running, failed), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, {}, { dismissed = it })
                }
            }
        }
        settle()
        compose.onNodeWithText("Downloading “Moby Dick; Or, The Whale” · 820\u00A0kB of 1.6\u00A0MB").assertExists()
        captureScreenRoboImage("build/shots/find_banner.png")
        compose.onNodeWithText("OK").performClick()
        assertEquals(failed.id, dismissed)
    }
}
