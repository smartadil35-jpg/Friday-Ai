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
    private lateinit var appRoot: android.widget.FrameLayout
    private var hologramView: HologramView? = null
    private var audioReceiverRegistered = false
    private val audioLevelReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            hologramView?.setAudioLevel(intent?.getFloatExtra("level", 0f) ?: 0f)
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this, audioLevelReceiver,
            android.content.IntentFilter("com.friday.videostudio.FRIDAY_AUDIO_LEVEL"),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        audioReceiverRegistered = true
    }

    override fun onStop() {
        if (audioReceiverRegistered) {
            unregisterReceiver(audioLevelReceiver)
            audioReceiverRegistered = false
        }
        super.onStop()
    }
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
        hologramView?.setListening(false)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(4, 3, 12)
        window.navigationBarColor = Color.rgb(4, 3, 12)
        window.decorView.systemUiVisibility = 0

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

        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(3, 2, 10))
        }
        appRoot = root
        val home = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(18))
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val menuButton = TextView(this).apply {
            text = "☰"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 75, 190))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(27, 5, 25))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(255, 48, 173))
            }
            setOnClickListener { showDrawer(root) }
        }
        top.addView(menuButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(10) })

        val brandIcon = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.friday_logo)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        top.addView(brandIcon, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(9) })

        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            addView(TextView(this@MainActivity).apply {
                text = "FRIDAY"
                textSize = 20f
                letterSpacing = 0.18f
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            addView(TextView(this@MainActivity).apply {
                text = "AI ASSISTANT"
                textSize = 9f
                letterSpacing = 0.28f
                setTextColor(Color.rgb(255, 105, 205))
            })
        }
        top.addView(brandText)
        top.addView(TextView(this).apply {
            text = "●"
            textSize = 15f
            setTextColor(Color.rgb(68, 240, 171))
            setPadding(dp(8), dp(4), dp(4), dp(4))
        })
        home.addView(top)

        val subtitle = TextView(this).apply {
            text = "NEURAL CORE  /  VOICE INTERFACE"
            textSize = 10f
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(213, 105, 190))
            setPadding(0, dp(14), 0, dp(8))
        }
        home.addView(subtitle)

        hologramView = HologramView(this)
        home.addView(hologramView, LinearLayout.LayoutParams(-1, 0, 1f))

        val voiceButton = actionButton("🎙  TALK TO FRIDAY") { listen() }.apply {
            textSize = 15f
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT
                colors = intArrayOf(Color.rgb(105, 8, 73), Color.rgb(42, 10, 67))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(255, 55, 183))
            }
        }
        home.addView(voiceButton, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(8)
        })

        val statusCard = panel().apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(14, 5, 20))
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), Color.rgb(128, 29, 100))
            }
        }
        status = TextView(this).apply {
            text = "FRIDAY online. Say “Friday” and give your command."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(241, 211, 237))
        }
        statusCard.addView(status)
        home.addView(statusCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val aiButton = TextView(this).apply {
            text = "✦  OPEN FRIDAY AI BRAIN"
            textSize = 11f
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setTextColor(Color.rgb(255, 161, 220))
            setPadding(0, dp(12), 0, dp(4))
            setOnClickListener { FridayBrain.show(this@MainActivity) }
        }
        home.addView(aiButton)
        root.addView(home, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun menuRow(label: String, action: String, popup: android.widget.PopupWindow, drawer: LinearLayout) {
        val row = TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(Color.rgb(246, 230, 246))
            setPadding(dp(15), dp(13), dp(12), dp(13))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(18, 7, 24))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(94, 28, 83))
            }
            setOnClickListener {
                popup.dismiss()
                performMenuAction(action)
            }
        }
        drawer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
    }

    private fun showDrawer(anchor: android.view.View) {
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(18), dp(14), dp(22))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(16, 4, 22), Color.rgb(5, 7, 18), Color.rgb(12, 3, 18))
            ).apply { setStroke(dp(1), Color.rgb(255, 48, 172)) }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.friday_logo)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(54), dp(54)))
        head.addView(TextView(this).apply {
            text = "FRIDAY\nAI ASSISTANT"
            textSize = 15f
            setTextColor(Color.WHITE)
            letterSpacing = 0.12f
            setPadding(dp(10), 0, 0, 0)
        })
        drawer.addView(head)
        drawer.addView(TextView(this).apply {
            text = "CONTROL CENTER  •  ALL FEATURES"
            textSize = 9f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(255, 91, 193))
            setPadding(0, dp(16), 0, dp(10))
        })

        val scroll = android.widget.ScrollView(this)
        val items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(items)
        val popup = android.widget.PopupWindow(scroll, dp(310), -1, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = dp(24).toFloat()
        }

        fun group(title: String, entries: List<Pair<String, String>>) {
            items.addView(TextView(this).apply {
                text = title
                textSize = 10f
                letterSpacing = 0.18f
                setTextColor(Color.rgb(255, 99, 198))
                setPadding(dp(5), dp(13), 0, dp(8))
            })
            entries.forEach { menuRow(it.first, it.second, popup, items) }
        }

        group("FRIDAY CORE", listOf(
            "⌂   Home" to "home",
            "✦   Chat with FRIDAY AI" to "brain",
            "🎙   Voice & Wake Word" to "voice",
            "▶   Start Background Listening" to "voice_start",
            "■   Stop Listening" to "voice_stop"
        ))
        group("AUTOMATION & SERIES", listOf(
            "◷   Daily Trading Series · 3 PM–6 PM" to "series",
            "◎   Self-Improvement Engine" to "self",
            "▤   Projects, Agents & Workflow" to "agents",
            "▥   Logs & Daily Reports" to "reports"
        ))
        group("CREATION STUDIO", listOf(
            "▣   Video Studio / Gallery" to "studio",
            "✧   AI Video Generator" to "ai_video",
            "✎   Script & Shorts Creator" to "script"
        ))
        group("PHONE & DEVICE CONTROL", listOf(
            "▦   Open / Control Apps" to "apps",
            "⌘   Device Controls" to "device",
            "⚙   Phone Settings" to "settings",
            "♿   Accessibility Setup" to "accessibility"
        ))
        group("ACCOUNT & SUPPORT", listOf(
            "◉   System Status" to "status",
            "ⓘ   About FRIDAY" to "about"
        ))

        popup.showAtLocation(anchor, Gravity.START or Gravity.TOP, 0, 0)
    }

    private fun performMenuAction(action: String) {
        when (action) {
            "home" -> status.text = "FRIDAY home is ready."
            "brain" -> FridayBrain.show(this)
            "voice" -> showVoiceSettings()
            "voice_start" -> startFridayListening()
            "voice_stop" -> {
                stopService(Intent(this, WakeWordService::class.java))
                hologramView?.setListening(false)
                status.text = "Background listening stopped."
            }
            "series" -> showDailySeriesInfo()
            "self" -> showSelfImprovementInfo()
            "agents" -> showInfoDialog("AI AGENTS & WORKFLOW",
                "FRIDAY has specialist roles for Research, Coding, Creative, YouTube, Trading Education, Finance and Security. The server runs bounded workflows sequentially; each new external capability needs its own integration and permissions.")
            "reports" -> showInfoDialog("SYSTEM REPORTS",
                "Daily quality audit runs at 6:15 PM IST. It checks backend tests, Python compilation and workflow files, then saves a report artifact. It does not silently rewrite production code.")
            "studio" -> showVideoStudio()
            "ai_video" -> FridayVideoGenerator.show(this)
            "script" -> showInfoDialog("SCRIPT & SHORTS CREATOR",
                "Trading education series: beginner explainers, risk management, chart-reading, trading psychology and verified market news. Default output is a 20–45 second Hindi/Hinglish educational Short.")
            "apps" -> showAppControl()
            "device" -> showDeviceControls()
            "settings" -> startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            "accessibility" -> {
                status.text = "Enable FRIDAY Device Control in Android Accessibility settings."
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            "status" -> showInfoDialog("FRIDAY STATUS",
                "Voice, AI Brain, device shortcuts and video tools are available where Android permissions and provider setup allow them. Background wake listening can be affected by battery settings and Android restrictions.")
            "about" -> showInfoDialog("ABOUT FRIDAY",
                "FRIDAY is your personal AI assistant. It uses Android-approved APIs and explicit Accessibility permissions. It cannot bypass Android security or guarantee always-on listening.")
        }
    }

    private fun showInfoDialog(title: String, message: String) {
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showVoiceSettings() {
        (languageSpinner.parent as? android.view.ViewGroup)?.removeView(languageSpinner)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        body.addView(TextView(this).apply {
            text = "Choose language for speech commands"
            setTextColor(Color.WHITE)
        })
        body.addView(languageSpinner)
        body.addView(actionButton("Start background listening") { startFridayListening() })
        body.addView(actionButton("Stop background listening") {
            stopService(Intent(this, WakeWordService::class.java))
            hologramView?.setListening(false)
            status.text = "Background listening stopped."
        })
        body.addView(actionButton("Speak to FRIDAY now") { listen() })
        android.app.AlertDialog.Builder(this)
            .setTitle("VOICE & WAKE WORD")
            .setView(body)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showAppControl() {
        val labels = arrayOf("YouTube", "WhatsApp", "Instagram", "Chrome", "Google Maps", "Gmail", "Telegram", "Camera", "Phone Settings")
        val packages = arrayOf(
            "com.google.android.youtube", "com.whatsapp", "com.instagram.android",
            "com.android.chrome", "com.google.android.apps.maps", "com.google.android.gm",
            "org.telegram.messenger", "", ""
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("OPEN APPS")
            .setItems(labels) { _, which ->
                when (which) {
                    7 -> openCamera()
                    8 -> startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                    else -> openApp(packages[which])
                }
            }.show()
    }

    private fun showDeviceControls() {
        val service = FridayAccessibilityService.instance
        if (service == null) {
            showInfoDialog("ACCESSIBILITY REQUIRED", "Pehle Android Accessibility settings mein FRIDAY Device Control enable karo.")
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("DEVICE CONTROLS")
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

    private fun showVideoStudio() {
        trimStart = EditText(this).apply {
            hint = "Trim start (seconds)"
            setText("0")
            inputType = 2
            setTextColor(Color.WHITE)
        }
        trimEnd = EditText(this).apply {
            hint = "Trim end (seconds), blank = full"
            inputType = 2
            setTextColor(Color.WHITE)
        }
        muteOriginalAudio = android.widget.Switch(this).apply {
            text = "Mute original video audio"
            setTextColor(Color.WHITE)
        }
        outputQuality = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Original resolution", "Export 720p", "Export 480p"))
        }
        outputAspect = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Keep original aspect ratio", "Shorts 9:16", "YouTube 16:9", "Square 1:1"))
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        body.addView(trimStart)
        body.addView(trimEnd)
        body.addView(muteOriginalAudio)
        body.addView(TextView(this).apply { text = "Output resolution"; setTextColor(Color.WHITE) })
        body.addView(outputQuality)
        body.addView(TextView(this).apply { text = "Aspect ratio"; setTextColor(Color.WHITE) })
        body.addView(outputAspect)
        body.addView(actionButton("Choose video from Gallery") { chooseVideo() })
        body.addView(actionButton("Preview selected video") { previewSelectedVideo() })
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY VIDEO STUDIO")
            .setView(body)
            .setPositiveButton("Export to Gallery") { _, _ -> exportSelectedVideo() }
            .setNegativeButton("AI Video Generator") { _, _ -> FridayVideoGenerator.show(this) }
            .setNeutralButton("Close", null)
            .show()
    }

    private fun showDailySeriesInfo() {
        showInfoDialog("DAILY TRADING SERIES",
            "Daily schedule (India time):\n03:00–03:30 PM  Research & topic selection\n03:30–04:00 PM  Original Hindi/Hinglish script\n04:00–05:30 PM  Voice, motion-video render & edit\n05:30–06:00 PM  Fact-check, title, description & upload\n\nThe GitHub schedule is configured for 3:00 PM. Upload runs only when FRIDAY server login and YouTube OAuth secrets are configured. Default upload visibility is UNLISTED; set PUBLIC deliberately in repository settings.")
    }

    private fun showSelfImprovementInfo() {
        showInfoDialog("SELF-IMPROVEMENT ENGINE",
            "Daily at 6:15 PM IST FRIDAY runs a quality audit: backend tests, Python syntax checks, workflow validation and a report of failures/gaps. It can recommend improvements, but it will not rewrite or deploy its own production code without review.")
    }

    private fun startFridayListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ContextCompat.startForegroundService(this, Intent(this, WakeWordService::class.java))
            hologramView?.setListening(true)
            status.text = "Voice control active: say Friday, then your command."
        } else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4101)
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
        hologramView?.setListening(true)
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