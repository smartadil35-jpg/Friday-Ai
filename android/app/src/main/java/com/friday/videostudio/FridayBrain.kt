package com.friday.videostudio

import android.app.AlertDialog
import android.content.Context
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors

/** Authenticated FRIDAY AI chat. API keys stay on the server; passwords are never persisted. */
object FridayBrain {
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context) {
        val prefs = context.getSharedPreferences("friday_brain", Context.MODE_PRIVATE)
        val videoPrefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(34, 8, 34, 8)
        }
        fun input(hint: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply { this.hint = hint; inputType = type; textSize = 14f }
        val server = input("FRIDAY backend URL (https://...)",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI).apply {
            setText(prefs.getString("server_url", videoPrefs.getString("server_url", "")))
        }
        val username = input("FRIDAY login username").apply {
            setText(prefs.getString("username", videoPrefs.getString("username", "")))
        }
        val password = input("FRIDAY login password",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val prompt = input("Ask FRIDAY anything…").apply { minLines = 3; maxLines = 6; gravity = Gravity.TOP }
        box.addView(server); box.addView(username); box.addView(password); box.addView(prompt)
        val dialog = AlertDialog.Builder(context).setTitle("FRIDAY • AI Brain")
            .setMessage("Online AI requires a working Render backend, login and configured AI provider.")
            .setView(ScrollView(context).apply { addView(box) })
            .setNegativeButton("Close", null).setPositiveButton("Ask FRIDAY", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val base = server.text.toString().trim().trimEnd('/')
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                val question = prompt.text.toString().trim()
                if (!base.startsWith("https://") || user.isBlank() || pass.isBlank() || question.isBlank()) {
                    Toast.makeText(context, "HTTPS URL, login aur question fill karo.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                prefs.edit().putString("server_url", base).putString("username", user).apply()
                videoPrefs.edit().putString("server_url", base).putString("username", user).apply()
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY is thinking…")
                    .setMessage("Secure login aur AI response request ho rahi hai.").setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        val token = post("$base/auth/login",
                            JSONObject().put("username", user).put("password", pass), null)
                            .getString("access_token")
                        FridayAiSession.setSession(base, token)
                        val chat = post("$base/chat", JSONObject().put("message", question), token)
                        val answer = chat.optString("reply", "FRIDAY ne empty response diya.")
                        val model = chat.optString("model", "AI reply")
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            val replyView = TextView(context).apply {
                                text = answer
                                textSize = 16f
                                setPadding(32, 20, 32, 20)
                            }
                            var speaker: TextToSpeech? = null
                            val languageIndex = context.getSharedPreferences("friday_voice", Context.MODE_PRIVATE)
                                .getInt("language_index", 0)
                            val ttsTag = when (languageIndex) {
                                1 -> "hi-IN"
                                2 -> "ur-PK"
                                3 -> "en-IN"
                                else -> "hi-IN"
                            }
                            speaker = TextToSpeech(context) { state ->
                                if (state == TextToSpeech.SUCCESS) speaker?.language = Locale.forLanguageTag(ttsTag)
                            }
                            val replyDialog = AlertDialog.Builder(context).setTitle("FRIDAY • $model")
                                .setView(ScrollView(context).apply { addView(replyView) })
                                .setNegativeButton("Close", null)
                                .setPositiveButton("Speak") { _, _ ->
                                    speaker?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "friday_answer")
                                }.create()
                            replyDialog.setOnDismissListener { speaker?.stop(); speaker?.shutdown() }
                            replyDialog.show()
                        }
                    } catch (e: Exception) {
                        if (e.message?.contains("HTTP 401") == true) FridayAiSession.clear()
                        FridaySystemMonitor.recordError("AI Brain", e.message ?: "Network or provider error")
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(context).setTitle("FRIDAY connection error")
                                .setMessage(e.message ?: "Network / provider error")
                                .setPositiveButton("OK", null).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun post(endpoint: String, body: JSONObject, token: String?): JSONObject {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                throw IllegalStateException("HTTP $code: $detail")
            }
            JSONObject(raw)
        } finally { conn.disconnect() }
    }
}
