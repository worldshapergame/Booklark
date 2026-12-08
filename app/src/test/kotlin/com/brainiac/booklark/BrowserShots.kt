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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.brainiac.booklark.core.sources.ArchiveLoans
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.WebFile
import com.brainiac.booklark.data.LoanEntity
import com.brainiac.booklark.sources.BookDownloads
import com.brainiac.booklark.ui.browser.BOOK_SITES
import com.brainiac.booklark.ui.browser.BorrowDialog
import com.brainiac.booklark.ui.browser.BorrowView
import com.brainiac.booklark.ui.browser.BorrowedRow
import com.brainiac.booklark.ui.browser.BrowserScreen
import com.brainiac.booklark.ui.browser.BrowserState
import com.brainiac.booklark.ui.browser.BookSite
import com.brainiac.booklark.ui.browser.Offer
import com.brainiac.booklark.ui.browser.OfferDialog
import com.brainiac.booklark.ui.browser.loanCaption
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.util.TimeZone
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Booklark's browser: its page of book sites, an archive.org book's page with Add to Borrowed while a book is saved,
 * a book offered for download, a file that isn't a book, adding a loan, and the library's Borrowed row.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class BrowserShots {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var zone: TimeZone? = null

    @Before fun utc() {
        zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After fun back() { zone?.let(TimeZone::setDefault) }

    private val titles = mapOf("emma00aust" to "Emma", "prideprejudice0000aust" to "Pride and Prejudice", "persuasion00aust" to "Persuasion")

    /** The Archive's covers painted here: the book's title on a cloth colour of its own. */
    private inner class PaintedCovers : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
            override suspend fun fetch(): FetchResult {
                val title = titles[data.toString().substringAfterLast('/')] ?: "?"
                val b = Bitmap.createBitmap(240, 360, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                val hue = ((title.hashCode() and 0x7fffffff) % 360).toFloat()
                c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.5f, 0.45f)))
                val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 32f; typeface = Typeface.SERIF }
                val layout = StaticLayout.Builder.obtain(title, 0, title.length, ink, 200).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
                c.save(); c.translate(20f, 60f); layout.draw(c); c.restore()
                return ImageFetchResult(b.asImage(), false, DataSource.MEMORY)
            }
        }
    }

    private val covers by lazy { ImageLoader.Builder(context).components { add(PaintedCovers()) }.build() }

    private fun settle() {
        repeat(8) { compose.waitForIdle(); Thread.sleep(120) }
    }

    private fun browser(
        state: BrowserState, saved: BookDownloads.Download? = null, loan: LoanEntity? = null, note: String? = null,
        onSite: (BookSite) -> Unit = {}, onBorrow: () -> Unit = {}, onOpenBook: (Long) -> Unit = {},
    ) {
        compose.setContent {
            BooklarkTheme {
                BrowserScreen(
                    state, note = note, saved = saved, loan = loan, onNote = {}, onGo = {}, onBack = {}, onForward = {}, onReload = {},
                    onHome = {}, onSite = onSite, onClose = {}, onBorrow = onBorrow, onOpenOutside = {}, onClear = {},
                    onStopSaving = {}, onSavedDone = {}, onOpenBook = onOpenBook, covers = covers,
                ) { modifier -> FakePage(modifier) }
            }
        }
        settle()
    }

    /** What a web page would draw, painted plainly in its place. */
    @androidx.compose.runtime.Composable
    private fun FakePage(modifier: Modifier) {
        Column(modifier.background(Color.White).padding(20.dp)) {
            Text("Internet Archive", color = Color(0xFF2C2C2C), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(24.dp))
            Box(Modifier.size(120.dp, 172.dp).background(Color(0xFF6B4F3A)))
            Spacer(Modifier.height(16.dp))
            Text("Emma", color = Color.Black, fontSize = 26.sp, fontFamily = FontFamily.Serif)
            Text("by Austen, Jane, 1775-1817", color = Color(0xFF555555), fontSize = 14.sp)
            Spacer(Modifier.height(16.dp))
            Box(Modifier.background(Color(0xFF194880)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Borrow for 1 hour", color = Color.White, fontSize = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.background(Color(0xFFE8E8E8)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Borrow for 14 days", color = Color(0xFF194880), fontSize = 14.sp)
            }
        }
    }

    @Test fun bookSitesToStartFrom() {
        var site: BookSite? = null
        browser(BrowserState(null), onSite = { site = it })
        compose.onNodeWithText("Search or type an address").assertExists()
        compose.onNodeWithText("searched for with DuckDuckGo", substring = true).assertExists()
        captureScreenRoboImage("build/shots/browser_start.png")
        compose.onNodeWithText("Project Gutenberg").performClick()
        assertEquals(BOOK_SITES[1], site)
    }

    @Test fun anArchiveBookCanBeKeptInBorrowed() {
        val state = BrowserState("https://archive.org/details/emma00aust").apply { title = "Emma"; progress = 0.6f; canBack = true }
        val saving = BookDownloads.Download(UUID.randomUUID(), "Northanger Abbey", BookDownloads.Download.State.RUNNING, 481_000, 1_200_000)
        var borrow = 0
        browser(state, saved = saving, onBorrow = { borrow++ })
        compose.onNodeWithText("archive.org/details/emma00aust").assertExists()
        compose.onNodeWithText("Downloading “Northanger Abbey” · 481 kB of 1.2 MB").assertExists()
        captureScreenRoboImage("build/shots/browser_archive.png")
        compose.onNodeWithText("Add to Borrowed").performClick()
        assertEquals(1, borrow)
    }

    @Test fun aSavedBookOpensFromTheBrowser() {
        val state = BrowserState("https://archive.org/details/emma00aust").apply { title = "Emma" }
        val done = BookDownloads.Download(UUID.randomUUID(), "Northanger Abbey", BookDownloads.Download.State.DONE, book = 42L)
        val loan = LoanEntity("emma00aust", "Emma", "Jane Austen", 0L, ArchiveLoans.HOUR)
        var opened: Long? = null
        browser(state, saved = done, loan = loan, onOpenBook = { opened = it })
        compose.onNodeWithText("“Northanger Abbey” is in your library").assertExists()
        compose.onNodeWithText("In Borrowed").assertExists()
        compose.onNodeWithText("Add to Borrowed").assertDoesNotExist()
        compose.onNodeWithText("Open").performClick()
        assertEquals(42L, opened)
    }

    @Test fun aBookIsOfferedForAFolder() {
        val offer = Offer(WebFile.Book("emma.epub", BookFormat.EPUB), "https://www.gutenberg.org/ebooks/158.epub3.images", "UA", null, 1_200_000)
        var folders = 0
        var saved: WebFile.Book? = null
        compose.setContent { BooklarkTheme { OfferDialog(offer, "Library › Austen", onFolder = { folders++ }, onSave = { saved = it }, onOutside = {}, onDismiss = {}) } }
        settle()
        compose.onNodeWithText("“emma.epub” · 1.2 MB · EPUB").assertExists()
        captureScreenRoboImage("build/shots/browser_save.png")
        compose.onNodeWithText("Library › Austen").performClick()
        compose.onNodeWithText("Download").performClick()
        assertEquals(1, folders)
        assertEquals(offer.file, saved)
    }

    @Test fun otherFilesGoToThePhonesBrowser() {
        val offer = Offer(WebFile.Other("reading-list.xlsx"), "https://example.org/reading-list.xlsx", "UA", null, null)
        var outside = 0
        compose.setContent { BooklarkTheme { OfferDialog(offer, "Library", onFolder = {}, onSave = {}, onOutside = { outside++ }, onDismiss = {}) } }
        settle()
        captureScreenRoboImage("build/shots/browser_not_a_book.png")
        compose.onNodeWithText("Open in the phone's browser").performClick()
        assertEquals(1, outside)
    }

    @Test fun addingALoan() {
        val emma = CatalogEntry("emma00aust", "Emma", listOf("Jane Austen"))
        var added: Long? = null
        compose.setContent { BooklarkTheme { BorrowDialog(BorrowView("emma00aust", book = emma), covers, onAdd = { added = it }, onRemove = {}, onDismiss = {}) } }
        settle()
        compose.onNodeWithText("14 days").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/browser_borrow.png")
        compose.onNodeWithText("Add").performClick()
        assertEquals(ArchiveLoans.FORTNIGHT, added)
    }

    @Test fun aPageThatIsntALoanSaysSo() {
        compose.setContent {
            BooklarkTheme {
                BorrowDialog(
                    BorrowView("americana", error = "This page isn't a book the Archive lends. Open the book's own page, then add it."),
                    covers, onAdd = {}, onRemove = {}, onDismiss = {},
                )
            }
        }
        settle()
        compose.onNodeWithText("isn't a book the Archive lends", substring = true).assertExists()
    }

    @Test fun borrowedBooksAtTheTopOfTheLibrary() {
        val now = 1_765_200_000_000L // 8 December 2025, 13:20 UTC
        val loans = listOf(
            LoanEntity("prideprejudice0000aust", "Pride and Prejudice", "Jane Austen", now - ArchiveLoans.FORTNIGHT, now - 60_000),
            LoanEntity("emma00aust", "Emma", "Jane Austen", now - 20 * 60_000, now + 40 * 60_000),
            LoanEntity("persuasion00aust", "Persuasion", "Jane Austen", now - ArchiveLoans.HOUR * 24 * 4, now + ArchiveLoans.HOUR * 24 * 10),
        )
        var opened: String? = null
        var removing: String? = null
        compose.setContent {
            BooklarkTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    BorrowedRow(loans, now, covers, onShelf = false, onOpen = { opened = it.item }, onRemove = { removing = it.item })
                }
            }
        }
        settle()
        compose.onNodeWithText("Loan ended").assertExists()
        compose.onNodeWithText(loanCaption(context, now + 40 * 60_000, now)).assertExists()
        compose.onNodeWithText("Until Dec 18").assertExists()
        captureScreenRoboImage("build/shots/browser_borrowed.png")
        compose.onNodeWithText("Emma").performClick()
        assertEquals("emma00aust", opened)
        compose.onNodeWithText("Persuasion").performTouchInput { longClick() }
        assertEquals("persuasion00aust", removing)
    }

    @Test fun loansSayWhenTheyEnd() {
        val now = 1_765_200_000_000L
        assertEquals("Loan ended", loanCaption(context, now, now))
        val soon = loanCaption(context, now + ArchiveLoans.HOUR, now)
        assert(soon.startsWith("Until 2:20")) { soon }
        assertEquals("Until Dec 22", loanCaption(context, now + ArchiveLoans.FORTNIGHT, now))
    }
}
