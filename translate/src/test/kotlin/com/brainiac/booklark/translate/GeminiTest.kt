package com.brainiac.booklark.translate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Gemini's API as a test server answers it. */
class GeminiTest {
    private lateinit var server: MockWebServer
    private val pauses = ArrayList<Long>()

    @Before fun up() { server = MockWebServer().apply { start() } }
    @After fun down() { server.close() }

    private fun gemini(tries: Int = 4) = Gemini(OkHttpClient(), "secret-key", server.url("/").toString(), pause = { pauses += it }, tries = tries)

    /** A generateContent answer whose text is [text] (after a thought, which isn't the answer). */
    private fun answer(text: String, finish: String = "STOP") = MockResponse.Builder().addHeader("Content-Type", "application/json").body(
        """{"candidates":[{"content":{"role":"model","parts":[{"text":"Thinking about it…","thought":true},{"text":${Json.encodeToString(text)}}]},"finishReason":"$finish"}]}""",
    ).build()

    private fun error(code: Int, status: String, message: String, details: String = "") = MockResponse.Builder().code(code)
        .addHeader("Content-Type", "application/json")
        .body("""{"error":{"code":$code,"message":"$message","status":"$status","details":[$details]}}""").build()

    @Test fun passagesGoWithTheKeyInAHeaderAndComeBackInOrder() {
        server.enqueue(answer("""["Ciao, <b x=\"0\">mondo</b>.","Buona notte."]"""))
        val remote = GeminiRemote(gemini(), "gemini-2.5-flash")
        val out = remote.translate(listOf("Hello, <b x=\"0\">world</b>.", "Good night."), "en", "it", html = true, before = listOf("It was late."))
        assertEquals(listOf("Ciao, <b x=\"0\">mondo</b>.", "Buona notte."), out)

        val request = server.takeRequest()
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", request.target)
        assertEquals("secret-key", request.headers["x-goog-api-key"])
        assertFalse("the key isn't in the address", request.target.contains("secret"))
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        val system = body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(system, system.contains("from English into Italian"))
        assertTrue(system, system.contains("<b x=\"1\">"))
        val prompt = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(prompt, prompt.contains("It was late."))
        assertTrue(prompt, prompt.endsWith("""["Hello, <b x=\"0\">world</b>.","Good night."]"""))
        val config = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", config["responseMimeType"]!!.jsonPrimitive.content)
        val schema = config["responseSchema"]!!.jsonObject
        assertEquals("ARRAY", schema["type"]!!.jsonPrimitive.content)
        assertEquals(2, schema["minItems"]!!.jsonPrimitive.int)
        assertEquals(2, schema["maxItems"]!!.jsonPrimitive.int)
    }

    @Test fun plainTextIsntToldAboutTags() {
        val remote = GeminiRemote(gemini(), "m")
        assertFalse(remote.system("en", "zh-Hant", html = false, terms = emptyList()).contains("<b x"))
        assertTrue(remote.system(null, "zh-Hant", html = false, terms = emptyList()).startsWith("You translate a book into Chinese (Traditional)."))
    }

    @Test fun aWrongCountIsAskedAgainInHalves() {
        server.enqueue(answer("""["Uno e due.","Tre."]"""))
        server.enqueue(answer("""["Uno."]"""))
        server.enqueue(answer("""["Due.","Tre."]"""))
        val out = GeminiRemote(gemini(), "m").translate(listOf("One.", "Two.", "Three."), "en", "it", html = false)
        assertEquals(listOf("Uno.", "Due.", "Tre."), out)
        assertEquals(3, server.requestCount)
    }

    @Test fun anAnswerThatNeverFitsComesBackNull() {
        server.enqueue(answer("""[1]"""))
        server.enqueue(answer("""not JSON"""))
        server.enqueue(answer("""["Bloccato."]""", finish = "SAFETY"))
        server.enqueue(answer("""["   "]"""))
        val remote = GeminiRemote(gemini(), "m")
        repeat(4) { assertEquals(listOf(null), remote.translate(listOf("One."), "en", "it", html = false)) }
    }

    @Test fun busyIsTriedAgainAfterThePauseAsked() {
        server.enqueue(error(429, "RESOURCE_EXHAUSTED", "Quota exceeded.",
            """{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"7s"}"""))
        server.enqueue(error(503, "UNAVAILABLE", "The model is overloaded."))
        server.enqueue(answer("""["Uno."]"""))
        assertEquals(listOf("Uno."), GeminiRemote(gemini(), "m").translate(listOf("One."), "en", "it", html = false))
        assertEquals(listOf(7000L, 4000L), pauses)
    }

    @Test fun aDaysQuotaIsntWaitedFor() {
        server.enqueue(error(429, "RESOURCE_EXHAUSTED", "Quota exceeded.",
            """{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"3600s"}"""))
        val e = runCatching { GeminiRemote(gemini(), "m").translate(listOf("One."), "en", "it", html = false) }.exceptionOrNull()
        assertTrue(e is GeminiException)
        assertEquals("Gemini's limit for this key was reached; try again later.", e!!.message)
        assertEquals(1, server.requestCount)
    }

