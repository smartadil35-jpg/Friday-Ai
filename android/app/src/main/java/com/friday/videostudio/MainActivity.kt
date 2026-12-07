package com.friday.videostudio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private val permissions = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { status.text = if (hasPermission()) "Gallery access ready. Say: Friday latest video edit karo." else "Gallery permission required." }
    private val speechRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val phrase = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        if (phrase.contains("video") || phrase.contains("latest") || phrase.contains("nayi") || phrase.contains("gallery")) findLatestVideo() else status.text = "Command samajh nahi aaya. Bolo: latest video edit karo."
    }
    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        status.text = "Gallery video selected: " + uri.lastPathSegment
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 36, 28, 36) }
        status = TextView(this).apply { text = "FRIDAY VIDEO STUDIO"; textSize = 20f }
        layout.addView(status)
        layout.addView(Button(this).apply { text = "Allow Gallery access"; setOnClickListener { permissionRequest.launch(permissions) } })
        layout.addView(Button(this).apply { text = "Speak to FRIDAY"; setOnClickListener { listen() } })
        layout.addView(Button(this).apply { text = "Find latest video"; setOnClickListener { findLatestVideo() } })
        layout.addView(Button(this).apply { text = "Choose video"; setOnClickListener { chooseVideo() } })
        setContentView(layout)
    }

    private fun hasPermission() = permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Speech recognition unavailable."; return }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Bolo: Friday latest video edit karo")
        }
        speechRequest.launch(intent)
    }
    private fun findLatestVideo() {
        if (!hasPermission()) { permissionRequest.launch(permissions); return }
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE)
        val item = contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
            if (!c.moveToFirst()) null else Triple(c.getLong(0), c.getString(1), c.getLong(2))
        }
        if (item == null) { status.text = "Gallery mein video nahi mili."; return }
        status.text = "Latest video: " + item.second + "\nSize: " + (item.third / 1048576) + " MB\nEditing aur YouTube upload module abhi pending hai."
    }
    private fun chooseVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "video/*"; addCategory(Intent.CATEGORY_OPENABLE); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) }
        picker.launch(intent)
    }
}
