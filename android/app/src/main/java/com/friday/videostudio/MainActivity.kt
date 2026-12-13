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
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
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

    private var tapRecognizer: SpeechRecognizer? = null
    private var tapTts: android.speech.tts.TextToSpeech? = null
    private var tapTtsReady = false
    private var tapVoiceDialog: android.app.AlertDialog? = null
    private var tapVoiceDialogText: TextView? = null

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
        window.statusBarColor = Color.rgb(9, 3, 15)
        window.navigationBarColor = Color.rgb(9, 3, 15)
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
        drawerContent.addView(sectionTitle("FRIDAY COMMAND MENU"))
        drawerContent.addView(actionButton("⌂  HOME DASHBOARD") {
            drawerScroll.visibility = android.view.View.GONE
            scroll.smoothScrollTo(0, 0)
        })
        drawerContent.addView(actionButton("▦  AI AGENTS  •  10 SPECIALISTS") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        })
        drawerContent.addView(actionButton("◷  DAILY AUTOMATION") {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        })
        drawerContent.addView(actionButton("▣  VIDEO STUDIO  •  CREATE / EDIT") {
            startActivity(Intent(this, FridayProEditorActivity::class.java))
        })
        drawerContent.addView(actionButton("▶  YOUTUBE SETUP") { FridayYoutubeController.show(this) })
        drawerContent.addView(actionButton("◎  SOCIAL MEDIA") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java).putExtra("agent_id", "instagram_manager"))
        })
        drawerContent.addView(actionButton("✎  CONTENT CREATOR") { FridayVideoGenerator.show(this) })
        drawerContent.addView(actionButton("⌁  TRADING & FINANCE") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java).putExtra("agent_id", "trading"))
        })
        drawerContent.addView(actionButton("⌕  RESEARCH & TRENDS") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java).putExtra("agent_id", "research"))
        })
        drawerContent.addView(actionButton("✧  SELF IMPROVEMENT") { startActivity(Intent(this, FridayAutomationActivity::class.java)) })
        drawerContent.addView(actionButton("▣  DEVICE CONTROL") {
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        drawerContent.addView(actionButton("☁  FILES & CLOUD  •  GALLERY IMPORT") { chooseVideo() })
        drawerContent.addView(actionButton("⚙  SETTINGS") {
            startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
        })

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        brand.addView(TextView(this).apply {
            text = "F R I D A Y"
            textSize = 22f
            letterSpacing = 0.13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        brand.addView(TextView(this).apply {
            text = "AI ASSISTANT"
            textSize = 9f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(255, 108, 225))
        })
        top.addView(actionButton("☰") {
            drawerScroll.visibility = if (drawerScroll.visibility == android.view.View.VISIBLE)
                android.view.View.GONE else android.view.View.VISIBLE
        }, LinearLayout.LayoutParams(dp(54), dp(48)).apply { marginEnd = dp(10) })
        top.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.friday_neural_logo)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "FRIDAY selected female Android logo"
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(6) })
        top.addView(brand)
        top.addView(TextView(this).apply {
            text = "● STANDBY"
            textSize = 10f
            setTextColor(Color.rgb(89, 235, 178))
            setPadding(dp(8), dp(6), dp(8), dp(6))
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

        val statusCard = panel()
        statusCard.addView(sectionTitle("LIVE ACTIVITY  •  FRIDAY"))
        status = TextView(this).apply {
            text = "FRIDAY is standing by. Set your owner passphrase to activate protected listening."
            textSize = 13f
            setTextColor(Color.rgb(250, 230, 248))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        statusCard.addView(status)
        content.addView(statusCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Advanced Neural Core dashboard: live app navigation, not a static mockup.
        val coreCard = panel()
        coreCard.addView(sectionTitle("NEURAL CORE  •  SPECIALIST NETWORK"))
        coreCard.addView(TextView(this).apply {
            text = "10 specialist workflows  •  Voice control  •  Owner phrase security"
            textSize = 12f
            setTextColor(Color.rgb(235, 195, 230))
            setPadding(0, dp(2), 0, dp(8))
        })
        coreCard.addView(actionButton("OPEN AI AGENT COMMAND CENTRE  →") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        })
        content.addView(coreCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val automationCard = panel()
        automationCard.addView(sectionTitle("DAILY AUTOMATION"))
        automationCard.addView(TextView(this).apply {
            text = "03:00 PM  Research & Script     •     04:00 PM  Video Generation\n05:30 PM  Quality Check          •     06:00 PM  Upload Gate\n07:00 PM  Self Improvement"
            textSize = 11f
            setTextColor(Color.rgb(238, 205, 232))
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        automationCard.addView(actionButton("VIEW AUTOMATION SCHEDULE  →") {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        })
        content.addView(automationCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Current task panel shows only real app state; it never fabricates progress.
        val currentTaskCard = panel()
        currentTaskCard.addView(sectionTitle("CURRENT TASK"))
        currentTaskCard.addView(TextView(this).apply {
            text = "No task is running right now. Friday is ready for your next command."
            textSize = 12f
            setTextColor(Color.rgb(238, 205, 232))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        currentTaskCard.addView(actionButton("START A TASK  →") {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        })
        content.addView(currentTaskCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        fun dashboardTile(title: String, subtitle: String, onTap: () -> Unit): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(10), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(Color.rgb(42, 8, 49), Color.rgb(14, 5, 22))
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), Color.rgb(180, 35, 150))
                }
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 13f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                })
                addView(TextView(this@MainActivity).apply {
                    text = subtitle
                    textSize = 10f
                    setTextColor(Color.rgb(220, 151, 211))
                    setPadding(0, dp(4), 0, 0)
                })
                isClickable = true
                isFocusable = true
                setOnClickListener { onTap() }
            }
        }
        fun addDashboardRow(
            leftTitle: String, leftSubtitle: String, leftAction: () -> Unit,
            rightTitle: String, rightSubtitle: String, rightAction: () -> Unit
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(dashboardTile(leftTitle, leftSubtitle, leftAction),
                LinearLayout.LayoutParams(0, dp(76), 1f).apply { marginEnd = dp(6) })
            row.addView(dashboardTile(rightTitle, rightSubtitle, rightAction),
                LinearLayout.LayoutParams(0, dp(76), 1f).apply { marginStart = dp(6) })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        content.addView(TextView(this).apply {
            text = "FRIDAY CONTROL DECK"
            textSize = 12f
            letterSpacing = 0.14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 100, 225))
            setPadding(dp(2), dp(4), 0, dp(8))
        })
        addDashboardRow("AI AGENTS", "10 specialists", {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        }, "AUTOMATION", "Daily schedule", {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        })
        addDashboardRow("VIDEO STUDIO", "Create / edit video", {
            FridayVideoGenerator.show(this)
        }, "YOUTUBE", "Channel & uploads", {
            FridayYoutubeController.show(this)
        })
        addDashboardRow("SOCIAL MEDIA", "Instagram • Facebook • X", {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        }, "TRADING & FINANCE", "Research workspace", {
            startActivity(Intent(this, FridayAgentHubActivity::class.java))
        })
        addDashboardRow("RESEARCH & TRENDS", "Discover topics", {
            startActivity(Intent(this, FridayAgentHubActivity::class.java).putExtra("agent_id", "research"))
        }, "DEVICE CONTROL", "Phone permissions", {
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        // Ten real specialist entry points, arranged as a compact two-column dashboard.
        content.addView(TextView(this).apply {
            text = "ACTIVE AGENTS  •  10 SPECIALISTS"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 100, 225))
            setPadding(dp(2), dp(6), 0, dp(8))
        })
        val agentItems = listOf(
            Triple("RESEARCH", "research", "Find topics and trends"),
            Triple("SCRIPT", "video_generator", "Write a video script"),
            Triple("VIDEO", "video_generator", "Create a video"),
            Triple("EDITOR", "video_editor", "Plan video editing"),
            Triple("YOUTUBE", "youtube", "Channel and SEO"),
            Triple("INSTAGRAM", "instagram_manager", "Posts and Reels"),
            Triple("FACEBOOK", "facebook_manager", "Page content"),
            Triple("X / TWITTER", "x_twitter_manager", "Posts and threads"),
            Triple("TRADING", "trading", "Education and research"),
            Triple("UPWORK / WEB", "upwork_freelancer", "Freelance and websites")
        )
        val agentGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (index in agentItems.indices step 2) {
            val first = agentItems[index]
            val second = agentItems[index + 1]
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(dashboardTile(first.first, first.third) {
                startActivity(Intent(this, FridayAgentHubActivity::class.java)
                    .putExtra("agent_id", first.second).putExtra("task", ""))
            }, LinearLayout.LayoutParams(0, dp(66), 1f).apply { marginEnd = dp(6) })
            row.addView(dashboardTile(second.first, second.third) {
                startActivity(Intent(this, FridayAgentHubActivity::class.java)
                    .putExtra("agent_id", second.second).putExtra("task", ""))
            }, LinearLayout.LayoutParams(0, dp(66), 1f).apply { marginStart = dp(6) })
            agentGrid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val activeAgentCard = panel()
        activeAgentCard.addView(agentGrid)
        content.addView(activeAgentCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Status indicators are derived from actual app permissions/session state.
        val systemCard = panel()
        systemCard.addView(sectionTitle("SYSTEM STATUS"))
        fun addSystemLine(label: String, value: String, ready: Boolean) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            line.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.rgb(235, 205, 230))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(TextView(this).apply {
                text = (if (ready) "● " else "○ ") + value
                textSize = 11f
                setTextColor(if (ready) Color.rgb(80, 235, 160) else Color.rgb(255, 180, 105))
            })
            systemCard.addView(line)
        }
        addSystemLine("AI Brain", if (FridayAiSession.isReady()) "Connected" else "Sign-in needed", FridayAiSession.isReady())
        val ownerPhraseSet = !voicePrefs.getString("owner_hash", null).isNullOrBlank()
        addSystemLine("Owner phrase lock", if (ownerPhraseSet) "Configured" else "Not set", ownerPhraseSet)
        val micReady = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        addSystemLine("Microphone permission", if (micReady) "Allowed" else "Needs permission", micReady)
        val deviceReady = FridayAccessibilityService.instance != null
        addSystemLine("Device bridge", if (deviceReady) "Enabled" else "Enable in Settings", deviceReady)
        content.addView(systemCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Creative shortcuts reproduce the reference dashboard's quick-launch strip.
        content.addView(TextView(this).apply {
            text = "QUICK CREATE"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 100, 225))
            setPadding(dp(2), dp(4), 0, dp(8))
        })
        addDashboardRow("AUTO MODE", "Daily schedule", {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        }, "CREATE VIDEO", "AI video prompts", {
            FridayVideoGenerator.show(this)
        })
        addDashboardRow("EDIT VIDEO", "Multi-clip editor", {
            startActivity(Intent(this, FridayProEditorActivity::class.java))
        }, "UPLOAD", "YouTube controller", {
            FridayYoutubeController.show(this)
        })
        addDashboardRow("ANALYZE", "Research & trends", {
            startActivity(Intent(this, FridayAgentHubActivity::class.java).putExtra("agent_id", "research"))
        }, "SELF IMPROVE", "Review suggestions", {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        })

        content.addView(TextView(this).apply {
            text = "CONTENT WORKSPACES"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 100, 225))
            setPadding(dp(2), dp(4), 0, dp(8))
        })
        val workspaceScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val workspaces = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val workspaceItems = listOf(
            "YouTube Series" to "Create an original 10-second YouTube series clip",
            "Kids Cartoon" to "Create a colourful original kids cartoon clip",
            "Gaming" to "Create a gaming Shorts video",
            "Finance" to "Create a trader-stories educational video",
            "AI Shorts" to "Create a vertical AI Shorts video"
        )
        workspaceItems.forEach { item ->
            val tile = dashboardTile(item.first, "OPEN WORKSPACE") {
                FridayVideoGenerator.show(this, item.second)
            }
            workspaces.addView(tile, LinearLayout.LayoutParams(dp(138), dp(74)).apply { marginEnd = dp(8) })
        }
        workspaceScroll.addView(workspaces)
        content.addView(workspaceScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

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
        studioCard.addView(actionButton("✦  GOOGLE FLOW • AI VIDEO WORKSPACE") { openGoogleFlow() })
        studioCard.addView(actionButton("✦  AI EDITOR DIRECTOR • SHOT-BY-SHOT PLAN") { FridayEditorAgent.show(this) })
        studioCard.addView(actionButton("✦  FREE TEMPLATE SHORTS RENDERER") { openFreeRendererWorkflow() })
        studioCard.addView(actionButton("✦  FRIDAY SPECIALIST AGENT HUB") { startActivity(Intent(this, FridayAgentHubActivity::class.java)) })
        studioCard.addView(actionButton("✦  FRIDAY PRO MULTI-CLIP EDITOR") { startActivity(Intent(this, FridayProEditorActivity::class.java)) })
        studioCard.addView(actionButton("▶  FRIDAY YOUTUBE CONTROLLER") { FridayYoutubeController.show(this) })
        studioCard.addView(actionButton("Export selected video to Gallery") { exportSelectedVideo() })
        drawerContent.addView(sectionTitle("VIDEO / CREATOR STUDIO"))
        drawerContent.addView(studioCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val voiceDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT
                colors = intArrayOf(Color.rgb(48, 4, 48), Color.rgb(13, 4, 20))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.rgb(255, 48, 210))
            }
        }
        voiceDock.addView(actionButton("VISION") { chooseVideo() },
            LinearLayout.LayoutParams(0, dp(46), 0.85f).apply { marginEnd = dp(5) })
        voiceDock.addView(actionButton("◉  TAP TO TALK") { listen() },
            LinearLayout.LayoutParams(0, dp(52), 1.7f).apply { marginStart = dp(3); marginEnd = dp(3) })
        voiceDock.addView(actionButton("CAMERA") { openCamera() },
            LinearLayout.LayoutParams(0, dp(46), 0.85f).apply { marginStart = dp(5) })
        content.addView(voiceDock,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(6) })
        content.addView(TextView(this).apply {
            text = "Tap to Talk to FRIDAY  •  Say Hey FRIDAY when background listening is enabled"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(238, 172, 226))
            setPadding(0, dp(4), 0, dp(12))
        })
        content.addView(TextView(this).apply {
            text = "F R I D A Y   //   SYSTEMS READY"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 92, 220))
            setPadding(0, dp(8), 0, dp(12))
        })
        scroll.addView(content)
        root.addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1).apply {
            bottomMargin = dp(66)
        })

        // Fixed bottom dock mirrors the reference and opens real app destinations.
        val navDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(Color.rgb(34, 7, 42), Color.rgb(8, 3, 13))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(225, 48, 190))
            }
        }
        fun navItem(label: String, action: () -> Unit): TextView = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 10f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(3), dp(8), dp(3), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        navDock.addView(navItem("⌂\\nHOME") { scroll.smoothScrollTo(0, 0) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("✧\\nSTUDIO") { FridayVideoGenerator.show(this) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("◷\\nAUTO") { startActivity(Intent(this, FridayAutomationActivity::class.java)) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("◇\\nAGENTS") { startActivity(Intent(this, FridayAgentHubActivity::class.java)) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("▥\\nANALYTICS") {
            FridayYoutubeController.analytics(this) { message ->
                runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
            }
        }, LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("▦\\nTOOLS") { drawerScroll.visibility = android.view.View.VISIBLE },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("♛\\nPRO") { startActivity(Intent(this, FridayProEditorActivity::class.java)) },
            LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(navDock, android.widget.FrameLayout.LayoutParams(-1, dp(62), Gravity.BOTTOM).apply {
            setMargins(dp(10), 0, dp(10), dp(6))
        })
        root.addView(drawerScroll, android.widget.FrameLayout.LayoutParams(dp(340), -1, Gravity.START))
        setContentView(root)
        tapTts = TextToSpeech(this) { result ->
            tapTtsReady = result == TextToSpeech.SUCCESS
            if (tapTtsReady) {
                val index = if (::languageSpinner.isInitialized) languageSpinner.selectedItemPosition.coerceIn(languageLocales.indices) else 0
                val languageResult = tapTts?.setLanguage(Locale.forLanguageTag(languageLocales[index]))
                if (languageResult == TextToSpeech.LANG_MISSING_DATA || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tapTts?.language = Locale("en", "IN")
                }
            }
        }
        handleSharedVideo(intent)
        handleVoiceAction(intent)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FridayYoutubeController.BANNER_PICKER_REQUEST &&
            resultCode == android.app.Activity.RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
            FridayYoutubeController.uploadBanner(this, uri)
        }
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
        if (requestCode == 4103) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
            else announce("Microphone permission nahi mila. FRIDAY voice use nahi kar sakta.")
            return
        }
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
                val secret = field.text.toString().lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")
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

    private fun openApp(packageName: String, spokenName: String = "App") {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch == null) announce(spokenName + " installed nahi hai.")
        else {
            startActivity(launch)
            announce(spokenName + " khol raha hoon.")
        }
    }

    private fun openInstagramProfile() {
        val launch = packageManager.getLaunchIntentForPackage("com.instagram.android")
        if (launch == null) {
            announce("Instagram install nahi hai.")
            return
        }
        runCatching {
            startActivity(launch)
            announce("Instagram khol raha hoon. Profile tab open karne ki koshish karta hoon.")
            android.os.Handler(mainLooper).postDelayed({
                val service = FridayAccessibilityService.instance
                val tapped = service?.clickVisibleLabel("Profile") == true ||
                    service?.clickVisibleLabel("Profile tab") == true
                announce(if (tapped) "Instagram profile khul gaya." else
                    "Instagram khul gaya. Profile tab nahi mila; Accessibility permission check karo ya khud tap karo.")
            }, 1800)
        }.onFailure { announce("Instagram open nahi ho paya.") }
    }

    private fun normalizeVoiceText(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim().replace(Regex("""\s+"""), " ")

    private fun announce(message: String) {
        if (::status.isInitialized) status.text = message
        if (tapTtsReady) {
            val index = if (::languageSpinner.isInitialized) languageSpinner.selectedItemPosition.coerceIn(languageLocales.indices) else 0
            val result = tapTts?.setLanguage(Locale.forLanguageTag(languageLocales[index]))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tapTts?.language = Locale("en", "IN")
            }
            tapTts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "friday_tap_reply")
        }
    }

    private fun openGoogleFlow() {
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY • Google Flow")
            .setMessage("Google Flow official AI video workspace khulega. Flow ka public developer API available nahi hai, isliye FRIDAY uske andar background mein generation start nahi karta. Flow mein clip export karke Share → FRIDAY karo; app us video ko Movies/FRIDAY mein import karega. Google account, country access aur Flow credits/plan rules apply ho sakte hain.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open Google Flow") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://labs.google/fx/tools/flow")))
            }.show()
    }

    private fun openFreeRendererWorkflow() {
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY • Free Shorts Renderer")
            .setMessage("Ye free template-based renderer 20–45 second ka caption-motion MP4 aur thumbnail banata hai. Ye AI-generated scenes ya lip-sync nahi banata, aur YouTube par khud upload nahi karta. GitHub Actions mein sign in karke Run workflow choose karna hoga.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open GitHub Actions") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/smartadil35-jpg/Friday-Ai/actions/workflows/friday-free-video.yml")))
            }.show()
    }

    private fun openAgentHubFromVoice(agentId: String, rawText: String) {
        startActivity(Intent(this, FridayAgentHubActivity::class.java).apply {
            putExtra("agent_id", agentId)
            putExtra("task", rawText)
        })
    }

    private fun handleTapVoiceCommand(rawText: String) {
        val phrase = normalizeVoiceText(rawText)
            .removePrefix("friday ").removePrefix("फ्राइडे ").removePrefix("فرائیڈے ").trim()
        if (phrase.isBlank()) {
            announce("Command samajh nahi aayi. Dobara bolo.")
            return
        }
        when {
            listOf("instagram", "insta", "इंस्टाग्राम", "انسٹاگرام").any { phrase.contains(it) } &&
                listOf("profile", "meri profile", "my profile", "प्रोफाइल", "پروفائل").any { phrase.contains(it) } ->
                openInstagramProfile()
            listOf("instagram", "insta", "इंस्टाग्राम").any { phrase.contains(it) } &&
                listOf("post", "reel", "caption", "hashtags", "calendar", "schedule", "content", "पोस्ट", "रील").any { phrase.contains(it) } ->
                openAgentHubFromVoice("instagram_manager", rawText)
            listOf("facebook", "fb page", "فیس بک").any { phrase.contains(it) } &&
                listOf("post", "reel", "caption", "hashtags", "calendar", "schedule", "content", "पोस्ट").any { phrase.contains(it) } ->
                openAgentHubFromVoice("facebook_manager", rawText)
            (listOf("twitter", "tweet", "tweets", "thread", "x post", "x thread", "x.com").any { phrase.contains(it) }) &&
                listOf("post", "tweet", "thread", "reply", "publish", "draft", "caption", "banao", "बनाओ").any { phrase.contains(it) } ->
                openAgentHubFromVoice("x_twitter_manager", rawText)
            listOf("upwork", "freelancer", "freelancing").any { phrase.contains(it) } &&
                listOf("project", "proposal", "profile", "job", "client", "find", "banao").any { phrase.contains(it) } ->
                openAgentHubFromVoice("upwork_freelancer", rawText)
            listOf("website", "web app", "site").any { phrase.contains(it) } &&
                listOf("banao", "create", "make", "build", "design", "developer").any { phrase.contains(it) } ->
                openAgentHubFromVoice("website_developer", rawText)
            listOf("upload latest video", "latest video upload", "upload latest", "video upload karo", "वीडियो अपलोड करो", "लेटेस्ट वीडियो अपलोड", "تازہ ویڈیو اپلوڈ").any { phrase.contains(it) } -> {
                announce("Latest Gallery video ke liye upload preview khol raha hoon.")
                handleVoiceAction(Intent(this, MainActivity::class.java).apply { action = FridayYoutubeController.ACTION_UPLOAD_LATEST })
            }
            listOf("youtube connect", "connect youtube", "youtube jodo", "यूट्यूब जोड़ो", "یوٹیوب جوڑو").any { phrase.contains(it) } ->
                FridayYoutubeController.connect(this) { announce(it) }
            listOf("youtube analytics", "channel analytics", "youtube ke views", "चैनल एनालिटिक्स").any { phrase.contains(it) } ->
                FridayYoutubeController.analytics(this) { announce(it) }
            listOf("channel status", "mera channel check", "my channel status", "चैनल चेक").any { phrase.contains(it) } ->
                FridayYoutubeController.checkChannel(this) { announce(it) }
            listOf("google flow", "flow mein video banao", "open flow", "flow kholo").any { phrase.contains(it) } ->
                openGoogleFlow()
            listOf("youtube banner upload", "upload channel banner", "banner upload", "youtube banner change").any { phrase.contains(it) } ->
                FridayYoutubeController.chooseBanner(this)
            listOf("channel professional", "youtube channel setup", "channel branding", "channel professional banao", "youtube auto setup").any { phrase.contains(it) } ->
                FridayYoutubeController.prepareBranding(this)
            phrase.contains("youtube controller") ->
                FridayYoutubeController.show(this)
            listOf("whatsapp", "واٹس ایپ", "व्हाट्सएप").any { phrase.contains(it) } -> openApp("com.whatsapp", "WhatsApp")
            listOf("chrome", "browser", "ब्राउज़र", "کروم").any { phrase.contains(it) } -> openApp("com.google.android.chrome", "Chrome")
            listOf("maps", "map", "नक्शा", "گوگل میپس").any { phrase.contains(it) } -> openApp("com.google.android.apps.maps", "Maps")
            listOf("gmail", "जीमेल", "جی میل").any { phrase.contains(it) } -> openApp("com.google.android.gm", "Gmail")
            listOf("telegram", "टेलीग्राम", "ٹیلیگرام").any { phrase.contains(it) } -> openApp("org.telegram.messenger", "Telegram")
            listOf("contacts", "contact", "कॉन्टैक्ट", "رابطے").any { phrase.contains(it) } ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI)); announce("Contacts khol raha hoon.") }
                    .onFailure { announce("Contacts open nahi ho paye.") }
            listOf("instagram", "insta", "इंस्टाग्राम", "انسٹاگرام").any { phrase.contains(it) } -> openApp("com.instagram.android", "Instagram")
            phrase.contains("youtube") || phrase.contains("यूट्यूब") || phrase.contains("یوٹیوب") -> openApp("com.google.android.youtube", "YouTube")
            phrase.contains("camera") || phrase.contains("कैमरा") || phrase.contains("کیمرا") -> openCamera()
            phrase.contains("settings") || phrase.contains("सेटिंग") || phrase.contains("ترتیبات") ->
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            listOf("gallery", "latest video", "newest video", "गैलरी", "ویڈیو ڈھونڈو").any { phrase.contains(it) } -> chooseVideo()
            listOf("export", "save video", "video save", "ایکسپورٹ", "محفوظ", "निर्यात", "सेव").any { phrase.contains(it) } -> exportSelectedVideo()
            listOf("go home", "home", "होम", "گھر").any { phrase == it || phrase.endsWith(" " + it) } ->
                announce(if (FridayAccessibilityService.instance?.goHome() == true) "Home screen khol raha hoon." else "Home action ke liye FRIDAY Accessibility enable karo.")
            listOf("go back", "back", "पीछे", "واپس").any { phrase == it || phrase.endsWith(" " + it) } ->
                announce(if (FridayAccessibilityService.instance?.goBack() == true) "Back." else "Back action ke liye FRIDAY Accessibility enable karo.")
            listOf("recent apps", "recents", "हाल के ऐप", "حالیہ ایپس").any { phrase.contains(it) } ->
                announce(if (FridayAccessibilityService.instance?.showRecents() == true) "Recent apps khol raha hoon." else "FRIDAY Accessibility enable karo.")
            (phrase.contains("video") || phrase.contains("वीडियो") || phrase.contains("ویڈیو")) &&
                listOf("edit", "editing", "trim", "cut", "crop", "merge", "edit karo", "एडिट").any { phrase.contains(it) } ->
                FridayEditorAgent.show(this, rawText)
            (phrase.contains("video") || phrase.contains("वीडियो") || phrase.contains("ویڈیو")) &&
                listOf("create", "make", "generate", "banao", "bana", "banana", "बनाओ", "بناؤ").any { phrase.contains(it) } ->
                FridayVideoGenerator.show(this, rawText)
            else -> {
                if (!FridayAiSession.isReady()) {
                    announce("Pehle AI Brain mein ek baar owner login karo. Phir FRIDAY tumhari request samajh kar suitable agent choose karega.")
                    FridayBrain.show(this)
                } else {
                    status.text = "FRIDAY AI tumhari request samajh raha hai…"
                    FridayAiSession.ask(rawText) { answer ->
                        runOnUiThread { announce(answer) }
                    }
                }
            }
        }
    }

    private fun openCamera() {
        runCatching { startActivity(Intent("android.media.action.IMAGE_CAPTURE")) }
            .onFailure { status.text = "Camera app open nahi ho paya." }
    }

    private fun releaseTapRecognizer() {
        val current = tapRecognizer
        tapRecognizer = null
        runCatching { current?.destroy() }
    }

    private fun showTapVoiceDialog() {
        val message = TextView(this).apply {
            text = "FRIDAY sun raha hai…\nApni command bolo."
            textSize = 17f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(28), dp(26), dp(28))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY  •  VOICE COMMAND")
            .setView(message)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                releaseTapRecognizer()
                tapVoiceDialog = null
                tapVoiceDialogText = null
                dialog.dismiss()
                announce("Voice command cancel kar diya.")
            }
        }
        dialog.setOnCancelListener {
            releaseTapRecognizer()
            tapVoiceDialog = null
            tapVoiceDialogText = null
        }
        tapVoiceDialogText = message
        tapVoiceDialog = dialog
        dialog.show()
    }

    private fun closeTapVoiceDialog() {
        val dialog = tapVoiceDialog
        tapVoiceDialog = null
        tapVoiceDialogText = null
        dialog?.dismiss()
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            announce("Is phone par speech recognition available nahi hai.")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4103)
            return
        }
        releaseTapRecognizer()
        val selectedIndex = languageSpinner.selectedItemPosition.coerceIn(languageLocales.indices)
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        tapRecognizer = recognizer
        status.text = "FRIDAY sun raha hai… Apni command bolo."
        showTapVoiceDialog()
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { runOnUiThread { status.text = "FRIDAY sun raha hai…"; tapVoiceDialogText?.text = "FRIDAY sun raha hai…\nApni command bolo." } }
            override fun onBeginningOfSpeech() { runOnUiThread { status.text = "Awaaz mil gayi. FRIDAY samajh raha hai…"; tapVoiceDialogText?.text = "Awaaz mil gayi.\\nFRIDAY samajh raha hai…" } }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { runOnUiThread { status.text = "FRIDAY command process kar raha hai…" } }
            override fun onError(error: Int) {
                runOnUiThread {
                    releaseTapRecognizer()
                    closeTapVoiceDialog()
                    val message = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Awaaz clear nahi mili. Mic dabakar dobara bolo."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech service ke liye internet connection check karo."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission allow karo."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service busy hai. Ek baar phir try karo."
                        else -> "Voice recognition error (" + error + "). Dobara try karo."
                    }
                    announce(message)
                }
            }
            override fun onResults(results: Bundle?) {
                val alternatives = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                runOnUiThread {
                    releaseTapRecognizer()
                    closeTapVoiceDialog()
                    val recognized = alternatives.firstOrNull { it.isNotBlank() }.orEmpty()
                    if (recognized.isBlank()) announce("Command samajh nahi aayi. Dobara bolo.")
                    else {
                        status.text = "Tumne kaha: " + recognized
                        handleTapVoiceCommand(recognized)
                    }
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageLocales[selectedIndex])
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        runCatching { recognizer.startListening(intent) }.onFailure {
            releaseTapRecognizer()
            announce("Voice start nahi ho payi: " + (it.message ?: "speech service error"))
        }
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

    override fun onDestroy() {
        releaseTapRecognizer()
        closeTapVoiceDialog()
        tapTts?.stop()
        tapTts?.shutdown()
        tapTts = null
        super.onDestroy()
    }
}