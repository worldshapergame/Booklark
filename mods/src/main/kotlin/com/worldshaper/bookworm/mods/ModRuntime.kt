package com.worldshaper.bookworm.mods

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A mod couldn't do something. When [down], it can't do anything now (it broke, or what it needs can't be reached). */
class ModFailure(message: String, val down: Boolean, cause: Throwable? = null) : ModException(message, cause)

/**
 * A mod running: its Lua world, on a thread of its own, so that calls into it happen one at a time and a call that
 * is no longer wanted can be left behind while the mod is stopped.
 */
internal class ModRuntime(
    val pkg: ModPackage,
    dir: File,
    client: OkHttpClient,
    plainHttp: Boolean,
    settings: () -> Map<String, JsonPrimitive>,
    val log: ModLog,
    val limits: ModLimits = ModLimits(),
) {
    val manifest: Manifest get() = pkg.manifest

    private val thread = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { r ->
        Thread(null, r, "mod-${pkg.manifest.id}", STACK).apply { isDaemon = true }
    }

    @Volatile private var current: Budget? = null

    /**
     * Only https, and only to the mod's hosts. Redirects are followed by [ModApi], which checks where they lead before
     * going there; this checks again whatever is sent.
     */
    private val guarded = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val u = chain.request().url
            if (u.scheme != "https" && !plainHttp) throw IOException("only secure addresses can be reached (${u.scheme}://${u.host})")
            if (!manifest.allows(u.host)) throw IOException("${u.host} isn't one of the hosts in mod.json")
            chain.proceed(chain.request())
        }
        .build()

    private val api = ModApi(manifest, pkg.files, guarded, plainHttp, ModStorage(File(dir, "storage")), settings, log::add) {
        current ?: throw IllegalStateException("not in a call")
    }

    private lateinit var globals: Globals

    /** Its voices, if it added any. */
    var voices: ModVoiceProvider? = null
        private set

    /** Runs main.lua. Throws [ModFailure] if it fails. */
    suspend fun load() {
        run(limits.loadMs) {
            globals = Sandbox.globals { current }
            api.install(globals)
            globals.load(ByteArrayInputStream(pkg.files.getValue(ModPackage.MAIN)), "@main.lua", "t", globals).call()
            api.loading = false
        }
        api.voices?.let { voices = ModVoiceProvider(this, it) }
    }

    /**
     * [block] run on the mod's thread with [limitMs] for it. A cancelled call returns at once and its Lua code is
     * stopped at its next check; its connections are closed.
     */
    suspend fun <T> run(limitMs: Long, block: () -> T): T = suspendCancellableCoroutine { cont ->
        val budget = Budget(limitMs)
        cont.invokeOnCancellation { budget.cancel() }
        try {
            thread.execute {
                if (budget.cancelled) return@execute
                current = budget
                budget.start()
                val result = try {
                    Result.success(block())
                } catch (t: Throwable) {
                    Result.failure(t)
                } finally {
                    budget.end()
                    current = null
                    Thread.interrupted()
                }
                result.fold({ cont.resume(it) }, { cont.resumeWithException(failure(it)) })
            }
        } catch (e: RejectedExecutionException) {
            cont.resumeWithException(ModFailure("${manifest.name} is turned off", down = true, e))
        }
    }

    /** What went wrong, as the app takes it; logged. */
    private fun failure(t: Throwable): Throwable {
        val f = when (t) {
            is ModStopped -> if (t.cancelled) return CancellationException("stopped") else ModFailure("${manifest.name} ${t.message}", down = true, t)
            is ModFailure -> t
            is LuaError -> {
                val o = t.messageObject
                if (o is LuaTable && o.get(ModApi.FAILURE).toboolean()) ModFailure(o.get("message").optText("failed"), o.get("down").toboolean(), t)
                else ModFailure("${manifest.name} failed: ${(t.message ?: "error").lineSequence().first()}", down = true, t)
            }
            is StackOverflowError -> ModFailure("${manifest.name} failed: it called itself without end", down = true, t)
            is OutOfMemoryError -> ModFailure("${manifest.name} failed: it used too much memory", down = true, t)
            else -> ModFailure("${manifest.name} failed: $t", down = true, t)
        }
        val detail = (t as? LuaError)?.message?.takeIf { it.contains('\n') }
        log.add("error: ${f.message}" + (detail?.let { "\n$it" } ?: ""))
        return f
    }

    fun close() {
        current?.cancel()
        thread.shutdownNow()
    }

    companion object {
        const val STACK = 8L * 1024 * 1024
    }
}

