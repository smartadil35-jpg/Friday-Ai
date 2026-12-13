package com.friday.videostudio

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

    internal fun currentServerUrl(): String? = serverUrl
    internal fun currentBearerToken(): String? = bearerToken

    fun clear() {
        serverUrl = null
        bearerToken = null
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
                        FridaySystemMonitor.recordError("Voice AI HTTP $code", detail)
                        "AI request failed: $detail"
                    } else {
                        JSONObject(raw).optString("reply", "FRIDAY returned an empty answer.")
                            .take(1200)
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                FridaySystemMonitor.recordError("Voice AI connection", error.message ?: "network error")
                "FRIDAY AI connection failed: ${error.message ?: "network error"}"
            }
            callback(answer)
        }
    }
}
