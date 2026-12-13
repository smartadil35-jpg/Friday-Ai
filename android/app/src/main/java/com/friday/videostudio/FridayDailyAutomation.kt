package com.friday.videostudio

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Owner-controlled daily content pipeline. Android background execution is best-effort. */
object FridayAutomationScheduler {
    const val PREFS = "friday_daily_automation"
    private const val ZONE = "Asia/Kolkata"
    private val stages = listOf(
        Triple("research", 15, 0),
        Triple("create", 16, 0),
        Triple("quality", 17, 30),
        Triple("upload", 18, 0),
        Triple("self_review", 19, 0)
    )

    fun scheduleAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("pipeline_enabled", false) &&
            !prefs.getBoolean("self_improve_enabled", true)) {
            cancelAll(context)
            return
        }
        stages.forEach { (phase, hour, minute) ->
            val active = when (phase) {
                "self_review" -> prefs.getBoolean("self_improve_enabled", true)
                "upload" -> prefs.getBoolean("pipeline_enabled", false) &&
                    prefs.getBoolean("auto_private_upload", false)
                else -> prefs.getBoolean("pipeline_enabled", false)
            }
            if (active) scheduleNext(context, phase, hour, minute)
            else WorkManager.getInstance(context).cancelUniqueWork("friday_daily_$phase")
        }
    }

    fun cancelAll(context: Context) {
        stages.forEach { (phase, _, _) ->
            WorkManager.getInstance(context).cancelUniqueWork("friday_daily_$phase")
        }
    }

    fun scheduleNext(context: Context, phase: String, hour: Int, minute: Int) {
        val now = ZonedDateTime.now(ZoneId.of(ZONE))
        var target = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!target.isAfter(now)) target = target.plusDays(1)
        val delay = Duration.between(now, target).toMillis().coerceAtLeast(1000)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<FridayAutomationWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString("phase", phase).build())
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .addTag("friday_daily_automation")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "friday_daily_$phase", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    /** Retry long-running provider jobs and downstream stages without starting duplicate paid jobs. */
    fun scheduleRetry(context: Context, phase: String, delayMinutes: Long = 15): Boolean {
        val cutoffHour = when (phase) {
            "create", "quality", "upload" -> 22
            else -> return false
        }
        val zone = ZoneId.of(ZONE)
        val now = ZonedDateTime.now(zone)
        val cutoff = now.withHour(cutoffHour).withMinute(0).withSecond(0).withNano(0)
        val target = now.plusMinutes(delayMinutes)
        if (!target.isBefore(cutoff)) return false
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<FridayAutomationWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString("phase", phase).build())
            .setInitialDelay(Duration.between(now, target).toMillis().coerceAtLeast(1000), TimeUnit.MILLISECONDS)
            .addTag("friday_daily_automation")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "friday_daily_$phase", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
        return true
    }

    fun timeFor(phase: String): Pair<Int, Int>? =
        stages.firstOrNull { it.first == phase }?.let { it.second to it.third }
}

class FridayAutomationWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val prefs = applicationContext.getSharedPreferences(FridayAutomationScheduler.PREFS, Context.MODE_PRIVATE)

    override fun doWork(): Result {
        val phase = inputData.getString("phase") ?: return Result.success()
        val time = FridayAutomationScheduler.timeFor(phase)
        var retryRequested = false
        try {
            FridayAiSession.initialize(applicationContext)
            val pipelineOn = prefs.getBoolean("pipeline_enabled", false)
            val selfImproveOn = prefs.getBoolean("self_improve_enabled", true)
            if (phase != "self_review" && !pipelineOn) return Result.success()
            if (phase == "self_review" && !selfImproveOn) return Result.success()
            if (!FridayAiSession.isReady()) {
                record(phase, "Blocked: FRIDAY owner session expired. Sign in again.")
                notify("FRIDAY needs sign-in", "Open AI Brain and sign in again; $phase did not run.")
                return Result.success()
            }
            retryRequested = when (phase) {
                "research" -> { researchAndScript(); false }
                "create" -> !createVideo()
                "quality" -> !qualityReview()
                "upload" -> !uploadPrivate()
                "self_review" -> { selfReview(); false }
                else -> false
            }
        } catch (error: Exception) {
            val message = error.message?.take(240) ?: "Unknown error"
            record(phase, "Failed: $message")
            notify("FRIDAY $phase failed", message)
            val todayStart = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
                .toLocalDate().atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
            retryRequested = when (phase) {
                "create" -> !prefs.getString("pending_video_job", null).isNullOrBlank()
                "quality" -> prefs.getLong("latest_video_at", 0L) >= todayStart &&
                    prefs.getString("latest_quality_review", "").isNullOrBlank()
                else -> false
            }
        } finally {
            val stillEnabled = when (phase) {
                "self_review" -> prefs.getBoolean("self_improve_enabled", true)
                "upload" -> prefs.getBoolean("pipeline_enabled", false) &&
                    prefs.getBoolean("auto_private_upload", false)
                else -> prefs.getBoolean("pipeline_enabled", false)
            }
            if (stillEnabled && retryRequested &&
                FridayAutomationScheduler.scheduleRetry(applicationContext, phase)) {
                record(phase, "Still waiting for the previous stage/provider. FRIDAY will retry automatically in about 15 minutes.")
            } else if (time != null && stillEnabled) {
                FridayAutomationScheduler.scheduleNext(
                    applicationContext, phase, time.first, time.second
                )
            }
        }
        return Result.success()
    }

    private fun researchAndScript() {
        val market = prefs.getString("market", "gold") ?: "gold"
        val request = JSONObject()
            .put("market", market)
            .put("duration_seconds", 30)
            .put("language", "Hindi/Hinglish")
            .put("topic", "Find one fresh, evidence-backed beginner education angle for Indian viewers. Explain risk management; do not give buy/sell signals.")
        val result = FridayAiSession.postBlocking("/trading/research-script", request)
        val script = result.optString("reply").trim()
        if (script.isBlank()) throw IllegalStateException("Research endpoint returned an empty script.")
        prefs.edit().putString("latest_research_script", script)
            .putLong("latest_research_at", System.currentTimeMillis()).apply()
        record("research", "Research and 30-second Hindi/Hinglish script ready.")
        notify("FRIDAY research ready", "Today's research and script are saved. Video creation starts at 4 PM.")
    }

    /** Returns false only when the provider job or the day's research is still pending. */
    private fun createVideo(): Boolean {
        val existingJob = prefs.getString("pending_video_job", null)
        val provider: Int
        val jobId: String
        val videoPackage: JSONObject

        if (!existingJob.isNullOrBlank()) {
            // Resume the existing provider task instead of paying for a duplicate generation.
            provider = prefs.getInt(
                "pending_video_provider_index",
                prefs.getString("pending_video_provider", "0")?.toIntOrNull() ?: 0
            )
            if (provider !in 0..3) throw IllegalStateException("Pending video provider value is invalid. Open Video Generator and check the provider setting.")
            jobId = existingJob
            videoPackage = runCatching {
                JSONObject(prefs.getString("pending_video_package", "{}") ?: "{}")
            }.getOrElse {
                throw IllegalStateException("Pending video metadata is unreadable. Existing job $jobId was not resubmitted.")
            }
            record("create", "Resuming existing video generation job $jobId.")
        } else {
            // A new generation must never inherit yesterday's QA approval or media report.
            prefs.edit().remove("latest_quality_review")
                .remove("latest_quality_for_filename")
                .remove("latest_video_media_report").apply()
            val script = prefs.getString("latest_research_script", "").orEmpty()
            if (script.isBlank()) {
                record("create", "Waiting: today's research script is not ready yet.")
                return false
            }
            val packagePrompt = """
                Turn this research into a generation-ready EXACTLY 10-second original vertical teaser clip.
                Include a clear first-2-second hook, 2-3 timed scenes, natural Hindi/Hinglish dialogue and exact timestamps.
                If a speaking character appears, require accurate natural lip-sync with syllables aligned to mouth movement.
                Do not invent facts. Keep it educational, not a buy/sell recommendation.
                Return ONLY JSON with video_prompt, title, description, tags (array), category_id, language.
                Research/script:
                ${script.take(8500)}
            """.trimIndent()
            val response = FridayAiSession.postBlocking(
                "/chat", JSONObject().put("agent", "video_generator").put("message", packagePrompt)
            )
            videoPackage = extractPackage(response.optString("reply"), script)
            val providerPrompt = videoPackage.optString("video_prompt").takeIf { it.length >= 20 }
                ?: throw IllegalStateException("Video Generator did not return a usable prompt.")
            provider = applicationContext.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
                .getInt("provider", 0).coerceIn(0, 3)
            if (provider == 1) {
                throw IllegalStateException(
                    "CogVideoX Flash duration cannot be set by the current API adapter, so FRIDAY skipped it for the exact 10-second daily workflow. Open Video Generator and choose Agnes, KIE or Leonardo."
                )
            }
            val body = JSONObject().put(
                "prompt", providerPrompt.take(when { provider == 1 -> 512; provider == 3 -> 2500; else -> 3000 })
            ).put("aspect_ratio", "9:16")
            if (provider == 0 || provider == 2 || provider == 3) body.put("seconds", 10)
            if (provider == 2) body.put("resolution", "480p")

            val createPath = when (provider) {
                0 -> "/trading/video/create"
                1 -> "/trading/video/cogvideox/create"
                2 -> "/trading/video/kie/create"
                else -> "/trading/video/leonardo/create"
            }
            val job = FridayAiSession.postBlocking(createPath, body)
            val idKey = when (provider) {
                0 -> "video_id"
                3 -> "generation_id"
                else -> "task_id"
            }
            jobId = job.optString(idKey)
            if (jobId.isBlank() || jobId == "null") throw IllegalStateException("Video provider did not return a job ID.")
            // Persist the ID and metadata before polling. A later scheduled run can resume this same paid task.
            prefs.edit()
                .putString("pending_video_job", jobId)
                .putInt("pending_video_provider_index", provider)
                .putString("pending_video_provider", provider.toString())
                .putString("pending_video_package", videoPackage.toString())
                .apply()
        }

        val isAgnes = provider == 0
        val isLeonardo = provider == 3
        val idKey = when { isAgnes -> "video_id"; isLeonardo -> "generation_id"; else -> "task_id" }
        val statusPath = when (provider) {
            0 -> "/trading/video/status"
            1 -> "/trading/video/cogvideox/status"
            2 -> "/trading/video/kie/status"
            else -> "/trading/video/leonardo/status"
        }
        var videoUrl: String? = null
        var state = "queued"
        var providerError: String? = null
        for (attempt in 0 until 18) {
            Thread.sleep(15000)
            val status = FridayAiSession.postBlocking(statusPath, JSONObject().put(idKey, jobId))
            state = status.optString("status", "unknown").lowercase()
            videoUrl = status.optString("url").takeIf { it.startsWith("https://") || it.startsWith("http://") }
            providerError = status.optString("error").takeIf { !it.isNullOrBlank() && it != "null" }
            if (videoUrl != null || state in listOf("failed", "error", "cancelled")) break
        }
        if (videoUrl == null) {
            if (state in listOf("failed", "error", "cancelled")) {
                prefs.edit().remove("pending_video_job")
                    .remove("pending_video_provider").remove("pending_video_provider_index")
                    .remove("pending_video_package").apply()
                throw IllegalStateException(providerError ?: "Video generation job $jobId ended with status $state. The failed job was cleared; no duplicate retry will be charged.")
            }
            record("create", "Provider job $jobId is still $state. Saved job will be checked again; no new paid job will be submitted.")
            return false
        }

        val savedName = saveRemoteVideo(videoUrl!!)
        val metadata = JSONObject().apply {
            put("title", videoPackage.optString("title", "FRIDAY Daily Education Short").take(100))
            put("description", videoPackage.optString("description", "FRIDAY generated video").take(4500))
            put("tags", videoPackage.optJSONArray("tags") ?: JSONArray(listOf("Education", "Trading Education", "FRIDAY")))
            put("category_id", videoPackage.optString("category_id", "27"))
            put("language", videoPackage.optString("language", "hi"))
            put("privacy_status", "private")
        }
        applicationContext.getSharedPreferences("friday_youtube_drafts", Context.MODE_PRIVATE)
            .edit().putString("draft_$savedName", metadata.toString()).apply()
        prefs.edit().putString("latest_video_filename", savedName)
            .putString("latest_video_package", metadata.toString())
            .putLong("latest_video_at", System.currentTimeMillis())
            .remove("latest_quality_review")
            .remove("latest_quality_for_filename")
            .remove("pending_video_job")
            .remove("pending_video_provider")
            .remove("pending_video_provider_index")
            .remove("pending_video_package")
            .apply()
        record("create", "Generated a 10-second vertical clip and saved it to Movies/FRIDAY.")
        notify("FRIDAY video ready", "Today's 10-second clip and YouTube SEO draft are saved in Movies/FRIDAY.")
        return true
    }

    /** Returns false while today's generated clip has not arrived yet. */
    private fun qualityReview(): Boolean {
        val script = prefs.getString("latest_research_script", "").orEmpty()
        val metadata = prefs.getString("latest_video_package", "").orEmpty()
        val videoName = prefs.getString("latest_video_filename", "").orEmpty()
        val mediaReport = prefs.getString("latest_video_media_report", "").orEmpty()
        val validMediaReport = runCatching { JSONObject(mediaReport) }.getOrNull()
        val todayStart = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
            .toLocalDate().atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        if (script.isBlank() || metadata.isBlank() || videoName.isBlank() ||
            prefs.getLong("latest_video_at", 0L) < todayStart ||
            validMediaReport == null || validMediaReport.optString("file_name") != videoName) {
            record("quality", "Waiting: today's generated video and technical media check are not ready yet. FRIDAY will retry automatically.")
            return false
        }
        val prompt = """
            Perform a final script and SEO quality audit for a Hindi/Hinglish educational YouTube Short.
            IMPORTANT: you have not watched the rendered video. Do not claim visual/audio inspection.
            Check factual support, clarity, pacing for a 10-second clip, spelling, title, description, tags,
            risk disclaimer and lip-sync requirements in the production brief. Give PASS/NEEDS FIX and concise fixes.
            Check the supplied media metadata for a valid portrait short, duration and resolution.
            Do not claim that you watched the clip, verified actual scene content, audio quality or lip-sync.
            SCRIPT:
            ${script.take(5000)}
            VIDEO METADATA:
            ${metadata.take(5000)}
            TECHNICAL MEDIA REPORT (file was opened by Android MediaMetadataRetriever):
            ${mediaReport.take(1500)}
        """.trimIndent()
        val review = FridayAiSession.postBlocking(
            "/chat", JSONObject().put("agent", "video_editor").put("message", prompt)
        ).optString("reply").take(5000)
        prefs.edit().putString("latest_quality_review", review)
            .putString("latest_quality_for_filename", videoName)
            .putLong("latest_quality_at", System.currentTimeMillis()).apply()
        record("quality", "Script/SEO QA report ready. Rendered media has not been visually inspected by the AI.")
        notify("FRIDAY quality check ready", review.take(220).ifBlank { "Open FRIDAY to review the QA report." })
        return true
    }

    /** Returns false while the clip or its QA result is still pending. */
    private fun uploadPrivate(): Boolean {
        if (!prefs.getBoolean("auto_private_upload", false)) {
            record("upload", "Skipped: automatic PRIVATE upload is not enabled.")
            return true
        }
        val todayStart = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
            .toLocalDate().atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        val generatedAt = prefs.getLong("latest_video_at", 0L)
        val expectedName = prefs.getString("latest_video_filename", "").orEmpty()
        if (generatedAt < todayStart || expectedName.isBlank()) {
            record("upload", "Waiting: today's FRIDAY-generated clip is not ready. Older videos will never be auto-uploaded.")
            return false
        }
        val qa = prefs.getString("latest_quality_review", "").orEmpty()
        val qaForFilename = prefs.getString("latest_quality_for_filename", "").orEmpty()
        if (qa.isBlank() || qaForFilename != expectedName) {
            record("upload", "Waiting: this exact video's quality review is not ready. PRIVATE upload is held.")
            return false
        }
        val qaPass = Regex("\\bPASS\\b", RegexOption.IGNORE_CASE).containsMatchIn(qa) &&
            !Regex("NEEDS\\s+FIX|\\bFAIL\\b|NOT\\s+PASS", RegexOption.IGNORE_CASE).containsMatchIn(qa)
        if (!qaPass) {
            record("upload", "Blocked: QA did not return PASS. PRIVATE upload was not sent.")
            notify("FRIDAY upload blocked", "Today's QA did not pass. Review the quality report before uploading.")
            return true
        }
        if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Automatic FRIDAY folder upload requires Android 10 or newer.")
        val readPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(applicationContext, readPermission) != PackageManager.PERMISSION_GRANTED) {
            throw IllegalStateException("Allow FRIDAY Gallery video access in Android settings to enable the 6 PM upload.")
        }
        val projection = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.RELATIVE_PATH
        )
        val cursor = applicationContext.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, null, null,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
        ) ?: throw IllegalStateException("Gallery video query is unavailable.")
        var uri: Uri? = null
        var name = ""
        var mime = "video/mp4"
        cursor.use {
            while (it.moveToNext()) {
                val path = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)).orEmpty()
                val candidateName = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)).orEmpty()
                if (path.startsWith(Environment.DIRECTORY_MOVIES + "/FRIDAY", ignoreCase = true) &&
                    candidateName == expectedName) {
                    val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                    name = candidateName
                    mime = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)) ?: "video/mp4"
                    uri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())
                    break
                }
            }
        }
        val videoUri = uri ?: throw IllegalStateException("No FRIDAY-generated video found in Movies/FRIDAY.")
        val rawMetadata = applicationContext.getSharedPreferences("friday_youtube_drafts", Context.MODE_PRIVATE)
            .getString("draft_$name", null)
            ?: throw IllegalStateException("YouTube SEO draft for the latest FRIDAY video is missing.")
        val metadata = JSONObject(rawMetadata).put("privacy_status", "private")
        val latch = CountDownLatch(1)
        var uploadError: String? = null
        var uploadUrl: String? = null
        FridayAiSession.uploadVideo(applicationContext, videoUri, name, mime, metadata) { result, error ->
            uploadError = error
            uploadUrl = result?.optString("url")
            latch.countDown()
        }
        if (!latch.await(8, TimeUnit.MINUTES)) throw IllegalStateException("YouTube upload timed out; check YouTube Studio before retrying.")
        if (uploadError != null) throw IllegalStateException(uploadError!!)
        record("upload", "Uploaded the FRIDAY video to YouTube as PRIVATE. ${uploadUrl.orEmpty()}")
        notify("FRIDAY private upload complete", "Video uploaded as PRIVATE. It is not publicly visible until you change its visibility.")
        return true
    }

    private fun selfReview() {
        val history = listOf("research", "create", "quality", "upload")
            .joinToString("\n") { phase -> "$phase: " + prefs.getString("status_$phase", "No status yet") }
        val priorReview = prefs.getString("latest_quality_review", null) ?: "No QA review saved."
        val prompt = """
            You are FRIDAY's daily self-improvement reviewer.
            Review the workflow outcomes below and suggest concrete improvements to prompts, reliability,
            quality checks and user experience. Do not claim you inspected source code or media.
            Do not modify code, settings, credentials or publish content. Return a short prioritized improvement list
            that the owner can approve tomorrow.
            WORKFLOW:
            $history
            LAST QA:
            ${priorReview.take(3000)}
        """.trimIndent()
        val suggestions = FridayAiSession.postBlocking(
            "/chat", JSONObject().put("agent", "research").put("message", prompt)
        ).optString("reply").take(5000)
        prefs.edit().putString("latest_self_improvement", suggestions).apply()
        record("self_review", "Daily improvement suggestions saved for owner review.")
        notify("FRIDAY self-review ready", suggestions.take(220).ifBlank { "Open FRIDAY to view improvement suggestions." })
    }

    private fun extractPackage(raw: String, script: String): JSONObject {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        val parsed = if (start >= 0 && end > start)
            runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() else null
        return parsed ?: JSONObject()
            .put("video_prompt", "Create an original exactly 10-second 9:16 educational clip based on this script. Use simple Hindi/Hinglish dialogue, original visuals and accurate natural lip-sync if a person speaks. $script")
            .put("title", "FRIDAY Daily Trading Education")
            .put("description", script.take(4000))
            .put("tags", JSONArray(listOf("Trading Education", "Financial Literacy", "FRIDAY")))
            .put("category_id", "27").put("language", "hi")
    }

    private fun saveRemoteVideo(link: String): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val filename = "FRIDAY_DAILY_$stamp.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, filename)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FRIDAY")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val target = applicationContext.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create Movies/FRIDAY destination.")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(link).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 120000
                instanceFollowRedirects = true
            }
            if (connection.responseCode !in 200..299) throw IllegalStateException("Video download HTTP ${connection.responseCode}.")
            applicationContext.contentResolver.openOutputStream(target)?.use { output ->
                connection.inputStream.use { input -> input.copyTo(output, 1024 * 1024) }
            } ?: throw IllegalStateException("Cannot write generated video to Gallery.")
            applicationContext.contentResolver.update(target, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }, null, null)

            val retriever = android.media.MediaMetadataRetriever()
            val report = try {
                retriever.setDataSource(applicationContext, target)
                val durationMs = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull() ?: 0L
                val width = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                )?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                )?.toIntOrNull() ?: 0
                if (durationMs !in 1000L..60000L) {
                    throw IllegalStateException("Generated clip duration is invalid or outside 1–60 seconds.")
                }
                if (width <= 0 || height <= 0 || width >= height) {
                    throw IllegalStateException("Generated clip is not a readable portrait video.")
                }
                val aspect = width.toDouble() / height.toDouble()
                if (aspect !in 0.40..0.75) {
                    throw IllegalStateException("Generated clip is portrait, but its aspect ratio is not close to 9:16.")
                }
                JSONObject().put("file_name", filename)
                    .put("duration_ms", durationMs)
                    .put("width", width)
                    .put("height", height)
                    .put("aspect_ratio", String.format(java.util.Locale.US, "%.4f", aspect))
                    .put("technical_check", "PASS")
            } finally {
                retriever.release()
            }
            prefs.edit().putString("latest_video_media_report", report.toString()).apply()
            return filename
        } catch (error: Exception) {
            applicationContext.contentResolver.delete(target, null, null)
            throw error
        } finally {
            connection?.disconnect()
        }
    }

    private fun record(phase: String, message: String) {
        prefs.edit().putString("status_$phase", message).putLong("status_at_$phase", System.currentTimeMillis()).apply()
    }

    private fun notify(title: String, message: String) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.createNotificationChannel(android.app.NotificationChannel(
                "friday_automation", "FRIDAY Automation", android.app.NotificationManager.IMPORTANCE_DEFAULT
            ))
        }
        val notification = NotificationCompat.Builder(applicationContext, "friday_automation")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message.take(240))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.take(1200)))
            .setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(5100 + title.hashCode().and(0x7ff), notification) }
    }
}
