package com.friday.videostudio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject

/** Small UI/voice adapter over the authenticated FRIDAY YouTube backend. */
object FridayYoutubeController {
    fun show(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("FRIDAY • YouTube Controller")
            .setItems(arrayOf("Connect YouTube channel", "Check channel connection", "Channel analytics (28 days)")) { _, choice ->
                when (choice) {
                    0 -> connect(activity) { message -> showMessage(activity, message) }
                    1 -> checkChannel(activity) { message -> showMessage(activity, message) }
                    2 -> analytics(activity) { message -> showMessage(activity, message) }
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
                    // Give a helpful connection hint without exposing secrets.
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

    private fun showMessage(activity: Activity, message: String) {
        if (activity.isFinishing) return
        AlertDialog.Builder(activity).setTitle("FRIDAY • YouTube").setMessage(message)
            .setPositiveButton("OK", null).show()
    }
}
