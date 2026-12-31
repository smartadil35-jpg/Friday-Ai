package com.friday.videostudio

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/**
 * Shared authenticated FRIDAY session for the app chat and foreground voice assistant.
 * Recent conversation context is encrypted with an Android Keystore key and retained locally across app restarts.
 */
object FridayAiSession {
    private data class Turn(val user: String, val assistant: String)

    private val stateLock = Any()
    @Volatile private var serverUrl: String? = null
    @Volatile private var username: String? = null
    @Volatile private var bearerToken: String? = null
    private val history = mutableListOf<Turn>()
    // Do not let one slow network request queue every later voice command.
    private val worker = Executors.newCachedThreadPool()

    fun setSession(baseUrl: String, user: String, token: String) {
        val normalized = baseUrl.trimEnd('/')
        synchronized(stateLock) {
            if (serverUrl != normalized || username != user || bearerToken != token) {
                history.clear()
                runCatching {
                    val saved = appContextForHistory?.let { FridaySessionStore.loadConversationHistory(it) }
                    if (!saved.isNullOrBlank()) {
                        val turns = org.json.JSONArray(saved)
                        for (index in 0 until turns.length()) {
                            val item = turns.optJSONObject(index) ?: continue
                            val userText = item.optString("user")
                            val assistantText = item.optString("assistant")
                            if (userText.isNotBlank() && assistantText.isNotBlank()) {
                                history.add(Turn(userText.take(700), assistantText.take(1100)))
                            }
                        }
                    }
                }
            }
            serverUrl = normalized
            username = user
            bearerToken = token
        }
    }

    @Volatile private var appContextForHistory: android.content.Context? = null

    fun attachContext(context: android.content.Context) {
        appContextForHistory = context.applicationContext
        synchronized(stateLock) {
            if (history.isEmpty()) restoreHistoryLocked()
        }
    }

    private fun restoreHistoryLocked() {
        val saved = appContextForHistory?.let { FridaySessionStore.loadConversationHistory(it) } ?: return
        runCatching {
            val turns = org.json.JSONArray(saved)
            for (index in 0 until turns.length()) {
                val item = turns.optJSONObject(index) ?: continue
                val userText = item.optString("user")
                val assistantText = item.optString("assistant")
                if (userText.isNotBlank() && assistantText.isNotBlank()) {
                    history.add(Turn(userText.take(700), assistantText.take(1100)))
                }
            }
            while (history.size > 12) history.removeAt(0)
        }
    }

    private fun persistHistoryLocked() {
        val context = appContextForHistory ?: return
        val array = org.json.JSONArray()
        history.takeLast(12).forEach { turn ->
            array.put(org.json.JSONObject().put("user", turn.user).put("assistant", turn.assistant))
        }
        FridaySessionStore.saveConversationHistory(context, array.toString())
    }

    fun isReady(): Boolean = !serverUrl.isNullOrBlank() && !bearerToken.isNullOrBlank()

    internal fun currentServerUrl(): String? = serverUrl
    internal fun currentUsername(): String? = username
    internal fun currentBearerToken(): String? = bearerToken

    fun clear() {
        synchronized(stateLock) {
            serverUrl = null
            username = null
            bearerToken = null
            history.clear()
        }
        FridaySessionStore.clearStored()
    }

    /** Clear only the short in-memory conversation while keeping the login active. */
    fun clearHistory() {
        synchronized(stateLock) {
            history.clear()
            FridaySessionStore.clearConversationHistory()
        }
    }

    fun ask(message: String, callback: (String) -> Unit) {
        val currentMessage = message.trim().take(2500)
        if (currentMessage.isBlank()) {
            callback("Boss, apna sawal boliye.")
            return
        }

        val base: String
        val user: String
        val token: String
        val prompt: String
        // Keep FRIDAY's voice warm and lightly smiley across both chat and spoken replies.
        val personality = """
            FRIDAY personality and delivery:
            - Speak with a warm, friendly, gently cheerful smile in your tone; sound naturally upbeat, not robotic or overly formal.
            - Use light playful warmth when appropriate, but never force jokes, flirt, or act childish.
            - In Hinglish, use natural everyday Hindi-English phrasing and a respectful, friendly style.
            - Keep answers concise and direct unless Boss asks for detail.
            - Never begin every reply with filler such as "Haan Boss, main check karti hoon", "Ek second", "Let me check", or similar generic acknowledgements.
            - For simple questions, answer immediately. For an executable command, perform the action through the available command path and report only the real result.
            - Say "checking" or "main check karti hoon" only when an actual multi-step check is underway and a progress update is genuinely useful.
            - Never claim an action succeeded unless it actually succeeded. If it fails, state the real reason briefly.
            - For spoken replies, do not include emojis, markdown, or decorative symbols; write words that sound natural when read aloud.
            - For text chat only, an occasional fitting smile emoji is okay, but do not overuse emojis.
            - Stay calm and empathetic for serious, urgent, or sensitive topics; do not sound cheerful at the user's expense.
            - Follow the user's actual request and remain truthful; this personality must not override accuracy or safety.
        """.trimIndent()
        synchronized(stateLock) {
            base = serverUrl.orEmpty()
            user = username.orEmpty()
            token = bearerToken.orEmpty()
            if (base.isBlank() || user.isBlank() || token.isBlank()) {
                callback("FRIDAY AI Brain login not ready. Open FRIDAY app and sign in first.")
                return
            }
            val recent = history.takeLast(4)
            prompt = buildString {
                append(personality)
                append("\n\n")
                if (recent.isNotEmpty()) {
                    append("You are continuing an ongoing conversation with Boss. ")
                    append("Use the recent turns only as context, preserve continuity, ")
                    append("and answer the latest request directly. Do not repeat the history.\n\n")
                    recent.forEach { turn ->
                        append("Boss: ").append(turn.user).append("\n")
                        append("FRIDAY: ").append(turn.assistant).append("\n")
                    }
                }
                append("Boss (latest): ").append(currentMessage)
            }.take(10500)
        }

        worker.execute {
            var successfulReply: String? = null
            val answer = try {
                val connection = (URL("$base/chat").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    // Render free instances can cold-start; allow a normal model
                    // response to finish without prematurely reporting a timeout.
                    readTimeout = 90000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                try {
                    connection.outputStream.use {
                        it.write(JSONObject().put("message", prompt).toString().toByteArray(StandardCharsets.UTF_8))
                    }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code == 401) {
                        clear()
                        "FRIDAY login expired. Open the app and sign in to AI Brain again."
                    } else if (code !in 200..299) {
                        val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                            .ifBlank { "HTTP $code" }
                        FridaySystemMonitor.recordError("Voice AI HTTP $code", detail)
                        "AI request failed: $detail"
                    } else {
                        JSONObject(raw).optString("reply", "FRIDAY returned an empty answer.")
                            .take(1800).also { successfulReply = it }
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                FridaySystemMonitor.recordError("Voice AI connection", error.message ?: "network error")
                if (error is java.net.SocketTimeoutException) {
                    "Boss, AI server abhi slow hai. Request timeout ho gayi; dobara try karo."
                } else {
                    "FRIDAY AI connection failed: ${error.message ?: "network error"}"
                }
            }

            successfulReply?.let { reply ->
                synchronized(stateLock) {
                    // Do not attach a late response to a newly signed-in or signed-out session.
                    if (serverUrl == base && username == user && bearerToken == token) {
                        history.add(Turn(currentMessage.take(700), reply.take(1100)))
                        while (history.size > 12) history.removeAt(0)
                        persistHistoryLocked()
                    }
                }
            }
            callback(answer)
        }
    }
}
