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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Native generator using configured Flash endpoints only; never falls back to a paid model. */
object FridayVideoGenerator {
    private val worker = Executors.newSingleThreadExecutor()

    fun show(context: Context) {
        FridayAiSession.initialize(context)
        val prefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 8)
        }
        fun field(hintText: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply { hint = hintText; inputType = type; textSize = 14f }
        val loginState = TextView(context).apply {
            text = if (FridayAiSession.isReady()) "OWNER LOGIN: CONNECTED • shared FRIDAY session"
                   else "OWNER LOGIN: NOT CONNECTED • sign in once through AI Brain"
            textSize = 12f
            setPadding(0, 0, 0, 12)
        }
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
                listOf("6 seconds", "10 seconds", "12 seconds"))
            setSelection(1)
        }
        val ratio = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("9:16 Shorts", "16:9 YouTube", "1:1 Square"))
        }
        layout.addView(loginState)
        layout.addView(TextView(context).apply { text = "VIDEO MODEL"; setPadding(0, 8, 0, 0) })
        layout.addView(provider); layout.addView(prompt)
        layout.addView(TextView(context).apply { text = "Clip length (Agnes / KIE minimum 6 seconds)"; setPadding(0, 8, 0, 0) })
        layout.addView(seconds)
        layout.addView(TextView(context).apply { text = "Aspect ratio"; setPadding(0, 8, 0, 0) })
        layout.addView(ratio)

        val dialog = AlertDialog.Builder(context).setTitle("FRIDAY • AI Video Generator")
            .setMessage("Uses configured Flash models only. Provider queues, limits and charges may apply; check your provider account. No automatic paid fallback.")
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton("Cancel", null).setPositiveButton("Generate", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val description = prompt.text.toString().trim()
                if (description.length < 20) {
                    Toast.makeText(context, "Kam se kam 20-character video prompt chahiye.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (!FridayAiSession.isReady()) {
                    AlertDialog.Builder(context)
                        .setTitle("FRIDAY owner login required")
                        .setMessage("Video Generator aur AI Brain ek hi login use karte hain. Pehle AI Brain mein sign in karo.")
                        .setNegativeButton("Close", null)
                        .setPositiveButton("Open AI Brain") { _, _ -> FridayBrain.show(context) }
                        .show()
                    return@setOnClickListener
                }
                val providerIndex = provider.selectedItemPosition
                val secondsValue = listOf(6, 10, 12)[seconds.selectedItemPosition]
                val aspect = listOf("9:16", "16:9", "1:1")[ratio.selectedItemPosition]
                prefs.edit().putInt("provider", providerIndex).apply()
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY generating video")
                    .setMessage("Secure login, job submission aur provider status check ho raha hai…")
                    .setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        val agentTask = """
                            Act as FRIDAY's senior multi-genre AI video production studio.
                            Create an original production package for this creator brief:
                            "$description"

                            Target generated clip length: exactly $secondsValue seconds.
                            Output frame: $aspect.
                            Work for ANY niche: gaming, vlogs, travel, kids animation, education,
                            tutorials, product ads, business, finance explainers, music visuals,
                            cinematic stories, interviews and future formats.
                            Design a scene-by-scene timeline whose durations add up exactly to
                            $secondsValue seconds. Specify camera movement, shot size, composition,
                            lighting, colour palette, environment, character/subject continuity,
                            props, motion, visual transitions and a clear opening/middle/ending.
                            Keep the main subject visually consistent across every shot. Do not
                            imitate a living creator or reproduce copyrighted characters, logos,
                            footage, scripts or music.
                            If dialogue is requested, write original dialogue with exact in/out
                            timing, phonetic pronunciation guidance where useful, and natural
                            mouth-sync instructions. Never claim lip-sync is supported by a
                            provider unless that provider actually supports it.
                            Include a practical post-production plan: cut rhythm, B-roll, captions,
                            sound design, music mood, colour grade, transitions and export notes.
                            Include a strong but accurate hook, platform-safe title, description,
                            tags, hashtags, thumbnail concept and thumbnail prompt.
                            Return ONLY valid JSON with keys:
                            video_prompt (20-3000 chars), title (max 100 chars),
                            description (max 4500 chars), tags (array up to 20),
                            hashtags (array 3-8), thumbnail_prompt, script,
                            voiceover_script, visual_style, scene_timeline (array of objects
                            with start_seconds, end_seconds, shot, camera, action, dialogue,
                            audio, transition), editing_plan, quality_checks (array).
                            Scene durations must total exactly $secondsValue seconds.
                            Do not invent facts, metrics, quotes, testimonials or results.
                            Do not promise virality. Keep all content original and rights-safe.
                        """.trimIndent()
                        val agentResult = FridayAiSession.postBlocking(
                            "/chat",
                            JSONObject().put("agent", "video_generator").put("message", agentTask)
                        )
                        val videoPackage = parseVideoPackage(
                            agentResult.optString("reply"), description, secondsValue
                        )
                        val agnes = providerIndex == 0
                        val cogVideoX = providerIndex == 1
                        val kie = providerIndex == 2
                        val generationPrompt = videoPackage.optString("video_prompt")
                            .take(if (cogVideoX) 512 else 3000)
                        if (generationPrompt.length < 10) {
                            throw IllegalStateException("Video Generator ne usable prompt nahi diya.")
                        }
                        videoPackage.put("video_prompt", generationPrompt)
                        val createPath = when {
                            agnes -> "/trading/video/create"
                            cogVideoX -> "/trading/video/cogvideox/create"
                            else -> "/trading/video/kie/create"
                        }
                        val createBody = JSONObject().put("prompt", generationPrompt).put("aspect_ratio", aspect)
                        if (agnes) createBody.put("seconds", secondsValue)
                        if (kie) createBody.put("seconds", secondsValue.coerceAtLeast(6)).put("resolution", "480p")
                        val job = FridayAiSession.postBlocking(createPath, createBody)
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
                            val stateJson = FridayAiSession.postBlocking(statusPath, JSONObject().put(idField, id))
                            state = stateJson.optString("status", "unknown").lowercase(Locale.ROOT)
                            resultUrl = stateJson.optString("url").takeIf { it.startsWith("https://") || it.startsWith("http://") }
                            error = stateJson.optString("error").takeIf { it.isNotBlank() && it != "null" }
                            if (resultUrl != null || state in listOf("failed", "error", "cancelled")) break
                        }
                        (context as? android.app.Activity)?.runOnUiThread {
                            progress.dismiss()
                            if (resultUrl != null) {
                                val modelName = when { agnes -> "Agnes Flash"; cogVideoX -> "CogVideoX Flash"; else -> "KIE Grok Imagine 480p" }
                                val hashtags = (videoPackage.optJSONArray("hashtags")?.let { array ->
                                    (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
                                } ?: emptyList()).joinToString(" ")
                                AlertDialog.Builder(context).setTitle("Video ready • $modelName")
                                    .setMessage(
                                        "SEO title: ${videoPackage.optString("title")}\n\n" +
                                        "Hashtags: ${hashtags.ifBlank { "not supplied" }}\n\n" +
                                        "Save the video to Movies/FRIDAY? Its SEO draft will be attached for the YouTube upload preview."
                                    )
                                    .setPositiveButton("Save to Gallery") { _, _ ->
                                        downloadToGallery(context, resultUrl!!, videoPackage)
                                    }
                                    .setNegativeButton("Thumbnail prompt") { _, _ ->
                                        AlertDialog.Builder(context).setTitle("FRIDAY • Thumbnail brief")
                                            .setMessage(videoPackage.optString("thumbnail_prompt", "Thumbnail prompt was not returned."))
                                            .setPositiveButton("OK", null).show()
                                    }
                                    .setNeutralButton("Open link") { _, _ ->
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(resultUrl)))
                                    }.show()
                            } else {
                                AlertDialog.Builder(context).setTitle("Video not ready")
                                    .setMessage(error ?: "Last status: $state. Provider queue may be busy; check provider dashboard before retrying.")
                                    .setPositiveButton("OK", null).show()
                            }
                        }
                    } catch (e: Exception) {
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

    private fun downloadToGallery(context: Context, link: String, videoPackage: JSONObject) {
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
                val savedName = values.getAsString(MediaStore.Video.Media.DISPLAY_NAME)
                context.getSharedPreferences("friday_youtube_drafts", Context.MODE_PRIVATE)
                    .edit().putString("draft_$savedName", videoPackage.toString()).apply()
                (context as? android.app.Activity)?.runOnUiThread {
                    Toast.makeText(context, "Saved: Movies/FRIDAY • YouTube SEO draft attached", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                (context as? android.app.Activity)?.runOnUiThread {
                    AlertDialog.Builder(context).setTitle("Download failed")
                        .setMessage(e.message ?: "Could not save video")
                        .setPositiveButton("OK", null).show()
                }
            } finally { connection?.disconnect() }
        }
    }

    private fun parseVideoPackage(raw: String, originalBrief: String, seconds: Int): JSONObject {
        val fallback = JSONObject()
            .put(
                "video_prompt",
                "Create an original $seconds-second vertical cinematic video based on: $originalBrief. " +
                    "Use a clear beginning, middle and ending; keep characters and props consistent. " +
                    "If dialogue is present, use accurate natural lip-sync timed to the character's mouth movements."
            )
            .put("title", originalBrief.take(80).ifBlank { "FRIDAY AI Video" })
            .put(
                "description",
                "Original AI-generated video.\n\nFor entertainment and information.\n\n#AIVideo #FRIDAY"
            )
            .put("tags", org.json.JSONArray(listOf("AI video", "original video", "FRIDAY")))
            .put("hashtags", org.json.JSONArray(listOf("#AIVideo", "#OriginalVideo", "#FRIDAY")))
            .put("thumbnail_prompt", "Create a clear, high-contrast thumbnail for: $originalBrief")
            .put("script", "")
            .put("voiceover_script", "")
            .put("visual_style", "clean, consistent, high-quality original visuals")
            .put("scene_timeline", org.json.JSONArray())
            .put("editing_plan", "Use clean cuts, readable captions, balanced audio and consistent colour.")
            .put("quality_checks", org.json.JSONArray())
            .put("category_id", "27")
            .put("language", "hi")
            .put("privacy_status", "private")
        return try {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return fallback
            val parsed = JSONObject(raw.substring(start, end + 1))
            val prompt = parsed.optString("video_prompt").trim()
            if (prompt.length < 10) return fallback
            val result = JSONObject(fallback.toString())
            result.put("video_prompt", prompt.take(3000))
            result.put("title", parsed.optString("title", fallback.getString("title")).trim().take(100))
            val description = parsed.optString("description", fallback.getString("description")).trim()
            result.put("description", description.take(4500))
            val tags = parsed.optJSONArray("tags")
            if (tags != null) result.put("tags", tags)
            val hashtags = parsed.optJSONArray("hashtags")
            if (hashtags != null) result.put("hashtags", hashtags)
            result.put("thumbnail_prompt", parsed.optString("thumbnail_prompt", fallback.getString("thumbnail_prompt")))
            result.put("script", parsed.optString("script", ""))
            result.put("voiceover_script", parsed.optString("voiceover_script", ""))
            result.put("visual_style", parsed.optString("visual_style", fallback.getString("visual_style")))
            parsed.optJSONArray("scene_timeline")?.let { result.put("scene_timeline", it) }
            result.put("editing_plan", parsed.optString("editing_plan", fallback.getString("editing_plan")))
            parsed.optJSONArray("quality_checks")?.let { result.put("quality_checks", it) }
            result.put("category_id", "27")
            result.put("language", "hi")
            result.put("privacy_status", "private")
            result
        } catch (_: Exception) {
            fallback
        }
    }

}
