package com.brainiac.booklark.mods

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** Something wrong with a mod, said so that the person adding or using it understands. */
open class ModException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The mod API this app offers. A mod asks for the level it was written for, and isn't loaded if that's newer. */
const val API_LEVEL = 1

/**
 * A setting the person can change in the mod's page: text, a number, a switch or one of a few [options]. The mod reads
 * it with `settings.get(key)`.
 */
@Serializable
data class ModSetting(
    val key: String,
    val label: String,
    val type: String = TEXT,
    val default: JsonPrimitive? = null,
    val help: String? = null,
    /** For text: what it must look like (a regular expression the whole value matches). */
    val pattern: String? = null,
    /** For a choice: the values to choose from. */
    val options: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
) {
    /** The value the mod gets when none has been set. */
    val fallback: JsonPrimitive get() = default ?: when (type) {
        SWITCH -> JsonPrimitive(false)
        NUMBER -> JsonPrimitive(min ?: 0.0)
        CHOICE -> JsonPrimitive(options.firstOrNull() ?: "")
        else -> JsonPrimitive("")
    }

    /** Whether [value] can be this setting's value. */
    fun accepts(value: JsonPrimitive): Boolean = when (type) {
        SWITCH -> value.booleanOrNull != null && !value.isString
        NUMBER -> !value.isString && value.doubleOrNull?.let { (min == null || it >= min) && (max == null || it <= max) } == true
        CHOICE -> value.isString && value.content in options
        else -> value.isString && value.content.length <= 2000 && (pattern == null || runCatching { Regex(pattern!!).matches(value.content) }.getOrDefault(false))
    }

    companion object {
        const val TEXT = "text"
        const val NUMBER = "number"
        const val SWITCH = "switch"
        const val CHOICE = "choice"
    }
}

/** What a mod says about itself in its `mod.json`. */
@Serializable
data class Manifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String = "",
    val description: String = "",
    /** The mod API level it was written for. */
    @SerialName("api") val api: Int,
    /** The only internet hosts it may reach: "example.com", or "*.example.com" for any below it. */
    val hosts: List<String> = emptyList(),
    val settings: List<ModSetting> = emptyList(),
) {
    /** Whether it may reach [host]. */
    fun allows(host: String): Boolean = hosts.any { hostMatches(it, host) }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val ID = Regex("[a-z0-9][a-z0-9_.-]{0,47}")
        private val KEY = Regex("[A-Za-z_][A-Za-z0-9_]{0,47}")
        private val HOST = Regex("""(\*\.)?[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*""")

        /** Names the app's own voices and parts use, which a mod can't take. */
        val RESERVED = setOf("system", "booklark", "bookworm", "app", "phone", "supertonic", "piper", "builtin")

        fun parse(bytes: ByteArray): Manifest {
            val m = try {
                json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8))
            } catch (e: Exception) {
                throw ModException("Its mod.json can't be read: ${e.message?.lineSequence()?.firstOrNull() ?: "not JSON"}", e)
            }
            m.check()
            return m
        }

        fun hostMatches(pattern: String, host: String): Boolean {
            val h = host.lowercase().trimEnd('.')
            return if (pattern.startsWith("*.")) h.endsWith(pattern.substring(1)) && h.length > pattern.length - 1 else h == pattern
        }
    }

    private fun check() {
        fun bad(why: String): Nothing = throw ModException(why)
        if (!ID.matches(id)) bad("Its id \"$id\" isn't allowed: lower-case letters, digits, '.', '-' and '_', at most 48")
        if (id in RESERVED) bad("Its id \"$id\" is the app's own")
        if (name.isBlank() || name.length > 60) bad("Its name must be 1 to 60 letters long")
        if (version.isBlank() || version.length > 30) bad("Its version must be 1 to 30 letters long")
        if (author.length > 100 || description.length > 2000) bad("Its author or description is too long")
        if (api < 1) bad("It asks for mod API level $api, which doesn't exist")
        if (api > API_LEVEL) bad("It needs a newer Booklark (mod API level $api; this one has $API_LEVEL)")
        if (hosts.size > 20) bad("It asks for more than 20 internet hosts")
        for (h in hosts) {
            if (!HOST.matches(h) || h.length > 253) bad("\"$h\" isn't an internet host name (just the name: example.com, or *.example.com)")
            if (h.startsWith("*.") && h.count { it == '.' } < 2) bad("\"$h\" would allow too many hosts")
        }
        if (settings.size > 30) bad("It has more than 30 settings")
        val keys = HashSet<String>()
        for (s in settings) {
            if (!KEY.matches(s.key)) bad("Setting key \"${s.key}\" isn't allowed: letters, digits and '_'")
            if (!keys.add(s.key)) bad("Setting \"${s.key}\" is there twice")
            if (s.label.isBlank() || s.label.length > 60) bad("Setting \"${s.key}\" needs a label of 1 to 60 letters")
            if (s.type !in setOf(ModSetting.TEXT, ModSetting.NUMBER, ModSetting.SWITCH, ModSetting.CHOICE)) bad("Setting \"${s.key}\" has an unknown type \"${s.type}\"")
            if (s.type == ModSetting.CHOICE && s.options.isEmpty()) bad("Setting \"${s.key}\" has no options to choose from")
            if (s.pattern != null && runCatching { Regex(s.pattern) }.isFailure) bad("Setting \"${s.key}\" has a pattern that isn't a regular expression")
            if (!s.accepts(s.fallback)) bad("Setting \"${s.key}\"'s default doesn't fit it")
        }
    }
}
