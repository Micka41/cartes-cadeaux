package com.mpicaud.cartescadeaux

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Fichiers chiffrés (AES-256-GCM) avec une clé qui ne quitte pas le Keystore du téléphone. */
object Vault {
    private const val ALIAS = "cartes"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return g.generateKey()
    }

    /** null si le fichier n'existe pas ; exception s'il est illisible. */
    @Synchronized
    fun read(file: File): String? {
        if (!file.exists()) return null
        val d = AtomicFile(file).readFully()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, d, 0, 12))
        return String(c.doFinal(d, 12, d.size - 12), Charsets.UTF_8)
    }

    @Synchronized
    fun write(file: File, text: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        writeAtomic(file, c.iv + c.doFinal(text.toByteArray()))
    }

    fun writeAtomic(file: File, data: ByteArray) {
        val f = AtomicFile(file)
        val out = f.startWrite()
        try {
            out.write(data)
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            throw e
        }
    }
}
