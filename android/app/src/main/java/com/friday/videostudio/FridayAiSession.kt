package com.friday.videostudio

import android.content.Context
import android.net.Uri

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/** In-memory authenticated session shared by the foreground voice service and FRIDAY UI. */
object FridayAiSession {
    @Volatile private var serverUrl: String? = null
    @Volatile private var bearerToken: String? = null
    private val worker = Executors.newSingleThreadExecutor()

    fun setSession(baseUrl: String, token: String) {
        serverUrl = baseUrl.trimEnd('/')
        bearerToken = token
    }

    fun isReady(): Boolean = !serverUrl.isNullOrBlank() && !bearerToken.isNullOrBlank()

    fun clear() {
        serverUrl = null
        bearerToken = null
    }

    /** Authenticated GET helper for FRIDAY's connected service controllers. */
    fun get(path: String, callback: (JSONObject?, String?) -> Unit) {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            callback(null, "FRIDAY AI Brain login ready nahi hai. App mein pehle sign in karo.")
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
                        callback(null, "FRIDAY login expire ho gaya. App mein dobara sign in karo.")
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

    /** Stream a selected MediaStore video to FRIDAY's YouTube upload route. */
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
            callback(null, "FRIDAY AI Brain login ready nahi hai. App mein pehle sign in karo.")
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
                    fun writeText(value: String) {
                        output.write(value.toByteArray(StandardCharsets.UTF_8))
                    }
                    writeText("--$boundary\r\nContent-Disposition: form-data; name=\"metadata_json\"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                    writeText(metadata.toString())
                    writeText("\r\n--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\nContent-Type: $mimeType\r\n\r\n")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Gallery video could not be opened.")
                    input.use { source ->
                        val buffer = ByteArray(256 * 1024)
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
                    callback(null, "FRIDAY login expire ho gaya. App mein dobara sign in karo.")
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

    fun ask(message: String, callback: (String) -> Unit) {
        val base = serverUrl
        val token = bearerToken
        if (base.isNullOrBlank() || token.isNullOrBlank()) {
            callback("FRIDAY AI brain login not ready. Open FRIDAY app and sign in first.")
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
                        "FRIDAY login expired. Open the app and sign in to AI Brain again."
                    } else if (code !in 200..299) {
                        val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                        "AI request failed: $detail"
                    } else {
                        JSONObject(raw).optString("reply", "FRIDAY returned an empty answer.")
                            .take(1200)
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
