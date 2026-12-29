package com.friday.videostudio

import android.content.ContentValues
import android.content.ContentUris
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Button
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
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
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import org.vosk.android.RecognitionListener as VoskRecognitionListener

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private var brainButton: Button? = null
    private var selectedUri: android.net.Uri? = null
    private var transformer: Transformer? = null
    private var responseTts: TextToSpeech? = null
    private var responseTtsReady = false
    private var pendingSpeech: String? = null
    private var activeSpeechText: String = ""
    private lateinit var fridayAvatar: FridayAvatarView
    private var avatarHome: FrameLayout? = null
    private var menuScroll: android.widget.ScrollView? = null
    private val avatarStateHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val avatarStatePoller = object : Runnable {
        override fun run() {
            if (::fridayAvatar.isInitialized) {
                val speaking = voicePrefs.getBoolean("avatar_speaking", false)
                val openness = voicePrefs.getFloat("avatar_mouth_open", 0f)
                val mode = voicePrefs.getString("avatar_mode", "idle") ?: "idle"
                fridayAvatar.setActivityState(if (speaking) "speaking" else mode)
                fridayAvatar.setSpeechState(speaking, openness)
                val activity = when {
                    speaking -> "speaking"
                    voicePrefs.getBoolean("avatar_thinking", false) -> "thinking"
                    voicePrefs.getBoolean("avatar_listening", false) -> "listening"
                    voicePrefs.getBoolean("avatar_success", false) -> "success"
                    else -> "idle"
                }
                fridayAvatar.setActivityState(activity)
            }
            avatarStateHandler.postDelayed(this, 70L)
        }
    }
    private lateinit var trimStart: EditText
    private lateinit var trimEnd: EditText
    private lateinit var languageSpinner: Spinner
    private lateinit var muteOriginalAudio: android.widget.Switch
    private lateinit var outputQuality: Spinner
    private lateinit var outputAspect: Spinner
    private val languageLabels = listOf("Hinglish", "Hindi", "Urdu", "English")
    private val languageLocales = listOf("hi-IN", "hi-IN", "ur-PK", "en-IN")
    private val voicePrefs by lazy { getSharedPreferences("friday_voice", MODE_PRIVATE) }

    private var manualVoskService: SpeechService? = null
    private var manualVoskRecognizer: Recognizer? = null

    private fun handleManualVoicePhrase(rawPhrase: String) {
        val phrase = rawPhrase.lowercase(Locale.ROOT).trim()
        when {
            listOf("chatgpt", "chat gpt", "chat gee pee tee", "चैटजीपीटी", "चैट जीपीटी").any { phrase.contains(it) } -> openApp("com.openai.chatgpt")
            listOf("youtube", "यूट्यूब", "یوٹیوب").any { phrase.contains(it) } -> openApp("com.google.android.youtube")
            listOf("camera", "कैमरा", "کیمرا").any { phrase.contains(it) } -> openCamera()
            listOf("settings", "setting", "सेटिंग", "ترتیبات").any { phrase.contains(it) } -> startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            listOf("latest", "newest", "nayi", "naya", "latest video", "gallery", "गैलरी", "वीडियो ढूंढो", "تازہ", "گیلری").any { phrase.contains(it) } -> loadLatestVideo()
            listOf("export", "edit", "save", "nikalo", "banao", "محفوظ", "ایکسپورٹ", "ایڈٹ", "برآمد", "निर्यात", "एडिट", "सेव").any { phrase.contains(it) } -> exportSelectedVideo()
            else -> {
                if (phrase.isBlank()) {
                    status.text = "Awaaz clear nahi mili. Dobara bolkar dekho."
                    setAvatarMode("idle")
                } else if (FridayAiSession.isReady()) {
                    setAvatarMode("thinking")
                    status.text = "FRIDAY AI soch rahi hai…"
                    FridayAiSession.ask(phrase) { answer ->
                        runOnUiThread {
                            status.text = answer
                            setAvatarMode("success")
                            speakReply(answer)
                        }
                    }
                } else {
                    status.text = "Ye normal sawal hai. Pehle Ask FRIDAY AI Brain mein sign in karo, phir Speak to FRIDAY use karo."
                }
            }
        }
    }
    private val mediaPermissionsRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) selectLatestVideoFromGallery()
        else status.text = "Video access allow nahi hua. Choose video from Gallery se manually select kar sakte ho."
    }

    private val contactCallPermissionsRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val contactsGranted = grants[Manifest.permission.READ_CONTACTS] == true
        val callGranted = grants[Manifest.permission.CALL_PHONE] == true
        status.text = when {
            contactsGranted && callGranted -> "Saved-contact lookup and confirmed direct calling are enabled."
            contactsGranted -> "Contacts enabled. FRIDAY will open the dialer; you must tap Call because phone permission was not granted."
            else -> "Contacts permission denied. Saved-contact voice commands will stay unavailable until you allow it."
        }
    }

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        selectedUri = uri
        val durationText = runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(this, uri)
            val millis = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            retriever.release()
            if (millis > 0) " • ${millis / 1000}s" else ""
        }.getOrDefault("")
        status.text = "Video selected$durationText. Preview ya export kar sakte ho."
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setAvatarMode(mode: String) {
        voicePrefs.edit().putString("avatar_mode", mode).apply()
        if (::fridayAvatar.isInitialized) fridayAvatar.setActivityState(mode)
    }

    private fun updateAvatarSpeechState(speaking: Boolean, openness: Float) {
        voicePrefs.edit()
            .putBoolean("avatar_speaking", speaking)
            .putFloat("avatar_mouth_open", openness.coerceIn(0f, 1f))
            .apply()
    }

    private fun mouthOpennessForCharacter(character: Char?): Float {
        if (character == null) return 0.28f
        return when (character.lowercaseChar()) {
            'a', 'e', 'i', 'o', 'u', 'आ', 'इ', 'ई', 'उ', 'ऊ', 'ए', 'ऐ', 'ओ', 'औ' -> 0.92f
            ' ', '.', ',', '!', '?', '।', '،' -> 0.12f
            else -> 0.42f
        }
    }

    private fun configureAvatarLipSync(tts: TextToSpeech) {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                updateAvatarSpeechState(true, 0.38f)
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                updateAvatarSpeechState(true, mouthOpennessForCharacter(activeSpeechText.getOrNull(start)))
            }

            override fun onDone(utteranceId: String?) {
                updateAvatarSpeechState(false, 0f)
            }

            override fun onError(utteranceId: String?) {
                updateAvatarSpeechState(false, 0f)
            }
        })
    }

    private fun speakWithAvatar(text: String) {
        val tts = responseTts ?: return
        setAvatarMode("speaking")
        activeSpeechText = text
        updateAvatarSpeechState(true, 0.38f)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "friday_tap_reply_${System.currentTimeMillis()}")
    }

    private fun speakReply(text: String) {
        if (text.isBlank()) return
        if (responseTtsReady) {
            speakWithAvatar(text)
            return
        }
        pendingSpeech = text
        if (responseTts != null) return
        responseTts = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val index = voicePrefs.getInt("language_index", 0)
                val tag = when (index) {
                    1 -> "hi-IN"
                    2 -> "ur-PK"
                    3 -> "en-IN"
                    else -> "hi-IN"
                }
                val tts = responseTts
                if (tts != null) {
                    tts.language = Locale.forLanguageTag(tag)
                    val femaleVoice = tts.voices.orEmpty().firstOrNull { voice ->
                        voice.locale.language == Locale.forLanguageTag(tag).language &&
                            Regex("female|woman|feminine|zira|heera|kalpana|priya", RegexOption.IGNORE_CASE)
                                .containsMatchIn(voice.name)
                    }
                    if (femaleVoice != null) tts.voice = femaleVoice
                    tts.setPitch(1.12f)
                    tts.setSpeechRate(0.92f)
                    configureAvatarLipSync(tts)
                    responseTtsReady = true
                    pendingSpeech?.let { speakWithAvatar(it) }
                    pendingSpeech = null
                }
            } else {
                FridaySystemMonitor.recordError("Tap-to-talk speech output", "Android TTS initialization failed.")
            }
        }
    }

    private fun fridayLogo(size: Int = 48): TextView = TextView(this).apply {
        text = "F"
        textSize = 29f
        gravity = Gravity.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        setTextColor(Color.rgb(110, 238, 255))
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(Color.rgb(5, 28, 48))
            setStroke(dp(1), Color.rgb(0, 205, 235))
        }
        elevation = dp(8).toFloat()
        contentDescription = "FRIDAY AI logo"
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private fun panel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = android.graphics.drawable.GradientDrawable().apply {
            orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
            colors = intArrayOf(Color.rgb(7, 22, 39), Color.rgb(10, 38, 55), Color.rgb(8, 18, 34))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.rgb(0, 190, 220))
        }
    }

    private fun sectionTitle(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTextColor(Color.rgb(75, 215, 235))
        letterSpacing = 0.12f
        setPadding(0, dp(4), 0, dp(10))
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable().apply {
            orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT
            colors = intArrayOf(Color.rgb(9, 65, 91), Color.rgb(7, 34, 58))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.rgb(0, 205, 230))
        }
        setPadding(dp(10), dp(8), dp(10), dp(8))
        setOnClickListener { onClick() }
    }


    private fun showPreviousCrashIfAvailable() {
        val crash = FridayCrashReporter.readAndClear(this)
        val trace = FridayCrashReporter.readAndClearTrace(this)
        val voicePrefs = getSharedPreferences("friday_voice", MODE_PRIVATE)
        val heard = voicePrefs.getString("last_voice_final", null)?.takeIf { it.isNotBlank() }
        val partial = voicePrefs.getString("last_voice_partial", null)?.takeIf { it.isNotBlank() }
        voicePrefs.edit()
            .remove("last_voice_final")
            .remove("last_voice_partial")
            .remove("last_voice_result_at")
            .apply()
        val report = listOfNotNull(
            crash?.let { "FATAL CRASH REPORT\n$it" },
            trace?.let { "VOICE SERVICE TRACE\n$it" },
            heard?.let { "LAST RECOGNIZED SPEECH\n$it" },
            partial?.let { "LATEST PARTIAL SPEECH\n$it" }
        ).joinToString("\n\n")
        if (report.isBlank()) return
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY diagnostics")
            .setMessage("FRIDAY ke pichhle session ki diagnostic details:\n\n$report")
            .setPositiveButton("Copy diagnostics") { _, _ ->
                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FRIDAY diagnostics", report))
                Toast.makeText(this, "Diagnostics copied. Chat mein paste kar dena.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FridaySessionStore.restore(this)
        window.statusBarColor = Color.rgb(5, 11, 22)
        window.navigationBarColor = Color.rgb(5, 11, 22)
        applyFridayImmersiveMode()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(2, 8, 19))
        }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            visibility = View.GONE
            setBackgroundColor(Color.rgb(2, 8, 19))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        brand.addView(TextView(this).apply {
            text = "F R I D A Y"
            textSize = 25f
            letterSpacing = 0.16f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        brand.addView(TextView(this).apply {
            text = "PERSONAL AI • COMMAND CENTRE"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(105, 171, 195))
        })
        top.addView(brand)
        top.addView(TextView(this).apply {
            text = "● CORE STANDBY"
            textSize = 11f
            setTextColor(Color.rgb(89, 235, 178))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(13, 48, 43)); cornerRadius = dp(30).toFloat()
                setStroke(dp(1), Color.rgb(42, 145, 115))
            }
        })
        top.addView(TextView(this).apply {
            text = "×"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = "Return to FRIDAY full-screen character"
            setOnClickListener { showAvatarHome() }
        }, LinearLayout.LayoutParams(dp(44), dp(48)))
        content.addView(top)
        content.addView(TextView(this).apply {
            text = "NEURAL INTERFACE  /  VOICE • DEVICE • CREATION"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(76, 203, 224))
            setPadding(0, dp(8), 0, dp(14))
        })

        val telemetry = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun telemetryCell(value: String, caption: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(5, 27, 43))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(0, 112, 145))
            }
            addView(TextView(this@MainActivity).apply {
                text = value
                textSize = 15f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(80, 230, 248))
            })
            addView(TextView(this@MainActivity).apply {
                text = caption
                textSize = 9f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(130, 175, 194))
            })
        }
        telemetry.addView(telemetryCell("04", "LANGUAGES"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        telemetry.addView(telemetryCell("VOICE", "INTERFACE"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        telemetry.addView(telemetryCell("LOCAL", "SECURITY"), LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(telemetry, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val statusCard = panel()
        statusCard.addView(sectionTitle("SYSTEM STATUS"))
        status = TextView(this).apply {
            text = "FRIDAY is standing by. Say Friday to wake the voice assistant after background listening is started."
            textSize = 13f
            setTextColor(Color.rgb(220, 235, 245))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        statusCard.addView(status)
        content.addView(statusCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val monitorCard = panel()
        monitorCard.addView(sectionTitle("AGENT NETWORK / SYSTEM DIAGNOSTICS"))
        monitorCard.addView(TextView(this).apply {
            text = "Connected specialist map, real backend health, provider configuration, warnings and recent app errors."
            textSize = 11f
            setTextColor(Color.rgb(151, 178, 201))
        })
        monitorCard.addView(actionButton("🧠  Open Agent Network & Error Monitor") {
            FridaySystemMonitor.show(this)
        })
        content.addView(monitorCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val voiceCard = panel()
        voiceCard.addView(sectionTitle("VOICE & SECURITY"))
        voiceCard.addView(TextView(this).apply {
            text = "Choose your language"
            textSize = 12f
            setTextColor(Color.rgb(170, 192, 210))
        })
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
        voiceCard.addView(languageSpinner)
        voiceCard.addView(actionButton("▶  Start background listening") { startFridayListening() })
        voiceCard.addView(actionButton("■  Stop listening") {
            stopService(Intent(this, WakeWordService::class.java))
            setAvatarMode("idle")
            status.text = "FRIDAY listening stopped."
        })
        voiceCard.addView(actionButton("◉  Speak to FRIDAY") { listen() })
        brainButton = actionButton(
            if (FridayAiSession.isReady()) "🤖  AI Brain • CONNECTED" else "🤖  Sign in to AI Brain"
        ) {
            FridayBrain.show(
                this,
                onSessionChanged = { connected: Boolean ->
                    brainButton?.text = if (connected) "🤖  AI Brain • CONNECTED" else "🤖  Sign in to AI Brain"
                }
            )
        }
        brainButton?.let { voiceCard.addView(it) }
        content.addView(voiceCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val phoneCard = panel()
        phoneCard.addView(sectionTitle("PHONE SHORTCUTS"))
        phoneCard.addView(actionButton("Open YouTube") { openApp("com.google.android.youtube") })
        phoneCard.addView(actionButton("Open Camera") { openCamera() })
        phoneCard.addView(actionButton("Open Phone Settings") { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) })
        phoneCard.addView(actionButton("Enable saved contacts & voice calling") {
            contactCallPermissionsRequest.launch(arrayOf(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE
            ))
        })
        phoneCard.addView(TextView(this).apply {
            text = "Contacts permission lets FRIDAY match saved names to numbers. Phone permission is used only after you verbally confirm a call."
            textSize = 11f
            setTextColor(Color.rgb(151, 178, 201))
        })
        phoneCard.addView(actionButton("Open ChatGPT") { openApp("com.openai.chatgpt") })
        phoneCard.addView(actionButton("Open WhatsApp") { openApp("com.whatsapp") })
        phoneCard.addView(actionButton("Open Instagram") { openApp("com.instagram.android") })
        phoneCard.addView(actionButton("Open Facebook") {
            val facebook = packageManager.getLaunchIntentForPackage("com.facebook.katana")
                ?: packageManager.getLaunchIntentForPackage("com.facebook.lite")
            if (facebook != null) startActivity(facebook)
            else Toast.makeText(this, "Facebook app installed nahi hai.", Toast.LENGTH_SHORT).show()
        })
        phoneCard.addView(actionButton("Grant camera permission for flashlight") {
            if (Build.VERSION.SDK_INT >= 23 && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.CAMERA), 4102)
            } else {
                Toast.makeText(this, "Camera permission already granted. Say: Friday, flashlight on.", Toast.LENGTH_LONG).show()
            }
        })
        phoneCard.addView(actionButton("Allow screen brightness control") {
            if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.System.canWrite(this)) {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    android.net.Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, "Brightness permission already allowed.", Toast.LENGTH_LONG).show()
            }
        })
        content.addView(phoneCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val studioCard = panel()
        studioCard.addView(sectionTitle("VIDEO STUDIO"))
        studioCard.addView(actionButton("Choose video from Gallery") { chooseVideo() })
        studioCard.addView(actionButton("Use latest video in Gallery") { loadLatestVideo() })
        trimStart = EditText(this).apply {
            hint = "Trim start (seconds), e.g. 0"
            setText("0")
            inputType = 2
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(125, 150, 170))
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(55, 145, 170))
        }
        trimEnd = EditText(this).apply {
            hint = "Trim end (seconds), blank = full video"
            inputType = 2
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(125, 150, 170))
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(55, 145, 170))
        }
        studioCard.addView(trimStart)
        studioCard.addView(trimEnd)
        muteOriginalAudio = android.widget.Switch(this).apply {
            text = "Mute original video audio"
            isChecked = false
            setTextColor(Color.rgb(220, 235, 245))
        }
        studioCard.addView(muteOriginalAudio)
        outputQuality = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Original resolution", "Export 720p", "Export 480p"))
        }
        outputAspect = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Keep original aspect ratio", "Shorts 9:16 (centre crop)", "YouTube 16:9 (centre crop)", "Square 1:1 (centre crop)"))
        }
        studioCard.addView(TextView(this).apply {
            text = "OUTPUT QUALITY"; setTextColor(Color.rgb(170, 192, 210)); textSize = 12f
        })
        studioCard.addView(outputQuality)
        studioCard.addView(TextView(this).apply {
            text = "OUTPUT FORMAT"; setTextColor(Color.rgb(170, 192, 210)); textSize = 12f
        })
        studioCard.addView(outputAspect)
        studioCard.addView(actionButton("Preview selected video") { previewSelectedVideo() })
        studioCard.addView(actionButton("✦  AI VIDEO GENERATOR • MULTI-MODEL") { FridayVideoGenerator.show(this) })
        studioCard.addView(actionButton("☁  GITHUB FREE CPU VIDEO RENDER") { FridayGitHubVideoRenderer.show(this) })
