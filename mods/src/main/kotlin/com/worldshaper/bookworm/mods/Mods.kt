package com.worldshaper.bookworm.mods

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream

/**
 * The mods added to the app, each in a folder of [dir] of its own:
 * - `package/`: its files as they came;
 * - `state.json`: whether it is on, and its settings;
 * - `storage/`: what it keeps;
 * - `log.txt`: what it said, and what went wrong.
 *
 * The ones turned on are loaded in the background when this is made. [plainHttp] lets tests reach a local server
 * without TLS; the app never sets it.
 */
class Mods(
    private val dir: File,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val plainHttp: Boolean = false,
    private val limits: ModLimits = ModLimits(),
) {
    /** A mod as the person sees it: [problem] is why it isn't running, when it's on and isn't. */
    data class Entry(
        val manifest: Manifest,
        val enabled: Boolean,
        val running: Boolean,
        val problem: String?,
        val settings: Map<String, JsonPrimitive>,
        val size: Long,
        val voices: Boolean,
    ) {
        val id: String get() = manifest.id

        /** A setting's value now. */
        fun setting(key: String): JsonPrimitive? {
            val s = manifest.settings.firstOrNull { it.key == key } ?: return null
            return settings[key]?.takeIf(s::accepts) ?: s.fallback
        }
    }

    @Serializable
    private data class State(val enabled: Boolean = true, val settings: Map<String, JsonPrimitive> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val lock = Mutex()
    private val running = LinkedHashMap<String, ModRuntime>()
    private val problems = HashMap<String, String>()
    private val states = HashMap<String, State>()
    private val packages = LinkedHashMap<String, ModPackage>()
    private val loaded = CompletableDeferred<Unit>()

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries

    /** Goes up each time something about the mods changes (one added, turned off, a setting changed). */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    @Volatile private var providers: List<ModVoiceProvider> = emptyList()

    init {
        scope.launch {
            try {
                lock.withLock {
                    withContext(Dispatchers.IO) { scan() }
                    for (id in packages.keys.toList()) if (states[id]?.enabled != false) start(id)
                    publish()
                }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    /** Waits until the mods that are on have been loaded. */
    suspend fun ready() = loaded.await()

    /** The voices of the mods running now. */
    fun voiceProviders(): List<ModVoiceProvider> = providers

    fun log(id: String): String = ModLog(File(folder(id), LOG)).read()

    fun clearLog(id: String) = ModLog(File(folder(id), LOG)).clear()

    /** Reads a `.bwmod` to show what it is before it is added. Throws [ModException] saying what's wrong with it. */
    suspend fun open(input: InputStream): ModPackage = withContext(Dispatchers.IO) { ModPackage.read(input) }

    /** The mod already added with [pkg]'s id, if any (it is replaced by adding [pkg]). */
    fun installed(pkg: ModPackage): Entry? = _entries.value.firstOrNull { it.id == pkg.manifest.id }

    /** Adds [pkg] (or replaces the version there was, keeping its settings and storage), turned on, and loads it. */
    suspend fun install(pkg: ModPackage) = lock.withLock {
        val id = pkg.manifest.id
        stop(id)
        withContext(Dispatchers.IO) {
            val f = folder(id)
            f.mkdirs()
            val fresh = File(f, "package.new")
            pkg.writeTo(fresh)
            val old = File(f, PACKAGE)
            old.deleteRecursively()
            if (!fresh.renameTo(old)) throw ModException("The mod couldn't be saved")
            val state = (states[id] ?: State()).copy(enabled = true)
            states[id] = state
            save(id, state)
            ModLog(File(f, LOG)).add("added ${pkg.manifest.name} ${pkg.manifest.version}")
        }
        packages[id] = pkg
        start(id)
        publish()
    }

    /** Takes the mod away, with what it kept. */
    suspend fun remove(id: String) = lock.withLock {
        stop(id)
        packages.remove(id)
        states.remove(id)
        problems.remove(id)
        withContext(Dispatchers.IO) { folder(id).deleteRecursively() }
        publish()
    }

    suspend fun setEnabled(id: String, on: Boolean) = lock.withLock {
        val state = (states[id] ?: return@withLock).copy(enabled = on)
        states[id] = state
        withContext(Dispatchers.IO) { save(id, state) }
        if (on) start(id) else stop(id)
        publish()
    }

    /** Sets one of the mod's settings; a value it doesn't accept is refused (false). */
    suspend fun set(id: String, key: String, value: JsonPrimitive): Boolean = lock.withLock {
        val pkg = packages[id] ?: return@withLock false
        val s = pkg.manifest.settings.firstOrNull { it.key == key } ?: return@withLock false
        if (!s.accepts(value)) return@withLock false
        val old = states[id] ?: State()
        val state = old.copy(settings = old.settings + (key to value))
        states[id] = state
        withContext(Dispatchers.IO) { save(id, state) }
        publish()
        true
    }

    private fun folder(id: String) = File(dir, id)

    private fun scan() {
        val folders = dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
        for (f in folders) {
            val pkg = runCatching { ModPackage.read(File(f, PACKAGE)) }.getOrNull() ?: continue
            if (pkg.manifest.id != f.name) continue
            packages[f.name] = pkg
            states[f.name] = runCatching { json.decodeFromString(State.serializer(), File(f, STATE).readText()) }.getOrDefault(State())
        }
    }

    private fun save(id: String, state: State) {
        val f = File(folder(id), STATE)
        val tmp = File(folder(id), "$STATE.new")
        tmp.writeText(json.encodeToString(State.serializer(), state))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    private suspend fun start(id: String) {
        val pkg = packages[id] ?: return
        problems.remove(id)
        val log = ModLog(File(folder(id), LOG))
        val runtime = ModRuntime(pkg, folder(id), client, plainHttp, { states[id]?.settings.orEmpty() }, log, limits)
        try {
            runtime.load()
            running[id] = runtime
        } catch (e: ModException) {
            runtime.close()
            problems[id] = e.message ?: "It couldn't be loaded"
        }
    }

    private fun stop(id: String) {
        running.remove(id)?.close()
        problems.remove(id)
    }

    private fun publish() {
        providers = running.values.mapNotNull { it.voices }
        _entries.value = packages.values.map { p ->
            val id = p.manifest.id
            val state = states[id] ?: State()
            Entry(p.manifest, state.enabled, id in running, problems[id], state.settings, p.size, running[id]?.voices != null)
        }.sortedBy { it.manifest.name.lowercase() }
        _changes.value++
    }

    companion object {
        const val PACKAGE = "package"
        const val STATE = "state.json"
        const val LOG = "log.txt"
    }
}
