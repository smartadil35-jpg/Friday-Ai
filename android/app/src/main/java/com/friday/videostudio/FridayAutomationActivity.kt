package com.friday.videostudio

import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** Owner settings for the 3 PM–7 PM daily FRIDAY production and review pipeline. */
class FridayAutomationActivity : AppCompatActivity() {
    private lateinit var pipeline: Switch
    private lateinit var upload: Switch
    private lateinit var selfImprove: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FridayAiSession.initialize(applicationContext)
        val prefs = getSharedPreferences(FridayAutomationScheduler.PREFS, MODE_PRIVATE)
        window.statusBarColor = Color.rgb(9, 3, 15)
        window.navigationBarColor = Color.rgb(9, 3, 15)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 28)
            setBackgroundColor(Color.rgb(7, 3, 12))
        }
        root.addView(TextView(this).apply {
            text = "FRIDAY  /  DAILY AUTOMATION"
            textSize = 22f
            letterSpacing = 0.08f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Asia/Kolkata (IST) • best-effort Android background schedule"
            textSize = 12f
            setTextColor(Color.rgb(255, 110, 225))
            setPadding(0, 6, 0, 18)
        })
        root.addView(TextView(this).apply {
            text = "3:00 PM  • Live research + Hindi/Hinglish script\n" +
                "4:00 PM  • 10-second vertical AI clip generation\n" +
                "5:30 PM  • Script, SEO and production-brief quality check\n" +
                "6:00 PM  • Optional automatic YouTube PRIVATE upload\n" +
                "7:00 PM  • Daily self-review and improvement suggestions"
            textSize = 14f
            setTextColor(Color.rgb(240, 225, 242))
            setLineSpacing(8f, 1f)
            setPadding(16, 18, 16, 18)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(24, 8, 28))
                cornerRadius = 20f
                setStroke(1, Color.rgb(255, 55, 210))
            }
        })
        pipeline = Switch(this).apply {
            text = "Enable daily content production"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("pipeline_enabled", false)
            textSize = 15f
        }
        upload = Switch(this).apply {
            text = "Auto-upload latest FRIDAY video as PRIVATE at 6 PM"
            setTextColor(Color.WHITE)
            textSize = 14f
            isChecked = prefs.getBoolean("auto_private_upload", false)
        }
        selfImprove = Switch(this).apply {
            text = "Daily self-improvement review at 7 PM"
            setTextColor(Color.WHITE)
            textSize = 14f
            isChecked = prefs.getBoolean("self_improve_enabled", true)
        }
        root.addView(pipeline, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18 })
        root.addView(upload, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        root.addView(selfImprove, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        root.addView(action("CONNECT YOUTUBE CHANNEL") {
            if (!FridayAiSession.isReady()) {
                Toast.makeText(this, "Pehle AI Brain mein owner login karo.", Toast.LENGTH_LONG).show()
                FridayBrain.show(this)
            } else {
                FridayYoutubeController.connect(this) { message ->
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 20 })
        root.addView(action("SAVE & SCHEDULE DAILY WORK") { saveSchedule() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 })
        root.addView(action("RUN / VIEW STATUS") { showStatus() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 })
        root.addView(TextView(this).apply {
            text = "Important: video creation requires a configured provider and remaining credits. Live research needs the backend research key. YouTube upload needs a connected channel and Gallery permission. Android battery/network policies may delay exact run times. Public uploads are never automatic; FRIDAY only sends PRIVATE uploads after you enable this switch."
            textSize = 12f
            setTextColor(Color.rgb(190, 170, 195))
            setPadding(0, 18, 0, 0)
        })
        setContentView(android.widget.ScrollView(this).apply { addView(root) })
    }

    private fun action(label: String, callback: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable().apply {
            colors = intArrayOf(Color.rgb(118, 12, 105), Color.rgb(38, 7, 44))
            cornerRadius = 16f
            setStroke(1, Color.rgb(255, 55, 210))
        }
        setOnClickListener { callback() }
    }

    private fun saveSchedule() {
        if (pipeline.isChecked && !FridayAiSession.isReady()) {
            AlertDialog.Builder(this).setTitle("FRIDAY login required")
                .setMessage("Daily workflow ko chalane ke liye pehle AI Brain mein sign in karo.")
                .setPositiveButton("Open AI Brain") { _, _ -> FridayBrain.show(this) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        if (upload.isChecked && !pipeline.isChecked) {
            Toast.makeText(this, "Auto-upload ke liye daily content production bhi ON karo.", Toast.LENGTH_LONG).show()
            pipeline.isChecked = true
        }
        val doUpload = upload.isChecked
        if (doUpload) {
            val galleryPermission = if (android.os.Build.VERSION.SDK_INT >= 33)
                android.Manifest.permission.READ_MEDIA_VIDEO
            else android.Manifest.permission.READ_EXTERNAL_STORAGE
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, galleryPermission) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(galleryPermission), 4701)
                Toast.makeText(this, "Gallery video access allow karo, phir Save & Schedule dobara dabao.", Toast.LENGTH_LONG).show()
                return
            }
        }
        val prefs = getSharedPreferences(FridayAutomationScheduler.PREFS, MODE_PRIVATE)
        if (doUpload && !prefs.getBoolean("upload_approved_once", false)) {
            AlertDialog.Builder(this)
                .setTitle("Confirm recurring PRIVATE uploads")
                .setMessage("FRIDAY roz 6 PM par Movies/FRIDAY folder ka latest FRIDAY-generated video tumhare connected YouTube channel par PRIVATE mode mein upload karega. Public nahi karega. Confirm?")
                .setNegativeButton("Cancel") { _, _ -> upload.isChecked = false }
                .setPositiveButton("I approve PRIVATE auto-upload") { _, _ -> persistSchedule(true) }
                .show()
        } else persistSchedule(doUpload)
    }

    private fun persistSchedule(approvedUpload: Boolean) {
        getSharedPreferences(FridayAutomationScheduler.PREFS, MODE_PRIVATE).edit()
            .putBoolean("pipeline_enabled", pipeline.isChecked)
            .putBoolean("auto_private_upload", approvedUpload && upload.isChecked)
            .putBoolean("upload_approved_once", approvedUpload || upload.isChecked)
            .putBoolean("self_improve_enabled", selfImprove.isChecked)
            .apply()
        FridayAutomationScheduler.scheduleAll(this)
        Toast.makeText(this, "FRIDAY daily schedule saved. WorkManager may delay runs under battery restrictions.", Toast.LENGTH_LONG).show()
    }

    private fun showStatus() {
        val prefs = getSharedPreferences(FridayAutomationScheduler.PREFS, MODE_PRIVATE)
        val keys = listOf("research", "create", "quality", "upload", "self_review")
        val summary = keys.joinToString("\n\n") { phase ->
            val message = prefs.getString("status_$phase", "No run recorded yet.")
            val whenMs = prefs.getLong("status_at_$phase", 0L)
            val stamp = if (whenMs > 0) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(whenMs)) else "—"
            "${phase.replace('_', ' ').uppercase()}  •  $stamp\n$message"
        }
        AlertDialog.Builder(this).setTitle("FRIDAY automation status")
            .setMessage(summary).setPositiveButton("Close", null).show()
    }
}
