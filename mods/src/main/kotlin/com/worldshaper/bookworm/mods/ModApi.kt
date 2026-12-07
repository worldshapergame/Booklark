package com.worldshaper.bookworm.mods

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaString
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaUserdata
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.VarArgFunction
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A Lua function made of a Kotlin one. */
internal fun fn(f: (Varargs) -> Varargs): LuaValue = object : VarArgFunction() {
    override fun invoke(args: Varargs): Varargs = f(args)
}

internal fun str(b: ByteArray): LuaString = LuaString.valueOf(b)
internal fun str(s: String): LuaValue = LuaValue.valueOf(s)

/** What a mod gave as its voices: the functions the app calls. */
internal class VoiceFunctions(val list: LuaValue, val speak: LuaValue)

/**
 * What the app gives a mod (mod API level 1), as Lua globals:
 * - `voices.add{list = function() ... end, speak = function(request) ... end}`, `voices.fail(message, down)`
 * - `http.request{url, method, headers, body, timeout}`, `http.escape(text)`
 * - `websocket.open{url, headers, timeout}`: `ws:send(text)`, `ws:send_binary(data)`, `ws:receive(timeout)`, `ws:close()`
 * - `crypto.sha256`, `crypto.sha1`, `crypto.md5`, `crypto.hmac_sha256`, `crypto.hmac_sha1`, `crypto.random(n)`, `crypto.uuid()`
 * - `hex.encode`/`decode`, `base64.encode`/`decode`, `json.encode`/`decode`/`null`/`array`
 * - `time.now()`, `time.utc(t)`, `time.parse_http(date)`, `time.sleep(seconds)`
 * - `storage.get(key)`, `storage.set(key, value)`, `settings.get(key)`, `files.read(path)`, `require(name)`, `log(...)`, `print(...)`
 *
 * Every internet address is checked against the hosts in the mod's `mod.json` (redirects too), and only https and
 * wss are allowed. Connections last as long as the call that opened them.
 */