/** How long a mod may take: to load, to list its voices, and to say something (plus [perLetterMs] a letter). */
data class ModLimits(val loadMs: Long = 5_000, val listMs: Long = 45_000, val speakMs: Long = 60_000, val perLetterMs: Long = 20)

/** One of a mod's voices. [language] is a BCP-47 tag; a [multilingual] voice says other languages too. */
data class ModVoiceInfo(
    val id: String, val name: String, val language: String,
    val female: Boolean? = null, val quality: Int = 0, val multilingual: Boolean = false,
)

/** A word of what was said: letters [start] until [end] of the text, heard [ms] after the start of its part. */
data class ModWord(val start: Int, val end: Int, val ms: Double)

/**
 * Sound from a mod: [data] in [format], which is "pcm16" (16-bit little-endian mono samples at [rate]) or anything
 * the phone can decode ("mp3", "ogg", "wav", "aac"), with the words said in it.
 */
class ModAudio(val data: ByteArray, val format: String, val rate: Int, val words: List<ModWord>)

/** What a mod said: [parts] one after another, already [speed] times the voice's own pace. */
class ModSpeech(val parts: List<ModAudio>, val speed: Float)

/** The voices a mod added with `voices.add`. */
class ModVoiceProvider internal constructor(private val runtime: ModRuntime, private val fns: VoiceFunctions) {
    val id: String get() = runtime.manifest.id
    val name: String get() = runtime.manifest.name

    /** Whether it needs the internet: it may reach some hosts. */
    val online: Boolean get() = runtime.manifest.hosts.isNotEmpty()

    /** Its voices (the mod's `list()`). Throws [ModFailure]. */
    suspend fun voices(): List<ModVoiceInfo> = runtime.run(runtime.limits.listMs) {
        val r = fns.list.call()
        if (!r.istable()) throw ModFailure("${runtime.manifest.name}: list() must give a table of voices", down = true)
        val t = r.checktable()
        val out = ArrayList<ModVoiceInfo>()
        var skipped = 0
        for (i in 1..t.length().coerceAtMost(MAX_VOICES)) {
            val v = t.get(i)
            val voice = if (v.istable()) voice(v.checktable()) else null
            if (voice == null) skipped++ else out += voice
        }
        if (skipped > 0) runtime.log.add("list(): $skipped voices were left out (each needs an id and a language)")
        out
    }

    private fun voice(t: LuaTable): ModVoiceInfo? {
        val id = t.get("id").takeIf { it.type() == LuaValue.TSTRING }?.let(::text)?.takeIf { it.isNotBlank() && it.length <= 200 } ?: return null
        val language = t.get("language").takeIf { it.type() == LuaValue.TSTRING }?.let(::text)?.takeIf { LANGUAGE.matches(it) } ?: return null
        val name = t.get("name").takeIf { it.type() == LuaValue.TSTRING }?.let(::text)?.take(100)?.ifBlank { null } ?: id
        val female = t.get("female").let { if (it.isboolean()) it.toboolean() else null }
        val quality = t.get("quality").optdouble(0.0).toInt().coerceIn(-10_000, 10_000)
        return ModVoiceInfo(id, name, language, female, quality, t.get("multilingual").toboolean())
    }

    /**
     * [text] said by the voice [voice] at [speed] times its pace and [pitch] times its pitch (the mod's `speak`).
     * Throws [ModFailure].
     */
    suspend fun speak(text: String, voice: String, speed: Float, pitch: Float): ModSpeech {
        val utf8 = Utf8(text)
        return runtime.run(runtime.limits.speakMs + text.length * runtime.limits.perLetterMs) {
            val request = ModApi.table(
                "text" to str(utf8.bytes), "voice" to str(voice),
                "speed" to LuaValue.valueOf(speed.toDouble()), "pitch" to LuaValue.valueOf(pitch.toDouble()),
            )
            val r = fns.speak.call(request)
            if (!r.istable()) throw ModFailure("${runtime.manifest.name}: speak() must give a table", down = true)
            speech(r.checktable(), utf8, speed)
        }
    }

