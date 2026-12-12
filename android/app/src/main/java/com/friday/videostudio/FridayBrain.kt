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
        FridayAiSession.initialize(context)
        val prefs = context.getSharedPreferences("friday_brain", Context.MODE_PRIVATE)
        val videoPrefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val loggedIn = FridayAiSession.isReady()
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
        val username = input("FRIDAY owner username").apply {
            setText(prefs.getString("username", videoPrefs.getString("username", "")))
        }
        val password = input("FRIDAY owner password",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        if (!loggedIn) {
            box.addView(server)
            box.addView(username)
            box.addView(password)
        }
        val prompt = input("Ask FRIDAY anything…").apply {
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP
        }
        box.addView(prompt)

        val builder = AlertDialog.Builder(context)
            .setTitle("FRIDAY • AI Brain")
            .setMessage(
                if (loggedIn) "Owner account signed in. Video, Website, Instagram, Upwork and Facebook agents share this same secure session."
                else "Sign in once with your existing FRIDAY owner username and password. FRIDAY will securely remember this session on this phone."
            )
            .setView(ScrollView(context).apply { addView(box) })
            .setNegativeButton("Close", null)
            .setPositiveButton(if (loggedIn) "Ask FRIDAY" else "Sign in & Ask", null)
        if (loggedIn) builder.setNeutralButton("Sign out", null)
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val question = prompt.text.toString().trim()
                if (question.isBlank()) {
                    Toast.makeText(context, "Pehle FRIDAY ko task batao.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val base = server.text.toString().trim().trimEnd('/')
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                if (!loggedIn && (!base.startsWith("https://") || user.isBlank() || pass.isBlank())) {
                    Toast.makeText(context, "HTTPS URL, owner username aur password fill karo.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val progress = AlertDialog.Builder(context)
                    .setTitle(if (loggedIn) "FRIDAY is thinking…" else "FRIDAY secure sign-in…")
                    .setMessage("Ek hi owner account se FRIDAY agent request bheji ja rahi hai.")
                    .setCancelable(false)
                    .create()
                progress.show()
                dialog.dismiss()

                fun askWithSharedSession() {
                    FridayAiSession.ask(question) { answer ->
                        (context as? android.app.Activity)?.runOnUiThread {
                            if (!progress.isShowing) return@runOnUiThread
                            progress.dismiss()
                            showAnswer(context, answer)
                        }
                    }
                }

                if (loggedIn) {
                    askWithSharedSession()
                } else {
                    prefs.edit().putString("server_url", base).putString("username", user).apply()
                    videoPrefs.edit().putString("server_url", base).putString("username", user).apply()
                    worker.execute {
                        try {
                            val token = post(
                                "$base/auth/login",
                                JSONObject().put("username", user).put("password", pass),
                                null
                            ).getString("access_token")
                            FridayAiSession.setSession(context, base, token)
                            askWithSharedSession()
                        } catch (e: Exception) {
                            (context as? android.app.Activity)?.runOnUiThread {
                                if (progress.isShowing) progress.dismiss()
                                AlertDialog.Builder(context)
                                    .setTitle("FRIDAY sign-in failed")
                                    .setMessage(e.message ?: "Login / network error")
                                    .setPositiveButton("OK", null)
                                    .show()
                            }
                        }
                    }
                }
            }
            if (loggedIn) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    FridayAiSession.clear()
                    dialog.dismiss()
                    Toast.makeText(context, "FRIDAY AI Brain signed out from this phone.", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun showAnswer(context: Context, answer: String) {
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
        val replyDialog = AlertDialog.Builder(context).setTitle("FRIDAY • AI Brain")
            .setView(ScrollView(context).apply { addView(replyView) })
            .setNegativeButton("Close", null)
            .setPositiveButton("Speak") { _, _ ->
                speaker?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "friday_answer")
            }.create()
        replyDialog.setOnDismissListener { speaker?.stop(); speaker?.shutdown() }
        replyDialog.show()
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