internal class ModApi(
    private val manifest: Manifest,
    private val files: Map<String, ByteArray>,
    private val client: OkHttpClient,
    private val plainHttp: Boolean,
    private val storage: ModStorage,
    private val settings: () -> Map<String, JsonPrimitive>,
    private val log: (String) -> Unit,
    private val budget: () -> Budget,
) {
    /** What `voices.add` was given. */
    var voices: VoiceFunctions? = null
        private set

    /** While main.lua runs: only then can voices be added. */
    var loading = true

    private val random = SecureRandom()

    fun install(g: Globals) {
        g.set("log", fn { a -> log(line(a)); LuaValue.NONE })
        g.set("print", g.get("log"))
        g.set("voices", table(
            "add" to fn { a -> addVoices(a.checktable(1)); LuaValue.NONE },
            "fail" to fn { a ->
                val t = LuaTable()
                t.set(FAILURE, LuaValue.TRUE)
                t.set("message", a.optjstring(1, "The voice couldn't speak"))
                t.set("down", LuaValue.valueOf(a.optboolean(2, false)))
                throw LuaError(t)
            },
        ))
        g.set("http", table(
            "request" to fn { a -> request(a.checktable(1)) },
            "escape" to fn { a -> str(URLEncoder.encode(a.checkjstring(1), "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")) },
        ))
        g.set("websocket", table("open" to fn { a -> openSocket(a.checktable(1)) }))
        g.set("crypto", table(
            "sha256" to fn { a -> str(MessageDigest.getInstance("SHA-256").digest(bytes(a.checkstring(1)))) },
            "sha1" to fn { a -> str(MessageDigest.getInstance("SHA-1").digest(bytes(a.checkstring(1)))) },
            "md5" to fn { a -> str(MessageDigest.getInstance("MD5").digest(bytes(a.checkstring(1)))) },
            "hmac_sha256" to fn { a -> str(hmac("HmacSHA256", bytes(a.checkstring(1)), bytes(a.checkstring(2)))) },
            "hmac_sha1" to fn { a -> str(hmac("HmacSHA1", bytes(a.checkstring(1)), bytes(a.checkstring(2)))) },
            "random" to fn { a ->
                val n = a.checkint(1)
                if (n !in 0..4096) throw LuaError("crypto.random gives 0 to 4096 bytes")
                str(ByteArray(n).also(random::nextBytes))
            },
            "uuid" to fn { str(UUID.randomUUID().toString()) },
        ))
        g.set("hex", table(
            "encode" to fn { a -> str(hex(bytes(a.checkstring(1)))) },
            "decode" to fn { a -> str(unhex(a.checkjstring(1))) },
        ))
        g.set("base64", table(
            "encode" to fn { a ->
                val b = bytes(a.checkstring(1))
                str(if (a.optboolean(2, false)) Base64.getUrlEncoder().withoutPadding().encodeToString(b) else Base64.getEncoder().encodeToString(b))
            },
            "decode" to fn { a ->
                val s = a.checkjstring(1).trim()
                val b = runCatching { if ('-' in s || '_' in s) Base64.getUrlDecoder().decode(s) else Base64.getMimeDecoder().decode(s) }
                    .getOrElse { throw LuaError("base64.decode: not base64") }
                str(b)
            },
        ))
        g.set("json", table(
            "encode" to fn { a -> str(Json.encodeToString(JsonElement.serializer(), toJson(a.arg1(), 0))) },
            "decode" to fn { a ->
                val e = runCatching { Json.parseToJsonElement(a.checkjstring(1)) }.getOrElse { throw LuaError("json.decode: ${it.message?.lineSequence()?.firstOrNull()}") }
                fromJson(e)
            },
            "null" to JSON_NULL,
            "array" to fn { a -> a.checktable(1).also { it.setmetatable(ARRAY_MARK) } },
        ))
        g.set("time", table(
            "now" to fn { LuaValue.valueOf(System.currentTimeMillis() / 1000.0) },
            "utc" to fn { a -> utc(if (a.isnoneornil(1)) System.currentTimeMillis() / 1000.0 else a.checkdouble(1)) },
            "parse_http" to fn { a ->
                val t = runCatching { http().parse(a.checkjstring(1))?.time }.getOrNull()
                if (t == null) LuaValue.NIL else LuaValue.valueOf(t / 1000.0)
            },
            "sleep" to fn { a ->
                val ms = (a.checkdouble(1) * 1000).toLong().coerceAtLeast(0)
                budget().wait(ms) { left -> Thread.sleep(left); null }
                LuaValue.NONE
            },
        ))
        g.set("storage", table(
            "get" to fn { a -> storage.get(bytes(a.checkstring(1)))?.let(::str) ?: LuaValue.NIL },
            "set" to fn { a ->
                try {
                    storage.set(bytes(a.checkstring(1)), if (a.isnoneornil(2)) null else bytes(a.checkstring(2)))
                } catch (e: ModException) {
                    throw LuaError(e.message)
                }
                LuaValue.NONE
            },
        ))
        g.set("settings", table("get" to fn { a ->
            val key = a.checkjstring(1)
            val s = manifest.settings.firstOrNull { it.key == key } ?: throw LuaError("settings.get: \"$key\" isn't in mod.json")
            val v = settings()[key]?.takeIf(s::accepts) ?: s.fallback
            when {
                v.isString -> str(v.content)
                v.booleanOrNull != null -> LuaValue.valueOf(v.booleanOrNull!!)
                else -> LuaValue.valueOf(v.doubleOrNull ?: 0.0)
            }
        }))
        g.set("files", table("read" to fn { a -> files[a.checkjstring(1)]?.let(::str) ?: LuaValue.NIL }))
        val loaded = HashMap<String, LuaValue>()
        g.set("require", fn { a ->
            val name = a.checkjstring(1)
            if (!Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*").matches(name)) throw LuaError("require: \"$name\" isn't a module name")
            loaded[name] ?: run {
                val path = name.replace('.', '/') + ".lua"
                val code = files[path] ?: throw LuaError("require: the mod has no $path")
                loaded[name] = LuaValue.TRUE // a loop of requires ends here
                val chunk = g.load(ByteArrayInputStream(code), "@$path", "t", g)
                val r = chunk.call(str(name)).let { if (it.isnil()) LuaValue.TRUE else it }
                loaded[name] = r
                r
            }
        })
    }

    private fun line(a: Varargs): String = (1..a.narg()).joinToString("\t") { i ->
        val v = a.arg(i)
        val h = v.metatag(LuaValue.TOSTRING)
        if (!h.isnil()) h.call(v).tojstring() else v.tojstring()
    }

    private fun addVoices(t: LuaTable) {
        if (!loading) throw LuaError("voices.add: only while the mod loads (in main.lua)")
        if (voices != null) throw LuaError("voices.add: a mod adds its voices once")
        val list = t.get("list")
        val speak = t.get("speak")
        if (!list.isfunction() || !speak.isfunction()) throw LuaError("voices.add needs list and speak functions")
        voices = VoiceFunctions(list, speak)
    }

    // ---- the internet ----

    private fun url(text: String, socket: Boolean): HttpUrl {
        val forHttp = when {
            socket && text.startsWith("wss://", true) -> "https://" + text.substring(6)
            socket && text.startsWith("ws://", true) -> "http://" + text.substring(5)
            else -> text
        }
        val u = forHttp.toHttpUrlOrNull() ?: throw LuaError("\"${text.take(100)}\" isn't an address")
        if (u.scheme != "https" && !plainHttp) throw LuaError("only secure addresses (https, wss) can be reached: ${text.take(100)}")
        if (!manifest.allows(u.host)) throw LuaError("${u.host} isn't one of the hosts in mod.json")
        return u
    }

    private fun headers(b: Request.Builder, t: LuaValue) {
        if (t.isnil()) return
        val table = t.checktable()
        var k: LuaValue = LuaValue.NIL
        while (true) {
            val n = table.next(k)
            k = n.arg1()
            if (k.isnil()) break
            try {
                b.header(k.checkjstring(), n.arg(2).checkjstring())
            } catch (e: IllegalArgumentException) {
                throw LuaError("bad header ${k.tojstring()}: ${e.message}")
            }
        }
    }

    private fun timeout(t: LuaTable, default: Double): Long = (t.get("timeout").optdouble(default) * 1000).toLong().coerceIn(1, 300_000)

    private fun request(t: LuaTable): Varargs {
        val b = budget()
        var u = url(t.get("url").checkjstring(), socket = false)
        var method = t.get("method").optjstring("GET").uppercase(Locale.ROOT)
        var body = t.get("body").let { if (it.isnil()) null else bytes(it.checkstring()) }
        val headers = Request.Builder().url(u).also { headers(it, t.get("headers")) }.build().headers
        val limit = timeout(t, 30.0)
        var redirects = 0
        while (true) {
            val builder = Request.Builder().url(u).headers(headers)
            try {
                val payload = body?.toRequestBody() ?: if (method in NEEDS_BODY) ByteArray(0).toRequestBody() else null
                builder.method(method, payload)
            } catch (e: IllegalArgumentException) {
                throw LuaError("http.request: ${e.message}")
            }
            val call = client.newCall(builder.build())
            call.timeout().timeout(limit.coerceAtMost(b.remainingMs().coerceAtLeast(1)), TimeUnit.MILLISECONDS)
            b.onCancel { call.cancel() }
            try {
                call.execute().use { r ->
                    // a redirect is followed only to where the mod may go, checked before going there
                    val location = r.header("Location")
                    if (r.code in REDIRECTS && location != null && redirects < MAX_REDIRECTS) {
                        val next = r.request.url.resolve(location) ?: return LuaValue.varargsOf(LuaValue.NIL, str("redirected to a bad address"))
                        if (next.scheme != "https" && !plainHttp) return LuaValue.varargsOf(LuaValue.NIL, str("redirected to an address that isn't secure"))
                        if (!manifest.allows(next.host)) return LuaValue.varargsOf(LuaValue.NIL, str("redirected to ${next.host}, which isn't one of the hosts in mod.json"))
                        if (r.code == 303 || (r.code in 301..302 && method == "POST")) { method = "GET"; body = null }
                        u = next
                        redirects++
                        return@use null
                    }
                    val out = ByteArrayOutputStream()
                    r.body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (out.size() + n > MAX_BODY) return LuaValue.varargsOf(LuaValue.NIL, str("the answer is bigger than ${MAX_BODY / 1024 / 1024} MB"))
                            out.write(buffer, 0, n)
                        }
                    }
                    table("status" to LuaValue.valueOf(r.code), "headers" to headersOf(r), "body" to str(out.toByteArray()), "url" to str(r.request.url.toString()))
                }?.let { return it }
            } catch (e: IOException) {
                b.check()
                return LuaValue.varargsOf(LuaValue.NIL, str(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun headersOf(r: Response): LuaTable {
        val h = LuaTable()
        for (name in r.headers.names()) h.set(name.lowercase(Locale.ROOT), r.headers.values(name).joinToString(", "))
        return h
    }

    private sealed class Event {
        class Open(val response: Response) : Event()
        class Text(val text: String) : Event()
        class Binary(val bytes: ByteString) : Event()
        class Closing(val code: Int, val reason: String) : Event()
        class Failure(val error: Throwable, val response: Response?) : Event()
    }

    private fun openSocket(t: LuaTable): Varargs {
        val b = budget()
        val u = url(t.get("url").checkjstring(), socket = true)
        val builder = Request.Builder().url(u)
        headers(builder, t.get("headers"))
        val events = LinkedBlockingQueue<Event>()
        val socket = client.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { events += Event.Open(response) }
            override fun onMessage(webSocket: WebSocket, text: String) { events += Event.Text(text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { events += Event.Binary(bytes) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                events += Event.Closing(code, reason)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { events += Event.Failure(t, response) }
        })
        b.onCancel { socket.cancel() }
        b.onEnd { socket.cancel() }
        val first = b.wait(timeout(t, 20.0)) { events.poll(it, TimeUnit.MILLISECONDS) }
        when (first) {
            null -> { socket.cancel(); return LuaValue.varargsOf(LuaValue.NIL, str("timeout")) }
            is Event.Failure -> {
                val r = first.response?.takeIf { it.code != 101 }
                val info = if (r == null) LuaValue.NIL else table("status" to LuaValue.valueOf(r.code), "headers" to headersOf(r))
                val message = if (r != null) "refused (${r.code})" else first.error.message ?: first.error.javaClass.simpleName
                return LuaValue.varargsOf(LuaValue.NIL, str(message), info)
            }
            else -> {}
        }
        val open = first as Event.Open
        var closed = false
        val ws = LuaTable()
        ws.set("status", open.response.code)
        ws.set("headers", headersOf(open.response))
        ws.set("send", fn { a -> LuaValue.valueOf(!closed && socket.send(a.checkjstring(2))) })
        ws.set("send_binary", fn { a -> LuaValue.valueOf(!closed && socket.send(bytes(a.checkstring(2)).toByteString())) })
        ws.set("receive", fn { a ->
            if (closed) return@fn LuaValue.varargsOf(LuaValue.NIL, str("closed"))
            val ms = if (a.isnoneornil(2)) 20_000L else (a.checkdouble(2) * 1000).toLong().coerceIn(0, 300_000)
            when (val e = b.wait(ms) { events.poll(it, TimeUnit.MILLISECONDS) }) {
                null -> LuaValue.varargsOf(LuaValue.NIL, str("timeout"))
                is Event.Text -> LuaValue.varargsOf(str("text"), str(e.text))
                is Event.Binary -> LuaValue.varargsOf(str("binary"), str(e.bytes.toByteArray()))
                is Event.Closing -> { closed = true; LuaValue.varargsOf(arrayOf(str("closed"), LuaValue.valueOf(e.code), str(e.reason))) }
                is Event.Failure -> { closed = true; LuaValue.varargsOf(LuaValue.NIL, str(e.error.message ?: "the connection failed")) }
                is Event.Open -> LuaValue.varargsOf(LuaValue.NIL, str("timeout"))
            }
        })
        ws.set("close", fn { a ->
            if (!closed) {
                closed = true
                socket.close(a.optint(2, 1000), a.optjstring(3, null))
            }
            LuaValue.NONE
        })
        return ws
    }

    // ---- data ----

    private fun hmac(algorithm: String, key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance(algorithm).apply { init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, algorithm)) }.doFinal(data)

    private fun toJson(v: LuaValue, depth: Int): JsonElement {
        if (depth > 100) throw LuaError("json.encode: nested too deep")
        return when (v.type()) {
            LuaValue.TNIL -> JsonNull
            LuaValue.TBOOLEAN -> JsonPrimitive(v.toboolean())
            LuaValue.TNUMBER -> {
                val d = v.todouble()
                if (d.isNaN() || d.isInfinite()) throw LuaError("json.encode: $d isn't a JSON number")
                if (d == Math.floor(d) && Math.abs(d) < 9.007199254740992E15) JsonPrimitive(d.toLong()) else JsonPrimitive(d)
            }
            LuaValue.TSTRING -> JsonPrimitive(v.tojstring())
            LuaValue.TUSERDATA -> if (v === JSON_NULL) JsonNull else throw LuaError("json.encode: can't write a ${v.typename()}")
            LuaValue.TTABLE -> {
                val t = v.checktable()
                val n = t.length()
                var count = 0
                var k: LuaValue = LuaValue.NIL
                while (true) { val x = t.next(k); k = x.arg1(); if (k.isnil()) break; count++ }
                val array = t.getmetatable() === ARRAY_MARK || (n > 0 && count == n)
                if (array) JsonArray((1..n).map { toJson(t.get(it), depth + 1) })
                else {
                    val m = LinkedHashMap<String, JsonElement>()
                    k = LuaValue.NIL
                    while (true) {
                        val x = t.next(k)
                        k = x.arg1()
                        if (k.isnil()) break
                        if (k.type() != LuaValue.TSTRING && k.type() != LuaValue.TNUMBER) throw LuaError("json.encode: keys must be strings or numbers")
                        m[k.tojstring()] = toJson(x.arg(2), depth + 1)
                    }
                    JsonObject(m)
                }
            }
            else -> throw LuaError("json.encode: can't write a ${v.typename()}")
        }
    }

    private fun fromJson(e: JsonElement): LuaValue = when (e) {
        is JsonNull -> JSON_NULL
        is JsonPrimitive -> when {
            e.isString -> str(e.content)
            e.booleanOrNull != null -> LuaValue.valueOf(e.booleanOrNull!!)
            e.longOrNull != null -> LuaValue.valueOf(e.longOrNull!!.toDouble())
            else -> LuaValue.valueOf(e.doubleOrNull ?: 0.0)
        }
        is JsonArray -> LuaTable().also { t -> e.forEachIndexed { i, x -> t.set(i + 1, fromJson(x)) }; if (e.isEmpty()) t.setmetatable(ARRAY_MARK) }
        is JsonObject -> LuaTable().also { t -> for ((k, x) in e) t.set(k, fromJson(x)) }
    }

    private fun utc(seconds: Double): LuaTable {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT)
        c.timeInMillis = Math.floor(seconds * 1000).toLong()
        return table(
            "year" to LuaValue.valueOf(c.get(Calendar.YEAR)),
            "month" to LuaValue.valueOf(c.get(Calendar.MONTH) + 1),
            "day" to LuaValue.valueOf(c.get(Calendar.DAY_OF_MONTH)),
            "hour" to LuaValue.valueOf(c.get(Calendar.HOUR_OF_DAY)),
            "min" to LuaValue.valueOf(c.get(Calendar.MINUTE)),
            "sec" to LuaValue.valueOf(c.get(Calendar.SECOND)),
            "wday" to LuaValue.valueOf(c.get(Calendar.DAY_OF_WEEK)),
            "yday" to LuaValue.valueOf(c.get(Calendar.DAY_OF_YEAR)),
        )
    }

    private fun http() = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }

    companion object {
        const val MAX_BODY = 32 * 1024 * 1024
        private val NEEDS_BODY = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private const val MAX_REDIRECTS = 10

        /** The key in an error table that marks it as `voices.fail`'s. */
        val FAILURE: LuaValue = LuaValue.valueOf("__bookworm_failure")

        val JSON_NULL: LuaValue = LuaUserdata("null", LuaTable().apply { set(LuaValue.TOSTRING, fn { str("null") }) })
        private val ARRAY_MARK = ReadOnlyTable(LuaTable())

        fun table(vararg entries: Pair<String, LuaValue>): LuaTable = LuaTable().apply { for ((k, v) in entries) set(k, v) }

        fun hex(b: ByteArray): String {
            val digits = "0123456789abcdef"
            val out = CharArray(b.size * 2)
            for ((i, x) in b.withIndex()) {
                out[2 * i] = digits[(x.toInt() shr 4) and 15]
                out[2 * i + 1] = digits[x.toInt() and 15]
            }
            return String(out)
        }

        fun unhex(s: String): ByteArray {
            if (s.length % 2 != 0) throw LuaError("hex.decode: an odd number of digits")
            return ByteArray(s.length / 2) { i ->
                val hi = Character.digit(s[2 * i], 16)
                val lo = Character.digit(s[2 * i + 1], 16)
                if (hi < 0 || lo < 0) throw LuaError("hex.decode: \"${s.substring(2 * i, 2 * i + 2)}\" isn't hex")
                ((hi shl 4) or lo).toByte()
            }
        }
    }
}
