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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Native generator using configured Flash endpoints only; never falls back to a paid model. */
object FridayVideoGenerator {
    private val worker = Executors.newSingleThreadExecutor()

    /**
     * Verify the selected server-side provider key before asking the LLM for a
     * production prompt or submitting a billable generation request.
     * This checks configuration only; it cannot guarantee remaining provider credits.
     */
    private fun verifyProviderConfigured(providerIndex: Int) {
        val path = when (providerIndex) {
            0 -> "/trading/video/provider"
            1 -> "/trading/video/cogvideox/provider"
            2 -> "/trading/video/kie/provider"
            3 -> "/trading/video/leonardo/provider"
            else -> throw IllegalArgumentException("Unknown FRIDAY video provider.")
        }
        val latch = CountDownLatch(1)
        val payload = AtomicReference<JSONObject?>()
        val failure = AtomicReference<String?>()
        FridayAiSession.get(path) { result, error ->
            payload.set(result)
            failure.set(error)
            latch.countDown()
        }
        if (!latch.await(30, TimeUnit.SECONDS)) {
            throw IllegalStateException("Provider configuration check timed out. No video-generation request was submitted.")
        }
        failure.get()?.let {
            throw IllegalStateException("Could not check video provider: $it. No video-generation request was submitted.")
        }
        val config = payload.get()
            ?: throw IllegalStateException("Provider configuration response was empty. No video-generation request was submitted.")
        if (!config.optBoolean("configured", false)) {
            val providerName = config.optString("provider", "selected provider")
            throw IllegalStateException(
                "$providerName API key is not configured on the FRIDAY server. Add its key in Render Environment and redeploy. No video was generated."
            )
        }
    }

