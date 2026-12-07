package com.inkfirst.app.data

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals a short string with AES-256-GCM, and opens it again.
 *
 * Pure `javax.crypto` and nothing Android: [ApiKeyStore] hands it a key that
 * lives in the Android Keystore, a test hands it an ordinary software key,
 * and the format is the same either way — so the format is what the tests
 * prove.
 *
 * A sealed value is `v1:` followed by base64 of IV ‖ ciphertext ‖ tag. The
 * prefix is there so a later format can be told apart from this one rather
 * than failing to decrypt as if it were damaged.
 *
 * [name] — the preference key the value is stored under — goes in as GCM's
 * associated data. It is not secret and is not stored inside the value, but
 * the tag covers it: a value copied under another name fails to open
 * instead of quietly becoming, say, the model name.
 */
class SecretBox(
    private val key: SecretKey,
    // Android's Keystore insists on choosing the IV itself (it refuses one
    // passed in, to stop callers reusing them), while a software key wants
    // one supplied. Both work with `init(ENCRYPT_MODE, key)` and reading the
    // IV back from the cipher, which is what seal does — so this only has to
    // say which kind of key it was given.
    private val keyChoosesIv: Boolean = false,
) {

    fun seal(name: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        if (keyChoosesIv) {
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } else {
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        }
        cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        return PREFIX + Base64.getEncoder().encodeToString(iv + sealed)
    }

    /**
     * The plain text, or null if [sealed] cannot be opened — wrong format,
     * wrong name, tampered, or sealed under a key that no longer exists.
     * All of those mean the same thing to a caller: the value is gone.
     */
    fun open(name: String, sealed: String): String? {
        if (!sealed.startsWith(PREFIX)) return null
        return try {
            val bytes = Base64.getDecoder().decode(sealed.removePrefix(PREFIX))
            if (bytes.size <= IV_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES),
            )
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            // Not base64.
            null
        }
    }

    companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        private const val PREFIX = "v1:"
    }
}
