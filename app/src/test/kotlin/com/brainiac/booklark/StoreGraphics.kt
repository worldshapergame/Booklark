package com.brainiac.booklark

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.sources.BookFile
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.data.ShelfWood
import com.brainiac.booklark.sources.Catalog
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.common.Art
import com.brainiac.booklark.ui.library.VoicesScreen
import com.brainiac.booklark.ui.sources.FindBooksScreen
import com.brainiac.booklark.ui.sources.FindView
import com.brainiac.booklark.ui.theme.BooklarkTheme
import com.brainiac.booklark.voices.Packs
import com.brainiac.booklark.voices.SupertonicSpeed
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Made only when asked: `BOOKLARK_STORE_GRAPHICS=1 gradle :app:testDebugUnitTest --tests '*Store*'`. */
private fun asked() = assumeTrue("store graphics are made only when asked", System.getenv("BOOKLARK_STORE_GRAPHICS") != null)

/** Where they go: app/build/store. */
private const val OUT = "build/store"

/** Play's phone screenshots: 9:16, 1080 × 1920. */
private const val PHONE = "w360dp-h640dp-xxhdpi"

/** The width and height of the PNG at [path]. */
private fun sizeOf(path: String): Pair<Int, Int> {
    val head = File(path).inputStream().use { it.readNBytes(24) }
    fun int(at: Int) = (head[at].toInt() and 0xff shl 24) or (head[at + 1].toInt() and 0xff shl 16) or
        (head[at + 2].toInt() and 0xff shl 8) or (head[at + 3].toInt() and 0xff)
    return int(16) to int(20)
}

/**
 * What Google Play shows of Booklark besides its text (store/play-console.md): the 512-pixel icon, the 1024 × 500
 * feature graphic, and phone screenshots of the screens that need no book page drawn (MuPDF doesn't run on the JVM;
 * pages are shot on a phone).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
@OptIn(ExperimentalRoborazziApi::class)
class StoreGraphics {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun onlyWhenAsked() = asked()

    private fun settle() {
        repeat(8) { compose.waitForIdle(); Thread.sleep(120) }
    }

    /** The launcher icon's two layers, the 72 dp a launcher shows of their 108 filling [size]. */
    @androidx.compose.runtime.Composable
    private fun AppIcon(size: Dp, modifier: Modifier = Modifier) {
        val shape = RoundedCornerShape(size * 0.22f)
        Box(modifier.size(size).shadow(14.dp, shape).clip(shape), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(size * 1.5f))
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(size * 1.5f))
        }
    }

    /** Play's icon: 512 × 512, square (Play rounds it), the part of the layers a launcher shows. */
    @Test fun icon() {
        val size = 512
        val bleed = size / 4 // 18 of 72 dp: the layers are 108 dp, a launcher shows the middle 72
        val icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(icon)
        for (id in listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
            context.getDrawable(id)!!.mutate().apply { setBounds(-bleed, -bleed, size + bleed, size + bleed) }.draw(canvas)
        }
        File(OUT).mkdirs()
        File("$OUT/icon-512.png").outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals(512 to 512, sizeOf("$OUT/icon-512.png"))
    }

    /** Play's feature graphic, 1024 × 500: the library's walnut wall, the icon, the name and what it does. */
    @Config(qualifiers = "w512dp-h250dp-xhdpi")
    @Test fun featureGraphic() {
        val wall: ImageBitmap = runBlocking { Art.wall(1024, 500, ShelfWood.WALNUT) }
        val cream = Color(0xFFF6EBD3)
        compose.setContent {
            BooklarkTheme {
                Box(Modifier.fillMaxSize()) {
                    Image(wall, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0x40000000), Color(0xB0140C06)))))
                    Row(Modifier.fillMaxSize().padding(horizontal = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(124.dp)
                        Spacer(Modifier.width(30.dp))
                        Column {
                            Text("Booklark", color = cream, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 50.sp, maxLines = 1, softWrap = false)
                            Spacer(Modifier.height(2.dp))
                            Text("Read · Listen · Scan · Translate", color = cream, fontSize = 16.sp, maxLines = 1, softWrap = false)
                            Spacer(Modifier.height(6.dp))
                            Text("All on your phone", color = cream.copy(alpha = 0.8f), fontSize = 15.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        settle()
        compose.onRoot().captureRoboImage("$OUT/feature-graphic.png")
        assertEquals(1024 to 500, sizeOf("$OUT/feature-graphic.png"))
    }

    private fun book(title: String, author: String, year: Int, language: String = "en") = CatalogEntry(
        id = title, title = title, authors = listOf(author), language = language, year = year,
        cover = "https://covers.test/" + java.net.URLEncoder.encode(title, "UTF-8").replace("+", "%20") + ".jpg",
        files = listOf(BookFile("https://books.test/$title.epub", "application/epub+zip", BookFormat.EPUB, 512_000)),
    )

    /** Find books: Project Gutenberg's most downloaded, covers painted here. */
    @Config(qualifiers = PHONE)
    @Test fun findBooks() {
        val covers = ImageLoader.Builder(context).components { add(FindBooksShots.PaintedCovers()) }.build()
        val list = listOf(
            book("Pride and Prejudice", "Jane Austen", 1813),
            book("Frankenstein", "Mary Wollstonecraft Shelley", 1818),
            book("Moby Dick; Or, The Whale", "Herman Melville", 1851),
            book("Alice's Adventures in Wonderland", "Lewis Carroll", 1865),
            book("The Adventures of Sherlock Holmes", "Arthur Conan Doyle", 1892),
            book("Le Comte de Monte-Cristo", "Alexandre Dumas", 1846, "fr"),
            book("A Tale of Two Cities", "Charles Dickens", 1859),
        )
        val view = FindView(listOf(Catalog.ALL) + Catalog.BUILT_IN, Catalog.GUTENBERG, heading = "Most downloaded", entries = list)
        compose.setContent {
            BooklarkTheme {
                FindBooksScreen(view, covers, onClose = {}, onBack = {}, onPick = {}, onRemove = {}, onQuery = {}, onSearch = {},
                    onOpen = {}, onMore = {}, onRetry = {}, onAdd = {})
            }
        }
        settle()
        compose.onRoot().captureRoboImage("$OUT/phone-2-find-books.png")
        assertEquals(1080 to 1920, sizeOf("$OUT/phone-2-find-books.png"))
    }

    /** Voices and models: Supertonic downloaded and timed. */
    @Config(qualifiers = PHONE)
    @Test fun voices() {
        compose.setContent {
            BooklarkTheme {
                VoicesScreen(Packs.SUPERTONIC_3, VoiceModels.State.Ready(SupertonicSpeed(withEight = 3.2, withFour = 5.8)), true, {}, onDownload = {}, onStop = {})
            }
        }
        settle()
        compose.onRoot().captureRoboImage("$OUT/phone-3-voices.png")
        assertEquals(1080 to 1920, sizeOf("$OUT/phone-3-voices.png"))
    }
}

/** The library with the sample books, as Booklark opens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
@OptIn(ExperimentalRoborazziApi::class)
class StoreLibraryShots {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val graph get() = (compose.activity.application as BooklarkApp).graph

    @Before fun onlyWhenAsked() = asked()

    private fun settle() {
        repeat(8) { compose.waitForIdle(); Thread.sleep(150) }
    }

    @Test fun library() {
        runBlocking { Samples.seed(graph.db, graph.storage) }
        settle()
        compose.onRoot().captureRoboImage("$OUT/phone-1-library.png")
        assertEquals(1080 to 1920, sizeOf("$OUT/phone-1-library.png"))
    }
}
