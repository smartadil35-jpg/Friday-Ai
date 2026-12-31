package com.friday.videostudio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Interactive FRIDAY chat. Password is never saved; the bearer token is encrypted with Android Keystore.
 * Recent conversation context remains in memory only.
 */
object FridayBrain {
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context, onSessionChanged: ((Boolean) -> Unit)? = null, requireLogin: Boolean = false) {
        val activity = context as? android.app.Activity ?: return
        val prefs = context.getSharedPreferences("friday_brain", Context.MODE_PRIVATE)
        val videoPrefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(8))
        }
        val dialogBuilder = AlertDialog.Builder(context)
            .setTitle("FRIDAY • AI Brain")
            .setView(ScrollView(context).apply { addView(root) })
        if (!requireLogin) dialogBuilder.setNegativeButton("Close", null)
        val dialog = dialogBuilder.create()
        if (requireLogin) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
        }

        var speaker: TextToSpeech? = null
        var lastReply = ""

        fun label(value: String, size: Float = 12f, color: Int = Color.rgb(193, 216, 232)) =
            TextView(context).apply {
                text = value
                textSize = size
                setTextColor(color)
                setPadding(0, dp(5), 0, dp(5))
            }

        fun input(hint: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply {
                this.hint = hint
                inputType = type
                textSize = 14f
                setTextColor(Color.WHITE)
                setHintTextColor(Color.rgb(130, 157, 179))
            }

        var renderChat: ((String, String) -> Unit)? = null

        fun showLogin(message: String? = null) {
            root.removeAllViews()
            root.addView(label("SECURE CONNECTION", 11f, Color.rgb(76, 215, 240)))
            root.addView(label(
                "Connect FRIDAY to its HTTPS AI backend. Your password is used for sign-in and is never saved by the app.",
                11f
            ))
            val server = input("FRIDAY backend URL (https://...)").apply {
                setText(prefs.getString("server_url", videoPrefs.getString("server_url", "")))
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            }
            val username = input("FRIDAY login username").apply {
                setText(prefs.getString("username", videoPrefs.getString("username", "")))
            }
            val password = input(
                "FRIDAY login password",
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            )
            val status = label(message ?: "After login, this screen becomes a continuing chat. Recent context stays in memory only.", 10f,
                Color.rgb(143, 173, 195))
            val connect = Button(context).apply { text = "Connect to FRIDAY"; isAllCaps = false }
            root.addView(server)
            root.addView(username)
            root.addView(password)
            root.addView(connect, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            root.addView(status)

            connect.setOnClickListener {
                val base = server.text.toString().trim().trimEnd('/')
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                if (!base.startsWith("https://") || user.isBlank()) {
                    status.text = "Valid HTTPS backend URL aur username enter karo."
                    return@setOnClickListener
                }
                connect.isEnabled = false
                connect.text = "Connecting…"
                status.text = "Secure login verify ho raha hai…"
                val existingToken = if (FridayAiSession.currentServerUrl() == base && FridayAiSession.currentUsername() == user) {
                    FridayAiSession.currentBearerToken()
                } else null
                if (existingToken != null) {
                    prefs.edit().putString("server_url", base).putString("username", user).apply()
                    videoPrefs.edit().putString("server_url", base).putString("username", user).apply()
                    renderChat?.invoke(base, user)
                    return@setOnClickListener
                }
                if (pass.isBlank()) {
                    connect.isEnabled = true
                    connect.text = "Connect to FRIDAY"
                    status.text = "Session available nahi hai. Password se sign in karo."
                    return@setOnClickListener
                }
                worker.execute {
                    try {
                        val token = post(
                            "$base/auth/login",
                            JSONObject().put("username", user).put("password", pass),
                            null
                        ).getString("access_token")
                        FridayAiSession.setSession(base, user, token)
                        FridaySessionStore.save(context, base, user, token)
                        prefs.edit().putString("server_url", base).putString("username", user).apply()
                        videoPrefs.edit().putString("server_url", base).putString("username", user).apply()
                        activity.runOnUiThread {
                            password.text?.clear()
                            if (dialog.isShowing) {
                                onSessionChanged?.invoke(true)
                                renderChat?.invoke(base, user)
                            }
                        }
                    } catch (error: Exception) {
                        FridaySystemMonitor.recordError("AI Brain login", error.message ?: "Login failed")
                        activity.runOnUiThread {
                            if (!dialog.isShowing) return@runOnUiThread
                            connect.isEnabled = true
                            connect.text = "Retry connection"
                            status.text = error.message ?: "FRIDAY login failed."
                        }
                    }
                }
            }
        }

        renderChat = { base, user ->
            root.removeAllViews()
            root.addView(label("● CONNECTED • AI SESSION ACTIVE", 11f, Color.rgb(85, 227, 182)))
            root.addView(label("Signed in as $user\nBackend: $base\nLogin stays active on this phone until you choose Sign out. Your password is not stored; the session token is encrypted with Android Keystore.", 10f, Color.rgb(143, 173, 195)))
            root.addView(label(
                "Recent conversation context is held temporarily in app memory and sent to the configured AI backend with your next question. It is not saved as long-term local memory.",
                10f, Color.rgb(143, 173, 195)
            ))

            val transcript = TextView(context).apply {
                text = "FRIDAY: Hello Boss. Main ready hoon. Baat shuru karo.\n"
                textSize = 14f
                setTextColor(Color.rgb(225, 238, 246))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setTextIsSelectable(true)
                setLineSpacing(dp(3).toFloat(), 1f)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.rgb(5, 20, 34))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.rgb(0, 125, 158))
                }
            }
            val transcriptScroll = ScrollView(context).apply {
                isFillViewport = true
                addView(transcript)
            }
            root.addView(transcriptScroll, LinearLayout.LayoutParams(-1, dp(260)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            })

            val question = input("Boss, FRIDAY se kuch bhi poochho…").apply {
                minLines = 2
                maxLines = 4
                gravity = Gravity.TOP
                isFocusable = true
                isFocusableInTouchMode = true
                isCursorVisible = true
                showSoftInputOnFocus = true
            }
            // Keep the dialog input attached to the Android IME even when FRIDAY
            // uses immersive full-screen mode.
            question.setOnClickListener {
                question.requestFocus()
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                    ?.showSoftInput(question, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            root.addView(question)

            val send = Button(context).apply { text = "Send to FRIDAY"; isAllCaps = false }
            val speak = Button(context).apply { text = "Speak last reply"; isAllCaps = false }
            val clear = Button(context).apply { text = "Clear chat context"; isAllCaps = false }
            val signOut = Button(context).apply { text = "Sign out"; isAllCaps = false }
            root.addView(send, LinearLayout.LayoutParams(-1, -2))
            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            actions.addView(speak, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(clear, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(actions)
            root.addView(signOut, LinearLayout.LayoutParams(-1, -2))

            fun appendLine(who: String, text: String) {
                transcript.append("\n$who: $text\n")
                transcriptScroll.post { transcriptScroll.fullScroll(View.FOCUS_DOWN) }
            }

            send.setOnClickListener {
                val text = question.text.toString().trim()
                if (text.isBlank()) {
                    question.error = "Pehle apna sawal likho."
                    return@setOnClickListener
                }
                question.text?.clear()
                appendLine("BOSS", text)
                appendLine("FRIDAY", "Soch rahi hoon…")
                send.isEnabled = false
                send.text = "Thinking…"
                FridayAiSession.ask(text) { answer ->
                    activity.runOnUiThread {
                        if (!dialog.isShowing) return@runOnUiThread
                        val marker = "\nFRIDAY: Soch rahi hoon…\n"
                        val current = transcript.text.toString()
                        val index = current.lastIndexOf(marker)
                        if (index >= 0) transcript.text = current.removeRange(index, current.length)
                        appendLine("FRIDAY", answer)
                        lastReply = answer
                        send.isEnabled = true
                        send.text = "Send to FRIDAY"
                    }
                }
            }

            speak.setOnClickListener {
                if (lastReply.isBlank()) {
                    Toast.makeText(context, "FRIDAY ka reply aane ke baad Speak dabao.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (speaker == null) {
                    speaker = TextToSpeech(context.applicationContext) { state ->
                        if (state == TextToSpeech.SUCCESS) {
                            val languageIndex = context.getSharedPreferences("friday_voice", Context.MODE_PRIVATE)
                                .getInt("language_index", 0)
                            val tag = when (languageIndex) {
                                1 -> "hi-IN"
                                2 -> "ur-PK"
                                3 -> "en-IN"
                                else -> "hi-IN"
                            }
                            speaker?.language = Locale.forLanguageTag(tag)
                            val femaleVoice = speaker?.voices.orEmpty().firstOrNull { voice ->
                                voice.locale.language == Locale.forLanguageTag(tag).language &&
                                    Regex("female|woman|feminine|zira|heera|kalpana|priya", RegexOption.IGNORE_CASE)
                                        .containsMatchIn(voice.name)
                            }
                            if (femaleVoice != null) speaker?.voice = femaleVoice
                            speaker?.setPitch(1.08f)
                            speaker?.setSpeechRate(0.94f)
                            speaker?.speak(lastReply, TextToSpeech.QUEUE_FLUSH, null, "friday_chat_reply")
                        }
                    }
                } else {
                    speaker?.speak(lastReply, TextToSpeech.QUEUE_FLUSH, null, "friday_chat_reply")
                }
            }

            clear.setOnClickListener {
                FridayAiSession.clearHistory()
                transcript.text = "FRIDAY: Context clear kar diya. Nayi conversation shuru karte hain.\n"
                lastReply = ""
            }
            signOut.setOnClickListener {
                FridayAiSession.clear()
                onSessionChanged?.invoke(false)
                speaker?.stop()
                speaker?.shutdown()
                speaker = null
                showLogin("Signed out. Login dobara karo jab AI Brain use karna ho.")
            }
            appendLine("SYSTEM", "Connected to $base as $user. Password is not stored.")
        }

        dialog.setOnDismissListener {
            speaker?.stop()
            speaker?.shutdown()
            speaker = null
        }
        dialog.show()
        if (FridayAiSession.isReady() || FridaySessionStore.restore(context)) {
            renderChat?.invoke(FridayAiSession.currentServerUrl().orEmpty(), FridayAiSession.currentUsername().orEmpty())
            onSessionChanged?.invoke(true)
        } else {
            showLogin()
            onSessionChanged?.invoke(false)
        }
        dialog.window?.setLayout((context.resources.displayMetrics.widthPixels * 0.92f).toInt(), -2)
    }

    private fun post(endpoint: String, body: JSONObject, token: String?): JSONObject {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                    .ifBlank { "HTTP $code" }
                throw IllegalStateException("HTTP $code: $detail")
            }
            JSONObject(raw)
        } finally {
            conn.disconnect()
        }
    }
}
