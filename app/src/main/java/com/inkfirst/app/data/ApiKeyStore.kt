package com.inkfirst.app.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import com.inkfirst.core.DEFAULT_GEMINI_IMAGE_MODEL
import com.inkfirst.core.DEFAULT_GEMINI_MODEL

/**
 * The reader's Gemini key and the few settings stored beside it.
 *
 * Each value is sealed with AES-256-GCM ([SecretBox]) under a key that lives
 * in the Android Keystore and never leaves it — the app can ask the Keystore
 * to encrypt and decrypt, but cannot read the key out. What lands in the
 * SharedPreferences file is only ciphertext. Never write the API key to logs
 * or to plain files.
 *
 * This replaced androidx `security-crypto` (EncryptedSharedPreferences) on
 * 2026-12-07, because that library is deprecated. Its file is DELETED, not
 * migrated — migrating would mean keeping the deprecated library around to
 * read it — so a reader updating across this change enters their key once
 * more, and the model and language settings go back to their defaults.
 */
class ApiKeyStore(context: Context) {

    private val app = context.applicationContext

    /** Null when the Keystore would not give us a key — see [openBox]. */
    private val box: SecretBox? = openBox()

    private val prefs: SharedPreferences =
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Used only when [box] is null, and deliberately NOT persisted: a key
     * typed into this session works, and is forgotten when the process ends.
     *
     * The alternative — storing it without encryption — would put the one
     * secret this app holds in cleartext to avoid an inconvenience.
     * Forgetting it is the honest failure.
     */
    private val sessionOnly = mutableMapOf<String, String>()

    /**
     * Whether anything written here will survive a restart. False means the
     * device's Keystore would not give us a key; the reader needs telling,
     * or they will re-enter an API key every morning and wonder why.
     */
    val isPersistent: Boolean get() = box != null

    init {
        // Set from the OLD store's existence, so it is said once, to the
        // readers who updated across the change and nobody else: a fresh
        // install never had the file. The flag is not a secret, so it is
        // written plainly rather than sealed.
        if (forgetOldStore(app)) prefs.edit().putBoolean(KEY_RESET_NOTICE, true).apply()
    }

    /**
     * Whether to tell the reader, once, that this update made them enter
     * their API key again. Answered false as soon as a key is set, so a
     * reader who went straight to Settings is not told after the fact.
     */
    val owesKeyResetNotice: Boolean
        get() = prefs.getBoolean(KEY_RESET_NOTICE, false) && getApiKey() == null

    fun keyResetNoticeShown() {
        prefs.edit().remove(KEY_RESET_NOTICE).apply()
    }

    /**
     * A value that will not open — the Keystore entry was wiped by a
     * lock-screen change or a restore, or the file was edited — is treated
     * as never set, and removed so it is not tried again on every read.
     */
    private fun read(key: String): String? {
        val b = box ?: return sessionOnly[key]
        val sealed = prefs.getString(key, null) ?: return null
        return b.open(key, sealed) ?: run {
            Log.w("Zhuzha", "stored $key could not be opened; dropping it")
            prefs.edit().remove(key).apply()
            null
        }
    }

    private fun write(key: String, value: String) {
        val b = box
        if (b == null) {
            sessionOnly[key] = value
            return
        }
        val sealed = try {
            b.seal(key, value)
        } catch (e: GeneralSecurityException) {
            // The Keystore can refuse at use time as well as at open time.
            // Keep it for the session rather than lose it or store it plain.
            Log.w("Zhuzha", "could not seal $key: ${e.message}")
            sessionOnly[key] = value
            return
        }
        prefs.edit().putString(key, sealed).apply()
    }

    private fun drop(key: String) {
        sessionOnly.remove(key)
        prefs.edit().remove(key).apply()
    }

    fun getApiKey(): String? = read(KEY_API)?.ifBlank { null }

    fun setApiKey(value: String) = write(KEY_API, value.trim())

    fun clearApiKey() = drop(KEY_API)

    fun getModelName(): String = read(KEY_MODEL)?.ifBlank { null } ?: DEFAULT_GEMINI_MODEL

    fun setModelName(value: String) {
        write(KEY_MODEL, value.trim().ifEmpty { DEFAULT_GEMINI_MODEL })
    }

