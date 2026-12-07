package com.worldshaper.bookworm

import com.worldshaper.bookworm.speech.Backoff
import com.worldshaper.bookworm.speech.EdgeProtocol
import com.worldshaper.bookworm.speech.EdgeToken
import com.worldshaper.bookworm.speech.EdgeVoices
import com.worldshaper.bookworm.speech.SpeechUnavailable
import com.worldshaper.bookworm.speech.Stretch
import com.worldshaper.bookworm.speech.Voice
import com.worldshaper.bookworm.speech.WordAt
import com.worldshaper.bookworm.speech.candidates
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.Proxy
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Microsoft Edge's online voices: the messages, a fake of the service that answers as the real one does (what it
 * was sent is checked, and the words come back on the right letters), the order voices are tried in, leaving an
 * engine alone after it fails, and the stretch that makes speech faster than the service can.
 */
class EdgeTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).readTimeout(5, TimeUnit.SECONDS).build()

    /** Monday 7 December 2026, 10:00:00 UTC. */
    private var now = 1_796_637_600_000L

    @Before fun up() { server = MockWebServer().apply { start() } }
    @After fun down() { server.close() }

    private fun edge(decode: (ByteArray) -> Pair<ShortArray, Int> = { b -> ShortArray(b.size * 4) { 1000 } to 24_000 }, files: File = tmp.root) = EdgeVoices(
        files, client = client, decode = decode, clock = { now },
        synthesize = server.url("/consumer/speech/synthesize/readaloud/edge/v1"),
        voiceList = server.url("/consumer/speech/synthesize/readaloud/voices/list"),
    )

    private val ava = Voice(EdgeVoices.ID, "en-US-AvaMultilingualNeural", "Ava (multilingual)", "en-US", online = true, multilingual = true)

    // ---- the messages ----

    @Test fun ratesAndPitches() {
        assertEquals("+0%", EdgeProtocol.rate(1f))
        assertEquals("+25%", EdgeProtocol.rate(1.25f))
        assertEquals("-50%", EdgeProtocol.rate(0.5f))
        assertEquals("+100%", EdgeProtocol.rate(2f))
        assertEquals("+100%", EdgeProtocol.rate(3f))
        assertEquals(1f, EdgeProtocol.stretch(1.8f))
        assertEquals(1.5f, EdgeProtocol.stretch(3f), 1e-6f)
        assertEquals("+0Hz", EdgeProtocol.pitch(1f))
        assertEquals("-15Hz", EdgeProtocol.pitch(0.9f))
        assertEquals("+30Hz", EdgeProtocol.pitch(1.2f))
    }

    @Test fun textIsCleanedAndEscaped() {
        assertEquals("a b\tc\nd", EdgeProtocol.clean("a\u0001b\tc\nd"))
        assertEquals("Tom &amp; Jerry &lt;3 &gt;", EdgeProtocol.escape("Tom & Jerry <3 >"))
        assertEquals("Tom & Jerry <3>", EdgeProtocol.unescape("Tom &amp; Jerry &lt;3&gt;"))
        assertEquals("Mon Dec 07 2026 10:00:00 GMT+0000 (Coordinated Universal Time)", EdgeProtocol.date(now))
    }

    @Test fun longTextIsSentInPieces() {
        val text = (1..900).joinToString(" ") { "word$it" }
        val pieces = EdgeProtocol.split(text, 1000)
        assertTrue(pieces.size > 1)
        for ((start, piece) in pieces) {
            assertEquals(piece, text.substring(start, start + piece.length))
            assertTrue(EdgeProtocol.escape(piece).toByteArray().size <= 1000)
        }
        // nothing lost, and cut between words
        assertEquals(text, pieces.joinToString("") { it.second })
        assertTrue(pieces.dropLast(1).all { it.second.endsWith(" ") })
        // escaping counts, and letters of more than one byte too
        assertTrue(EdgeProtocol.split("&".repeat(300), 1000).all { EdgeProtocol.escape(it.second).length <= 1000 })
        assertEquals(1, EdgeProtocol.split("città è già qui", 1000).size)
    }

    @Test fun framesAreRead() {
        val (h, body) = EdgeProtocol.text("X-RequestId:abc\r\nPath:audio.metadata\r\n\r\n{\"Metadata\":[]}")
        assertEquals("audio.metadata", h["Path"])
        assertEquals("{\"Metadata\":[]}", body)
        val (bh, data) = EdgeProtocol.binary(frame("Path:audio\r\nContent-Type:audio/mpeg\r\n", byteArrayOf(1, 2, 3)))!!
        assertEquals("audio", bh["Path"])
        assertEquals("audio/mpeg", bh["Content-Type"])
        assertEquals(listOf<Byte>(1, 2, 3), data.toList())
        assertEquals(null, EdgeProtocol.binary(byteArrayOf(0, 50, 1)))
    }

    @Test fun wordsLandOnTheirLetters() {
        val text = "The orchard kept its silence, & the river ran high."
        val b = EdgeProtocol.boundaries(metadata(SAMPLE_WORDS))
        assertEquals(10, b.size)
        assertEquals("&", b[5].text)
        val words = EdgeProtocol.place(text, 100, b, 24_000, frameOffset = 10)
        assertEquals(10, words.size)
        assertEquals(WordAt(100, 103, 700_000L.toInt() * 24 / 10_000 + 10), words[0])
        for (w in words) assertEquals(b[words.indexOf(w)].text, text.substring(w.start - 100, w.end - 100))
        // a word said differently from how it's written is left out, and the rest still found
        val odd = EdgeProtocol.place("Dr. Smith came", 0, listOf(EdgeProtocol.Boundary("Doctor", 0, 1), EdgeProtocol.Boundary("Smith", 10, 1)), 24_000)
        assertEquals(listOf(WordAt(4, 9, 0)), odd)
    }

    @Test fun voicesAreNamedAndRanked() {
        assertEquals("Ava (multilingual)", EdgeProtocol.nameOf("en-US-AvaMultilingualNeural", "en-US"))
        assertEquals("Isabella", EdgeProtocol.nameOf("it-IT-IsabellaNeural", "it-IT"))
        assertEquals("Xiaobei", EdgeProtocol.nameOf("zh-CN-liaoning-XiaobeiNeural", "zh-CN-liaoning"))
        val voices = EdgeProtocol.voices(VOICE_LIST)
        assertEquals(listOf("Ana", "Aria", "Ava (multilingual)", "Isabella"), voices.map { it.name })
        val (ana, aria, ava, isabella) = voices
        assertTrue(ava.multilingual && ava.online && ava.female == true && ava.engine == "edge")
        assertTrue(ava.quality > aria.quality && aria.quality > isabella.quality && isabella.quality > ana.quality)
        assertEquals("edge:en-US-AvaMultilingualNeural", ava.key)
        assertEquals(emptyList<Voice>(), EdgeProtocol.voices("not json"))
    }

    // ---- the service, faked ----

    /** The service's side of one connection: what it was sent, and the answer to the SSML. */
    private class Fake(val answer: (WebSocket) -> Unit) : WebSocketListener() {
        val got: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun onMessage(webSocket: WebSocket, text: String) {
            got += text
            if ("Path:ssml" in text) answer(webSocket)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    private fun speaks(words: String = SAMPLE_WORDS, audio: ByteArray = ByteArray(6000) { it.toByte() }) = Fake { ws ->
        ws.send("X-RequestId:x\r\nContent-Type:application/json; charset=utf-8\r\nPath:turn.start\r\n\r\n{}")
        ws.send("X-RequestId:x\r\nContent-Type:application/json; charset=utf-8\r\nPath:audio.metadata\r\n\r\n" + metadata(words))
        for (i in audio.indices step 1000) {
            ws.send(frame("X-RequestId:x\r\nContent-Type:audio/mpeg\r\nX-StreamId:y\r\nPath:audio\r\n", audio.copyOfRange(i, minOf(audio.size, i + 1000))).toByteString())
        }
        ws.send(frame("X-RequestId:x\r\nX-StreamId:y\r\nPath:audio\r\n", ByteArray(0)).toByteString())
        ws.send("X-RequestId:x\r\nContent-Type:application/json; charset=utf-8\r\nPath:turn.end\r\n\r\n{}")
    }

    private fun upgrade(fake: Fake) = MockResponse.Builder().webSocketUpgrade(fake).build()

    @Test fun saysASentence() = runBlocking {
        val fake = speaks()
        server.enqueue(upgrade(fake))
        var mp3 = 0
        val text = "The orchard kept its silence, & the river ran high."
        val sound = edge(decode = { b -> mp3 = b.size; ShortArray(b.size * 4) { 1000 } to 24_000 }).say(text, ava, 1.25f, 0.9f)

        // the connection: Edge's token, version and headers
        val r = server.takeRequest()
        assertEquals("/consumer/speech/synthesize/readaloud/edge/v1", r.url.encodedPath)
        assertEquals(EdgeToken.CLIENT_TOKEN, r.url.queryParameter("TrustedClientToken"))
        assertEquals(EdgeToken.at(now / 1000.0), r.url.queryParameter("Sec-MS-GEC"))
        assertTrue(r.url.queryParameter("Sec-MS-GEC")!!.matches(Regex("[0-9A-F]{16}-[0-9A-F]{64}")))
        assertEquals("2-143.0.3650.75", r.url.queryParameter("Sec-MS-GEC-Version"))
        assertTrue(r.url.queryParameter("ConnectionId")!!.matches(Regex("[0-9a-f]{32}")))
        assertEquals(EdgeProtocol.ORIGIN, r.headers["Origin"])
        assertTrue(r.headers["User-Agent"]!!.endsWith("Edg/143.0.0.0"))
        assertTrue(r.headers["Cookie"]!!.matches(Regex("muid=[0-9A-F]{32};")))

        // what was sent: the settings, then the SSML
        assertEquals(2, fake.got.size)
        val (config, ssml) = fake.got
        assertTrue(config.startsWith("X-Timestamp:Mon Dec 07 2026 10:00:00 GMT+0000 (Coordinated Universal Time)\r\n"))
        assertTrue("Path:speech.config" in config && "\"wordBoundaryEnabled\":\"true\"" in config && "audio-24khz-48kbitrate-mono-mp3" in config)
        assertTrue("Path:ssml\r\n" in ssml && "Content-Type:application/ssml+xml" in ssml && "X-Timestamp:Mon Dec 07 2026 10:00:00 GMT+0000 (Coordinated Universal Time)Z" in ssml)
        assertTrue(ssml.endsWith(
            "<voice name='en-US-AvaMultilingualNeural'><prosody pitch='-15Hz' rate='+25%' volume='+0%'>" +
                "The orchard kept its silence, &amp; the river ran high.</prosody></voice></speak>",
        ))

        // what came back: all the sound, and the words on their letters
        assertEquals(6000, mp3)
        assertEquals(24_000, sound.pcm.size)
        assertEquals(10, sound.words.size)
        assertEquals(WordAt(4, 11, 2_000_000 * 24 / 10_000), sound.words[1])
        assertEquals("&", text.substring(sound.words[5].start, sound.words[5].end))
    }

    @Test fun fasterThanTheServiceIsStretched() = runBlocking {
        val fake = speaks()
        server.enqueue(upgrade(fake))
        val tone = ShortArray(48_000) { (sin(2 * PI * 200 * it / 24_000) * 8000).toInt().toShort() }
        val sound = edge(decode = { tone to 24_000 }).say("The orchard kept its silence, & the river ran high.", ava, 3f, 1f)
        assertTrue("rate='+100%'" in fake.got[1])
        assertEquals(32_000, sound.pcm.size)
        // the words move with the sound
        assertEquals((2_000_000 * 24 / 10_000) * 2 / 3.0, sound.words[1].frame.toDouble(), 2.0)
    }

    @Test fun aClockThatIsOffIsSetByTheService() = runBlocking {
        server.enqueue(MockResponse.Builder().code(403).addHeader("Date", "Mon, 07 Dec 2026 12:00:00 GMT").build())
        server.enqueue(upgrade(speaks()))
        val e = edge()
        e.say("The orchard kept its silence, & the river ran high.", ava, 1f, 1f)
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals(EdgeToken.at(now / 1000.0), first.url.queryParameter("Sec-MS-GEC"))
        assertEquals(2 * 3600_000L, e.skew)
        assertEquals(EdgeToken.at(now / 1000.0 + 7200), second.url.queryParameter("Sec-MS-GEC"))
    }

    @Test fun refusedTwiceIsGivenUp() = runBlocking {
        repeat(2) { server.enqueue(MockResponse.Builder().code(403).addHeader("Date", "Mon, 07 Dec 2026 12:00:00 GMT").build()) }
        try {
            edge().say("Hello there.", ava, 1f, 1f)
            fail("it said it")
        } catch (e: SpeechUnavailable) {
            assertTrue(e.engineDown)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun lettingGoTooSoonIsTriedAgain() = runBlocking {
        server.enqueue(upgrade(Fake { it.close(1011, "Internal error") }))
        server.enqueue(upgrade(speaks()))
        val sound = edge().say("The orchard kept its silence, & the river ran high.", ava, 1f, 1f)
        assertEquals(10, sound.words.size)
        assertEquals(2, server.requestCount)

        // and given up after three tries
        repeat(3) { server.enqueue(upgrade(Fake { it.close(1011, "Internal error") })) }
        try {
            edge().say("Hello there.", ava, 1f, 1f)
            fail("it said it")
        } catch (e: SpeechUnavailable) {
            assertTrue(e.engineDown)
        }
        assertEquals(5, server.requestCount)
    }

    @Test fun aVoiceThatIsNotThereIsNotAskedForAgain() = runBlocking {
        // as the real service answers
        server.enqueue(upgrade(Fake { it.close(1007, "Unsupported voice xx-XX-NobodyNeural.") }))
        val e = edge()
        val nobody = ava.copy(id = "xx-XX-NobodyNeural", name = "Nobody")
        repeat(2) {
            try {
                e.say("Hello there.", nobody, 1f, 1f)
                fail("it said it")
            } catch (x: SpeechUnavailable) {
                // the service is there: only this voice is refused
                assertFalse(x.engineDown)
            }
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun noServiceIsOutOfReach() = runBlocking {
        server.close()
        try {
            edge().say("Hello there.", ava, 1f, 1f)
            fail("it said it")
        } catch (e: SpeechUnavailable) {
            assertTrue(e.engineDown)
        }
    }

    @Test fun theVoiceListIsKept() = runBlocking {
        server.enqueue(MockResponse.Builder().body(VOICE_LIST).build())
        val first = edge().voices()
        assertEquals(4, first.size)
        val r: RecordedRequest = server.takeRequest()
        assertEquals("/consumer/speech/synthesize/readaloud/voices/list", r.url.encodedPath)
        assertEquals(EdgeToken.CLIENT_TOKEN, r.url.queryParameter("trustedclienttoken"))
        assertEquals(EdgeToken.at(now / 1000.0), r.url.queryParameter("Sec-MS-GEC"))
        assertEquals("2-143.0.3650.75", r.url.queryParameter("Sec-MS-GEC-Version"))
        assertTrue("\"Microsoft Edge\";v=\"143\"" in r.headers["Sec-CH-UA"]!!)
        val kept = File(tmp.root, "edge-voices.json")
        assertTrue(kept.isFile)

        // within the week, not asked for again
        kept.setLastModified(now - 24 * 3600_000L)
        assertEquals(first, edge().voices())
        assertEquals(1, server.requestCount)

        // older, asked for; out of reach, the old list still does
        kept.setLastModified(now - 30 * 24 * 3600_000L)
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(first, edge().voices())
        assertEquals(2, server.requestCount)

        // never fetched and out of reach: none
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(emptyList<Voice>(), edge(files = tmp.newFolder()).voices())
    }

    // ---- which voice, and leaving engines alone ----

    private val edgeVoices = listOf(
        Voice("edge", "en-US-AnaNeural", "Ana", "en-US", true, true, 700),
        Voice("edge", "en-US-AriaNeural", "Aria", "en-US", true, true, 1020),
        Voice("edge", "en-US-AvaMultilingualNeural", "Ava (multilingual)", "en-US", true, true, 1040, multilingual = true),
        Voice("edge", "it-IT-IsabellaNeural", "Isabella", "it-IT", true, true, 1000),
        Voice("edge", "it-IT-GiuseppeMultilingualNeural", "Giuseppe (multilingual)", "it-IT", true, false, 1040, multilingual = true),
    )
    private val phoneVoices = listOf(
        Voice("system", "en-us-x", "X", "en-US", quality = 400),
        Voice("system", "it-it-y", "Y", "it-IT", quality = 300),
        Voice("system", "ja-jp-z", "Z", "ja-JP", quality = 300),
    )

    @Test fun whoSaysWhat() {
        val both = listOf(edgeVoices, phoneVoices)
        fun ids(l: List<Voice>) = l.map { it.id }
        // the book's language: each engine's best, online first
        assertEquals(listOf("en-US-AvaMultilingualNeural", "en-us-x"), ids(candidates(both, "en-US", "en", { null })))
        // a passage in Italian of an English book: the book's multilingual voice keeps reading it
        assertEquals(listOf("en-US-AvaMultilingualNeural", "it-IT-GiuseppeMultilingualNeural", "it-it-y"), ids(candidates(both, "it", "en", { null })))
        // unless a voice is chosen for Italian, which comes first whichever engine it is
        val chosen = mapOf("it" to "system:it-it-y")
        assertEquals(listOf("it-it-y", "it-IT-GiuseppeMultilingualNeural"), ids(candidates(both, "it", "en", { chosen[it] })))
        // the book's voice chosen and not multilingual: Italian is read by an Italian voice
        val aria = mapOf("en" to "edge:en-US-AriaNeural")
        assertEquals(listOf("it-IT-GiuseppeMultilingualNeural", "it-it-y"), ids(candidates(both, "it", "en", { aria[it] })))
        assertEquals(listOf("en-US-AriaNeural", "en-us-x"), ids(candidates(both, "en", "en", { aria[it] })))
        // the online voices out of reach: only the phone's
        assertEquals(listOf("ja-jp-z"), ids(candidates(listOf(phoneVoices), "ja", "en", { null })))
        // no voice for the language: the book's language's
        assertEquals(listOf("en-us-x"), ids(candidates(listOf(phoneVoices), "ko", "en", { null })))
        assertEquals(emptyList<String>(), ids(candidates(listOf(emptyList()), "ko", "en", { null })))
    }

    @Test fun aFailingEngineIsLeftAlone() {
        var t = 0L
        val b = Backoff({ t })
        assertTrue(b.ready("edge"))
        assertTrue(b.failed("edge"))
        assertFalse(b.ready("edge"))
        assertTrue(b.ready("system"))
        t = 29_999; assertFalse(b.ready("edge"))
        t = 30_000; assertTrue(b.ready("edge"))
        // failing again: twice as long, up to five minutes
        assertFalse(b.failed("edge"))
        t += 59_999; assertFalse(b.ready("edge"))
        t += 1; assertTrue(b.ready("edge"))
        repeat(5) { b.failed("edge") }
        t += 299_999; assertFalse(b.ready("edge"))
        t += 1; assertTrue(b.ready("edge"))
        // working again: forgiven
        assertTrue(b.worked("edge"))
        assertFalse(b.worked("edge"))
        assertTrue(b.failed("edge"))
        t += 30_000; assertTrue(b.ready("edge"))
    }

    // ---- faster speech ----

    @Test fun stretchingKeepsThePitch() {
        val rate = 24_000
        val tone = ShortArray(rate * 2) { (sin(2 * PI * 220 * it / rate) * 9000).toInt().toShort() }
        for (factor in listOf(1.25f, 1.5f, 2f)) {
            val out = Stretch.faster(tone, rate, factor)
            assertEquals((tone.size / factor).toInt(), out.size)
            val middle = out.copyOfRange(out.size / 4, out.size * 3 / 4)
            assertEquals("pitch at ×$factor", 220.0, frequency(middle, rate), 220 * 0.03)
            assertEquals("loudness at ×$factor", rms(tone), rms(middle), rms(tone) * 0.15)
        }
        // nothing to do
        assertTrue(Stretch.faster(tone, rate, 1f) === tone)
    }

    private fun frequency(pcm: ShortArray, rate: Int): Double {
        var crossings = 0
        for (i in 1 until pcm.size) if ((pcm[i - 1] < 0) != (pcm[i] < 0)) crossings++
        return crossings / 2.0 / (pcm.size.toDouble() / rate)
    }

    private fun rms(pcm: ShortArray) = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)

    // ---- the real service, only when asked for (BOOKWORM_LIVE=1) ----

    @Test fun theRealService() = runBlocking {
        assumeTrue("set BOOKWORM_LIVE=1 to reach the real service", System.getenv("BOOKWORM_LIVE") == "1")
        var mp3 = ByteArray(0)
        val real = EdgeVoices(tmp.root, decode = { b -> mp3 = b; ShortArray(b.size * 4) to 24_000 })
        val voices = real.voices()
        assertTrue("${voices.size} voices", voices.size > 200)
        assertTrue(voices.count { it.multilingual } >= 4)
        val voice = voices.first { it.id == "en-US-AvaMultilingualNeural" }
        val text = "The orchard kept its silence, & the river ran high."
        val sound = real.say(text, voice, 1.25f, 1f)
        // MP3: frames start with eleven set bits
        assertTrue("${mp3.size} bytes", mp3.size > 5000)
        assertTrue((mp3[0].toInt() and 0xFF) == 0xFF && (mp3[1].toInt() and 0xE0) == 0xE0)
        val said = sound.words.map { text.substring(it.start, it.end) }
        assertEquals(listOf("The", "orchard", "kept", "its", "silence", "&", "the", "river", "ran", "high"), said)
        assertTrue(sound.words.zipWithNext().all { (a, b) -> a.frame < b.frame })
        // and a voice that can't be had is refused, not hung on
        try {
            real.say("Hello.", voice.copy(id = "xx-XX-NobodyNeural"), 1f, 1f)
            fail("a voice that isn't there spoke")
        } catch (e: SpeechUnavailable) {
            println("no such voice: ${e.message}")
        }
    }

    companion object {
        /** The words Edge's Ava (multilingual) said in "The orchard kept its silence, & the river ran high." at +25%. */
        const val SAMPLE_WORDS = "The 700000 800000|orchard 2000000 4500000|kept 6600000 1800000|its 8700000 800000|" +
            "silence 9600000 6000000|&amp; 17200000 1300000|the 18700000 500000|river 19300000 4000000|ran 24300000 1800000|high 26300000 4000000"

        fun metadata(words: String): String = "{\"Metadata\":[" + words.split('|').joinToString(",") { w ->
            val (text, offset, duration) = w.split(' ')
            "{\"Type\":\"WordBoundary\",\"Data\":{\"Offset\":$offset,\"Duration\":$duration,\"text\":{\"Text\":\"$text\",\"Length\":${text.length},\"BoundaryType\":\"WordBoundary\"}}}"
        } + ",{\"Type\":\"SessionEnd\",\"Data\":{\"Offset\":31000000}}]}"

        fun frame(headers: String, data: ByteArray): ByteArray {
            val h = headers.toByteArray()
            return byteArrayOf((h.size shr 8).toByte(), h.size.toByte()) + h + data
        }

        /** Four voices of the real list, as it gives them. */
        val VOICE_LIST = """[
 {"Name":"Microsoft Server Speech Text to Speech Voice (en-US, AnaNeural)","ShortName":"en-US-AnaNeural","Gender":"Female","Locale":"en-US","SuggestedCodec":"audio-24khz-48kbitrate-mono-mp3","FriendlyName":"Microsoft Ana Online (Natural) - English (United States)","Status":"GA","VoiceTag":{"ContentCategories":["Cartoon","Conversation"],"VoicePersonalities":["Cute"]}},
 {"Name":"Microsoft Server Speech Text to Speech Voice (en-US, AriaNeural)","ShortName":"en-US-AriaNeural","Gender":"Female","Locale":"en-US","SuggestedCodec":"audio-24khz-48kbitrate-mono-mp3","FriendlyName":"Microsoft Aria Online (Natural) - English (United States)","Status":"GA","VoiceTag":{"ContentCategories":["News","Novel"],"VoicePersonalities":["Positive","Confident"]}},
 {"Name":"Microsoft Server Speech Text to Speech Voice (en-US, AvaMultilingualNeural)","ShortName":"en-US-AvaMultilingualNeural","Gender":"Female","Locale":"en-US","SuggestedCodec":"audio-24khz-48kbitrate-mono-mp3","FriendlyName":"Microsoft AvaMultilingual Online (Natural) - English (United States)","Status":"GA","VoiceTag":{"ContentCategories":["Conversation","Copilot"],"VoicePersonalities":["Expressive","Caring","Pleasant","Friendly"]}},
 {"Name":"Microsoft Server Speech Text to Speech Voice (it-IT, IsabellaNeural)","ShortName":"it-IT-IsabellaNeural","Gender":"Female","Locale":"it-IT","SuggestedCodec":"audio-24khz-48kbitrate-mono-mp3","FriendlyName":"Microsoft Isabella Online (Natural) - Italian (Italy)","Status":"GA","VoiceTag":{"ContentCategories":["General"],"VoicePersonalities":["Friendly","Positive"]}}
]"""
    }
}
