package com.friday.videostudio

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One encrypted FRIDAY owner session shared by the app, background voice service and controllers. */
object FridayAiSession {
    @Volatile private var serverUrl: String? = null
    @Volatile private var bearerToken: String? = null
    @Volatile private var appContext: Context? = null
    private val worker = Executors.newSingleThreadExecutor()

    private const val KEY_ALIAS = "friday_ai_owner_session_v1"
    private const val PREFS_NAME = "friday_secure_session"
    private const val PREF_IV = "session_iv"
    private const val PREF_PAYLOAD = "session_payload"

    /** Restore the one shared session after an app/process restart. */
    fun initialize(context: Context) {
        appContext = context.applicationContext
        if (isReady()) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ivText = prefs.getString(PREF_IV, null) ?: return
            val payloadText = prefs.getString(PREF_PAYLOAD, null) ?: return
            val iv = Base64.decode(ivText, Base64.NO_WRAP)
            val encrypted = Base64.decode(payloadText, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
            val separator = plain.indexOf('\n')
            require(separator > 0 && separator < plain.lastIndex)
            val restoredUrl = plain.substring(0, separator).trimEnd('/')
            val restoredToken = plain.substring(separator + 1)
            require(restoredUrl.startsWith("https://") && restoredToken.isNotBlank())
            serverUrl = restoredUrl
            bearerToken = restoredToken
        }.onFailure {
            clear()
        }
    }

