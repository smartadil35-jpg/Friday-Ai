package com.friday.videostudio

import android.app.AlertDialog
import android.content.Context
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/** Secure bridge to FRIDAY's GitHub Actions CPU short renderer. The GitHub token never enters Android. */
object FridayGitHubVideoRenderer {
    private const val DEFAULT_SERVER = "https://friday-ai-g9rv.onrender.com"
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context) {
        val prefs = context.getSharedPreferences("friday_github_render", Context.MODE_PRIVATE)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 8)
        }
        fun field(hintText: String, lines: Int = 1) = EditText(context).apply {
            hint = hintText
            minLines = lines
            maxLines = if (lines > 1) lines else 1
            textSize = 14f
        }
        val server = field("FRIDAY backend HTTPS URL").apply {
            setText(prefs.getString("server", DEFAULT_SERVER))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val username = field("FRIDAY login username").apply { setText(prefs.getString("username", "")) }
        val password = field("FRIDAY login password").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val market = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, listOf("Gold education", "NASDAQ education"))
        }
        val title = field("Video title")
        val captions = field("Captions (one line per scene; optional)", 4)
        val narration = field("Hindi/Hinglish narration (optional)", 4)
        val duration = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, listOf("30 seconds", "20 seconds", "45 seconds"))
        }
        layout.addView(server); layout.addView(username); layout.addView(password)
        layout.addView(TextView(context).apply { text = "VIDEO TOPIC"; setPadding(0, 12, 0, 4) })
        layout.addView(market); layout.addView(title); layout.addView(captions); layout.addView(narration); layout.addView(duration)
        layout.addView(TextView(context).apply {
            text = "Free GitHub CPU renderer • 720×1280 • animated motion-graphics, Hindi voice and thumbnail. Not AI-generated 3D/cinematic video. GitHub token stays on the server."
            textSize = 11f
            setPadding(0, 10, 0, 0)
        })
        val dialog = AlertDialog.Builder(context)
            .setTitle("FRIDAY • GitHub Free Render")
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start render", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val base = server.text.toString().trim().trimEnd('/')
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                if (!base.startsWith("https://") || user.isBlank() || pass.isBlank()) {
                    Toast.makeText(context, "HTTPS backend URL aur FRIDAY login zaroori hai.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (title.text.toString().isBlank()) {
                    Toast.makeText(context, "Video title likho.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val payload = JSONObject()
                    .put("market", if (market.selectedItemPosition == 0) "gold" else "nasdaq")
                    .put("title", title.text.toString().trim())
                    .put("captions", captions.text.toString().trim())
                    .put("narration", narration.text.toString().trim())
                    .put("duration", listOf(30, 20, 45)[duration.selectedItemPosition])
                prefs.edit().putString("server", base).putString("username", user).apply()
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY • Submitting render")
                    .setMessage("Secure login aur GitHub Actions job submit ho raha hai…")
                    .setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        val login = post("$base/auth/login", JSONObject().put("username", user).put("password", pass), null)
                        val token = login.getString("access_token")
                        val result = post("$base/github/video-jobs", payload, token)
                        val message = result.optString("message", "GitHub render queued.")
                        val checkUrl = result.optString("check_url", "https://github.com/smartadil35-jpg/Friday-Ai/actions")
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(context).setTitle("GitHub render queued")
                                .setMessage("$message\n\nActions mein status aur 7-day artifact check karo.")
                                .setPositiveButton("Open GitHub Actions") { _, _ ->
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(checkUrl)))
                                }.setNegativeButton("Close", null).show()
                        }
                    } catch (e: Exception) {
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(context).setTitle("Render submit nahi hua")
                                .setMessage(e.message ?: "Backend/GitHub connection error")
                                .setPositiveButton("OK", null).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun post(endpoint: String, body: JSONObject, token: String?): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(response).optString("detail") }.getOrDefault("")
                throw IllegalStateException(if (detail.isNotBlank()) detail else "FRIDAY backend returned HTTP $status")
            }
            return JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }
}
