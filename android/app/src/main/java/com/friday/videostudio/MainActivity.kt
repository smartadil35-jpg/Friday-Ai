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
import android.graphics.Color
import android.view.Gravity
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
    private lateinit var muteOriginalAudio: android.widget.Switch
    private lateinit var outputQuality: Spinner
    private lateinit var outputAspect: Spinner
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

    private fun panel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = android.graphics.drawable.GradientDrawable().apply {
            orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
            colors = intArrayOf(Color.rgb(20, 5, 25), Color.rgb(12, 5, 21), Color.rgb(7, 5, 14))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.rgb(255, 45, 210))
        }
    }

    private fun sectionTitle(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTextColor(Color.rgb(255, 92, 223))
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
            colors = intArrayOf(Color.rgb(94, 10, 88), Color.rgb(30, 7, 38))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.rgb(255, 45, 210))
        }
        setPadding(dp(10), dp(8), dp(10), dp(8))
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FridayAiSession.initialize(applicationContext)
        window.statusBarColor = Color.rgb(5, 11, 22)
        window.navigationBarColor = Color.rgb(5, 11, 22)
        window.decorView.systemUiVisibility = 0

        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(5, 2, 10))
        }
        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }
        val drawerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        val drawerScroll = android.widget.ScrollView(this).apply {
            visibility = android.view.View.GONE
            setBackgroundColor(Color.rgb(9, 3, 15))
            elevation = dp(18).toFloat()
            addView(drawerContent)
        }
        drawerContent.addView(TextView(this).apply {
            text = "F R I D A Y  /  ALL SYSTEMS"
            textSize = 19f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(4), dp(6), 0, dp(2))
        })
        drawerContent.addView(TextView(this).apply {
            text = "VOICE • DEVICE • VIDEO • AGENTS • AUTOMATION"
            textSize = 9f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(255, 105, 225))
            setPadding(dp(4), 0, 0, dp(12))
        })
        drawerContent.addView(actionButton("✕  CLOSE MENU") { drawerScroll.visibility = android.view.View.GONE })
        drawerContent.addView(actionButton("DAILY AUTOMATION • 3 PM / 6 PM • SELF-IMPROVEMENT") {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        })
        drawerContent.addView(actionButton("AI BRAIN • OWNER LOGIN") { FridayBrain.show(this) })
        drawerContent.addView(actionButton("SPECIALIST AGENT HUB") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        })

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
            text = "STARK-STYLE PERSONAL AI • CONTROL DECK"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(105, 171, 195))
        })
        top.addView(actionButton("☰") {
            drawerScroll.visibility = if (drawerScroll.visibility == android.view.View.VISIBLE)
                android.view.View.GONE else android.view.View.VISIBLE
        }, LinearLayout.LayoutParams(dp(54), dp(48)).apply { marginEnd = dp(10) })
        top.addView(brand)
        top.addView(TextView(this).apply {
            text = "● SYSTEM ONLINE"
            textSize = 11f
            setTextColor(Color.rgb(89, 235, 178))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(13, 48, 43)); cornerRadius = dp(30).toFloat()
                setStroke(dp(1), Color.rgb(42, 145, 115))
            }
        })
        content.addView(top)
        content.addView(TextView(this).apply {
            text = "PINK NEURAL CORE  /  VOICE • DEVICE • CREATION"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(255, 99, 225))
            setPadding(0, dp(8), 0, dp(14))
        })

        val visualCard = panel()
        visualCard.addView(HologramView(this), LinearLayout.LayoutParams(-1, dp(340)))
        visualCard.addView(TextView(this).apply {
            text = "◈  FRIDAY NEURAL CORE  ◈"
            textSize = 12f
            gravity = Gravity.CENTER
            letterSpacing = 0.18f
            setTextColor(Color.rgb(255, 100, 225))
            setPadding(0, dp(8), 0, dp(2))
        })
        visualCard.addView(TextView(this).apply {
            text = "VOICE LINK  •  OWNER PHRASE LOCK  •  DEVICE BRIDGE"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(210, 164, 205))
        })
        content.addView(visualCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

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
            text = "FRIDAY is standing by. Set your owner passphrase to activate protected listening."
            textSize = 13f
            setTextColor(Color.rgb(220, 235, 245))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        statusCard.addView(status)
        content.addView(statusCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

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
        voiceCard.addView(actionButton("Set / Change owner passphrase") { showOwnerPassphraseDialog() })
        voiceCard.addView(actionButton("▶  Start background listening") { startFridayListening() })
        voiceCard.addView(actionButton("■  Stop listening") {
            stopService(Intent(this, WakeWordService::class.java))
            status.text = "FRIDAY listening stopped."
        })
        voiceCard.addView(actionButton("◉  Speak to FRIDAY") { listen() })
        voiceCard.addView(actionButton("🤖  Ask FRIDAY AI Brain") { FridayBrain.show(this) })
        drawerContent.addView(sectionTitle("VOICE & SECURITY"))
        drawerContent.addView(voiceCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val phoneCard = panel()
        phoneCard.addView(sectionTitle("PHONE SHORTCUTS"))
        phoneCard.addView(actionButton("Open YouTube") { openApp("com.google.android.youtube") })
        phoneCard.addView(actionButton("Open Camera") { openCamera() })
        phoneCard.addView(actionButton("Open Phone Settings") { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) })
        phoneCard.addView(actionButton("Grant camera permission for flashlight") {
            if (Build.VERSION.SDK_INT >= 23 && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.CAMERA), 4102)
            } else {
                Toast.makeText(this, "Camera permission already granted. Say: Friday, flashlight on.", Toast.LENGTH_LONG).show()
            }
        })
        phoneCard.addView(actionButton("Enable FRIDAY screen & device control") {
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            status.text = "FRIDAY service enable karo. Screen labels sirf explicit Read screen/Tap command par access hote hain; sensitive actions blocked hain."
        })
        phoneCard.addView(actionButton("Home / Back / Recents controls") {
            val service = FridayAccessibilityService.instance
            if (service == null) {
                status.text = "Pehle Accessibility settings mein FRIDAY Device Control enable karo."
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Device controls")
                    .setItems(arrayOf("Home", "Back", "Recent apps", "Notifications", "Quick settings", "Lock screen", "Scroll down", "Scroll up", "Power menu")) { _, which ->
                        val ok = when (which) {
                            0 -> service.goHome()
                            1 -> service.goBack()
                            2 -> service.showRecents()
                            3 -> service.showNotifications()
                            4 -> service.showQuickSettings()
                            5 -> service.lockScreen()
                            6 -> service.scrollDown()
                            7 -> service.scrollUp()
                            else -> service.showPowerDialog()
                        }
                        status.text = if (ok) "Device action sent." else "Android ne action allow nahi kiya."
                    }.show()
            }
        })
        drawerContent.addView(sectionTitle("PHONE / DEVICE CONTROL"))
        drawerContent.addView(phoneCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val studioCard = panel()
        studioCard.addView(sectionTitle("VIDEO STUDIO"))
        studioCard.addView(actionButton("Choose video from Gallery") { chooseVideo() })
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
        studioCard.addView(actionButton("✦  FRIDAY SPECIALIST AGENT HUB") { startActivity(Intent(this, FridayAgentHubActivity::class.java)) })
        studioCard.addView(actionButton("✦  FRIDAY PRO MULTI-CLIP EDITOR") { startActivity(Intent(this, FridayProEditorActivity::class.java)) })
        studioCard.addView(actionButton("▶  FRIDAY YOUTUBE CONTROLLER") { FridayYoutubeController.show(this) })
        studioCard.addView(actionButton("Export selected video to Gallery") { exportSelectedVideo() })
        drawerContent.addView(sectionTitle("VIDEO / CREATOR STUDIO"))
        drawerContent.addView(studioCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        content.addView(actionButton("◉  TAP TO TALK TO FRIDAY") { listen() },
            LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(14); bottomMargin = dp(14) })
        content.addView(TextView(this).apply {
            text = "F R I D A Y   //   SYSTEMS READY"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 92, 220))
            setPadding(0, dp(8), 0, dp(12))
        })
        scroll.addView(content)
        root.addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        root.addView(drawerScroll, android.widget.FrameLayout.LayoutParams(dp(340), -1, Gravity.START))
        setContentView(root)
        handleSharedVideo(intent)
        handleVoiceAction(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedVideo(intent)
        handleVoiceAction(intent)
    }

    /** Import a video shared from another app directly into Movies/FRIDAY. */
    private fun handleSharedVideo(sourceIntent: Intent?) {
        if (sourceIntent?.action != Intent.ACTION_SEND) return
        val sharedUri = if (Build.VERSION.SDK_INT >= 33) {
            sourceIntent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            sourceIntent.getParcelableExtra(Intent.EXTRA_STREAM) as? android.net.Uri
        } ?: return
        val mime = contentResolver.getType(sharedUri) ?: sourceIntent.type.orEmpty()
        if (!mime.startsWith("video/")) {
            status.text = "Shared file video nahi hai."
            return
        }
        status.text = "Shared video FRIDAY Gallery mein import ho raha hai…"
        Thread {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "FRIDAY_SHARED_${System.currentTimeMillis()}.mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FRIDAY")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val target = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Gallery destination unavailable")
                try {
                    val input = contentResolver.openInputStream(sharedUri)
                        ?: throw IllegalStateException("Shared video could not be opened")
                    val output = contentResolver.openOutputStream(target)
                        ?: throw IllegalStateException("Gallery output unavailable")
                    input.use { src -> output.use { dst -> src.copyTo(dst) } }
                    if (Build.VERSION.SDK_INT >= 29) {
                        contentResolver.update(target, ContentValues().apply {
                            put(MediaStore.Video.Media.IS_PENDING, 0)
                        }, null, null)
                    }
                    runOnUiThread {
                        selectedUri = target
                        status.text = "Video FRIDAY Gallery mein save ho gaya. Ab FRIDAY ise use kar sakta hai."
                    }
                } catch (error: Exception) {
                    contentResolver.delete(target, null, null)
                    throw error
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Video import failed: ${error.message}" }
            }
        }.start()
    }

    private fun handleVoiceAction(sourceIntent: Intent?) {
        if (sourceIntent?.action != FridayYoutubeController.ACTION_UPLOAD_LATEST) return
        val permissions = if (Build.VERSION.SDK_INT >= 34) {
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val hasFull = ContextCompat.checkSelfPermission(this, permissions[0]) == PackageManager.PERMISSION_GRANTED
        val hasSelected = Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        if (hasFull || hasSelected) FridayYoutubeController.uploadLatest(this)
        else requestPermissions(permissions, FridayYoutubeController.VIDEO_PERMISSION_REQUEST)
    }

    @Deprecated("Deprecated in Android API; retained for runtime permission callback compatibility.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != FridayYoutubeController.VIDEO_PERMISSION_REQUEST) return
        val hasFull = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        val hasSelected = Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        if (hasFull || hasSelected) FridayYoutubeController.uploadLatest(this)
        else Toast.makeText(this, "Gallery video permission zaroori hai.", Toast.LENGTH_LONG).show()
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
        }.onFailure { status.text = "No compatible video player found: ${it.message}" }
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
            status.text = "Export start failed: ${e.message}"
            tempFile.delete()
        }
    }
}