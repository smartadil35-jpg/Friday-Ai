package com.friday.videostudio

import android.content.ContentValues
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import android.widget.AdapterView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
    private lateinit var trimStart: EditText
    private lateinit var trimEnd: EditText
    private lateinit var languageSpinner: Spinner
    private val languageLabels = listOf("Hinglish", "Hindi", "Urdu", "English")
    private val languageLocales = listOf("hi-IN", "hi-IN", "ur-PK", "en-IN")
    private val voicePrefs by lazy { getSharedPreferences("friday_voice", MODE_PRIVATE) }

    private val speechRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val phrase = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        when {
            listOf("youtube", "यूट्यूब", "یوٹیوب").any { phrase.contains(it) } -> openApp("com.google.android.youtube")
            listOf("camera", "कैमरा", "کیمرا").any { phrase.contains(it) } -> openCamera()
            listOf("settings", "setting", "सेटिंग", "ترتیبات").any { phrase.contains(it) } -> startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            listOf("latest", "newest", "nayi", "naya", "latest video", "gallery", "गैलरी", "वीडियो ढूंढो", "تازہ", "گیلری").any { phrase.contains(it) } -> chooseVideo()
            listOf("export", "edit", "save", "nikalo", "banao", "محفوظ", "ایکسپورٹ", "ایڈٹ", "برآمد", "निर्यात", "एडिट", "सेव").any { phrase.contains(it) } -> exportSelectedVideo()
            else -> status.text = "Command samajh nahi aayi. Try YouTube, camera, settings, latest video, export."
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
        layout.addView(HologramView(this), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 270))
        trimStart = EditText(this).apply { hint = "Trim start (seconds), e.g. 0"; setText("0"); inputType = 2 }
        trimEnd = EditText(this).apply { hint = "Trim end (seconds), blank = full video"; inputType = 2 }
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languageLabels)
            setSelection(voicePrefs.getInt("language_index", 0).coerceIn(languageLabels.indices))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                    voicePrefs.edit().putInt("language_index", position).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        layout.addView(TextView(this).apply { text = "Voice language (Hinglish / Hindi / Urdu / English)" })
        layout.addView(languageSpinner)
        layout.addView(trimStart)
        layout.addView(trimEnd)
        layout.addView(Button(this).apply { text = "Set / Change owner passphrase"; setOnClickListener { showOwnerPassphraseDialog() } })
        layout.addView(Button(this).apply { text = "Start FRIDAY background listening"; setOnClickListener { startFridayListening() } })
        layout.addView(Button(this).apply { text = "Stop FRIDAY listening"; setOnClickListener {
            stopService(Intent(this@MainActivity, WakeWordService::class.java))
            status.text = "FRIDAY listening stopped."
        } })
        layout.addView(Button(this).apply { text = "Speak to FRIDAY"; setOnClickListener { listen() } })
        layout.addView(Button(this).apply { text = "Open YouTube"; setOnClickListener { openApp("com.google.android.youtube") } })
        layout.addView(Button(this).apply { text = "Open Camera"; setOnClickListener { openCamera() } })
        layout.addView(Button(this).apply { text = "Open Phone Settings"; setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } })
        layout.addView(Button(this).apply { text = "Choose video from Gallery"; setOnClickListener { chooseVideo() } })
        layout.addView(Button(this).apply { text = "Choose video"; setOnClickListener { chooseVideo() } })
        layout.addView(Button(this).apply { text = "Export selected video to Gallery"; setOnClickListener { exportSelectedVideo() } })
        setContentView(layout)
    }

    private fun startFridayListening() {
        if (voicePrefs.getString("owner_hash", null).isNullOrBlank()) {
            Toast.makeText(this, "Pehle owner passphrase set karo.", Toast.LENGTH_LONG).show()
            showOwnerPassphraseDialog()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ContextCompat.startForegroundService(this, Intent(this, WakeWordService::class.java))
            status.text = "Protection active: Friday, private passphrase, then command."
        } else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4101)
    }

    private fun showOwnerPassphraseDialog() {
        val field = EditText(this).apply { hint = "Private phrase (minimum 8 characters)"; inputType = 0x00000081 }
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY owner passphrase")
            .setMessage("Secret phrase set karo. Ye phrase-lock hai, asli voice biometric nahi; koi phrase sun kar copy kar sakta hai.")
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val secret = field.text.toString().trim()
                if (secret.length < 8) {
                    Toast.makeText(this, "At least 8 characters chahiye.", Toast.LENGTH_LONG).show()
                } else {
                    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                    val spec = PBEKeySpec(secret.toCharArray(), salt, 120000, 256)
                    val hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                    voicePrefs.edit()
                        .putString("owner_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                        .putString("owner_hash", Base64.encodeToString(hash, Base64.NO_WRAP))
                        .apply()
                    spec.clearPassword()
                    Toast.makeText(this, "Passphrase saved locally.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun openApp(packageName: String) {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch == null) status.text = "App installed nahi hai."
        else startActivity(launch)
    }

    private fun openCamera() {
        runCatching { startActivity(Intent("android.media.action.IMAGE_CAPTURE")) }
            .onFailure { status.text = "Camera app open nahi ho paya." }
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Speech recognition unavailable."; return }
        val selectedIndex = languageSpinner.selectedItemPosition.coerceIn(languageLocales.indices)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageLocales[selectedIndex])
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak in " + languageLabels[selectedIndex] + ": open YouTube, find latest video, or export")
        }
        speechRequest.launch(intent)
    }

    private fun chooseVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "video/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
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
                        if (Build.VERSION.SDK_INT >= 29) {
                            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FRIDAY")
                            put(MediaStore.Video.Media.IS_PENDING, 1)
                        }
                    }
                    val outputUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Gallery output could not be created")
                    try {
                        contentResolver.openOutputStream(outputUri)?.use { out -> FileInputStream(tempFile).use { input -> input.copyTo(out) } }
                            ?: throw IllegalStateException("Gallery output stream unavailable")
                        if (Build.VERSION.SDK_INT >= 29) {
                            val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                            contentResolver.update(outputUri, ready, null, null)
                        }
                        tempFile.delete()
                        status.text = "Export complete! Movies/FRIDAY folder mein saved. YouTube upload setup abhi baaki hai."
                    } catch (saveError: Exception) {
                        contentResolver.delete(outputUri, null, null)
                        throw saveError
                    }
                } catch (e: Exception) {
                    tempFile.delete()
                    status.text = "Gallery save failed: ${e.message}"
                }
            }
            override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                status.text = "Export failed: ${exportException.message}"
                tempFile.delete()
            }
        }
        transformer = Transformer.Builder(this).addListener(listener).build()
        try {
            val startMs = (trimStart.text.toString().toLongOrNull() ?: 0L).coerceAtLeast(0L) * 1000L
            val endSeconds = trimEnd.text.toString().toLongOrNull()
            val mediaBuilder = MediaItem.Builder().setUri(uri)
            if (endSeconds != null && endSeconds > 0L) {
                val endMs = endSeconds * 1000L
                require(endMs > startMs) { "Trim end, trim start se bada hona chahiye." }
                mediaBuilder.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs)
                        .build()
                )
            } else if (startMs > 0L) {
                mediaBuilder.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .build()
                )
            }
            transformer?.start(EditedMediaItem.Builder(mediaBuilder.build()).build(), tempFile.absolutePath)
        } catch (e: Exception) {
            status.text = "Export start failed: ${e.message}"
            tempFile.delete()
        }
    }
}