    /**
     * Model used to draw chapter figures. Separate from [getModelName]
     * because it must be an image-capable model — the text model can't draw
     * and an image model writes poor prose.
     */
    fun getImageModelName(): String =
        read(KEY_IMAGE_MODEL)?.ifBlank { null } ?: DEFAULT_GEMINI_IMAGE_MODEL

    fun setImageModelName(value: String) {
        write(KEY_IMAGE_MODEL, value.trim().ifEmpty { DEFAULT_GEMINI_IMAGE_MODEL })
    }

    /** Default language pre-filled on the New Course form. Not a secret, but stored beside the key. */
    fun getPreferredLanguage(): String =
        read(KEY_LANGUAGE)?.ifBlank { null } ?: DEFAULT_LANGUAGE

    fun setPreferredLanguage(value: String) {
        write(KEY_LANGUAGE, value.trim().ifEmpty { DEFAULT_LANGUAGE })
    }

    private companion object {

        /**
         * Opening the Keystore CAN FAIL, and the version before this one took
         * the app with it: Settings crashed every time it was opened, with
         * the key unreadable and no way to enter a new one.
         *
         * The Keystore entry goes away on a lock-screen change, on a restore
         * that brings back files but not Keystore entries, and on OEM firmware
         * quirks — and a Boox is modified AOSP, which is exactly where to
         * expect the last of those. So: get the key, or make one; if even
         * that fails, return null and run session-only.
         */
        private fun openBox(): SecretBox? = try {
            SecretBox(keystoreKey(), keyChoosesIv = true)
        } catch (e: GeneralSecurityException) {
            Log.w("Zhuzha", "keystore unavailable: ${e.message}")
            null
        } catch (e: IOException) {
            Log.w("Zhuzha", "keystore unavailable: ${e.message}")
            null
        }

        private fun keystoreKey(): SecretKey {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

            // No user authentication: the app must read the key on every
            // open without a PIN prompt. What protects it is that the key
            // material cannot leave the Keystore and the file is private
            // to this app.
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                .apply { init(spec) }
                .generateKey()
        }

        /**
         * Removes what EncryptedSharedPreferences left behind: its values
         * file, the file holding its Tink keysets, and its master key in the
         * Keystore. Cheap and idempotent, so it runs on every open rather
         * than keeping a "done" flag that could itself get out of step.
         *
         * Returns whether the old values file was there — the one fact the
         * reset notice needs.
         */
        private fun forgetOldStore(app: Context): Boolean {
            val existed = java.io.File(app.applicationInfo.dataDir, "shared_prefs/$OLD_PREFS_NAME.xml")
                .exists()
            app.deleteSharedPreferences(OLD_PREFS_NAME)
            app.deleteSharedPreferences(OLD_KEYSETS_PREFS_NAME)
            try {
                val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (store.containsAlias(OLD_MASTER_KEY_ALIAS)) store.deleteEntry(OLD_MASTER_KEY_ALIAS)
            } catch (e: Exception) {
                // Tidying only; a leftover key entry costs nothing.
                Log.w("Zhuzha", "could not remove the old master key: ${e.message}")
            }
            return existed
        }

        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "zhuzha_settings_key"
        const val PREFS_NAME = "zhuzha_settings"

        // What androidx security-crypto used, by its own defaults.
        const val OLD_PREFS_NAME = "inkfirst_secrets"
        const val OLD_KEYSETS_PREFS_NAME = "__androidx_security_crypto_encrypted_prefs__"
        const val OLD_MASTER_KEY_ALIAS = "_androidx_security_master_key_"

        const val KEY_API = "gemini_api_key"
        const val KEY_MODEL = "gemini_model"
        const val KEY_IMAGE_MODEL = "gemini_image_model"
        const val KEY_LANGUAGE = "preferred_language"
        const val KEY_RESET_NOTICE = "key_reset_notice"
        const val DEFAULT_LANGUAGE = "English"
    }
}

/** Show last 4 characters of a key, mask the rest. Empty/null → blank. */
fun maskApiKey(key: String?): String {
    if (key.isNullOrBlank()) return ""
    val visible = key.takeLast(4)
    return "•".repeat(8) + visible
}