    fun show(context: Context, initialPrompt: String? = null) {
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
            setText(initialPrompt?.takeIf { it.isNotBlank() } ?: prefs.getString("last_prompt", ""))
        }
        val provider = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Agnes Flash 720P", "CogVideoX Flash (duration not controllable)", "KIE Grok Imagine (480p)", "Leonardo Auto Video (API credits)"))
            setSelection(prefs.getInt("provider", 0).coerceIn(0, 3))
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
            .setMessage("Choose a configured provider. Save Provider stores your choice for the 4 PM daily automation without starting a paid generation. Generate starts a real provider job; credits or charges may apply.")
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Save for Daily Automation", null)
            .setPositiveButton("Generate", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                prefs.edit().putInt("provider", provider.selectedItemPosition).apply()
                val chosen = provider.selectedItem?.toString() ?: "selected provider"
                Toast.makeText(context, "$chosen saved for FRIDAY daily automation. No video was generated.", Toast.LENGTH_LONG).show()
                dialog.dismiss()
            }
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
                if (providerIndex == 1) {
                    AlertDialog.Builder(context)
                        .setTitle("CogVideoX duration limit")
                        .setMessage("FRIDAY ke current CogVideoX Flash API request mein duration field supported nahi hai. Isliye exact 10-second clip confirm nahi ho sakta. 10-second workflow ke liye Agnes, KIE ya Leonardo select karo.")
                        .setPositiveButton("OK", null).show()
                    return@setOnClickListener
                }
                val secondsValue = listOf(6, 10, 12)[seconds.selectedItemPosition]
                val aspect = listOf("9:16", "16:9", "1:1")[ratio.selectedItemPosition]
                prefs.edit().putInt("provider", providerIndex).putString("last_prompt", description).apply()
                dialog.dismiss()
                val progress = AlertDialog.Builder(context).setTitle("FRIDAY generating video")
                    .setMessage("Secure login, job submission aur provider status check ho raha hai…")
                    .setCancelable(false).create()
                progress.show()
                worker.execute {
                    try {
                        // Fail before using LLM time or provider credits when the selected API key is missing.
                        verifyProviderConfigured(providerIndex)
                        val agentTask = """
                            Create an advanced production-ready video package for this brief:
                            "$description"

                            This is a general-purpose creator tool. Do not assume the video is for kids, gaming or finance.
                            Adapt the approach to the requested niche: vlog, gaming, tutorial, product ad, travel, podcast,
                            education, documentary, comedy, original story, music visualizer or another format.
                            Target generated clip duration: exactly $secondsValue seconds. Scene durations must add up exactly.
                            Include a reusable visual style bible, shot sizes, lens/camera direction, lighting, movement,
                            continuity rules, pacing, first-two-second hook, payoff and ending.
                            Keep characters, clothing, location, props, typography and colour palette consistent.
                            If dialogue exists, provide exact words, language and timecodes. Require accurate, natural lip-sync
                            with syllable timing aligned to mouth movements. State clearly when the provider cannot do lip-sync.
                            Preserve real-person identity and original facial features unless the user asks for changes.
                            Separate AI-generation instructions from post-production tasks for the Editor.
                            Return ONLY valid JSON with keys:
                            concept (string), audience (string), format (string), video_prompt (string, 20-3000 chars),
                            scene_timeline (array of objects containing start, end, visual, camera, dialogue, sound),
                            continuity_bible (string), voiceover_script (string), dialogue_timing (string),
                            title (max 100 chars), description (string), tags (array up to 20),
                            hashtags (array of 3-8), thumbnail_prompt (string), thumbnail_text (string),
                            music_direction (string), sound_effects (string), editor_notes (string),
                            quality_checklist (array of strings), script (string).
                            Never copy copyrighted characters, music, scripts, logos, footage or another creator's exact style.
                            Never invent facts or promise virality.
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
                        val leonardo = providerIndex == 3
                        val generationPrompt = videoPackage.optString("video_prompt")
                            .take(when { cogVideoX -> 512; leonardo -> 2500; else -> 3000 })
                        if (generationPrompt.length < 10) {
                            throw IllegalStateException("Video Generator ne usable prompt nahi diya.")
                        }
                        videoPackage.put("video_prompt", generationPrompt)
                        val createPath = when {
                            agnes -> "/trading/video/create"
                            cogVideoX -> "/trading/video/cogvideox/create"
                            kie -> "/trading/video/kie/create"
                            else -> "/trading/video/leonardo/create"
                        }
                        val createBody = JSONObject().put("prompt", generationPrompt).put("aspect_ratio", aspect)
                        if (agnes) createBody.put("seconds", secondsValue)
                        if (kie) createBody.put("seconds", secondsValue.coerceAtLeast(6)).put("resolution", "480p")
                        if (leonardo) createBody.put("seconds", secondsValue)
                        val job = FridayAiSession.postBlocking(createPath, createBody)
                        val idKey = when { agnes -> "video_id"; leonardo -> "generation_id"; else -> "task_id" }
                        val id = job.optString(idKey)
                        if (id.isBlank() || id == "null") throw IllegalStateException("Provider did not return a job ID.")
                        val statusPath = when {
                            agnes -> "/trading/video/status"
                            cogVideoX -> "/trading/video/cogvideox/status"
                            kie -> "/trading/video/kie/status"
                            else -> "/trading/video/leonardo/status"
                        }
                        val idField = idKey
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
                                val modelName = when { agnes -> "Agnes Flash"; cogVideoX -> "CogVideoX Flash"; kie -> "KIE Grok Imagine 480p"; else -> "Leonardo Auto Video" }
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
            listOf("concept", "audience", "format", "continuity_bible", "voiceover_script", "dialogue_timing", "thumbnail_text", "music_direction", "sound_effects", "editor_notes").forEach { key -> if (parsed.has(key)) result.put(key, parsed.optString(key)) }
            listOf("scene_timeline", "quality_checklist").forEach { key -> if (parsed.has(key)) result.put(key, parsed.getJSONArray(key)) }
            result.put("category_id", "27")
            result.put("language", "hi")
            result.put("privacy_status", "private")
            result
        } catch (_: Exception) {
            fallback
        }
    }

}
