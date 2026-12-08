package com.brainiac.booklark.translation

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.brainiac.booklark.translate.Gemini
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * The reader's own Gemini API key, and how Booklark uses it: which model, and whether books are translated with it.
 * Without a key Gemini is never contacted.
 *
 * The key is sealed with a key the phone's Keystore makes and never lets out (AES-GCM), and kept out of backups
 * (noBackupFilesDir); a phone it is restored on asks for it again. [sealer] seals it (a test's seals it its own way).
 */
class GeminiSettings(
    private val context: Context,
    private val http: OkHttpClient,
    private val sealer: Sealer = KeystoreSealer(),
    /** Where Gemini's API is (a test's server, in tests). */
    private val base: String = "https://generativelanguage.googleapis.com/",
) {
    /** Seals and opens the key. */
    interface Sealer {
        fun seal(plain: ByteArray): ByteArray
        fun open(sealed: ByteArray): ByteArray
        /** Forgets the key it seals with (what it sealed can't be opened again). */
        fun forget()
    }

    /**
     * What is set: whether there is a key, whether books are translated with Gemini ([on]), the [model] chosen and
     * those the key may use, and [version], which changes whenever the key or model does.
     */
    data class State(val hasKey: Boolean, val on: Boolean, val model: String?, val models: List<Gemini.Model>, val version: Int = 0) {
        /** Whether books are translated with Gemini now. */
        val active get() = hasKey && on && model != null
    }

    private val file get() = File(context.noBackupFilesDir, "gemini/key")
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    private val _state = MutableStateFlow(read(0))
    val state: StateFlow<State> = _state

    val active: Boolean get() = _state.value.active

    private fun read(version: Int) = State(
        hasKey = file.isFile,
        on = prefs.getBoolean(ON, true),
        model = prefs.getString(MODEL, null),
        models = prefs.getString(MODELS, null).orEmpty().lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2 || parts[0].isEmpty()) null
            else Gemini.Model(parts[0], parts[1], parts.getOrNull(2)?.toIntOrNull() ?: 0, parts.getOrNull(3)?.toIntOrNull() ?: 0)
        },
        version = version,
    )

    private fun changed() { _state.value = read(_state.value.version + 1) }

    /** The key, opened; null when there is none (or it can't be opened: the phone's Keystore lost its key). */
    fun key(): String? = runCatching { if (file.isFile) String(sealer.open(file.readBytes()), Charsets.UTF_8) else null }.getOrNull()

    /** A client for Gemini with the key; null without one. */
    fun client(): Gemini? = key()?.let { Gemini(http, it, base) }

    /**
     * Checks [key] by listing the models it may use, then keeps it (sealed) with them, and the suggested model
     * chosen unless the one chosen before is among them. Throws Gemini's refusal (a [java.io.IOException]) and keeps
     * nothing when the check fails.
     */
    suspend fun save(key: String): List<Gemini.Model> = withContext(Dispatchers.IO) {
        val clean = key.trim()
        require(clean.isNotEmpty()) { "The key is empty" }
        val models = Gemini(http, clean, base).models()
        if (models.isEmpty()) throw java.io.IOException("Gemini offers this key no model that writes text.")
        val sealed = sealer.seal(clean.toByteArray(Charsets.UTF_8))
        val f = file
        f.parentFile?.mkdirs()
        val part = File(f.path + ".part")
        part.writeBytes(sealed)
        if (!part.renameTo(f)) { part.delete(); throw java.io.IOException("The key couldn't be kept") }
        val chosen = prefs.getString(MODEL, null)?.takeIf { id -> models.any { it.id == id } } ?: Gemini.suggested(models)?.id
        prefs.edit().putString(MODELS, encode(models)).putString(MODEL, chosen).putBoolean(ON, true).apply()
        changed()
        models
    }

    /** Asks Gemini again which models the key may use (one may have gone, or a new one come). */
    suspend fun refreshModels(): List<Gemini.Model> = withContext(Dispatchers.IO) {
        val models = client()?.models() ?: return@withContext emptyList()
        val chosen = prefs.getString(MODEL, null)?.takeIf { id -> models.any { it.id == id } } ?: Gemini.suggested(models)?.id
        prefs.edit().putString(MODELS, encode(models)).putString(MODEL, chosen).apply()
        changed()
        models
    }

    fun setModel(id: String) { prefs.edit().putString(MODEL, id).apply(); changed() }

    fun setOn(on: Boolean) { prefs.edit().putBoolean(ON, on).apply(); changed() }

    /** Forgets the key (and the Keystore's key that sealed it), and the models it could use. */
    fun forget() {
        file.delete()
        runCatching { sealer.forget() }
        prefs.edit().remove(MODELS).remove(MODEL).remove(ON).apply()
        changed()
    }

    private fun encode(models: List<Gemini.Model>) =
        models.joinToString("\n") { "${it.id}\t${it.name.replace('\t', ' ').replace('\n', ' ')}\t${it.input}\t${it.output}" }

    companion object {
        private const val PREFS = "gemini"
        private const val ON = "on"
        private const val MODEL = "model"
        private const val MODELS = "models"
    }
}

/** Seals with an AES-GCM key of the phone's Keystore, made the first time and never let out of it. */
class KeystoreSealer(private val alias: String = "booklark.gemini") : GeminiSettings.Sealer {
    private fun keyStore() = KeyStore.getInstance(STORE).apply { load(null) }

    private fun key(): SecretKey {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        require(iv.size == IV) { "Unexpected IV length ${iv.size}" }
        return byteArrayOf(VERSION) + iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        require(sealed.size > 1 + IV && sealed[0] == VERSION) { "Not sealed here" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 1, IV))
        return cipher.doFinal(sealed, 1 + IV, sealed.size - 1 - IV)
    }

    override fun forget() {
        keyStore().deleteEntry(alias)
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV = 12
        const val VERSION: Byte = 1
    }
}
