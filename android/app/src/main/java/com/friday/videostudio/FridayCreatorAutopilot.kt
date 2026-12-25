package com.friday.videostudio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Executors

/** Native Android client for FRIDAY's durable Creator Autopilot API. */
object FridayCreatorAutopilot {
    private const val PREFS = "friday_creator_autopilot"
    private const val POLL_MS = 8_000L
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val running = setOf("queued", "running", "retry_wait", "upload_queued", "uploading")
    private val review = setOf("awaiting_decision", "upload_failed")

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private fun field(context: Context, hint: String, lines: Int = 1) = EditText(context).apply {
        this.hint = hint
        minLines = lines
        maxLines = if (lines > 1) lines else 1
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(Color.rgb(130, 157, 179))
    }

    private fun spinner(context: Context, items: List<String>) = Spinner(context).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items)
    }

    fun show(context: Context) {
        val activity = context as? Activity ?: return
        if (!FridayAiSession.isReady()) {
            FridayBrain.show(context, onSessionChanged = { connected -> if (connected) show(context) }, requireLogin = true)
            return
        }
        val base = FridayAiSession.currentServerUrl().orEmpty().trimEnd('/')
        val token = FridayAiSession.currentBearerToken().orEmpty()
        if (!base.startsWith("https://") || token.isBlank()) {
            FridayBrain.show(context, requireLogin = true)
            return
        }

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 12))
        }
        fun label(value: String, size: Float = 11f) = TextView(context).apply {
            text = value
            textSize = size
            setTextColor(Color.rgb(193, 216, 232))
            setPadding(0, dp(context, 4), 0, dp(context, 4))
        }
        fun addField(caption: String, view: android.view.View) {
            root.addView(label(caption, 10f))
            root.addView(view)
        }

        val topic = field(context, "Video topic / idea (minimum 3 characters)")
        topic.setText(prefs.getString("last_topic", ""))
        addField("TOPIC", topic)

        val market = spinner(context, listOf("General / Education", "Kids", "Gaming", "Gold / Finance", "NASDAQ / Finance"))
        market.setSelection(prefs.getInt("market_index", 0).coerceIn(0, 4))
        addField("CONTENT TYPE", market)

        val format = spinner(context, listOf("YouTube Shorts · 9:16", "YouTube Landscape · 16:9"))
        format.setSelection(prefs.getInt("format_index", 0).coerceIn(0, 1))
        addField("VIDEO FORMAT", format)

        val duration = spinner(context, listOf("20 seconds", "30 seconds", "1 minute", "2 minutes", "3 minutes"))
        duration.setSelection(prefs.getInt("duration_index", 1).coerceIn(0, 4))
        addField("DURATION", duration)

        val language = spinner(context, listOf("Hindi/Hinglish", "English", "Urdu"))
        language.setSelection(prefs.getInt("language_index", 0).coerceIn(0, 2))
        addField("LANGUAGE", language)

        val audience = spinner(context, listOf("India", "Kids", "Gaming"))
        audience.setSelection(prefs.getInt("audience_index", 0).coerceIn(0, 2))
        addField("AUDIENCE", audience)

        val visibility = spinner(context, listOf("Private (default)", "Unlisted", "Public"))
        visibility.setSelection(prefs.getInt("visibility_index", 0).coerceIn(0, 2))
        addField("YOUTUBE VISIBILITY", visibility)

        val autoUpload = CheckBox(context).apply {
            text = "Auto-upload after 120 seconds only if I do not answer"
            textSize = 12f
            setTextColor(Color.rgb(220, 235, 245))
            isChecked = prefs.getBoolean("auto_upload", false)
        }
        root.addView(autoUpload)
        root.addView(label("Auto-upload OFF by default. YouTube must be connected before you approve an upload.", 10f))

        val status = label("Restoring latest Creator job…", 12f)
        val resultTitle = label("", 12f)
        root.addView(status)
        root.addView(resultTitle)

        fun action(text: String) = Button(context).apply { this.text = text; isAllCaps = false }
        val start = action("Create video with Creator Autopilot")
        val refresh = action("Refresh job status")
        val preview = action("Open video preview / files")
        val connect = action("Connect YouTube channel")
        val approve = action("Yes • Upload to YouTube")
        val draft = action("No • Keep draft / Stop upload")
        val cancel = action("Cancel generation job")
        listOf(start, refresh, preview, connect, approve, draft, cancel).forEach { root.addView(it) }

        val dialog = AlertDialog.Builder(context)
            .setTitle("FRIDAY • Creator Autopilot")
            .setView(ScrollView(context).apply { addView(root) })
            .setNegativeButton("Close", null)
            .create()

        var jobId: String? = prefs.getString("active_job_id", null)
        var jobStatus = ""
        var busy = false
        var pollScheduled = false
        lateinit var poll: () -> Unit

        fun showStatus(value: String) { if (dialog.isShowing) status.text = value }
        fun setBusy(value: Boolean) {
            busy = value
            start.isEnabled = !busy && (jobId.isNullOrBlank() || (jobStatus.isNotBlank() && jobStatus != "unknown" && jobStatus !in running))
            refresh.isEnabled = !busy && !jobId.isNullOrBlank()
            preview.isEnabled = !busy && (jobStatus in review || jobStatus in setOf("draft_saved", "uploaded", "uploading", "upload_queued"))
            connect.isEnabled = !busy
            approve.isEnabled = !busy && jobStatus in review
            draft.isEnabled = !busy && (jobStatus in review || jobStatus == "uploading")
            cancel.isEnabled = !busy && !jobId.isNullOrBlank() && jobStatus !in setOf("uploaded", "draft_saved", "cancelled", "failed")
        }
        fun schedulePoll() {
            if (pollScheduled || !dialog.isShowing || jobId.isNullOrBlank() || jobStatus !in (running + review)) return
            pollScheduled = true
            main.postDelayed({
                pollScheduled = false
                poll()
            }, POLL_MS)
        }

        poll = {
            val id = jobId
            if (!id.isNullOrBlank() && !busy) {
                setBusy(true)
                io.execute {
                    try {
                        val data = request(base + "/creator/jobs/" + Uri.encode(id), "GET", null, token)
                        main.post {
                            if (dialog.isShowing) {
                                val job = data.optJSONObject("job") ?: JSONObject()
                                jobStatus = job.optString("status", "unknown").lowercase()
                                jobId = job.optString("id", id)
                                prefs.edit().putString("active_job_id", jobId).apply()
                                val result = job.optJSONObject("result") ?: JSONObject()
                                resultTitle.text = result.optString("title", "")
                                val error = job.optString("error", "")
                                val stage = job.optString("stage", "—")
                                when (jobStatus) {
                                    "awaiting_decision" -> {
                                        val approvalInfo = result.optJSONObject("approval") ?: JSONObject()
                                        val visibilityText = approvalInfo.optString("visibility", "private").uppercase()
                                        val autoText = if (approvalInfo.optBoolean("auto_upload_enabled")) "ON" else "OFF"
                                        showStatus("VIDEO READY FOR REVIEW\nVisibility: " + visibilityText + "\nAuto-upload: " + autoText + "\nYes = upload, No = keep draft.")
                                    }
                                    "uploaded" -> {
                                        val youtube = result.optJSONObject("youtube") ?: JSONObject()
                                        showStatus("UPLOAD CONFIRMED\n" + youtube.optString("video_url", "YouTube video uploaded"))
                                    }
                                    "draft_saved" -> showStatus("Draft saved. No upload will happen.")
                                    "upload_failed" -> showStatus("YouTube upload failed: " + error + "\nFix connection, then approve again.")
                                    "failed", "cancelled" -> showStatus("Job " + jobStatus.uppercase() + ": " + error)
                                    else -> showStatus("Job " + id + "\nStatus: " + jobStatus.uppercase() + "\nStage: " + stage + " · Attempts: " + job.optInt("attempts") + if (error.isNotBlank()) "\n" + error else "")
                                }
                                setBusy(false)
                                schedulePoll()
                            }
                        }
                    } catch (error: Exception) {
                        main.post {
                            if (dialog.isShowing) {
                                showStatus("Status check failed: " + (error.message ?: "connection error") + "\nRefresh dabakar dobara check karo.")
                                setBusy(false)
                                schedulePoll()
                            }
                        }
                    }
                }
            }
        }

        refresh.setOnClickListener { poll() }
        start.setOnClickListener {
            val enteredTopic = topic.text.toString().trim()
            if (enteredTopic.length < 3) {
                topic.error = "Topic minimum 3 characters ka likho."
                return@setOnClickListener
            }
            if (!jobId.isNullOrBlank() && jobStatus in running) {
                showStatus("Ek Creator job abhi chal raha hai. Pehle uska status check karo.")
                poll()
                return@setOnClickListener
            }

            val seconds = listOf(20, 30, 60, 120, 180)[duration.selectedItemPosition]
            val payload = JSONObject()
                .put("topic", enteredTopic)
                .put("market", listOf("general", "kids", "gaming", "gold", "nasdaq")[market.selectedItemPosition])
                .put("format", if (format.selectedItemPosition == 0) "short" else "long")
                .put("duration_seconds", seconds)
                .put("language", listOf("Hindi/Hinglish", "English", "Urdu")[language.selectedItemPosition])
                .put("audience", listOf("India", "Kids", "Gaming")[audience.selectedItemPosition])
                .put("visibility", listOf("private", "unlisted", "public")[visibility.selectedItemPosition])
                .put("auto_upload_after_120_seconds", autoUpload.isChecked)

            prefs.edit()
                .putString("last_topic", enteredTopic)
                .putInt("market_index", market.selectedItemPosition)
                .putInt("format_index", format.selectedItemPosition)
                .putInt("duration_index", duration.selectedItemPosition)
                .putInt("language_index", language.selectedItemPosition)
                .putInt("audience_index", audience.selectedItemPosition)
                .putInt("visibility_index", visibility.selectedItemPosition)
                .putBoolean("auto_upload", autoUpload.isChecked)
                .apply()

            // Keep the same key and payload after uncertain POST timeouts to prevent duplicate jobs.
            val key = prefs.getString("pending_create_key", null) ?: UUID.randomUUID().toString()
            val storedPayload = prefs.getString("pending_create_payload", null)
            val body = storedPayload?.let { runCatching { JSONObject(it) }.getOrNull() } ?: payload
            prefs.edit().putString("pending_create_key", key).putString("pending_create_payload", body.toString()).apply()

            setBusy(true)
            showStatus("Creator job secure queue mein submit ho rahi hai…")
            io.execute {
                try {
                    val data = request(base + "/creator/jobs", "POST", body, token, mapOf("Idempotency-Key" to key))
                    val job = data.optJSONObject("job") ?: throw IllegalStateException("Server ne job record return nahi kiya.")
                    val id = job.optString("id")
                    if (id.isBlank()) throw IllegalStateException("Server returned an empty job ID.")
                    prefs.edit().putString("active_job_id", id)
                        .remove("pending_create_key").remove("pending_create_payload").apply()
                    main.post {
                        if (dialog.isShowing) {
                            jobId = id
                            jobStatus = job.optString("status", "queued")
                            setBusy(false)
                            showStatus("Creator job queued. Research aur production start ho rahe hain.")
                            poll()
                        }
                    }
                } catch (error: Exception) {
                    main.post {
                        if (dialog.isShowing) {
                            setBusy(false)
                            showStatus("Submission response uncertain: " + error.message + "\nSame Start button dobara dabao. Saved idempotency key duplicate job rokegi.")
                        }
                    }
                }
            }
        }

        connect.setOnClickListener {
            setBusy(true)
            showStatus("Google YouTube authorization link load ho raha hai…")
            io.execute {
                try {
                    val data = request(base + "/youtube/connect", "GET", null, token)
                    val authorizationUrl = data.optString("authorization_url")
                    require(authorizationUrl.startsWith("https://")) { "Secure Google authorization URL nahi mila." }
                    main.post {
                        if (dialog.isShowing) {
                            setBusy(false)
                            showStatus("Browser mein YouTube channel authorize karo. FRIDAY par wapas aakar Refresh dabao.")
                            runCatching {
                                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authorizationUrl)))
                            }.onFailure { showStatus("Google authorization page open nahi hua: " + it.message) }
                        }
                    }
                } catch (error: Exception) {
                    main.post {
                        if (dialog.isShowing) {
                            setBusy(false)
                            showStatus("YouTube connection failed: " + error.message)
                        }
                    }
                }
            }
        }

        fun sendDecision(value: String) {
            val id = jobId ?: return
            setBusy(true)
            showStatus(if (value == "yes") "YouTube upload approval bheji ja rahi hai…" else "Draft / upload cancellation bheji ja rahi hai…")
            io.execute {
                try {
                    val body = JSONObject().put("decision", value)
                    val data = request(base + "/creator/jobs/" + Uri.encode(id) + "/decision", "POST", body, token)
                    main.post {
                        if (dialog.isShowing) {
                            showStatus(data.optString("message", "Decision saved."))
                            setBusy(false)
                            poll()
                        }
                    }
                } catch (error: Exception) {
                    main.post {
                        if (dialog.isShowing) {
                            showStatus("Decision failed: " + error.message)
                            setBusy(false)
                        }
                    }
                }
            }
        }
        approve.setOnClickListener { sendDecision("yes") }
        draft.setOnClickListener { sendDecision("no") }

        cancel.setOnClickListener {
            val id = jobId ?: return@setOnClickListener
            setBusy(true)
            showStatus("Generation cancellation request bheji ja rahi hai…")
            io.execute {
                try {
                    val data = request(base + "/creator/jobs/" + Uri.encode(id) + "/cancel", "POST", JSONObject(), token)
                    main.post {
                        if (dialog.isShowing) {
                            showStatus(data.optString("message", "Cancellation requested."))
                            setBusy(false)
                            poll()
                        }
                    }
                } catch (error: Exception) {
                    main.post {
                        if (dialog.isShowing) {
                            showStatus("Cancel failed: " + error.message)
                            setBusy(false)
                        }
                    }
                }
            }
        }

        preview.setOnClickListener {
            val id = jobId ?: return@setOnClickListener
            setBusy(true)
            showStatus("MP4, thumbnail aur QA files ke links load ho rahe hain…")
            io.execute {
                try {
                    val data = request(base + "/creator/jobs/" + Uri.encode(id) + "/artifacts", "GET", null, token)
                    val assets = data.optJSONObject("artifacts") ?: JSONObject()
                    val names = listOf("video", "thumbnail", "captions", "script", "quality_report")
                        .filter { assets.optString(it).startsWith("https://") }
                    main.post {
                        if (dialog.isShowing) {
                            setBusy(false)
                            if (names.isEmpty()) {
                                showStatus("Artifacts abhi ready nahi hain. Job complete hone par dobara check karo.")
                            } else {
                                val labels = names.map {
                                    when (it) {
                                        "video" -> "Open MP4 preview"
                                        "thumbnail" -> "Open thumbnail"
                                        "captions" -> "Open captions"
                                        "script" -> "Open script"
                                        else -> "Open quality report"
                                    }
                                }.toTypedArray()
                                AlertDialog.Builder(context).setTitle("FRIDAY Creator files")
                                    .setItems(labels) { _, index ->
                                        val name = names[index]
                                        val mime = if (name == "video") "video/mp4" else "*/*"
                                        runCatching {
                                            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(Uri.parse(assets.optString(name)), mime)
                                            })
                                        }.onFailure { showStatus("File open nahi hua: " + it.message) }
                                    }.setNegativeButton("Close", null).show()
                            }
                        }
                    }
                } catch (error: Exception) {
                    main.post {
                        if (dialog.isShowing) {
                            setBusy(false)
                            showStatus("Preview unavailable: " + error.message)
                        }
                    }
                }
            }
        }

        dialog.setOnDismissListener { main.removeCallbacksAndMessages(null) }
        dialog.show()
        setBusy(false)
        if (!jobId.isNullOrBlank()) poll()
        else showStatus("Ready. Topic enter karo aur Create video dabao. Upload se pehle approval zaroori hai.")
        dialog.window?.setLayout((context.resources.displayMetrics.widthPixels * 0.94f).toInt(), -2)
    }

    private fun request(
        endpoint: String,
        method: String,
        body: JSONObject?,
        token: String,
        headers: Map<String, String> = emptyMap()
    ): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 90_000
            doInput = true
            setRequestProperty("Authorization", "Bearer " + token)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault("")
                    .ifBlank { "HTTP " + code }
                throw IllegalStateException("FRIDAY backend HTTP " + code + ": " + detail)
            }
            return JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }
}
