package com.friday.videostudio

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private var selectedUri: android.net.Uri? = null
    private var transformer: Transformer? = null
    private val permissions = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        status.text = if (hasPermission()) "Gallery access ready. Bolo: Friday latest video edit karo." else "Gallery permission required."
    }
    private val speechRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val phrase = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        when {
            phrase.contains("latest") || phrase.contains("nayi") || phrase.contains("gallery") -> findLatestVideo()
            phrase.contains("export") || phrase.contains("edit") || phrase.contains("save") -> exportSelectedVideo()
            else -> status.text = "Bolo: latest video dhoondo, phir video export karo."
        }
    }
    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        selectedUri = uri
        status.text = "Video selected. Ab Export video dabao."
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
        layout.addView(Button(this).apply { text = "Export selected video to Gallery"; setOnClickListener { exportSelectedVideo() } })
        setContentView(layout)
    }

    private fun hasPermission() = permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Speech recognition unavailable."; return }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Bolo: latest video dhoondo ya export karo")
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
        selectedUri = android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, item.first)
        status.text = "Latest video selected: " + item.second + "\nSize: " + (item.third / 1048576) + " MB\nExport button dabao ya bolo: Friday export karo."
    }
    private fun chooseVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "video/*"; addCategory(Intent.CATEGORY_OPENABLE); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) }
        picker.launch(intent)
    }
    private fun exportSelectedVideo() {
        val uri = selectedUri
        if (uri == null) { status.text = "Pehle Gallery se video select karo."; return }
        val workDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
        val tempFile = File(workDir, "friday_export_${System.currentTimeMillis()}.mp4")
        status.text = "Video export ho raha hai. App band mat karo."
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "FRIDAY_${System.currentTimeMillis()}.mp4")
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FRIDAY")
                    }
                    val outputUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Gallery output could not be created")
                    contentResolver.openOutputStream(outputUri)?.use { out -> FileInputStream(tempFile).use { input -> input.copyTo(out) } }
                        ?: throw IllegalStateException("Gallery output stream unavailable")
                    tempFile.delete()
                    status.text = "Export complete! FRIDAY folder mein saved. YouTube upload abhi connect karna baaki hai."
                } catch (e: Exception) {
                    status.text = "Export ready, but Gallery save failed: ${e.message}"
                }
            }
            override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                status.text = "Export failed: ${exportException.message}"
                tempFile.delete()
            }
        }
        transformer = Transformer.Builder(this).addListener(listener).build()
        try {
            transformer?.start(EditedMediaItem.Builder(MediaItem.fromUri(uri)).build(), tempFile.absolutePath)
        } catch (e: Exception) {
            status.text = "Export start failed: ${e.message}"
            tempFile.delete()
        }
    }
}
