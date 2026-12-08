package com.friday.videostudio

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/**
 * Native Agnes Flash video generation flow. Credentials are entered by the owner,
 * session token is kept only in memory, and no provider request is sent until Generate is tapped.
 */
object FridayVideoGenerator {
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context) {
        val prefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 8)
        }
        fun field(hintText: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply {
                hint = hintText
                inputType = type
                textSize = 14f
            }
        val server = field("FRIDAY backend URL (https://...)").apply {
            setText(prefs.getString("server_url", ""))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val username = field("FRIDAY login username")
        val password = field("FRIDAY login password", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val prompt = field("Describe the video in detail (English works best)").apply {
            minLines = 3
            maxLines = 5
            gravity = android.view.Gravity.TOP
        }
        val seconds = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, listOf("5 seconds", "8 seconds", "12 seconds"))
        }
        val ratio = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, listOf("9:16 Shorts", "16:9 YouTube", "1:1 Square"))
        }
        layout.addView(server)
        layout.addView(username)
        layout.addView(password)
        layout.addView(prompt)
        layout.addView(TextView(context).apply { text = "Clip length"; setPadding(0, 10, 0, 0) })
        layout.addView(seconds)
        layout.addView(TextView(context).apply { text = "Aspect ratio"; setPadding(0, 10, 0, 0) })
        layout.addView(ratio)
        val dialog = AlertDialog.Builder(context)
            .setTitle("FRIDAY • AI Video Generator")
            .setMessage("Agnes Flash 720P. Provider availability/limits apply; check your provider billing. No paid fallback is used.")
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Generate", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val base = server.text.toString().trim().trimEnd('/')
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                val text = prompt.text.toString().trim()
                if (!base.startsWith("https://") || user.isBlank() || pass.isBlank() || text.length < 20) {
                    Toast.makeText(context, "HTTPS server, login, password aur 20+ character prompt required.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                prefs.edit().putString("server_url", base).apply()
                val secs = listOf(5, 8, 12)[seconds.selectedItemPosition]
                val aspect = listOf("9:16", "16:9", "1:1")[ratio.selectedItemPosition]
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY generating video")
                    .setMessage("Login and video job submit ho raha hai…").setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        val token = post("$base/auth/login", JSONObject().put("username", user).put("password", pass), null)
                            .getString("access_token")
                        val job = post("$base/trading/video/create",
                            JSONObject().put("prompt", text).put("seconds", secs).put("aspect_ratio", aspect), token)
                        val id = job.getString("video_id")
                        var resultUrl: String? = null
                        var state = "queued"
                        var error: String? = null
                        for (attempt in 0 until 54) {
                            Thread.sleep(10000)
                            val stateJson = post("$base/trading/video/status", JSONObject().put("video_id", id), token)
                            state = stateJson.optString("status", "unknown").lowercase()
                            resultUrl = stateJson.optString("url").takeIf { value -> value.startsWith("https://") || value.startsWith("http://") }
                            error = stateJson.optString("error").takeIf { value -> value.isNotBlank() && value != "null" }
                            if (resultUrl != null || state in listOf("failed", "error", "cancelled")) break
                        }
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            if (resultUrl != null) {
                                AlertDialog.Builder(context).setTitle("Video ready!")
                                    .setMessage("Agnes video ready. Open/download it now?")
                                    .setNegativeButton("Close", null)
                                    .setPositiveButton("Open") { _, _ ->
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(resultUrl)))
                                    }.show()
                            } else {
                                AlertDialog.Builder(context).setTitle("Video not ready")
                                    .setMessage(error ?: "Last provider status: $state. Check Agnes queue and try later.")
                                    .setPositiveButton("OK", null).show()
                            }
                        }
                    } catch (e: Exception) {
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(context).setTitle("Generation failed")
                                .setMessage(e.message ?: "Network/provider error").setPositiveButton("OK", null).show()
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
            connectTimeout = 20000
            readTimeout = 45000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(response).optString("detail") }.getOrDefault(response)
                throw IllegalStateException("HTTP $code: $detail")
            }
            JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }
}
