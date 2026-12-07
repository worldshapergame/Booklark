package com.worldshaper.bookworm.speech

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * The messages of Microsoft Edge's read-aloud service, as edge-tts 7.4.2 sends and reads them: a `speech.config`
 * text message, then the SSML; back come `audio.metadata` text messages with the words' times, binary `Path:audio`
 * messages with the MP3, and `turn.end`.
 */
internal object EdgeProtocol {
    const val HOST = "speech.platform.bing.com"
    const val SYNTHESIZE = "https://$HOST/consumer/speech/synthesize/readaloud/edge/v1"
    const val VOICE_LIST = "https://$HOST/consumer/speech/synthesize/readaloud/voices/list"
    const val DEFAULT_VERSION = com.worldshaper.bookworm.data.ListenPrefs.EDGE_VERSION
    const val ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"

    /** The sound asked for: MP3 at 48 kb/s, so a byte is 1/6000 of a second. */
    const val FORMAT = "audio-24khz-48kbitrate-mono-mp3"
    const val RATE = 24_000

    /** Times in the metadata are in 100 ns ticks. */
    const val TICKS_PER_SECOND = 10_000_000L

    /** The most text sent at once, in UTF-8 bytes once escaped (edge-tts sends 4096). */
    const val MAX_BYTES = 4096

    /** What the service's pace can do: half as fast to twice as fast. Faster is stretched afterwards. */
    const val MIN_RATE = 0.5f
    const val MAX_RATE = 2f

    /** "143.0.3650.75" → "2-143.0.3650.75", the `Sec-MS-GEC-Version` asked for. */
    fun gecVersion(version: String) = "2-$version"

    private fun major(version: String) = version.substringBefore('.').ifEmpty { "143" }

    fun userAgent(version: String): String {
        val m = major(version)
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$m.0.0.0 Safari/537.36 Edg/$m.0.0.0"
    }

    /** The headers of the speech connection, as Edge sends them. */
    fun speechHeaders(version: String, muid: String): List<Pair<String, String>> = listOf(
        "Pragma" to "no-cache",
        "Cache-Control" to "no-cache",
        "Origin" to ORIGIN,
        "User-Agent" to userAgent(version),
        "Accept-Encoding" to "gzip, deflate, br, zstd",
        "Accept-Language" to "en-US,en;q=0.9",
        "Cookie" to "muid=$muid;",
    )

    /** The headers of the voice list's request. */
    fun listHeaders(version: String, muid: String): List<Pair<String, String>> {
        val m = major(version)
        return listOf(
            "Authority" to HOST,
            "Sec-CH-UA" to "\" Not;A Brand\";v=\"99\", \"Microsoft Edge\";v=\"$m\", \"Chromium\";v=\"$m\"",
            "Sec-CH-UA-Mobile" to "?0",
            "Accept" to "*/*",
            "Sec-Fetch-Site" to "none",
            "Sec-Fetch-Mode" to "cors",
            "Sec-Fetch-Dest" to "empty",
            "User-Agent" to userAgent(version),
            // no Accept-Encoding: OkHttp asks for gzip itself, and only unzips what it asked for
            "Accept-Language" to "en-US,en;q=0.9",
            "Cookie" to "muid=$muid;",
        )
    }

