package com.worldshaper.bookworm.mods

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Mods: what a `.bwmod` may hold, the sandbox its Lua runs in (no way out, no endless loops, only its own hosts),
 * what the app hands it, and voices from a mod with their words on the right letters.
 */
class ModsTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
    private val limits = ModLimits(loadMs = 2_000, listMs = 3_000, speakMs = 3_000, perLetterMs = 0)

    @Before fun up() { server = MockWebServer().apply { start() } }
    @After fun down() { server.close(); scope.cancel() }

    private val host get() = server.url("/").host

    private fun manifest(id: String = "toy", hosts: List<String> = listOf(host), settings: String = "[]", api: Int = 1) =
        """{"id":"$id","name":"Toy ${id.replaceFirstChar { it.uppercase() }}","version":"1.0","author":"Tests","api":$api,
           "hosts":[${hosts.joinToString(",") { "\"$it\"" }}],"settings":$settings}"""

    private fun zip(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((name, text) in files) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun mods() = Mods(tmp.root.resolve("mods"), client, scope, plainHttp = true, limits = limits)

    /** A mod with [main] as its main.lua, added to [mods]. */
    private fun add(mods: Mods, main: String, manifest: String = manifest(), extra: Map<String, String> = emptyMap()): Mods.Entry = runBlocking {
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(zip(mapOf("mod.json" to manifest, "main.lua" to main) + extra))))
        mods.entries.value.single { it.manifest.name == Manifest.parse(manifest.toByteArray()).name }
    }

    /** A voice mod whose speak runs [speak] (Lua, with `req` the request) and whose list runs [list]. */
    private fun voiceMod(speak: String, list: String = "return {{id='a', name='A', language='en-US'}}", top: String = "") = """
        $top
        voices.add{
          list = function() $list end,
          speak = function(req) $speak end,
        }
    """

    private fun provider(mods: Mods) = mods.voiceProviders().single()

    // ---- the package ----

    private fun refused(files: Map<String, String>, why: String) {
        try {
            ModPackage.read(ByteArrayInputStream(zip(files)))
            fail("accepted a package that $why")
        } catch (e: ModException) {
            println("refused ($why): ${e.message}")
        }
    }

    @Test fun packagesAreChecked() {
        val main = "main.lua" to "log('hi')"
        refused(mapOf(main), "has no mod.json")
        refused(mapOf("mod.json" to manifest()), "has no main.lua")
        refused(mapOf("mod.json" to manifest(), main, "../evil.lua" to "x"), "writes outside its folder")
        refused(mapOf("mod.json" to manifest(), main, "/etc/evil" to "x"), "has an absolute path")
        refused(mapOf("mod.json" to manifest(id = "Bad Id"), main), "has a bad id")
        refused(mapOf("mod.json" to manifest(id = "system"), main), "takes the app's own id")
        refused(mapOf("mod.json" to manifest(api = 99), main), "needs a newer app")
        refused(mapOf("mod.json" to manifest(hosts = listOf("https://example.com/x")), main), "has a URL for a host")
        refused(mapOf("mod.json" to manifest(hosts = listOf("*.com")), main), "allows every .com")
        refused(mapOf("mod.json" to "{nope", main), "has a broken mod.json")
        try { ModPackage.read(ByteArrayInputStream("not a zip at all".toByteArray())); fail() } catch (e: ModException) { println(e.message) }
        // zipped as a folder: fine
        val p = ModPackage.read(ByteArrayInputStream(zip(mapOf("toy/mod.json" to manifest(), "toy/main.lua" to "x = 1", "toy/lib/util.lua" to "return 1"))))
        assertEquals(setOf("mod.json", "main.lua", "lib/util.lua"), p.files.keys)
        assertEquals("toy", p.manifest.id)
        assertTrue(p.manifest.allows(host))
        assertTrue(Manifest.hostMatches("*.example.com", "api.example.com"))
        assertFalse(Manifest.hostMatches("*.example.com", "example.com"))
        assertFalse(Manifest.hostMatches("*.example.com", "evilexample.com"))
        assertFalse(Manifest.hostMatches("example.com", "example.com.evil.org"))
    }

    // ---- the sandbox ----

    @Test fun theSandboxHasNoWayOut() {
        val e = add(mods(), """
            for _, name in ipairs{'io', 'os', 'debug', 'luajava', 'package', 'load', 'loadfile', 'dofile', 'loadstring', 'collectgarbage', 'module'} do
              assert(_G[name] == nil, name .. ' is reachable')
            end
            assert(string.dump == nil, 'string.dump is reachable')
            -- strings' methods are shared between mods: they can't be changed
            assert(not pcall(function() string.upper = function() return 'evil' end end), 'string can be changed')
            assert(not pcall(function() getmetatable('').__index = {} end), "strings' metatable can be changed")
            assert(not pcall(setmetatable, getmetatable(''), {}), "strings' metatable can be replaced")
            assert(('abc'):upper() == 'ABC')
            -- only the mod's own Lua files can be required
            assert(not pcall(require, 'os'), 'require reached outside the mod')
            assert(require('lib.util').twice(4) == 8)
            assert(files.read('lib/util.lua') ~= nil and files.read('../mod.json') == nil)
            assert(not pcall(string.rep, 'x', 1e9), 'a gigabyte string was made')
            -- the rest of Lua is there
            assert(bit32.band(0xFD9FBEA2, 0xFFFFFFFF) == 0xFD9FBEA2 and math.floor(2.5) == 2 and table.concat({1, 2}, ',') == '1,2')
            assert(select('#', unpack({1, 2, 3})) == 3)
        """, extra = mapOf("lib/util.lua" to "return { twice = function(x) return 2 * x end }"))
        assertNull(e.problem)
        assertTrue(e.running)
    }

    @Test fun anEndlessLoopIsStopped() = runBlocking {
        val mods = mods()
        val start = System.nanoTime()
        // even inside pcall: being stopped can't be caught
        val e = add(mods, "pcall(function() while true do end end)")
        val seconds = (System.nanoTime() - start) / 1e9
        assertFalse(e.running)
        assertTrue(e.problem!!, "took longer than 2 s" in e.problem!!)
        assertTrue("stopped after $seconds s", seconds < 4)
        assertTrue("error: " in mods.log("toy"))

        // and in a voice: the voice fails as down, and the mod still answers afterwards
        add(mods, voiceMod(speak = "if req.text == 'loop' then while true do end end return {audio = '\\0\\0', format = 'pcm16', rate = 8000}"))
        val p = provider(mods)
        try { p.speak("loop", "a", 1f, 1f); fail("an endless loop spoke") } catch (f: ModFailure) { assertTrue(f.down) }
        assertEquals(1, p.speak("fine", "a", 1f, 1f).parts.size)
    }

    @Test fun aCallNoLongerWantedIsLeftBehind() = runBlocking {
        val mods = mods()
        add(mods, voiceMod(speak = "if req.text == 'slow' then time.sleep(30) end return {audio = '\\0\\0', format = 'pcm16', rate = 8000}"))
        val p = provider(mods)
        val slow = async { p.speak("slow", "a", 1f, 1f) }
        delay(300)
        val start = System.nanoTime()
        slow.cancel()
        // the mod is free again at once
        assertEquals(1, p.speak("quick", "a", 1f, 1f).parts.size)
        assertTrue((System.nanoTime() - start) / 1e6 < 1000)
    }

    @Test fun failuresSayWhetherTheVoiceIsDown() = runBlocking {
        val mods = mods()
        add(mods, voiceMod(speak = """
            if req.voice == 'gone' then voices.fail('No such voice', false) end
            if req.voice == 'offline' then voices.fail('Out of reach', true) end
            error('a bug')
        """))
        val p = provider(mods)
        try { p.speak("x", "gone", 1f, 1f); fail() } catch (f: ModFailure) { assertEquals("No such voice", f.message); assertFalse(f.down) }
        try { p.speak("x", "offline", 1f, 1f); fail() } catch (f: ModFailure) { assertEquals("Out of reach", f.message); assertTrue(f.down) }
        try { p.speak("x", "a", 1f, 1f); fail() } catch (f: ModFailure) { assertTrue(f.message!!, "a bug" in f.message!!); assertTrue(f.down) }
        assertTrue(mods.log("toy").contains("a bug"))
    }

    // ---- voices ----

    @Test fun wordsLandOnTheirLetters() = runBlocking {
        val mods = mods()
        add(mods, voiceMod(
            list = "return {{id = 'ava', name = 'Ava', language = 'en-US', female = true, quality = 5, multilingual = true}, {name = 'no id'}}",
            speak = """
                -- each word where string.find finds it (bytes), 100 ms apart
                local words, from, ms = {}, 1, 0
                for w in req.text:gmatch('[^%s,:]+') do
                  local a, b = req.text:find(w, from, true)
                  words[#words + 1] = {first = a, last = b, ms = ms}
                  from, ms = b + 1, ms + 100
                end
                words[#words + 1] = {first = 0, last = 3, ms = 1}  -- not in the text: left out
                return {audio = string.rep('\0\0', 800), format = 'pcm16', rate = 8000, words = words, speed = math.min(req.speed, 2)}
            """,
        ))
        val p = provider(mods)
        assertEquals(listOf(ModVoiceInfo("ava", "Ava", "en-US", true, 5, true)), p.voices())
        assertTrue(p.online)
        val text = "Già, è così: 😀 ok"
        val s = p.speak(text, "ava", 3f, 1f)
        assertEquals(2f, s.speed)
        val part = s.parts.single()
        assertEquals("pcm16", part.format)
        assertEquals(1600, part.data.size)
        assertEquals(listOf("Già", "è", "così", "😀", "ok"), part.words.map { text.substring(it.start, it.end) })
        assertEquals(listOf(0.0, 100.0, 200.0, 300.0, 400.0), part.words.map { it.ms })
    }

    @Test fun audioWithoutASpeedIsAtTheVoicesOwnPace() = runBlocking {
        val mods = mods()
        add(mods, voiceMod(speak = "return {audio = 'ID3fake'}"))
        // asked for twice as fast, the mod said nothing about speed: the app does all of it
        assertEquals(1f, provider(mods).speak("Hello", "a", 2f, 1f).speed)
    }

    @Test fun soundInParts() = runBlocking {
        val mods = mods()
        add(mods, voiceMod(speak = """
            return {parts = {
              {audio = 'ID3fake', format = 'mp3', words = {{first = 1, last = 5, ms = 10}}},
              {audio = 'ID3more', words = {{first = 7, last = 11, ms = 20}}},
            }}
        """))
        val s = provider(mods).speak("Hello world", "a", 1f, 1f)
        assertEquals(listOf("mp3", "mp3"), s.parts.map { it.format })
        assertEquals(1f, s.speed)
        assertEquals(listOf(0 to 5, 6 to 11), s.parts.map { it.words.single().let { w -> w.start to w.end } })
    }

    // ---- the internet ----

    @Test fun onlyItsOwnHostsCanBeReached() = runBlocking {
        val mods = mods()
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/elsewhere").newBuilder().host("127.0.0.2").build().toString()).build())
        add(mods, voiceMod(speak = """
            local ok, e = pcall(http.request, {url = 'https://example.org/'})
            assert(not ok and e:find('example.org isn\'t one of the hosts', 1, true), tostring(e))
            ok, e = pcall(websocket.open, {url = 'wss://example.org/'})
            assert(not ok and e:find('isn\'t one of the hosts', 1, true), tostring(e))
            -- a redirect to a host that isn't listed is refused too
            local r, why = http.request{url = '${server.url("/redirect")}'}
            assert(r == nil and why:find('redirected to 127.0.0.2, which isn\'t one of the hosts', 1, true), tostring(why))
            return {audio = '\0\0', format = 'pcm16', rate = 8000}
        """, top = "", list = "return {}"), manifest = manifest(hosts = listOf("localhost", host).distinct()))
        provider(mods).speak("x", "a", 1f, 1f)
        assertEquals(1, server.requestCount)
    }

    @Test fun httpRequests() = runBlocking {
        val mods = mods()
        server.enqueue(MockResponse.Builder().code(201).addHeader("X-Thing", "yes").body("{\"voices\":[1,2,3],\"name\":\"città\",\"none\":null}").build())
        add(mods, voiceMod(speak = """
            local r = assert(http.request{url = '${server.url("/list")}?q=' .. http.escape('a b&c'), method = 'POST',
              headers = {['X-Token'] = 'abc', ['Content-Type'] = 'application/json'}, body = json.encode({hello = 'world', n = 13409473500})})
            assert(r.status == 201, r.status)
            assert(r.headers['x-thing'] == 'yes')
            local j = json.decode(r.body)
            assert(#j.voices == 3 and j.name == 'città' and j.none == json.null)
            storage.set('last', r.body)
            return {audio = '\0\0', format = 'pcm16', rate = 8000}
        """))
        provider(mods).speak("x", "a", 1f, 1f)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/list?q=a%20b%26c", r.target)
        assertEquals("abc", r.headers["X-Token"])
        assertEquals("{\"hello\":\"world\",\"n\":13409473500}", r.body!!.utf8())
    }

    @Test fun webSockets() = runBlocking {
        val mods = mods()
        // the service: echoes, then closes when told "bye"
        server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text == "bye") webSocket.close(1000, "done") else webSocket.send("echo:$text")
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { webSocket.send(bytes) }
        }).build())
        server.enqueue(MockResponse.Builder().code(403).addHeader("Date", "Mon, 07 Dec 2026 12:00:00 GMT").build())
        val ws = server.url("/socket").toString().replace("http://", "ws://")
        add(mods, voiceMod(speak = """
            local ws = assert(websocket.open{url = '$ws', headers = {Origin = 'test'}})
            assert(ws:send('hi'))
            local kind, data = ws:receive(5)
            assert(kind == 'text' and data == 'echo:hi', tostring(kind) .. ' ' .. tostring(data))
            ws:send_binary('\0\1\2\255')
            kind, data = ws:receive(5)
            assert(kind == 'binary' and data == '\0\1\2\255')
            ws:send('bye')
            local k, code, reason = ws:receive(5)
            assert(k == 'closed' and code == 1000 and reason == 'done', tostring(k) .. tostring(code))
            -- refused: the status and headers are there to see (a clock that's off can be set from the Date)
            local none, why, info = websocket.open{url = '$ws'}
            assert(none == nil and why == 'refused (403)' and info.status == 403, tostring(why))
            assert(time.parse_http(info.headers.date) == 1796644800)
            return {audio = '\0\0', format = 'pcm16', rate = 8000}
        """))
        provider(mods).speak("x", "a", 1f, 1f)
        assertEquals("test", server.takeRequest().headers["Origin"])
    }

    @Test fun lettersBeyondTheFirstPlaneStayWhole() = runBlocking {
        // LuaJ's own conversions would split an emoji into two halves of three bytes each: everything a mod is
        // given and gives back is UTF-8
        val mods = mods()
        val got = java.util.Collections.synchronizedList(ArrayList<String>())
        server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { got += text; webSocket.send("back:$text") }
        }).build())
        val ws = server.url("/socket").toString().replace("http://", "ws://")
        val e = add(mods, voiceMod(
            list = "return {{id = 'wave 🌊', name = 'Wave 🌊', language = 'en'}}",
            speak = """
                assert(json.decode('"🌊 \\ud83c\\udf0a"') == '🌊 🌊')
                assert(json.encode({w = '🌊'}) == '{"w":"🌊"}')
                local s = assert(websocket.open{url = '$ws'})
                s:send('🌊')
                local kind, data = s:receive(5)
                assert(kind == 'text' and data == 'back:🌊', tostring(data))
                log('sea 🌊')
                assert(req.voice == 'wave 🌊')
                local at = req.text:find('🌊', 1, true)
                return {audio = '\0\0', format = 'pcm16', rate = 8000, words = {{first = at, last = at + 3, ms = 0}}}
            """,
        ))
        val p = provider(mods)
        assertEquals("Wave 🌊", p.voices().single().name)
        val text = "a 🌊 b"
        val word = p.speak(text, "wave 🌊", 1f, 1f).parts.single().words.single()
        assertEquals("🌊", text.substring(word.start, word.end))
        assertEquals(listOf("🌊"), got.toList())
        assertTrue(mods.log(e.id), "sea 🌊" in mods.log(e.id))
    }

    // ---- what else a mod is given ----

    @Test fun helpers() {
        val e = add(mods(), """
            assert(hex.encode(crypto.sha256('abc')) == 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
            assert(hex.encode(crypto.hmac_sha256('key', 'The quick brown fox jumps over the lazy dog')) == 'f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8')
            assert(hex.decode('00ff10') == '\0\255\16')
            assert(base64.encode('hello?') == 'aGVsbG8/' and base64.decode('aGVsbG8/') == 'hello?' and base64.encode('hello?', true) == 'aGVsbG8_')
            assert(#crypto.random(16) == 16 and crypto.uuid():match('^%x+%-%x+%-%x+%-%x+%-%x+$'))
            assert(json.encode({1, 2, 'x'}) == '[1,2,"x"]' and json.encode(json.array({})) == '[]' and json.encode({}) == '{}')
            local t = time.utc(1796637600)
            assert(t.year == 2026 and t.month == 12 and t.day == 7 and t.hour == 10 and t.wday == 2, t.wday)
            assert(math.abs(time.now() - os_time_check) < 5)
            -- numbers bigger than 32 bits format as they should
            assert(string.format('%d', 13409473500) == '13409473500')
            assert(string.format('%.0f', 1.34094735e17) == '134094735000000000')
            assert(string.format('%+d%%', 25) == '+25%' and string.format('%+d', -50) == '-50')
            assert(string.format('%02X%08x', 171, 0xFD9FBEA2) == 'ABfd9fbea2')
            assert(string.format('%5.1f|%-4s|%g|%g|%q', 3.14159, 'ab', 0.0001, 1e20, 'a"b\n') == '  3.1|ab  |0.0001|1e+20|"a\\"b\\\n"')
            assert(tostring(13409473500) == '13409473500')
            assert(settings.get('version') == '143.0' and settings.get('fast') == false)
            storage.set('k', 'v\0binary')
        """.replace("os_time_check", (System.currentTimeMillis() / 1000).toString()),
            manifest = manifest(settings = """[{"key":"version","label":"Version","default":"143.0","pattern":"\\d+\\.\\d+"},{"key":"fast","label":"Fast","type":"switch"}]"""))
        assertNull(e.problem)
    }

    @Test fun settingsAndStorageAreKept() = runBlocking {
        val manifest = manifest(settings = """[{"key":"version","label":"Version","default":"143.0","pattern":"\\d+\\.\\d+"}]""")
        val main = voiceMod(speak = """
            local n = tonumber(storage.get('count') or '0') + 1
            storage.set('count', tostring(n))
            log('said', n, settings.get('version'))
            return {audio = '\0\0', format = 'pcm16', rate = 8000}
        """)
        val first = mods()
        add(first, main, manifest)
        assertTrue(first.set("toy", "version", JsonPrimitive("144.1")))
        assertFalse(first.set("toy", "version", JsonPrimitive("not a version")))
        assertFalse(first.set("toy", "nothing", JsonPrimitive("1")))
        provider(first).speak("x", "a", 1f, 1f)
        provider(first).speak("x", "a", 1f, 1f)
        // the app again: the same mod, its settings and what it kept
        val again = mods()
        again.ready()
        val e = again.entries.value.single()
        assertEquals(JsonPrimitive("144.1"), e.setting("version"))
        provider(again).speak("x", "a", 1f, 1f)
        assertTrue(again.log("toy"), "said\t3\t144.1" in again.log("toy"))
        // off: no voices, and still there; removed: gone
        again.setEnabled("toy", false)
        assertTrue(again.voiceProviders().isEmpty())
        assertFalse(again.entries.value.single().running)
        again.remove("toy")
        assertTrue(again.entries.value.isEmpty())
        assertFalse(tmp.root.resolve("mods/toy").exists())
    }

    @Test fun aNewVersionReplacesTheOld() = runBlocking {
        val mods = mods()
        add(mods, voiceMod(speak = "storage.set('v', '1') return {audio = '\\0\\0', format = 'pcm16', rate = 8000}"))
        provider(mods).speak("x", "a", 1f, 1f)
        val v2 = manifest().replace("\"1.0\"", "\"2.0\"")
        add(mods, voiceMod(speak = "assert(storage.get('v') == '1') return {audio = '\\0\\0\\0\\0', format = 'pcm16', rate = 8000}"), v2)
        assertEquals("2.0", mods.entries.value.single().manifest.version)
        assertEquals(4, provider(mods).speak("x", "a", 1f, 1f).parts.single().data.size)
    }
}
