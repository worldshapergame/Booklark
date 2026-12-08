package com.brainiac.booklark.update

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps a secret in a file, sealed. */
interface Vault {
    fun read(): String?
    fun write(secret: String?)
}

/**
 * The GitHub token, sealed with a key that never leaves the phone's keystore (AES-GCM), in a file outside backups. A
 * copy that turns up anywhere else can't be opened.
 */
class TokenVault(private val file: File) : Vault {
    override fun read(): String? = runCatching {
        if (!file.isFile) return null
        val sealed = Base64.decode(file.readText(), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV))
        String(cipher.doFinal(sealed, IV, sealed.size - IV), Charsets.UTF_8)
    }.getOrNull()

    override fun write(secret: String?) {
        if (secret == null) { file.delete(); return }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        check(cipher.iv.size == IV)
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".new")
        tmp.writeText(Base64.encodeToString(sealed, Base64.NO_WRAP))
        if (!tmp.renameTo(file)) error("the token couldn't be kept")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "booklark-github-token"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