    /** A time as the service writes it: "Mon Dec 07 2026 10:15:00 GMT+0000 (Coordinated Universal Time)". */
    fun date(millis: Long): String = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))

    fun config(date: String): String =
        "X-Timestamp:$date\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"true\"}," +
            "\"outputFormat\":\"$FORMAT\"}}}}\r\n"

    fun ssmlMessage(requestId: String, date: String, ssml: String): String =
        "X-RequestId:$requestId\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${date}Z\r\nPath:ssml\r\n\r\n$ssml"

    /** [escaped] (already [escape]d) said by [voice] at [rate] and [pitch]. Nothing else is accepted inside the voice. */
    fun ssml(voice: String, escaped: String, rate: String, pitch: String): String =
        "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='$voice'><prosody pitch='$pitch' rate='$rate' volume='+0%'>$escaped</prosody></voice></speak>"

    /** Control characters the service refuses, as spaces (the text keeps its length, so the words' places hold). */
    fun clean(text: String): String = buildString(text.length) {
        for (c in text) append(if (c.code in 0..8 || c.code in 11..12 || c.code in 14..31) ' ' else c)
    }

    fun escape(text: String): String = buildString(text.length + 8) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            else -> append(c)
        }
    }

    fun unescape(text: String): String =
        if ('&' !in text) text else text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    /** [speed] as the service's rate, as far as it goes: "+25%", "-50%", "+100%". */
    fun rate(speed: Float): String = "%+d%%".format(Locale.US, ((speed.coerceIn(MIN_RATE, MAX_RATE) - 1f) * 100).roundToInt())

    /** [pitch] (times the voice's own) as the service's pitch in hertz: 1.2 is "+30Hz". */
    fun pitch(pitch: Float): String = "%+dHz".format(Locale.US, ((pitch.coerceIn(0.5f, 2f) - 1f) * 150).roundToInt())

    /** How much faster than [MAX_RATE] [speed] is: the sound is stretched by this afterwards (1 when it needn't be). */
    fun stretch(speed: Float): Float = (speed / MAX_RATE).coerceAtLeast(1f)

    /**
     * [text] in pieces the service takes, each with where it starts: split at the last space or line before the limit,
     * never inside a character.
     */
    fun split(text: String, maxBytes: Int = MAX_BYTES): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var start = 0
        while (start < text.length) {
            var bytes = 0
            var end = start
            var lastSpace = -1
            while (end < text.length) {
                val c = text[end]
                val n = when (c) { '&' -> 5; '<', '>' -> 4; else -> if (c.code < 0x80) 1 else if (c.code < 0x800) 2 else if (c.isSurrogate()) 2 else 3 }
                if (bytes + n > maxBytes) break
                bytes += n
                if (c == ' ' || c == '\n') lastSpace = end
                end++
            }
            if (end < text.length) {
                if (lastSpace > start) end = lastSpace + 1
                else if (end > start && text[end - 1].isHighSurrogate()) end--
                if (end <= start) end = start + 1
            }
            val piece = text.substring(start, end)
            if (piece.isNotBlank()) out += start to piece
            start = end
        }
        return out
    }

    /** A text message: its headers, and what comes after them. */
    fun text(message: String): Pair<Map<String, String>, String> {
        val split = message.indexOf("\r\n\r\n")
        val head = if (split >= 0) message.substring(0, split) else message
        val body = if (split >= 0) message.substring(split + 4) else ""
        return headers(head) to body
    }

    /** A binary message: two bytes saying how long its headers are, the headers, then the data. */
    fun binary(message: ByteArray): Pair<Map<String, String>, ByteArray>? {
        if (message.size < 2) return null
        val n = ((message[0].toInt() and 0xFF) shl 8) or (message[1].toInt() and 0xFF)
        if (2 + n > message.size) return null
        val head = String(message, 2, n, Charsets.UTF_8)
        return headers(head) to message.copyOfRange(2 + n, message.size)
    }

    private fun headers(head: String): Map<String, String> = head.split("\r\n").mapNotNull { line ->
        val i = line.indexOf(':')
        if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
    }.toMap()

    /** A word the service said, and when: [offset] and [duration] in ticks from the start of its sound. */
    data class Boundary(val text: String, val offset: Long, val duration: Long)

    private val json = Json { ignoreUnknownKeys = true }

    /** The words in an `audio.metadata` message's body. */
    fun boundaries(body: String): List<Boundary> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val list = root["Metadata"] as? JsonArray ?: return emptyList()
        return list.mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            if (o["Type"]?.jsonPrimitive?.content != "WordBoundary") return@mapNotNull null
            val d = o["Data"]?.jsonObject ?: return@mapNotNull null
            val text = d["text"]?.jsonObject?.get("Text")?.jsonPrimitive?.content ?: return@mapNotNull null
            Boundary(unescape(text), d["Offset"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null, d["Duration"]?.jsonPrimitive?.longOrNull ?: 0)
        }
    }

    /**
     * The words heard, placed on the letters of [text] (the piece sent, starting at letter [start] of the whole) in
     * order, at sample rate [rate]. A word the service says differently from how it is written is left out.
     */
    fun place(text: String, start: Int, words: List<Boundary>, rate: Int, frameOffset: Int = 0): List<WordAt> {
        val out = ArrayList<WordAt>()
        var from = 0
        for (w in words) {
            if (w.text.isBlank()) continue
            var i = text.indexOf(w.text, from)
            if (i < 0) i = text.indexOf(w.text, from, ignoreCase = true)
            if (i < 0) continue
            val frame = (w.offset * rate / TICKS_PER_SECOND).toInt() + frameOffset
            out += WordAt(start + i, start + i + w.text.length, frame)
            from = i + w.text.length
        }
        return out
    }

    /** A voice's name as people would say it: "en-US-AvaMultilingualNeural" is "Ava (multilingual)". */
    fun nameOf(shortName: String, locale: String): String {
        var n = shortName.removePrefix("$locale-")
        if (n == shortName) n = shortName.substringAfterLast('-')
        n = n.removeSuffix("Neural")
        val multilingual = n.endsWith("Multilingual")
        n = n.removeSuffix("Multilingual")
        return if (multilingual) "$n (multilingual)" else n
    }

    /** The voice list's JSON as voices. */
    fun voices(body: String): List<Voice> {
        val list = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        return list.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val short = o["ShortName"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val locale = o["Locale"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (o["Status"]?.jsonPrimitive?.content == "Deprecated") return@mapNotNull null
            val categories = (o["VoiceTag"] as? JsonObject)?.get("ContentCategories")?.let { c ->
                (c as? JsonArray)?.map { it.jsonPrimitive.content.trim() }
            }.orEmpty()
            val multilingual = "Multilingual" in short
            Voice(
                engine = EdgeVoices.ID, id = short, name = nameOf(short, locale), language = locale, online = true,
                female = when (o["Gender"]?.jsonPrimitive?.content) { "Female" -> true; "Male" -> false; else -> null },
                // the newest voices (which can also say other languages) first, then those made for reading at length;
                // never a cartoon's
                quality = 1000 + (if (multilingual) 40 else 0) + (if ("Novel" in categories) 20 else 0) - (if ("Cartoon" in categories) 300 else 0),
                multilingual = multilingual,
            )
        }
    }
}