    @Test fun aBadKeyIsSaidPlainlyAndNotTriedAgain() {
        server.enqueue(error(400, "INVALID_ARGUMENT", "API key not valid. Please pass a valid API key.",
            """{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}"""))
        val e = runCatching { gemini().models() }.exceptionOrNull() as GeminiException
        assertEquals("Gemini refused the key: check it in Voices and models.", e.message)
        assertEquals(400, e.status)
        assertEquals(1, server.requestCount)
    }

    @Test fun aModelGoneAndAPlaceNotServedAreSaid() {
        server.enqueue(error(404, "NOT_FOUND", "models/gemini-1.0-pro is not found."))
        server.enqueue(error(400, "FAILED_PRECONDITION", "User location is not supported for the API use."))
        val remote = GeminiRemote(gemini(), "gemini-1.0-pro")
        assertEquals("Gemini has no model “gemini-1.0-pro” now: choose another in Voices and models.",
            runCatching { remote.translate(listOf("One."), "en", "it", false) }.exceptionOrNull()!!.message)
        assertEquals("Gemini's API isn't offered where you are.",
            runCatching { remote.translate(listOf("One."), "en", "it", false) }.exceptionOrNull()!!.message)
    }

    @Test fun noAnswerAtAllIsTriedThenSaid() {
        server.close()
        val e = runCatching { gemini(tries = 2).models() }.exceptionOrNull()
        assertTrue(e is GeminiException)
        assertTrue(e!!.message!!, e.message!!.startsWith("Gemini couldn't be reached"))
        assertEquals(listOf(2000L), pauses)
    }

    @Test fun modelsThatWriteTextAreListedPageByPageTheNewestStableFlashFirst() {
        fun model(id: String, vararg methods: String = arrayOf("generateContent", "countTokens")) =
            """{"name":"models/$id","displayName":"${id.uppercase()}","inputTokenLimit":1048576,"outputTokenLimit":65536,""" +
                """"supportedGenerationMethods":[${methods.joinToString(",") { "\"$it\"" }}]}"""
        server.enqueue(MockResponse.Builder().body(
            """{"models":[${model("gemini-2.0-flash")},${model("gemini-2.5-pro")},${model("text-embedding-004", "embedContent")},${model("gemini-2.5-flash-preview-tts")}],"nextPageToken":"p2"}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"models":[${model("gemini-2.5-flash")},${model("gemini-3-flash-preview")},${model("gemini-2.5-flash-image")},${model("gemini-2.5-flash-lite")}]}""",
        ).build())
        val models = gemini().models()
        assertEquals(listOf("gemini-2.5-flash", "gemini-3-flash-preview", "gemini-2.5-flash-lite", "gemini-2.5-pro", "gemini-2.0-flash"), models.map { it.id })
        assertEquals("GEMINI-2.5-FLASH", models[0].name)
        assertEquals(65536, models[0].output)
        assertTrue(server.takeRequest().target.startsWith("/v1beta/models?pageSize="))
        assertTrue(server.takeRequest().target.contains("pageToken=p2"))
    }

    @Test fun onlyTheGlossarysTermsInThePassagesAreSent() {
        val glossary = listOf(Term("Frodo", "Frodo"), Term("the Shire", "la Contea"), Term("Mordor", "Mordor"))
        server.enqueue(answer("""["Frodo lasciò la Contea."]"""))
        GeminiRemote(gemini(), "m", glossary).translate(listOf("Frodo left the Shire."), "en", "it", html = false)
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body, body.contains("the Shire → la Contea"))
        assertFalse(body, body.contains("Mordor"))
        // a passage translated with other terms isn't the same in the cache; with other terms it doesn't have, it is
        val with = GeminiRemote(gemini(), "m", glossary)
        assertNotEquals(with.keyOf("Frodo left the Shire."), GeminiRemote(gemini(), "m").keyOf("Frodo left the Shire."))
        assertEquals(with.keyOf("Frodo left."), GeminiRemote(gemini(), "m", glossary.dropLast(1) + Term("the Shire", "il Borgo")).keyOf("Frodo left."))
        assertEquals(with.id, GeminiRemote(null, "m", glossary.reversed()).id)
        assertNotEquals(with.id, GeminiRemote(null, "m").id)
    }

    @Test fun termsAreSuggestedFromTheBook() {
        server.enqueue(answer("""[{"term":"Frodo","translation":"Frodo"},{"term":"the Shire","translation":"la Contea"},{"term":"frodo","translation":"x"},{"term":" ","translation":"y"}]"""))
        val terms = GeminiRemote(gemini(), "m").suggest("Frodo left the Shire.", "en", "it")
        assertEquals(listOf(Term("Frodo", "Frodo"), Term("the Shire", "la Contea")), terms)
        val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("OBJECT", body["generationConfig"]!!.jsonObject["responseSchema"]!!.jsonObject["items"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertNull(body["generationConfig"]!!.jsonObject["responseSchema"]!!.jsonObject["minItems"])
    }
}
