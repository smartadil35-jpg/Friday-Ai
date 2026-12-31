package com.friday.videostudio

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists only the bearer token encrypted with an Android Keystore AES-GCM key.
 * The login password is never stored. Recent chat history remains memory-only.
 */
object FridaySessionStore {
    private const val PREFS = "friday_secure_session"
    private const val KEY_ALIAS = "friday_ai_session_aes_gcm"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    @Volatile private var appContext: Context? = null

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun save(context: Context, baseUrl: String, username: String, token: String) {
        appContext = context.applicationContext
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        preferences(context).edit()
            .putString("server_url", baseUrl.trimEnd('/'))
            .putString("username", username)
            .putString("token_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("token_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun restore(context: Context): Boolean {
        appContext = context.applicationContext
        val prefs = preferences(context)
        val base = prefs.getString("server_url", null).orEmpty()
        val user = prefs.getString("username", null).orEmpty()
        val encoded = prefs.getString("token_ciphertext", null).orEmpty()
        val ivEncoded = prefs.getString("token_iv", null).orEmpty()
        if (!base.startsWith("https://") || user.isBlank() || encoded.isBlank() || ivEncoded.isBlank()) {
            return false
        }
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(ivEncoded, Base64.NO_WRAP))
            )
            val token = cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP)).toString(Charsets.UTF_8)
            require(token.isNotBlank()) { "Saved FRIDAY session token is empty." }
            FridayAiSession.setSession(base, user, token)
            true
        }.getOrElse {
            clearStored()
            false
        }
    }

    /** Store recent conversation context encrypted with the same Android Keystore key as the session. */
    fun saveConversationHistory(context: Context, json: String) {
        appContext = context.applicationContext
        runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
            preferences(context).edit()
                .putString("history_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString("history_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .apply()
        }
    }

    fun loadConversationHistory(context: Context): String? {
        appContext = context.applicationContext
        val prefs = preferences(context)
        val encoded = prefs.getString("history_ciphertext", null) ?: return null
        val ivEncoded = prefs.getString("history_iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(ivEncoded, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    fun clearConversationHistory() {
        appContext?.let {
            preferences(it).edit().remove("history_ciphertext").remove("history_iv").apply()
        }
    }

    fun clearStored() {
        appContext?.let { preferences(it).edit().clear().apply() }
    }
}
