package com.brainiac.booklark.update

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Booklark's builds on GitHub, against a pretend GitHub (its API, and the file host it sends downloads on to): the
 * newest build found with its note, the token sent to GitHub's API only, downloads picked up where they stopped and
 * checked, and what each refusal says.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var api: MockWebServer
    private lateinit var files: MockWebServer
    private val http = OkHttpClient()
    private val apk = Random(7).nextBytes(300_000)
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @Before fun up() {
        api = MockWebServer().apply { start() }
        files = MockWebServer().apply { start() }
    }

    @After fun down() {
        api.close()
        files.close()
    }

    private val builds get() = GitHubBuilds(http, "someone/booklark", api.url("/").toString().trimEnd('/'))

    private fun release(vararg names: String) = JSONObject().put("tag_name", "latest").put(
        "assets", JSONArray(names.mapIndexed { i, n -> JSONObject().put("id", 100 + i).put("name", n).put("size", if (n.endsWith(".apk")) apk.size else 200) }),
    ).toString()

    private fun note(code: Long = 42, digest: String = sha) = JSONObject()
        .put("versionCode", code).put("versionName", "0.1.$code").put("commit", "abc1234").put("sha256", digest).put("size", apk.size).toString()

    /** GitHub's API sending the download of a release's file on to the file host. */
    private fun sentOn(path: String) = MockResponse.Builder().code(302).addHeader("Location", files.url(path).toString()).build()

    private fun json(s: String) = MockResponse.Builder().addHeader("Content-Type", "application/json").body(s).build()

    @Test fun theNewestBuildIsFoundWithTheTokenGoingToGitHubAlone() {
        api.enqueue(json(release("bookworm.apk", "booklark.apk", "booklark.json")))
        api.enqueue(sentOn("/signed/note?sig=1"))
        files.enqueue(json(note()))
        val b = builds.newest("tok_123")
        assertEquals(42, b.versionCode)
        assertEquals("0.1.42", b.versionName)
        assertEquals("abc1234", b.commit)
        assertEquals(Build.Asset(101, "booklark.apk", apk.size.toLong()), b.apk)
        assertEquals(sha, b.sha256)

        val asked = api.takeRequest()
        assertEquals("/repos/someone/booklark/releases/tags/latest", asked.target)
        assertEquals("Bearer tok_123", asked.headers["Authorization"])
        val note = api.takeRequest()
        assertEquals("/repos/someone/booklark/releases/assets/102", note.target)
        assertEquals("application/octet-stream", note.headers["Accept"])
        assertNull("the file host gets no token", files.takeRequest().headers["Authorization"])
    }

    @Test fun aDownloadGoesOnWhereItStoppedAndIsChecked() {
        val to = tmp.newFile("booklark-42.apk").apply { writeBytes(apk.copyOfRange(0, 100_000)) }
        api.enqueue(sentOn("/signed/apk"))
        files.enqueue(
            MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 100000-299999/300000")
                .body(okio.Buffer().write(apk.copyOfRange(100_000, apk.size))).build(),
        )
        val seen = mutableListOf<Long>()
        builds.download(build(), "tok_123", to) { seen += it }
        assertTrue(to.readBytes().contentEquals(apk))
        assertEquals(apk.size.toLong(), seen.last())
        val got = files.takeRequest()
        assertEquals("bytes=100000-", got.headers["Range"])
        assertNull(got.headers["Authorization"])
    }

    @Test fun aDownloadThatDoesNotMatchIsThrownAway() {
        val to = File(tmp.root, "booklark-42.apk")
        api.enqueue(sentOn("/signed/apk"))
        files.enqueue(MockResponse.Builder().body(okio.Buffer().write(apk.copyOf().also { it[5] = (it[5] + 1).toByte() })).build())
        val e = refused { builds.download(build(), "tok_123", to) }
        assertEquals(UpdateException.Reason.BROKEN, e.reason)
        assertFalse(to.exists())
    }

    @Test fun eachRefusalSaysWhatToDo() {
        api.enqueue(MockResponse.Builder().code(401).build())
        assertEquals(UpdateException.Reason.BAD_TOKEN, refused { builds.newest("old") }.reason)
        api.enqueue(MockResponse.Builder().code(404).build())
        refused { builds.newest("narrow") }.let {
            assertEquals(UpdateException.Reason.NO_ACCESS, it.reason)
            assertTrue(it.message, it.message!!.contains("someone/booklark"))
        }
        api.enqueue(MockResponse.Builder().code(403).addHeader("x-ratelimit-remaining", "0").build())
        assertEquals(UpdateException.Reason.WAIT, refused { builds.newest("busy") }.reason)
        // a build from before builds said their version
        api.enqueue(json(release("booklark.apk")))
        assertEquals(UpdateException.Reason.NO_BUILD, refused { builds.newest("tok") }.reason)
    }

    @Test fun aNewerBuildWaitsForWifiAnOlderOneIsNoUpdate() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vault = object : Vault {
            var kept: String? = null
            override fun read() = kept
            override fun write(secret: String?) { kept = secret }
        }
        val updates = Updates(app, http, vault, builds, enabled = true)
        assertTrue("nothing without a token", updates.check() is UpdateState.Idle)
        updates.setToken("  tok_123  ")
        assertEquals("tok_123", vault.kept)
        assertTrue(updates.hasToken.value)

        // this copy is version 1
        api.enqueue(json(release("booklark.apk", "booklark.json")))
        api.enqueue(sentOn("/n1"))
        files.enqueue(json(note(code = 42)))
        val found = updates.check(Updates.Download.NEVER)
        assertTrue("$found", found is UpdateState.Available && found.build.versionCode == 42L)

        api.enqueue(json(release("booklark.apk", "booklark.json")))
        api.enqueue(sentOn("/n2"))
        files.enqueue(json(note(code = 1)))
        assertTrue(updates.check(Updates.Download.NOW) is UpdateState.UpToDate)

        api.enqueue(MockResponse.Builder().code(401).build())
        val failed = updates.check()
        assertTrue("$failed", failed is UpdateState.Failed && failed.badToken)

        updates.setToken(null)
        assertFalse(updates.hasToken.value)
        assertNull(vault.kept)
    }

    private fun build() = Build(42, "0.1.42", "abc1234", Build.Asset(101, "booklark.apk", apk.size.toLong()), sha)

    private fun refused(block: () -> Unit): UpdateException {
        try {
            block()
        } catch (e: UpdateException) {
            return e
        }
        fail("it should have been refused")
        error("unreachable")
    }
}
