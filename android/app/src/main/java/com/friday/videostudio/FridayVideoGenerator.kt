package com.friday.videostudio

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Native generator using configured Flash endpoints only; never falls back to a paid model. */
object FridayVideoGenerator {
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context) {
        val prefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 8)
        }
        fun field(hintText: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply { hint = hintText; inputType = type; textSize = 14f }
        val server = field("FRIDAY backend URL (https://...)").apply {
            setText(prefs.getString("server_url", ""))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val username = field("FRIDAY login username").apply { setText(prefs.getString("username", "")) }
        val password = field("FRIDAY login password", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val prompt = field("Describe the video in detail (English usually works best)").apply {
            minLines = 3; maxLines = 5; gravity = android.view.Gravity.TOP
        }
        val provider = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Agnes Flash 720P", "CogVideoX Flash", "KIE Grok Imagine (480p)"))
            setSelection(prefs.getInt("provider", 0).coerceIn(0, 2))
        }
        val seconds = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Exactly 10 seconds"))
        }
        val ratio = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("9:16 Shorts", "16:9 YouTube", "1:1 Square"))
        }
        layout.addView(server); layout.addView(username); layout.addView(password)
        layout.addView(TextView(context).apply { text = "VIDEO MODEL"; setPadding(0, 8, 0, 0) })
        layout.addView(provider); layout.addView(prompt)
        layout.addView(TextView(context).apply { text = "Clip duration target"; setPadding(0, 8, 0, 0) })
        layout.addView(seconds)
        layout.addView(TextView(context).apply {
            text = "FRIDAY adds a 10-second scene direction and precise natural lip-sync instructions to every prompt. CogVideoX Flash does not accept a duration field in this integration, so its actual output length may be provider-controlled."
            textSize = 11f
            setPadding(0, 4, 0, 8)
        })
        layout.addView(TextView(context).apply { text = "Aspect ratio"; setPadding(0, 8, 0, 0) })
        layout.addView(ratio)

        val dialog = AlertDialog.Builder(context).setTitle("FRIDAY • AI Video Generator")
            .setMessage("Uses configured Flash models only. Provider queues, limits and charges may apply; check your provider account. No automatic paid fallback.")
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton("Cancel", null).setPositiveButton("Generate", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val base = server.text.toString().trim().trimEnd('/')
                val user = username.text.toString().trim()
                val pass = password.text.toString()
                val description = prompt.text.toString().trim()
                if (!base.startsWith("https://") || user.isBlank() || pass.isBlank() || description.length < 20) {
                    Toast.makeText(context, "HTTPS URL, login, password aur kam se kam 20-character prompt chahiye.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val providerIndex = provider.selectedItemPosition
                val secondsValue = 10
                val agnes = providerIndex == 0
                val cogVideoX = providerIndex == 1
                val kie = providerIndex == 2
                val directedPrompt = "Create exactly 10 seconds of video. Keep character designs and scene continuity consistent. Any spoken dialogue must have natural, precise lip-sync timed word-for-word to the character's mouth movements; no early, late or mismatched mouth motion. Do not invent spoken dialogue if none is supplied. Scene: $description"
                if (cogVideoX && directedPrompt.length > 512) {
                    Toast.makeText(context, "CogVideoX prompt limit is 512 characters. Shorten the scene description.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (!cogVideoX && directedPrompt.length > 3000) {
                    Toast.makeText(context, "Prompt is too long. Shorten the scene description.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val aspect = listOf("9:16", "16:9", "1:1")[ratio.selectedItemPosition]
                prefs.edit().putString("server_url", base).putString("username", user)
                    .putInt("provider", providerIndex).apply()
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY generating video")
                    .setMessage("Secure login, job submission aur provider status check ho raha hai…")
                    .setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        val token = post("$base/auth/login",
                            JSONObject().put("username", user).put("password", pass), null)
                            .getString("access_token")
                        val createPath = when {
                            agnes -> "/trading/video/create"
                            cogVideoX -> "/trading/video/cogvideox/create"
                            else -> "/trading/video/kie/create"
                        }
                        val createBody = JSONObject().put("prompt", directedPrompt).put("aspect_ratio", aspect)
                        if (agnes) createBody.put("seconds", secondsValue)
                        if (kie) createBody.put("seconds", secondsValue.coerceAtLeast(6)).put("resolution", "480p")
                        val job = post("$base$createPath", createBody, token)
                        val id = job.optString(if (agnes) "video_id" else "task_id")
                        if (id.isBlank() || id == "null") throw IllegalStateException("Provider did not return a job ID.")
                        val statusPath = when {
                            agnes -> "/trading/video/status"
                            cogVideoX -> "/trading/video/cogvideox/status"
                            else -> "/trading/video/kie/status"
                        }
                        val idField = if (agnes) "video_id" else "task_id"
                        var resultUrl: String? = null
                        var state = "queued"
                        var error: String? = null
                        for (attempt in 0 until 90) {
                            Thread.sleep(10000)
                            val stateJson = post("$base$statusPath", JSONObject().put(idField, id), token)
                            state = stateJson.optString("status", "unknown").lowercase(Locale.ROOT)
                            resultUrl = stateJson.optString("url").takeIf { it.startsWith("https://") }
                            error = stateJson.optString("error").takeIf { it.isNotBlank() && it != "null" }
                            if (resultUrl != null || state in listOf("failed", "error", "cancelled")) break
                        }
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            if (resultUrl != null) {
                                val modelName = when { agnes -> "Agnes Flash"; cogVideoX -> "CogVideoX Flash"; else -> "KIE Grok Imagine 480p" }
                                AlertDialog.Builder(context).setTitle("Video ready!")
                                    .setMessage("$modelName video ready. Save it to Movies/FRIDAY or open the provider link?")
                                    .setPositiveButton("Save to Gallery") { _, _ -> downloadToGallery(context, resultUrl!!) }
                                    .setNegativeButton("Open link") { _, _ ->
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(resultUrl)))
                                    }
                                    .setNeutralButton("Close", null).show()
                            } else {
                                AlertDialog.Builder(context).setTitle("Video not ready")
                                    .setMessage(error ?: "Last status: $state. Provider queue may be busy; check provider dashboard before retrying.")
                                    .setPositiveButton("OK", null).show()
                            }
                        }
                    } catch (e: Exception) {
                        FridaySystemMonitor.recordError("AI video generation", e.message ?: "Provider error")
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(context).setTitle("Generation failed")
                                .setMessage(e.message ?: "Network / provider error")
                                .setPositiveButton("OK", null).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun downloadToGallery(context: Context, link: String) {
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(context, "Gallery download is supported on Android 10 and newer in this build.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(context, "FRIDAY is saving the video to Movies/FRIDAY…", Toast.LENGTH_LONG).show()
        worker.execute {
            var outputUri: Uri? = null
            var connection: HttpURLConnection? = null
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "FRIDAY_AI_$stamp.mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FRIDAY")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                outputUri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Gallery destination unavailable")
                connection = (URL(link).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000; readTimeout = 120000
                    instanceFollowRedirects = true
                }
                if (connection.responseCode !in 200..299) throw IllegalStateException("Video download HTTP ${connection.responseCode}")
                val target = outputUri!!
                context.contentResolver.openOutputStream(target)?.use { out ->
                    connection.inputStream.use { input -> input.copyTo(out, 1024 * 1024) }
                } ?: throw IllegalStateException("Could not open Gallery output")
                val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                context.contentResolver.update(target, ready, null, null)
                (context as? android.app.Activity)?.runOnUiThread {
                    Toast.makeText(context, "Saved: Movies/FRIDAY", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                FridaySystemMonitor.recordError("AI video download", e.message ?: "Gallery save failed")
                (context as? android.app.Activity)?.runOnUiThread {
                    AlertDialog.Builder(context).setTitle("Download failed")
                        .setMessage(e.message ?: "Could not save video")
                        .setPositiveButton("OK", null).show()
                }
            } finally { connection?.disconnect() }
        }
    }

    private fun post(endpoint: String, body: JSONObject, token: String?): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 45000; doOutput = true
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
        } finally { connection.disconnect() }
    }
}
