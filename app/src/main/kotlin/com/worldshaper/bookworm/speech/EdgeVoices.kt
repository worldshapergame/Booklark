package com.worldshaper.bookworm.speech

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Microsoft Edge's online neural voices ("Read aloud"): hundreds of natural voices in over a hundred languages, some
 * of which can say other languages too, with the time each word is said. Free, with no key; it needs a connection.
 *
 * Each sentence is one WebSocket connection: the settings, the text as SSML, then the sound comes back as MP3 with
 * the words' times, and is decoded to PCM by [decode]. The service is only as fast as twice a voice's pace; faster
 * than that the sound is stretched afterwards ([Stretch]), keeping the pitch.
 *
 * The voice list is kept in [files] for a week, and used however old when the service can't be reached.
 */
class EdgeVoices(
    private val files: File,
    /** The Edge version to say we are, so a change of the service's needs no new app. */
    private val version: () -> String = { EdgeProtocol.DEFAULT_VERSION },
    private val client: OkHttpClient = defaultClient,
    private val decode: (ByteArray) -> Pair<ShortArray, Int> = Mp3::decode,
    private val clock: () -> Long = System::currentTimeMillis,
    private val synthesize: HttpUrl = EdgeProtocol.SYNTHESIZE.toHttpUrl(),
    private val voiceList: HttpUrl = EdgeProtocol.VOICE_LIST.toHttpUrl(),
) : SpeechEngine {
    override val id = ID
    override val online = true

    /** The cookie Edge sends: random, the same for as long as the app runs. */
    private val muid = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02X".format(it) }

    /** How far the phone's clock is from the service's, in ms: the token is worked out from the time. */
    @Volatile internal var skew = 0L
        private set

    private fun token() = EdgeToken.at((clock() + skew) / 1000.0)

    private val listLock = Mutex()
    @Volatile private var list: List<Voice>? = null

    override suspend fun voices(): List<Voice> = listLock.withLock {
        list?.let { return it }
        val file = File(files, LIST_FILE)
        val kept = withContext(Dispatchers.IO) { if (file.isFile) runCatching { file.readText() }.getOrNull() else null }
        if (kept != null && clock() - file.lastModified() < WEEK_MS) {
            EdgeProtocol.voices(kept).takeIf { it.isNotEmpty() }?.let { list = it; return it }
        }
        val fetched = runCatching { fetchList() }.getOrNull()?.let { body -> EdgeProtocol.voices(body).takeIf { it.isNotEmpty() }?.let { body to it } }
        if (fetched != null) {
            withContext(Dispatchers.IO) { runCatching { files.mkdirs(); File(files, "$LIST_FILE.new").apply { writeText(fetched.first) }.renameTo(file) } }
            list = fetched.second
            return fetched.second
        }
        // out of reach: the list from before, however old (and asked for again next time)
        return kept?.let { EdgeProtocol.voices(it) }.orEmpty()
    }

    private suspend fun fetchList(): String {
        var fixed = false
        while (true) {
            val url = voiceList.newBuilder()
                .addQueryParameter("trustedclienttoken", EdgeToken.CLIENT_TOKEN)
                .addQueryParameter("Sec-MS-GEC", token())
                .addQueryParameter("Sec-MS-GEC-Version", EdgeProtocol.gecVersion(version()))
                .build()
            val request = Request.Builder().url(url).apply { for ((k, v) in EdgeProtocol.listHeaders(version(), muid)) header(k, v) }.build()
            val (code, date, body) = withContext(Dispatchers.IO) {
                client.newCall(request).execute().use { r -> Triple(r.code, r.header("Date"), if (r.isSuccessful) r.body.string() else null) }
            }
            if (body != null) return body
            if (code == 403 && !fixed && setClock(date)) { fixed = true; continue }
            throw IOException("The voice list answered $code")
        }
    }

    override suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound {
        if (voice.id in refused) throw SpeechUnavailable("The online voice ${voice.name} isn't offered any more")
        val clean = EdgeProtocol.clean(text)
        val rate = EdgeProtocol.rate(speed)
        val tone = EdgeProtocol.pitch(pitch)
        val parts = ArrayList<ShortArray>()
        val words = ArrayList<WordAt>()
        var frames = 0
        var sampleRate = EdgeProtocol.RATE
        for ((start, piece) in EdgeProtocol.split(clean)) {
            val turn = turn(voice.id, piece, rate, tone)
            val (pcm, r) = try {
                withContext(Dispatchers.Default) { decode(turn.audio) }
            } catch (e: SpeechUnavailable) {
                throw e
            } catch (e: Exception) {
                throw SpeechUnavailable("The online voice's sound couldn't be played", e)
            }
            if (parts.isEmpty()) sampleRate = r
            val fitted = if (r == sampleRate) pcm else Narrator.resample(pcm, r, sampleRate)
            words += EdgeProtocol.place(piece, start, turn.words, sampleRate, frames)
            parts += fitted
            frames += fitted.size
        }
        val pcm = ShortArray(frames)
        var at = 0
        for (p in parts) { p.copyInto(pcm, at); at += p.size }
        val sound = Sound(pcm, sampleRate, words)
        val stretch = EdgeProtocol.stretch(speed)
        return if (stretch > 1.005f) withContext(Dispatchers.Default) { Stretch.faster(sound, stretch) } else sound
    }

    /** What the service sent for one piece of text: the MP3, and the words' times in it. */
    internal class Turn(val audio: ByteArray, val words: List<EdgeProtocol.Boundary>)

    /** The handshake was refused with [code] (a 403 when the token's time is off). */
    private class Refused(val code: Int, val date: String?) : IOException("The online voices answered $code")

    /** The service closed the connection before it had sent any sound. */
    private class ClosedEarly(val code: Int, val reason: String) : IOException("The online voice stopped ($code${if (reason.isNotEmpty()) ": $reason" else ""})")

    /** Voices the service said it doesn't have: not asked for again. */
    private val refused: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** One piece of text said, trying again when the time was off or the service let go too soon. */
    private suspend fun turn(voice: String, piece: String, rate: String, pitch: String): Turn {
        var fixed = false
        var again = 0
        while (true) {
            try {
                return withTimeoutOrNull(TURN_MS + piece.length * 10L) { once(voice, piece, rate, pitch) }
                    ?: throw SpeechUnavailable("The online voice took too long", engineDown = true)
            } catch (e: Refused) {
                if (e.code == 403 && !fixed && setClock(e.date)) { fixed = true; continue }
                throw SpeechUnavailable(e.message ?: "Refused", e, engineDown = true)
            } catch (e: ClosedEarly) {
                // what was sent was refused (1007): no use sending it again; another voice can be tried
                if (e.code == INVALID) {
                    if ("voice" in e.reason.lowercase()) refused += voice
                    throw SpeechUnavailable(e.message ?: "Refused", e)
                }
                if (again < RETRIES) { again++; delay(RETRY_MS * again); continue }
                throw SpeechUnavailable(e.message ?: "Stopped", e, engineDown = true)
            } catch (e: SpeechUnavailable) {
                throw e
            } catch (e: IOException) {
                throw SpeechUnavailable("Online voices out of reach", e, engineDown = true)
            }
        }
    }

    private suspend fun once(voice: String, piece: String, rate: String, pitch: String): Turn = suspendCancellableCoroutine { done ->
        val url = synthesize.newBuilder()
            .addQueryParameter("TrustedClientToken", EdgeToken.CLIENT_TOKEN)
            .addQueryParameter("ConnectionId", uuid())
            .addQueryParameter("Sec-MS-GEC", token())
            .addQueryParameter("Sec-MS-GEC-Version", EdgeProtocol.gecVersion(version()))
            .build()
        val request = Request.Builder().url(url).apply { for ((k, v) in EdgeProtocol.speechHeaders(version(), muid)) header(k, v) }.build()
        val audio = ByteArrayOutputStream()
        val words = ArrayList<EdgeProtocol.Boundary>()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val date = EdgeProtocol.date(clock() + skew)
                webSocket.send(EdgeProtocol.config(date))
                webSocket.send(EdgeProtocol.ssmlMessage(uuid(), date, EdgeProtocol.ssml(voice, EdgeProtocol.escape(piece), rate, pitch)))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val (headers, body) = EdgeProtocol.text(text)
                when (headers["Path"]) {
                    "audio.metadata" -> words += EdgeProtocol.boundaries(body)
                    "turn.end" -> {
                        webSocket.close(1000, null)
                        if (!done.isActive) return
                        if (audio.size() == 0) done.resumeWithException(ClosedEarly(1000, "no sound"))
                        else done.resume(Turn(audio.toByteArray(), words.toList()))
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val (headers, data) = EdgeProtocol.binary(bytes.toByteArray()) ?: return
                if (headers["Path"] == "audio" && data.isNotEmpty()) audio.write(data)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (done.isActive) done.resumeWithException(ClosedEarly(code, reason))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!done.isActive) return
                val refused = response?.takeIf { it.code != 101 }?.let { Refused(it.code, it.header("Date")) }
                done.resumeWithException(refused ?: (t as? IOException ?: IOException(t)))
            }
        })
        done.invokeOnCancellation { socket.cancel() }
    }

    /** Sets the clock by the service's (from a `Date` header): whether it could. */
    private fun setClock(date: String?): Boolean {
        val server = date?.let { runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(it)?.time }.getOrNull() } ?: return false
        skew = server - clock()
        return true
    }

    private fun uuid() = UUID.randomUUID().toString().replace("-", "")

    companion object {
        const val ID = "edge"
        private const val LIST_FILE = "edge-voices.json"
        private const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
        private const val TURN_MS = 20_000L
        private const val RETRIES = 2
        private const val RETRY_MS = 600L
        /** The close code for a message the service won't take. */
        private const val INVALID = 1007

        private val defaultClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