studioCard.addView(actionButton("🚀  CREATOR AUTOPILOT • FULL WORKFLOW") { FridayCreatorAutopilot.show(this) })
        studioCard.addView(actionButton("Export selected video to Gallery") { exportSelectedVideo() })
        content.addView(studioCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        content.addView(TextView(this).apply {
            text = "F R I D A Y   //   CORE LOADED • SETUP REQUIRED"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(87, 121, 146))
            setPadding(0, dp(8), 0, dp(12))
        })
        scroll.addView(content)

        avatarHome = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(2, 8, 19))
            fridayAvatar = FridayAvatarView(this@MainActivity)
            addView(fridayAvatar, FrameLayout.LayoutParams(-1, -1))

            val topBar = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(10))
            }
            topBar.addView(fridayLogo(46))
            val identity = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            identity.addView(TextView(this@MainActivity).apply {
                text = "FRIDAY"
                textSize = 20f
                letterSpacing = 0.16f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            identity.addView(TextView(this@MainActivity).apply {
                text = "PERSONAL AI  •  YOUR ASSISTANT"
                textSize = 9f
                letterSpacing = 0.08f
                setTextColor(Color.rgb(100, 190, 215))
            })
            topBar.addView(identity, LinearLayout.LayoutParams(0, -2, 1f))
            val menuButton = TextView(this@MainActivity).apply {
                text = "☰"
                textSize = 25f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                contentDescription = "Open FRIDAY dashboard"
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xD9112A40.toInt())
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), Color.rgb(0, 175, 210))
                }
                setOnClickListener { showMenu() }
            }
            topBar.addView(menuButton, LinearLayout.LayoutParams(dp(50), dp(48)))
            addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

            val bottomPanel = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(12), dp(18), dp(16))
                background = android.graphics.drawable.GradientDrawable().apply {
                    orientation = android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(0x00101D2C, 0xE6081728.toInt(), 0xF20A1C30.toInt())
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), Color.rgb(0, 105, 135))
                }
            }
            bottomPanel.addView(TextView(this@MainActivity).apply {
                text = "YOUR AI ASSISTANT IS READY"
                textSize = 10f
                letterSpacing = 0.15f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(90, 218, 240))
            })
            bottomPanel.addView(TextView(this@MainActivity).apply {
                text = "Talk naturally. Ask anything. Create something amazing."
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(205, 224, 238))
                setPadding(0, dp(5), 0, dp(12))
            })
            val actions = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val talk = actionButton("◉  TALK TO FRIDAY") { listen() }
            actions.addView(talk, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(8) })
            val dashboard = actionButton("⌘  DASHBOARD") { showMenu() }
            actions.addView(dashboard, LinearLayout.LayoutParams(0, dp(52), 1f))
            bottomPanel.addView(actions)
            addView(bottomPanel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(dp(14), 0, dp(14), dp(14))
            })
        }
        menuScroll = scroll
        root.addView(avatarHome, FrameLayout.LayoutParams(-1, -1))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        avatarStateHandler.post(avatarStatePoller)
        // Diagnostics are never shown automatically. Clear stale traces from
        // previous builds so an old failure cannot keep reappearing at startup.
        FridayCrashReporter.readAndClearTrace(this)
        getSharedPreferences("friday_voice", MODE_PRIVATE).edit()
            .remove("last_voice_final")
            .remove("last_voice_partial")
            .remove("last_voice_result_at")
            .apply()
        // First-run secure sign-in gate. Saved Keystore session restores silently;
        // the login dialog is shown only when no valid local session exists.
        if (!FridayAiSession.isReady()) {
            window.decorView.post {
                if (!isFinishing && !isDestroyed && !FridayAiSession.isReady()) {
                    FridayBrain.show(
                        this,
                        onSessionChanged = { connected: Boolean ->
                            brainButton?.text = if (connected) "🤖  AI Brain • CONNECTED" else "🤖  Sign in to AI Brain"
                        },
                        requireLogin = true
                    )
                }
            }
        }
        handleVoiceDestination(intent)
    }

    private fun applyFridayImmersiveMode() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    override fun onStart() {
        super.onStart()
        if (::fridayAvatar.isInitialized) {
            fridayAvatar.setAnimationActive(true)
            avatarStateHandler.removeCallbacks(avatarStatePoller)
            avatarStateHandler.post(avatarStatePoller)
        }
    }

    override fun onResume() {
        super.onResume()
        window.decorView.post { applyFridayImmersiveMode() }
    }

    override fun onStop() {
        // Stop frame/poll loops while FRIDAY is not visible. This prevents background
        // CPU churn that can make Android/OEM task managers kill the activity.
        avatarStateHandler.removeCallbacks(avatarStatePoller)
        if (::fridayAvatar.isInitialized) fridayAvatar.setAnimationActive(false)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.post { applyFridayImmersiveMode() }
    }

    private fun showMenu() {
        avatarHome?.visibility = View.GONE
        menuScroll?.visibility = View.VISIBLE
    }

    private fun showAvatarHome() {
        menuScroll?.visibility = View.GONE
        avatarHome?.visibility = View.VISIBLE
    }

    @Deprecated("Deprecated in Android, kept for the system Back button callback.")
    override fun onBackPressed() {
        if (menuScroll?.visibility == View.VISIBLE) showAvatarHome()
        else super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceDestination(intent)
    }

    private fun handleVoiceDestination(source: Intent?) {
        val requestedSection = source?.getStringExtra("friday_open_section")
        if (requestedSection != null) showMenu()
        when (requestedSection) {
            "video" -> window.decorView.post { FridayVideoGenerator.show(this) }
            "creator" -> window.decorView.post { FridayCreatorAutopilot.show(this) }
            "agents" -> window.decorView.post { FridaySystemMonitor.show(this) }
            "latest_video" -> window.decorView.post { loadLatestVideo() }
        }
    }

    private fun startFridayListening() {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Allow FRIDAY floating window")
                .setMessage("Wake word sunne par FRIDAY ka chhota floating panel dikhane ke liye Display over other apps permission chahiye. Aap ise kabhi bhi Settings se band kar sakte hain.")
                .setNegativeButton("Not now", null)
                .setPositiveButton("Allow") { _, _ ->
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
                    }
                }
                .show()
            status.text = "Floating window permission allow karke Start background listening dobara tap karo."
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4101)
            return
        }
        // Android 13+ notification permission is requested so the active microphone
        // foreground-service notification is visible in the notification drawer.
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4103)
            status.text = "Notification permission allow karo, phir Start background listening dobara tap karo."
            return
        }
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, WakeWordService::class.java))
            setAvatarMode("listening")
            status.text = "Wake-word listening active: say Friday, then your command. Anyone nearby may be able to trigger commands. Android may stop listening under battery or microphone restrictions."
        }.onFailure { error ->
            FridaySystemMonitor.recordError("Start voice service", error.message ?: "Android refused to start microphone service.")
            status.text = "Voice service start nahi hua: ${error.message ?: "Android permission / background restriction"}"
        }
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
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4104)
            status.text = "Microphone permission allow karo, phir Speak to FRIDAY dabao."
            return
        }
        if (manualVoskService != null) {
            status.text = "FRIDAY pehle se sun rahi hai."
            return
        }
        status.text = "FRIDAY offline model load kar rahi hai…"
        setAvatarMode("thinking")
        FridayVoskEngine.load(this) { model, error ->
            if (isFinishing || isDestroyed) return@load
            if (model == null) {
                status.text = "Offline voice model load nahi hua: ${error ?: "unknown error"}"
                setAvatarMode("idle")
                return@load
            }
            runCatching {
                val recognizer = FridayVoskEngine.createRecognizer(model)
                manualVoskRecognizer = recognizer
                val service = SpeechService(recognizer, 16000.0f)
                manualVoskService = service
                status.text = "FRIDAY offline sun rahi hai…"
                setAvatarMode("listening")
                service.startListening(object : VoskRecognitionListener {
                    private var completed = false
                    private fun finish(hypothesis: String?) {
                        if (completed) return
                        completed = true
                        val phrase = FridayVoskEngine.transcript(hypothesis.orEmpty())
                        stopManualVosk()
                        if (phrase.isBlank()) {
                            status.text = "Awaaz clear nahi mili. Dobara bolkar dekho."
                            setAvatarMode("idle")
                        } else {
                            handleManualVoicePhrase(phrase)
                        }
                    }
                    override fun onPartialResult(hypothesis: String?) {}
                    override fun onResult(hypothesis: String?) { finish(hypothesis) }
                    override fun onFinalResult(hypothesis: String?) { finish(hypothesis) }
                    override fun onError(exception: Exception?) {
                        if (!completed) {
                            completed = true
                            stopManualVosk()
                            status.text = "Offline voice error: ${exception?.message ?: "try again"}"
                            setAvatarMode("idle")
                        }
                    }
                    override fun onTimeout() {
                        if (!completed) {
                            completed = true
                            stopManualVosk()
                            status.text = "Awaaz clear nahi mili. Dobara bolkar dekho."
                            setAvatarMode("idle")
                        }
                    }
                }, 12000)
            }.onFailure { failure ->
                stopManualVosk()
                status.text = "Vosk microphone start nahi hua: ${failure.message}"
                setAvatarMode("idle")
            }
        }
    }

    private fun stopManualVosk() {
        manualVoskService?.stop()
        manualVoskService?.shutdown()
        manualVoskService = null
        manualVoskRecognizer?.close()
        manualVoskRecognizer = null
    }

    private fun chooseVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "video/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        picker.launch(intent)
    }

    private fun loadLatestVideo() {
        val permissionNames = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val hasAccess = permissionNames.any {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!hasAccess) {
            status.text = "Latest gallery video select karne ke liye video access allow karo."
            mediaPermissionsRequest.launch(permissionNames)
            return
        }
        selectLatestVideoFromGallery()
    }

    private fun selectLatestVideoFromGallery() {
        runCatching {
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION
            )
            val latest = contentResolver.query(
                collection,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                if (!cursor.moveToFirst()) null else Triple(
                    cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)),
                    cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)) ?: "Latest video",
                    cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)).coerceAtLeast(0L)
                )
            }
            if (latest == null) {
                status.text = "Gallery mein accessible video nahi mila. Full video permission do ya manually choose karo."
                return
            }
            selectedUri = ContentUris.withAppendedId(collection, latest.first)
            trimStart.setText("0")
            trimEnd.setText("")
            status.text = "Latest video ready: ${latest.second} • ${latest.third / 1000}s. Preview ya edit karo."
            Toast.makeText(this, "Latest gallery video FRIDAY Studio mein select ho gaya.", Toast.LENGTH_SHORT).show()
        }.onFailure { error ->
            FridaySystemMonitor.recordError("Latest gallery video", error.message ?: "Could not query MediaStore")
            status.text = "Latest video select nahi hua: ${error.message}"
        }
    }

    private fun previewSelectedVideo() {
        val uri = selectedUri
        if (uri == null) {
            status.text = "Pehle Gallery se video select karo."
            return
        }
        runCatching {
            val preview = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(preview)
        }.onFailure {
            FridaySystemMonitor.recordError("Video preview", it.message ?: "No compatible video player")
            status.text = "No compatible video player found: ${it.message}"
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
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
                    FridaySystemMonitor.recordError("Video export save", e.message ?: "Gallery save failed")
                    status.text = "Gallery save failed: ${e.message}"
                }
            }
            override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                FridaySystemMonitor.recordError("Video export", exportException.message ?: "Media3 export failed")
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
            val videoEffects = mutableListOf<androidx.media3.common.Effect>()
            val aspectValue = when (outputAspect.selectedItemPosition) {
                1 -> 9f / 16f
                2 -> 16f / 9f
                3 -> 1f
                else -> null
            }
            if (aspectValue != null) {
                videoEffects.add(androidx.media3.effect.Presentation.createForAspectRatio(
                    aspectValue, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                ))
            }
            val targetHeight = when (outputQuality.selectedItemPosition) {
                1 -> 720
                2 -> 480
                else -> 0
            }
            if (targetHeight > 0) videoEffects.add(androidx.media3.effect.Presentation.createForHeight(targetHeight))
            val editedBuilder = EditedMediaItem.Builder(mediaBuilder.build())
                .setRemoveAudio(muteOriginalAudio.isChecked)
            if (videoEffects.isNotEmpty()) {
                editedBuilder.setEffects(androidx.media3.transformer.Effects(emptyList(), videoEffects))
            }
            val edited = editedBuilder.build()
            transformer?.start(edited, tempFile.absolutePath)
        } catch (e: Exception) {
            FridaySystemMonitor.recordError("Video export start", e.message ?: "Could not start export")
            status.text = "Export start failed: ${e.message}"
            tempFile.delete()
        }
    }
    override fun onDestroy() {
        avatarStateHandler.removeCallbacks(avatarStatePoller)
        updateAvatarSpeechState(false, 0f)
        responseTts?.stop()
        responseTts?.shutdown()
        responseTts = null
        responseTtsReady = false
        pendingSpeech = null
        stopManualVosk()
        super.onDestroy()
    }
}
