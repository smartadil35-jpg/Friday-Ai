package com.friday.videostudio

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/** UI and voice adapter for FRIDAY's authenticated YouTube controller routes. */
object FridayYoutubeController {
    const val ACTION_UPLOAD_LATEST = "com.friday.videostudio.UPLOAD_LATEST_VIDEO"
    const val VIDEO_PERMISSION_REQUEST = 4201

    fun show(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("FRIDAY • YouTube Controller")
            .setItems(arrayOf(
                "Connect YouTube channel",
                "Check channel connection",
                "Channel analytics (28 days)",
                "Upload latest Gallery video (Private)"
            )) { _, choice ->
                when (choice) {
                    0 -> connect(activity) { message -> showMessage(activity, message) }
                    1 -> checkChannel(activity) { message -> showMessage(activity, message) }
                    2 -> analytics(activity) { message -> showMessage(activity, message) }
                    3 -> uploadLatest(activity)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun connect(context: Context, reply: (String) -> Unit) {
        FridayAiSession.get("/youtube/oauth/start") { data, error ->
            Handler(Looper.getMainLooper()).post {
                if (error != null) {
                    reply(error)
                    return@post
                }
                val url = data?.optString("authorization_url").orEmpty()
                if (!url.startsWith("https://accounts.google.com/")) {
                    reply("Google authorization URL FRIDAY ko nahi mila.")
                    return@post
                }
                try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    reply("Google ka secure consent page khul gaya. Sahi YouTube channel select karke permissions approve karo; phir FRIDAY par wapas aao.")
                } catch (e: Exception) {
                    reply("Google login page open nahi ho paya: " + (e.message ?: "unknown error"))
                }
            }
        }
    }

    fun checkChannel(context: Context, reply: (String) -> Unit) {
        FridayAiSession.get("/youtube/channel") { data, error ->
            Handler(Looper.getMainLooper()).post {
                if (error != null) {
                    reply(error)
                    return@post
                }
                val stats = data?.optJSONObject("statistics") ?: JSONObject()
                val title = data?.optString("title", "YouTube channel") ?: "YouTube channel"
                val subscribers = stats.optString("subscriberCount", "unknown")
                val videos = stats.optString("videoCount", "unknown")
                val views = stats.optString("viewCount", "unknown")
                reply("YouTube connected. Channel: $title. Subscribers: $subscribers. Videos: $videos. Total views: $views.")
            }
        }
    }

    fun analytics(context: Context, reply: (String) -> Unit) {
        FridayAiSession.get("/youtube/analytics/summary?days=28") { data, error ->
            Handler(Looper.getMainLooper()).post {
                if (error != null) {
                    reply(error)
                    return@post
                }
                val headers = data?.optJSONArray("column_headers")
                val rows = data?.optJSONArray("rows")
                if (headers == null || rows == null || rows.length() == 0) {
                    reply("Pichhle 28 din ka YouTube analytics data abhi available nahi hai.")
                    return@post
                }
                val names = (0 until headers.length()).map { headers.optJSONObject(it)?.optString("name").orEmpty() }
                fun total(metric: String): Long {
                    val index = names.indexOf(metric)
                    if (index < 0) return 0
                    var value = 0L
                    for (i in 0 until rows.length()) {
                        val row = rows.optJSONArray(i) ?: continue
                        value += row.optDouble(index, 0.0).toLong()
                    }
                    return value
                }
                reply("Last 28 days: " + total("views") + " views, " +
                    total("estimatedMinutesWatched") + " watch minutes, " +
                    total("subscribersGained") + " subscribers gained.")
            }
        }
    }

    /** Automatically finds the newest Gallery video and asks for confirmation before private upload. */
    fun uploadLatest(activity: Activity) {
        if (!FridayAiSession.isReady()) {
            showMessage(activity, "Pehle FRIDAY app mein AI Brain login karo. Uske baad YouTube upload kar sakte ho.")
            return
        }
        val hasFullAccess = ContextCompat.checkSelfPermission(
            activity, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasSelectedAccess = Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasFullAccess && !hasSelectedAccess) {
            val permissions = if (Build.VERSION.SDK_INT >= 34) {
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            } else if (Build.VERSION.SDK_INT >= 33) {
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            } else {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            activity.requestPermissions(permissions, VIDEO_PERMISSION_REQUEST)
            return
        }

        var videoUri: Uri? = null
        var fileName = "latest_video.mp4"
        var mimeType = "video/mp4"
        try {
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.MIME_TYPE
            )
            val sort = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            val cursor = activity.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection, null, null, sort
            )
            if (cursor == null) {
                showMessage(activity, "Gallery videos read nahi ho paaye.")
                return
            }
            cursor.use {
                if (!it.moveToFirst()) {
                    showMessage(activity, "Gallery mein koi video nahi mila.")
                    return
                }
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                fileName = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME))
                    ?: "latest_video.mp4"
                mimeType = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE))
                    ?: "video/mp4"
                videoUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
            }
        } catch (e: Exception) {
            showMessage(activity, "Latest video find nahi hua: " + (e.message ?: "Gallery error"))
            return
        }
        val chosenUri = videoUri ?: run {
            showMessage(activity, "Latest Gallery video ka path nahi mila.")
            return
        }

        Toast.makeText(activity, "Latest video mil gaya. FRIDAY metadata draft bana raha hai.", Toast.LENGTH_LONG).show()
        val cleanName = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
            .ifBlank { "Trader Story" }
        val draftPrefs = activity.getSharedPreferences("friday_youtube_drafts", Context.MODE_PRIVATE)
        val draftKey = "draft_$fileName"
        val savedVideoPackage = draftPrefs.getString(draftKey, null)
        if (!savedVideoPackage.isNullOrBlank()) {
            // Reuse the exact SEO package generated with this Gallery video.
            val metadata = parseMetadata(savedVideoPackage, cleanName)
            showUploadPreview(activity, chosenUri, fileName, mimeType, metadata, draftKey, "Video Generator SEO draft")
        } else {
            // For videos not made by FRIDAY, draft metadata from the available filename only.
            val prompt = """
                Create YouTube metadata for the India-focused Hindi/Hinglish trader-stories channel.
                The only content clue available is this video filename: "$cleanName".
                Do not invent facts, trader names, returns, dates, claims, or video events not present in the filename.
                Return ONLY valid JSON with keys: title, description, tags (array), category_id.
                Keep title under 100 chars. Category id must be "27" (Education).
                Description must include: educational/informational only, not investment advice or buy/sell recommendation, trading involves risk of loss.
                Use relevant, restrained tags. Do not add clickbait or guaranteed-profit claims.
            """.trimIndent()
            FridayAiSession.ask(prompt) { answer ->
                val metadata = parseMetadata(answer, cleanName)
                showUploadPreview(activity, chosenUri, fileName, mimeType, metadata, null, "Filename-based draft; review carefully")
            }
        }
    }

    private fun showUploadPreview(
        activity: Activity,
        chosenUri: Uri,
        fileName: String,
        mimeType: String,
        metadata: JSONObject,
        draftKey: String?,
        sourceLabel: String
    ) {
        Handler(Looper.getMainLooper()).post {
            if (activity.isFinishing) return@post
            val preview = "File: $fileName\n\nSource: $sourceLabel\n\n" +
                "Title: ${metadata.optString("title")}\n\n" +
                "Description: ${metadata.optString("description").take(900)}\n\n" +
                "Tags: ${metadata.optJSONArray("tags")?.let { tags ->
                    (0 until tags.length()).joinToString(", ") { tags.optString(it) }
                } ?: "none"}\n\n" +
                "Visibility: PRIVATE\n\nFRIDAY will upload only after you confirm."
            AlertDialog.Builder(activity)
                .setTitle("Confirm YouTube upload")
                .setMessage(preview)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Upload Private") { _, _ ->
                    val progress = AlertDialog.Builder(activity)
                        .setTitle("FRIDAY • Uploading")
                        .setMessage("Video YouTube par Private mode mein upload ho raha hai. App ko open rakho.")
                        .setCancelable(false)
                        .create()
                    progress.show()
                    FridayAiSession.uploadVideo(activity, chosenUri, fileName, mimeType, metadata) { result, error ->
                        Handler(Looper.getMainLooper()).post {
                            if (!activity.isFinishing) progress.dismiss()
                            if (activity.isFinishing) return@post
                            if (error != null) {
                                showMessage(activity, error)
                            } else {
                                if (draftKey != null) {
                                    activity.getSharedPreferences("friday_youtube_drafts", Context.MODE_PRIVATE)
                                        .edit().remove(draftKey).apply()
                                }
                                val link = result?.optString("url").orEmpty()
                                showMessage(activity, "Upload complete. Video abhi PRIVATE hai.\n$link")
                            }
                        }
                    }
                }
                .show()
        }
    }

    private fun parseMetadata(raw: String, fileStem: String): JSONObject {
        val fallback = JSONObject()
            .put("title", ("Trader Story: " + fileStem).take(100))
            .put("description", "Trader story and market learning. This content is for educational and informational purposes only. It is not investment advice or a buy/sell recommendation. Trading involves risk of loss.")
            .put("tags", JSONArray(listOf("trader stories", "trading education", "trading psychology", "market stories", "Hindi finance")))
            .put("category_id", "27")
            .put("language", "hi")
            .put("privacy_status", "private")
        return try {
            val first = raw.indexOf('{')
            val last = raw.lastIndexOf('}')
            if (first < 0 || last <= first) return fallback
            val parsed = JSONObject(raw.substring(first, last + 1))
            val title = parsed.optString("title").trim()
            if (title.isBlank()) return fallback
            val result = JSONObject(fallback.toString())
            result.put("title", title.take(100))
            result.put("description", parsed.optString("description", fallback.getString("description")).take(5000))
            val tags = parsed.optJSONArray("tags")
            if (tags != null) result.put("tags", tags)
            val hashtags = parsed.optJSONArray("hashtags")
            if (hashtags != null && hashtags.length() > 0) {
                val hashtagLine = (0 until hashtags.length())
                    .map { hashtags.optString(it).trim() }
                    .filter { it.startsWith("#") }
                    .distinct()
                    .joinToString(" ")
                if (hashtagLine.isNotBlank() && !result.getString("description").contains(hashtagLine)) {
                    result.put("description", (result.getString("description") + "\n\n" + hashtagLine).take(5000))
                }
            }
            // The controller's default channel plan is trader-stories education.
            result.put("category_id", "27")
            result.put("language", "hi")
            result.put("privacy_status", "private")
            result
        } catch (_: Exception) {
            fallback
        }
    }

    private fun showMessage(activity: Activity, message: String) {
        if (activity.isFinishing) return
        AlertDialog.Builder(activity).setTitle("FRIDAY • YouTube").setMessage(message)
            .setPositiveButton("OK", null).show()
    }
}
