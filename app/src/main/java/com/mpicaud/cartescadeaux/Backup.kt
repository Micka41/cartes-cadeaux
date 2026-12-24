package com.mpicaud.cartescadeaux

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fichier de sauvegarde ou de synchro : "CADEAUX1" | sel (16) | iv (12) | AES-256-GCM.
 * Clé : PBKDF2-HMAC-SHA256, 600 000 itérations.
 */
object Backup {
    private val MAGIC = "CADEAUX1".toByteArray(Charsets.US_ASCII)
    private const val ITERATIONS = 600_000

    // La dérivation est volontairement lente : on garde le résultat le temps de vie de l'appli.
    private val keys = HashMap<Pair<String, String>, SecretKeySpec>()

    @Synchronized
    private fun key(password: String, salt: ByteArray) =
        keys.getOrPut(password to salt.contentToString()) { derive(password, salt) }

    private fun derive(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    fun newSalt() = ByteArray(16).also(SecureRandom()::nextBytes)

    fun seal(plain: String, password: String, salt: ByteArray = newSalt()): ByteArray {
        require(salt.size == 16)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        c.updateAAD(MAGIC)
        return MAGIC + salt + iv + c.doFinal(plain.toByteArray())
    }

    fun isBackup(data: ByteArray) =
        data.size > MAGIC.size + 28 + 16 && data.copyOf(MAGIC.size).contentEquals(MAGIC)

    /** Lève AEADBadTagException si le mot de passe est faux ou le fichier abîmé. */
    fun open(data: ByteArray, password: String): String {
        require(isBackup(data)) { "Pas une sauvegarde" }
        val s = MAGIC.size
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(
            Cipher.DECRYPT_MODE, key(password, data.copyOfRange(s, s + 16)),
            GCMParameterSpec(128, data.copyOfRange(s + 16, s + 28))
        )
        c.updateAAD(MAGIC)
        return String(c.doFinal(data, s + 28, data.size - s - 28), Charsets.UTF_8)
    }
}