    /** Store the bearer token encrypted with a non-exportable Android Keystore AES key. */
    fun setSession(context: Context, baseUrl: String, token: String) {
        appContext = context.applicationContext
        val cleanUrl = baseUrl.trim().trimEnd('/')
        require(cleanUrl.startsWith("https://")) { "FRIDAY server URL must use HTTPS." }
        require(token.isNotBlank()) { "FRIDAY login did not return a session token." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal((cleanUrl + "\n" + token).toByteArray(StandardCharsets.UTF_8))
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREF_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(PREF_PAYLOAD, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
        serverUrl = cleanUrl
        bearerToken = token
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun isReady(): Boolean = !serverUrl.isNullOrBlank() && !bearerToken.isNullOrBlank()

    fun clear() {
        serverUrl = null
        bearerToken = null
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
    }

    /** Authenticated GET helper for FRIDAY's connected service controllers. */
    fun get(path: String, callback: (JSONObject?, String?) -> Unit) {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            callback(null, "FRIDAY AI Brain mein ek baar sign in karo.")
            return
        }
        if (!path.startsWith("/") || path.contains("..")) {
            callback(null, "Invalid FRIDAY endpoint.")
            return
        }
        worker.execute {
            try {
                val connection = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 45000
                    setRequestProperty("Authorization", "Bearer $token")
                }
                try {
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val raw = stream.bufferedReader().use { it.readText() }
                    if (code == 401) {
                        clear()
                        callback(null, "FRIDAY login expire ho gaya. AI Brain mein dobara sign in karo.")
                    } else if (code !in 200..299) {
                        val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                        callback(null, "Request failed: $detail")
                    } else callback(JSONObject(raw), null)
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                callback(null, "FRIDAY connection failed: " + (error.message ?: "network error"))
            }
        }
    }

    /** Stream a selected Gallery video to FRIDAY's YouTube upload route. */
    fun uploadVideo(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String,
        metadata: JSONObject,
        callback: (JSONObject?, String?) -> Unit
    ) {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            callback(null, "FRIDAY AI Brain mein ek baar sign in karo.")
            return
        }
        worker.execute {
            var connection: HttpURLConnection? = null
            try {
                val boundary = "FridayBoundary" + System.currentTimeMillis().toString()
                connection = (URL("$base/youtube/videos/upload").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 30000
                    readTimeout = 0
                    doOutput = true
                    setChunkedStreamingMode(256 * 1024)
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                }
                val safeName = fileName.replace("\"", "_").replace("\r", "_").replace("\n", "_")
                connection.outputStream.use { output ->
                    output.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\nContent-Type: $mimeType\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                        output.write(value.toByteArray(StandardCharsets.UTF_8))
                    }
                    writeText("--$boundary\r\nContent-Disposition: form-data; name=\"metadata_json\"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                    writeText(metadata.toString())
                    writeText("\r\n--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\nContent-Type: $mimeType\r\n\r\n")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Gallery video could not be opened.")
                    input.use { source ->
                    output.write("\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                    writeText("\r\n--$boundary--\r\n")
                    output.flush()
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                if (code == 401) {
                    clear()
                    callback(null, "FRIDAY login expire ho gaya. AI Brain mein dobara sign in karo.")
                } else if (code !in 200..299) {
                    val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                    callback(null, "YouTube upload failed: $detail")
                } else callback(JSONObject(raw), null)
            } catch (error: Exception) {
                callback(null, "YouTube upload connection failed: " + (error.message ?: "network error"))
            } finally {
                connection?.disconnect()
            }
        }
    }

    /** Upload an owner-selected JPEG/PNG banner to the authenticated FRIDAY YouTube endpoint. */
    fun uploadChannelBanner(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String,
        callback: (JSONObject?, String?) -> Unit
    ) {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            callback(null, "FRIDAY AI Brain mein ek baar sign in karo.")
            return
        }
        if (mimeType !in listOf("image/jpeg", "image/png")) {
            callback(null, "YouTube banner ke liye JPEG ya PNG image select karo.")
            return
        }
        worker.execute {
            var connection: HttpURLConnection? = null
            try {
                val boundary = "FridayBanner" + System.currentTimeMillis().toString()
                connection = (URL("$base/youtube/channel/banner").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 30000
                    readTimeout = 120000
                    doOutput = true
                    setChunkedStreamingMode(128 * 1024)
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                }
                val safeName = fileName.replace("\\\"", "_").replace("\\r", "_").replace("\\n", "_")
                connection.outputStream.use { output ->
                    output.write("--$boundary\\r\\nContent-Disposition: form-data; name=\\"file\\"; filename=\\"$safeName\\"\\r\\nContent-Type: $mimeType\\r\\n\\r\\n".toByteArray(StandardCharsets.UTF_8))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    } ?: throw IllegalStateException("Selected banner image could not be opened.")
                    output.write("\\r\\n--$boundary--\\r\\n".toByteArray(StandardCharsets.UTF_8))
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code == 401) {
                    clear()
                    callback(null, "FRIDAY login expire ho gaya. AI Brain mein dobara sign in karo.")
                } else if (code !in 200..299) {
                    val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                    callback(null, "YouTube banner upload failed: $detail")
                } else callback(JSONObject(raw), null)
            } catch (error: Exception) {
                callback(null, "YouTube banner upload connection failed: " + (error.message ?: "network error"))
            } finally {
                connection?.disconnect()
            }
        }
    }

    /** Authenticated JSON POST for background controller workers; never call from the UI thread. */
    fun postBlocking(path: String, body: JSONObject): JSONObject {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            throw IllegalStateException("FRIDAY AI Brain mein ek baar sign in karo.")
        }
        if (!path.startsWith("/") || path.startsWith("//") || path.contains("..")) {
            throw IllegalArgumentException("Invalid FRIDAY endpoint.")
        }
        val connection = (URL("$base$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            connection.outputStream.use {
                it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401) {
                clear()
                throw IllegalStateException("FRIDAY login expire ho gaya. AI Brain mein dobara sign in karo.")
            }
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                throw IllegalStateException("HTTP $code: $detail")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }

    fun ask(message: String, callback: (String) -> Unit) {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            callback("FRIDAY AI Brain login ready nahi hai. App mein sign in karo.")
            return
        }
        worker.execute {
            val answer = try {
                val connection = (URL("$base/chat").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 45000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                try {
                    connection.outputStream.use {
                        it.write(JSONObject().put("message", message).toString().toByteArray(StandardCharsets.UTF_8))
                    }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val raw = stream.bufferedReader().use { it.readText() }
                    if (code == 401) {
                        clear()
                        "FRIDAY login expire ho gaya. AI Brain mein dobara sign in karo."
                    } else if (code !in 200..299) {
                        val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                        "AI request failed: $detail"
                    } else {
                        JSONObject(raw).optString("reply", "FRIDAY returned an empty answer.").take(1200)
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                "FRIDAY AI connection failed: ${error.message ?: "network error"}"
            }
            callback(answer)
        }
    }
}
