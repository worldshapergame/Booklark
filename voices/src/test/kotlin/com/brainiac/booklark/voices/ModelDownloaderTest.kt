package com.brainiac.booklark.voices

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

/** Models are fetched whole and checked, and a download that stopped goes on from where it was. */
class ModelDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val downloader = ModelDownloader(OkHttpClient())

    @Before fun up() { server = MockWebServer().apply { start() } }
    @After fun down() = server.close()

    private val big = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val small = "{\"ae\":1}".toByteArray()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun pack(bigSha: String = sha(big)) = ModelPack(
        "test", "Test voice", server.url("/m/").toString(),
        listOf(ModelFile("onnx/a.json", small.size.toLong(), sha(small)), ModelFile("onnx/big.onnx", big.size.toLong(), bigSha)),
        "MIT", "onnx/a.json",
    )

    private fun body(b: ByteArray) = okio.Buffer().write(b)

    @Test fun aModelIsFetchedCheckedAndMarked() = runBlocking {
        server.enqueue(MockResponse.Builder().body(body(small)).build())
        server.enqueue(MockResponse.Builder().body(body(big)).build())
        val dir = tmp.newFolder("m")
        val seen = ArrayList<Long>()
        assertFalse(downloader.installed(pack(), dir))
        downloader.fetch(pack(), dir) { done, total -> seen += done; assertEquals(pack().size, total) }
        assertTrue(downloader.installed(pack(), dir))
        assertTrue(big.contentEquals(dir.resolve("onnx/big.onnx").readBytes()))
        assertEquals(pack().size, seen.last())
        assertTrue("progress only goes forward", seen.zipWithNext().all { (a, b) -> a <= b })
        assertEquals("/m/onnx/a.json", server.takeRequest().target)
        // fetched once: asking again fetches nothing
        downloader.fetch(pack(), dir)
        assertEquals(2, server.requestCount)
    }

    @Test fun aFileKeptElsewhereIsFetchedFromThere() = runBlocking {
        server.enqueue(MockResponse.Builder().body(body(small)).build())
        server.enqueue(MockResponse.Builder().body(body(big)).build())
        val p = pack().let { it.copy(files = listOf(it.files[0], it.files[1].copy(path = "model.onnx", from = server.url("/other/rev/inference.onnx").toString()))) }
        val dir = tmp.newFolder("m")
        downloader.fetch(p, dir)
        assertTrue(downloader.installed(p, dir))
        assertTrue(big.contentEquals(dir.resolve("model.onnx").readBytes()))
        assertEquals("/m/onnx/a.json", server.takeRequest().target)
        assertEquals("/other/rev/inference.onnx", server.takeRequest().target)
    }

    @Test fun aStoppedDownloadGoesOnFromWhereItWas() = runBlocking {
        val dir = tmp.newFolder("m")
        dir.resolve("onnx").mkdirs()
        dir.resolve("onnx/a.json").writeBytes(small)
        dir.resolve("onnx/big.onnx.part").writeBytes(big.copyOf(100_000))
        assertEquals(small.size + 100_000L, downloader.present(pack(), dir))
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 100000-299999/300000").body(body(big.copyOfRange(100_000, big.size))).build())
        downloader.fetch(pack(), dir)
        assertEquals("bytes=100000-", server.takeRequest().headers["Range"])
        assertTrue(big.contentEquals(dir.resolve("onnx/big.onnx").readBytes()))
        assertTrue(downloader.installed(pack(), dir))
    }

    @Test fun aServerThatIgnoresTheRangeStartsTheFileAgain() = runBlocking {
        val dir = tmp.newFolder("m")
        dir.resolve("onnx").mkdirs()
        dir.resolve("onnx/a.json").writeBytes(small)
        dir.resolve("onnx/big.onnx.part").writeBytes(ByteArray(5000) { 7 })
        server.enqueue(MockResponse.Builder().code(200).body(body(big)).build())
        downloader.fetch(pack(), dir)
        assertTrue(big.contentEquals(dir.resolve("onnx/big.onnx").readBytes()))
    }

    @Test fun aDamagedFileIsNeverKept() = runBlocking {
        val dir = tmp.newFolder("m")
        repeat(3) { server.enqueue(MockResponse.Builder().body(body(if (it == 0) small else big)).build()) }
        val wrong = pack(bigSha = "0".repeat(64))
        val e = runCatching { downloader.fetch(wrong, dir) }.exceptionOrNull()
        assertTrue(e.toString(), e is ModelDownloadException && e.message!!.contains("damaged") && e.lasting)
        assertFalse(dir.resolve("onnx/big.onnx").exists())
        assertFalse(downloader.installed(wrong, dir))
    }

    @Test fun noConnectionKeepsWhatWasFetched() = runBlocking {
        val dir = tmp.newFolder("m")
        server.enqueue(MockResponse.Builder().body(body(small)).build())
        server.enqueue(MockResponse.Builder().code(503).build())
        val e = runCatching { downloader.fetch(pack(), dir) }.exceptionOrNull()
        assertTrue(e.toString(), e is ModelDownloadException && !e.lasting)
        assertTrue(dir.resolve("onnx/a.json").exists())
        assertFalse(downloader.installed(pack(), dir))
    }

    @Test fun aMissingFileIsNotTriedAgainAndAgain() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())
        val e = runCatching { downloader.fetch(pack(), tmp.newFolder("m")) }.exceptionOrNull()
        assertTrue(e.toString(), e is ModelDownloadException && e.lasting)
    }

    // a file the server sends packed with gzip, checked by what it unpacks to
    private val packed = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(big) } }.toByteArray()

    private fun gzipPack(sha: String = sha(big)) = ModelPack(
        "tr-en-xx", "English to Test", server.url("/m/").toString(),
        listOf(ModelFile("model.bin", big.size.toLong(), sha, from = server.url("/store/model.bin.gz").toString(), gzip = packed.size.toLong())),
        "MPL-2.0", null,
    )

    @Test fun aPackedFileIsUnpackedAndChecked() = runBlocking {
        assertTrue("the test file packs smaller", packed.size < big.size)
        server.enqueue(MockResponse.Builder().body(body(packed)).build())
        val dir = tmp.newFolder("m")
        val seen = ArrayList<Pair<Long, Long>>()
        downloader.fetch(gzipPack(), dir) { done, total -> seen += done to total }
        assertTrue(big.contentEquals(dir.resolve("model.bin").readBytes()))
        assertTrue(downloader.installed(gzipPack(), dir))
        assertEquals("progress counts what is downloaded", packed.size.toLong() to packed.size.toLong(), seen.last())
        assertEquals(listOf("model.bin", ".complete"), dir.list()!!.sorted().reversed())
        assertEquals("/store/model.bin.gz", server.takeRequest().target)
    }

    @Test fun aStoppedPackedDownloadGoesOn() = runBlocking {
        val dir = tmp.newFolder("m")
        dir.resolve("model.bin.gz.part").writeBytes(packed.copyOf(1000))
        assertEquals(1000L, downloader.present(gzipPack(), dir))
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 1000-${packed.size - 1}/${packed.size}")
            .body(body(packed.copyOfRange(1000, packed.size))).build())
        downloader.fetch(gzipPack(), dir)
        assertEquals("bytes=1000-", server.takeRequest().headers["Range"])
        assertTrue(big.contentEquals(dir.resolve("model.bin").readBytes()))
        assertEquals(packed.size.toLong(), downloader.present(gzipPack(), dir))
    }

    @Test fun aPackedFileThatUnpacksWrongIsNeverKept() = runBlocking {
        val dir = tmp.newFolder("m")
        repeat(2) { server.enqueue(MockResponse.Builder().body(body(packed)).build()) }
        val e = runCatching { downloader.fetch(gzipPack(sha = "0".repeat(64)), dir) }.exceptionOrNull()
        assertTrue(e.toString(), e is ModelDownloadException && e.lasting)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test fun aFileThatIsntGzipIsDamaged() = runBlocking {
        val dir = tmp.newFolder("m")
        repeat(2) { server.enqueue(MockResponse.Builder().body(body(big.copyOf(packed.size))).build()) }
        val e = runCatching { downloader.fetch(gzipPack(), dir) }.exceptionOrNull()
        assertTrue(e.toString(), e is ModelDownloadException && e.message!!.contains("damaged"))
        assertFalse(dir.resolve("model.bin").exists())
    }

    @Test fun theSupertonicListAddsUp() {
        val p = Packs.SUPERTONIC_3
        assertEquals(401_291_751L, p.size)
        assertTrue(p.files.all { it.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertEquals(p.files.size, p.files.map { it.path }.toSet().size)
        assertTrue(p.files.any { it.path == p.licenceFile })
        assertEquals(Supertonic.VOICES.map { "voice_styles/$it.json" }.toSet(), p.files.map { it.path }.filter { it.startsWith("voice_styles/") }.toSet())
    }
}
