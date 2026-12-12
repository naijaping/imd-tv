package org.imdtv.iptvtv.data.backup

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The backup file's add-on list (its addresses may hold personal tokens), encrypted with a passphrase the user sets:
 * AES-256-GCM under a key stretched from the passphrase (PBKDF2, which Android has from 7.1 with HMAC-SHA1). The file
 * holds "a1:" + base64(salt | iv | ciphertext); without the passphrase it's unreadable, and a wrong one is detected.
 */
object AddonSeal {
    private const val PREFIX = "a1:"
    private const val ITERATIONS = 120_000
    /** Shortest passphrase the backup page accepts. */
    const val MIN_LENGTH = 4

    private fun key(passphrase: String, salt: ByteArray) = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, 256)).encoded, "AES")

    fun seal(plain: String, passphrase: String): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, iv)) }
        return PREFIX + Base64.encodeToString(salt + iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    /** The plain text, or null for a wrong passphrase (or a damaged value). */
    fun open(sealed: String, passphrase: String): String? {
        if (!sealed.startsWith(PREFIX)) return null
        return try {
            val b = Base64.decode(sealed.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(passphrase, b.copyOfRange(0, 16)), GCMParameterSpec(128, b, 16, 12)) }
            String(c.doFinal(b, 28, b.size - 28))
        } catch (e: AEADBadTagException) { null } catch (e: IllegalArgumentException) { null }
    }
}