    private fun speech(t: LuaTable, utf8: Utf8, speed: Float): ModSpeech {
        fun bad(why: String): Nothing = throw ModFailure("${runtime.manifest.name}: speak() $why", down = true)
        val partsValue = t.get("parts")
        val parts = if (partsValue.istable()) partsValue.checktable().let { p -> (1..p.length()).map { p.get(it) } } else listOf(t)
        if (parts.isEmpty()) bad("gave no sound")
        var total = 0L
        var dropped = 0
        val out = parts.map { pv ->
            if (!pv.istable()) bad("gave a part that isn't a table")
            val p = pv.checktable()
            val audio = p.get("audio").takeIf { it.type() == LuaValue.TSTRING }?.let { bytes(it.checkstring()) } ?: bad("gave no audio")
            if (audio.isEmpty()) bad("gave empty audio")
            total += audio.size
            if (total > MAX_AUDIO) bad("gave over ${MAX_AUDIO / 1024 / 1024} MB of sound")
            val format = p.get("format").optText("mp3").lowercase()
            val rate = p.get("rate").optint(0)
            if (format == "pcm16" && rate !in 4_000..192_000) bad("gave pcm16 sound without a rate (4000 to 192000)")
            val words = ArrayList<ModWord>()
            val w = p.get("words")
            if (w.istable()) {
                val list = w.checktable()
                for (i in 1..list.length()) {
                    val x = list.get(i)
                    if (!x.istable()) { dropped++; continue }
                    val range = utf8.range(x.get("first").optint(0), x.get("last").optint(0))
                    val ms = x.get("ms").optdouble(-1.0)
                    if (range == null || ms < 0 || ms.isNaN()) { dropped++; continue }
                    words += ModWord(range.first, range.second, ms)
                }
            }
            ModAudio(audio, format, rate, words.sortedBy { it.ms })
        }
        if (dropped > 0) runtime.log.add("speak(): $dropped words were left out (each needs first and last letters of the text, and ms)")
        // the pace the audio already has: the voice's own unless the mod says it sped it up
        val applied = t.get("speed").optdouble(1.0).toFloat()
        return ModSpeech(out, if (applied.isFinite() && applied > 0) applied else 1f)
    }

    companion object {
        const val MAX_VOICES = 20_000
        const val MAX_AUDIO = 64L * 1024 * 1024
        private val LANGUAGE = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8}){0,4}")
    }
}

/**
 * Text as the mod sees it (UTF-8 bytes, as Lua strings are), and back: a word the mod finds at bytes first..last
 * (from 1, as `string.find` gives them) is the letters start until end of the text.
 */
internal class Utf8(text: String) {
    val bytes: ByteArray
    private val start: IntArray
    private val end: IntArray

    init {
        val b = java.io.ByteArrayOutputStream(text.length + 16)
        val s = ArrayList<Int>(text.length + 16)
        val e = ArrayList<Int>(text.length + 16)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val pair = c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
            val cp = if (pair) Character.toCodePoint(c, text[i + 1]) else if (c.isSurrogate()) '?'.code else c.code
            val n = if (pair) 2 else 1
            val encoded = when {
                cp < 0x80 -> byteArrayOf(cp.toByte())
                cp < 0x800 -> byteArrayOf((0xC0 or (cp shr 6)).toByte(), (0x80 or (cp and 0x3F)).toByte())
                cp < 0x10000 -> byteArrayOf((0xE0 or (cp shr 12)).toByte(), (0x80 or ((cp shr 6) and 0x3F)).toByte(), (0x80 or (cp and 0x3F)).toByte())
                else -> byteArrayOf((0xF0 or (cp shr 18)).toByte(), (0x80 or ((cp shr 12) and 0x3F)).toByte(), (0x80 or ((cp shr 6) and 0x3F)).toByte(), (0x80 or (cp and 0x3F)).toByte())
            }
            b.write(encoded)
            repeat(encoded.size) { s += i; e += i + n }
            i += n
        }
        bytes = b.toByteArray()
        start = s.toIntArray()
        end = e.toIntArray()
    }

    /** Bytes [first]..[last] (from 1, both included) as letters start until end; null when they aren't in the text. */
    fun range(first: Int, last: Int): Pair<Int, Int>? {
        if (first < 1 || last < first || last > bytes.size) return null
        return start[first - 1] to end[last - 1]
    }
}
