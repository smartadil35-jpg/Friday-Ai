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
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languageLabels)
            setSelection(0)
        }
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
            text = "AI COMMAND CENTER"
            textSize = 9f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(255, 108, 225))
        })
        top.addView(actionButton("☰") {
            drawerScroll.visibility = if (drawerScroll.visibility == android.view.View.VISIBLE)
                android.view.View.GONE else android.view.View.VISIBLE
        }, LinearLayout.LayoutParams(dp(54), dp(48)).apply { marginEnd = dp(10) })
        top.addView(brand)
        top.addView(TextView(this).apply {
            text = "♛ OWNER: ADIL"
            textSize = 9f
            setTextColor(Color.WHITE)
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(58, 7, 56)); cornerRadius = dp(30).toFloat()
                setStroke(dp(1), Color.rgb(255, 55, 215))
            }
            setOnClickListener { showOwnerModeDialog() }
        })
        content.addView(top)
        content.addView(TextView(this).apply {
            text = "V3.0 ULTIMATE  /  AI • VOICE • DEVICE • CREATION"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(255, 99, 225))
            setPadding(0, dp(8), 0, dp(14))
        })

        // FRIDAY v3.0 ULTIMATE — reference-led native home dashboard.
        val heroCard = panel().apply {
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(TextView(this).apply {
            text = "FRIDAY  •  AI COMMAND CENTER"
            textSize = 11f
            letterSpacing = 0.09f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 119, 229))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        heroTop.addView(TextView(this).apply {
            text = "♛ OWNER MODE"
            textSize = 9f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(54, 9, 51))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(255, 50, 205))
            }
            setOnClickListener { showOwnerModeDialog() }
        })
        heroCard.addView(heroTop)
        val heroSource = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.friday_reference_hero)
        val heroLeft = (heroSource.width * 0.07f).toInt()
        val heroCropTop = (heroSource.height * 0.045f).toInt()
        val heroRight = (heroSource.width * 0.93f).toInt()
        val heroBottom = (heroSource.height * 0.97f).toInt()
        val heroPortrait = android.graphics.Bitmap.createBitmap(
            heroSource, heroLeft, heroCropTop,
            (heroRight - heroLeft).coerceAtLeast(1),
            (heroBottom - heroCropTop).coerceAtLeast(1)
        )
        heroSource.recycle()
        val heroImage = android.widget.ImageView(this).apply {
            setImageBitmap(heroPortrait)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            contentDescription = "FRIDAY central female android and holographic globe artwork"
            setBackgroundColor(Color.rgb(6, 2, 12))
        }
        heroCard.addView(heroImage, LinearLayout.LayoutParams(-1, dp(320)))
        heroCard.addView(TextView(this).apply {
            text = "NEURAL CORE  •  V3.0 ULTIMATE  •  VOICE / DEVICE / CREATION"
            textSize = 9f
            gravity = Gravity.CENTER
            letterSpacing = 0.06f
            setTextColor(Color.rgb(255, 128, 229))
            setPadding(0, dp(8), 0, dp(2))
        })
        content.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Central voice command bar. Speech uses the user's saved language selection.
        val voiceDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT
                colors = intArrayOf(Color.rgb(83, 7, 79), Color.rgb(12, 5, 25))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(255, 55, 215))
            }
        }
        voiceDock.addView(actionButton("◉ VISION") { chooseVideo() },
            LinearLayout.LayoutParams(0, dp(46), 0.85f).apply { marginEnd = dp(5) })
        voiceDock.addView(actionButton("🎙  TAP TO TALK TO FRIDAY") { listen() },
            LinearLayout.LayoutParams(0, dp(52), 1.9f).apply { marginStart = dp(3); marginEnd = dp(3) })
        voiceDock.addView(actionButton("CAMERA") { openCamera() },
            LinearLayout.LayoutParams(0, dp(46), 0.85f).apply { marginStart = dp(5) })
        content.addView(voiceDock, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(4)
        })
        val languageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("HINGLISH", "HINDI", "URDU", "ENGLISH").forEachIndexed { index, label ->
            val languageButton = actionButton(label) {
                languageSpinner.setSelection(index)
                announce("FRIDAY voice language set to $label")
            }.apply {
                textSize = 8f
                minHeight = dp(34)
                minimumHeight = dp(34)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            languageRow.addView(languageButton, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                if (index > 0) marginStart = dp(4)
                if (index < 3) marginEnd = dp(4)
            })
        }
        content.addView(languageRow, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(4)
        })
        content.addView(TextView(this).apply {
            text = "Select a language, then tap to speak. Background wake-word needs microphone permission."
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(225, 177, 222))
            setPadding(0, dp(4), 0, dp(12))
        })

        // Live activity is driven by the existing FRIDAY status callbacks.
        val liveCard = panel()
        liveCard.addView(sectionTitle("LIVE ACTIVITY  •  FRIDAY"))
        status = TextView(this).apply {
            text = if (FridayAiSession.isReady())
                "FRIDAY AI Brain connected. Waiting for your next command."
            else
                "FRIDAY is standing by. Connect AI Brain and set your owner passphrase for protected listening."
            textSize = 12f
            setTextColor(Color.rgb(250, 230, 248))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        liveCard.addView(status)
        content.addView(liveCard, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })

        // Real device values only. Android does not expose ordinary app CPU/GPU telemetry.
        val activityManager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val memoryInfo = android.app.ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val ramUsedPct = if (memoryInfo.totalMem > 0L)
            (((memoryInfo.totalMem - memoryInfo.availMem).toDouble() / memoryInfo.totalMem.toDouble()) * 100.0).toInt()
        else 0
        val storageStats = android.os.StatFs(filesDir.absolutePath)
        val freeStorage = android.text.format.Formatter.formatFileSize(this, storageStats.availableBytes)
        val aiReady = FridayAiSession.isReady()
        val phraseReady = !voicePrefs.getString("owner_hash", null).isNullOrBlank()
        val micReady = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val deviceReady = FridayAccessibilityService.instance != null

        // Small, original neon illustrations are drawn natively for each feature card.
        // They are real Android artwork, not a screenshot pasted into the dashboard.
        fun featureArtwork(kind: String, accent: Int): android.view.View =
            object : android.view.View(this) {
                private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: android.graphics.Canvas) {
                    super.onDraw(canvas)
                    val w = width.toFloat()
                    val h = height.toFloat()
                    if (w <= 0f || h <= 0f) return
                    val cx = w / 2f
                    val cy = h / 2f
                    val unit = minOf(w, h)
                    val bg = android.graphics.RectF(0f, 0f, w, h)
                    p.style = android.graphics.Paint.Style.FILL
                    p.shader = android.graphics.LinearGradient(0f, 0f, w, h,
                        intArrayOf(Color.rgb(48, 7, 54), Color.rgb(8, 8, 24)),
                        null, android.graphics.Shader.TileMode.CLAMP)
                    canvas.drawRoundRect(bg, dp(13).toFloat(), dp(13).toFloat(), p)
                    p.shader = null
                    p.color = accent
                    p.alpha = 35
                    canvas.drawCircle(cx, cy, unit * 0.43f, p)
                    p.alpha = 255
                    p.style = android.graphics.Paint.Style.STROKE
                    p.strokeWidth = dp(1).toFloat() * 1.2f
                    canvas.drawCircle(cx, cy, unit * 0.39f, p)
                    p.alpha = 110
                    p.strokeWidth = dp(1).toFloat() * 0.8f
                    canvas.drawCircle(cx, cy, unit * 0.31f, p)
                    p.alpha = 255
                    p.style = android.graphics.Paint.Style.STROKE
                    p.strokeWidth = dp(2).toFloat()
                    p.strokeCap = android.graphics.Paint.Cap.ROUND
                    p.strokeJoin = android.graphics.Paint.Join.ROUND
                    val s = unit / 64f
                    canvas.save()
                    canvas.translate(cx, cy)
                    canvas.scale(s, s)
                    fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                        canvas.drawLine(x1, y1, x2, y2, p)
                    }
                    fun circle(x: Float, y: Float, r: Float, fill: Boolean = false) {
                        p.style = if (fill) android.graphics.Paint.Style.FILL else android.graphics.Paint.Style.STROKE
                        canvas.drawCircle(x, y, r, p)
                        p.style = android.graphics.Paint.Style.STROKE
                    }
                    fun rr(l: Float, t: Float, r: Float, b: Float, radius: Float, fill: Boolean = false) {
                        p.style = if (fill) android.graphics.Paint.Style.FILL else android.graphics.Paint.Style.STROKE
                        canvas.drawRoundRect(l, t, r, b, radius, radius, p)
                        p.style = android.graphics.Paint.Style.STROKE
                    }
                    when (kind) {
                        "agents", "learning" -> {
                            circle(0f, -1f, 12f)
                            circle(-5f, -3f, 2.5f, true); circle(5f, -3f, 2.5f, true)
                            line(-8f, 5f, -3f, 8f); line(-3f, 8f, 3f, 8f); line(3f, 8f, 8f, 5f)
                            listOf(-1, 0, 1).forEach { i ->
                                val x = i * 15f
                                line(x, -19f, x, -14f); circle(x, -22f, 2f, true)
                            }
                            if (kind == "learning") {
                                line(-19f, 17f, 0f, 21f); line(0f, 21f, 19f, 17f)
                                line(0f, 21f, 0f, 12f)
                            }
                        }
                        "monitor" -> {
                            rr(-17f, -16f, 17f, 13f, 4f)
                            line(-6f, 13f, -6f, 19f); line(6f, 13f, 6f, 19f); line(-11f, 20f, 11f, 20f)
                            line(-11f, 5f, -5f, -2f); line(-5f, -2f, 1f, 3f); line(1f, 3f, 10f, -8f)
                            circle(10f, -8f, 2f, true)
                        }
                        "video" -> {
                            rr(-19f, -14f, 19f, 15f, 4f)
                            line(-12f, -14f, -7f, -20f); line(-2f, -14f, 3f, -20f); line(8f, -14f, 13f, -20f)
                            val path = android.graphics.Path().apply {
                                moveTo(-4f, -7f); lineTo(9f, 0f); lineTo(-4f, 7f); close()
                            }
                            p.style = android.graphics.Paint.Style.FILL
                            canvas.drawPath(path, p)
                            p.style = android.graphics.Paint.Style.STROKE
                        }
                        "voice" -> {
                            rr(-6f, -20f, 6f, 9f, 6f)
                            canvas.drawArc(-13f, -7f, 13f, 17f, 0f, 180f, false, p)
                            line(0f, 17f, 0f, 22f); line(-8f, 22f, 8f, 22f)
                            listOf(0, 1, 2, 3, 4).forEach { i ->
                                val x = -22f + i * 11f
                                val bar = floatArrayOf(6f, 12f, 18f, 12f, 6f)[i]
                                line(x, -bar / 2f, x, bar / 2f)
                            }
                        }
                        "social" -> {
                            val nodes = listOf(-15f to -12f, 15f to -12f, 0f to 15f)
                            line(-15f, -12f, 15f, -12f); line(-15f, -12f, 0f, 15f); line(15f, -12f, 0f, 15f)
                            nodes.forEach { circle(it.first, it.second, 7f, true) }
                            circle(0f, -12f, 2f, true); circle(-15f, -12f, 2f, true); circle(15f, -12f, 2f, true)
                        }
                        "trading" -> {
                            line(-21f, 19f, 21f, 19f); line(-21f, 19f, -21f, -17f)
                            val bars = listOf(-14f to 12f, -5f to 21f, 4f to 29f, 13f to 17f)
                            bars.forEach { (x, top) -> rr(x, 18f-top, x+6f, 18f, 2f, true) }
                            line(-16f, -4f, -6f, -10f); line(-6f, -10f, 3f, -5f); line(3f, -5f, 17f, -17f)
                        }
                        "device" -> {
                            rr(-13f, -22f, 13f, 22f, 5f)
                            line(-5f, -15f, 5f, -15f); circle(0f, 16f, 1.8f, true)
                            line(-7f, -4f, 7f, -4f); line(-7f, 2f, 7f, 2f); line(-7f, 8f, 3f, 8f)
                        }
                        "files" -> {
                            val path = android.graphics.Path().apply {
                                moveTo(-21f, -12f); lineTo(-5f, -12f); lineTo(0f, -6f)
                                lineTo(21f, -6f); lineTo(17f, 17f); lineTo(-19f, 17f); close()
                            }
                            canvas.drawPath(path, p)
                            line(-18f, -1f, 17f, -1f)
                            line(-10f, 6f, 10f, 6f)
                        }
                        "owner" -> {
                            val path = android.graphics.Path().apply {
                                moveTo(0f, -22f); lineTo(18f, -15f); lineTo(16f, 7f)
                                lineTo(0f, 21f); lineTo(-16f, 7f); lineTo(-18f, -15f); close()
                            }
                            canvas.drawPath(path, p)
                            rr(-9f, -2f, 9f, 12f, 3f)
                            canvas.drawArc(-6f, -12f, 6f, 2f, 180f, 180f, false, p)
                            circle(0f, 4f, 2f, true)
                        }
                        else -> {
                            circle(0f, 0f, 16f)
                            circle(0f, 0f, 7f)
                            line(-23f, 0f, -16f, 0f); line(16f, 0f, 23f, 0f)
                            line(0f, -23f, 0f, -16f); line(0f, 16f, 0f, 23f)
                        }
                    }
                    canvas.restore()
                }
            }
        fun featureCard(
            title: String,
            detail: String,
            actionLabel: String,
            accent: Int = Color.rgb(255, 65, 214),
            art: String = "core",
            action: () -> Unit
        ): LinearLayout {
            val card = panel().apply {
                setPadding(dp(11), dp(11), dp(11), dp(10))
                background = android.graphics.drawable.GradientDrawable().apply {
                    orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(Color.rgb(28, 6, 34), Color.rgb(8, 5, 17))
                    cornerRadius = dp(17).toFloat()
                    setStroke(dp(1), accent)
                }
                minimumHeight = dp(142)
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 11f
                letterSpacing = 0.07f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(accent)
                setPadding(0, 0, 0, dp(7))
            })
            val detailRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            detailRow.addView(featureArtwork(art, accent),
                LinearLayout.LayoutParams(dp(62), dp(66)).apply { marginEnd = dp(8) })
            detailRow.addView(TextView(this).apply {
                text = detail
                textSize = 9.2f
                maxLines = 5
                minLines = 3
                setTextColor(Color.rgb(239, 221, 240))
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(detailRow, LinearLayout.LayoutParams(-1, 0, 1f))
            card.addView(actionButton(actionLabel) { action() },
                LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(7) })
            return card
        }

        fun addDashboardRow(first: LinearLayout, second: LinearLayout) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            row.addView(first, LinearLayout.LayoutParams(0, dp(154), 1f).apply {
                marginEnd = dp(5)
            })
            row.addView(second, LinearLayout.LayoutParams(0, dp(154), 1f).apply {
                marginStart = dp(5)
            })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(9)
            })
        }

        content.addView(TextView(this).apply {
            text = "FRIDAY ULTIMATE CONTROL DECK"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 102, 222))
            setPadding(dp(2), dp(5), 0, dp(8))
        })

        addDashboardRow(
            featureCard(
                "✧  AI AGENTS  •  10 SPECIALISTS",
                "Research • Script • Video • Editor • YouTube\nInstagram • Facebook • X • Trading • Upwork",
                "OPEN AGENTS", art = "agents"
            ) { startActivity(Intent(this, FridayAgentHubActivity::class.java)) },
            featureCard(
                "▣  SYSTEM MONITOR",
                "AI Brain: ${if (aiReady) "Connected" else "Sign-in needed"}\nRAM: $ramUsedPct% used\nFree storage: $freeStorage\nBattery and network: live",
                "VIEW LIVE STATUS",
                Color.rgb(65, 190, 255), art = "monitor"
            ) { showSystemMonitor() }
        )

        addDashboardRow(
            featureCard(
                "▤  VIDEO EDITOR PRO",
                "Multi-clip editor • Trim • Crop • Audio\nAI Edit Director and export controls",
                "OPEN VIDEO EDITOR", art = "video"
            ) { startActivity(Intent(this, FridayProEditorActivity::class.java)) },
            featureCard(
                "◉  VOICE ASSISTANT",
                "Microphone: ${if (micReady) "Allowed" else "Permission needed"}\nOwner phrase: ${if (phraseReady) "Configured" else "Not set"}\nHinglish / Hindi / Urdu / English",
                "OWNER PHRASE",
                Color.rgb(65, 190, 255), art = "voice"
            ) { showOwnerPassphraseDialog() }
        )

        addDashboardRow(
            featureCard(
                "◎  SOCIAL AUTOMATION",
                "Instagram • Facebook • X / Twitter\nPrepare posts, Reels, threads and calendars. Publishing needs approved official connections.",
                "OPEN SOCIAL AGENTS", art = "social"
            ) {
                startActivity(Intent(this, FridayAgentHubActivity::class.java)
                    .putExtra("agent_id", "instagram_manager"))
            },
            featureCard(
                "⌁  TRADING & FINANCE",
                "Trading education • Market research\nRisk-aware explainers and finance learning. No automatic trades.",
                "OPEN TRADING",
                Color.rgb(65, 225, 175), art = "trading"
            ) {
                startActivity(Intent(this, FridayAgentHubActivity::class.java)
                    .putExtra("agent_id", "trading"))
            }
        )

        addDashboardRow(
            featureCard(
                "▣  DEVICE CONTROL",
                "Accessibility bridge: ${if (deviceReady) "Enabled" else "Not enabled"}\nPhone actions require Android permission.",
                "OPEN DEVICE SETTINGS",
                Color.rgb(65, 190, 255), art = "device"
            ) { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            featureCard(
                "▰  FILE MANAGEMENT",
                "Import videos from Gallery\nPreview and export approved edits to Movies/FRIDAY.",
                "OPEN GALLERY", art = "files"
            ) { chooseVideo() }
        )

        addDashboardRow(
            featureCard(
                "♛  OWNER PRIVILEGES",
                "Owner phrase protection: ${if (phraseReady) "Configured" else "Setup required"}\nNo in-app subscription is required for the owner.",
                "OWNER SETTINGS",
                Color.rgb(255, 204, 70), art = "owner"
            ) { showOwnerModeDialog() },
            featureCard(
                "✦  LEARNING & GROWTH",
                "Ask FRIDAY AI Brain for explanations, study plans, skills and improvement ideas.",
                "OPEN AI BRAIN",
                Color.rgb(65, 190, 255), art = "learning"
            ) { FridayBrain.show(this) }
        )

        // Quick actions mirror the selected FRIDAY control-room reference.
        content.addView(TextView(this).apply {
            text = "QUICK ACTIONS"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 102, 222))
            setPadding(dp(2), dp(5), 0, dp(8))
        })
        fun quickAction(label: String, action: () -> Unit): Button =
            actionButton(label, action).apply { textSize = 10f; minHeight = dp(42); minimumHeight = dp(42) }
        val quickScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val quickItems = listOf(
            "CREATE VIDEO" to { FridayVideoGenerator.show(this) },
            "EDIT VIDEO" to { startActivity(Intent(this, FridayProEditorActivity::class.java)) },
            "GENERATE AI" to { FridayVideoGenerator.show(this, "Create an original cinematic video with timed scenes and natural dialogue.") },
            "UPLOAD" to { FridayYoutubeController.uploadLatest(this) },
            "AUTO PUBLISH" to { startActivity(Intent(this, FridayAutomationActivity::class.java)) }
        )
        quickItems.forEach { item ->
            quickRow.addView(
                quickAction(item.first) { item.second() }.apply { textSize = 9f; maxLines = 2 },
                LinearLayout.LayoutParams(dp(84), dp(48)).apply { marginEnd = dp(6) }
            )
        }
        quickScroll.addView(quickRow)
        content.addView(quickScroll, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })

        val automationCard = panel()
        automationCard.addView(sectionTitle("DAILY AUTOMATION"))
        automationCard.addView(TextView(this).apply {
            text = "03:00 PM  Research & Script   •   04:00 PM  Video Generation\n05:30 PM  Edit & Quality Check   •   06:00 PM  YouTube Upload Gate\n07:00 PM  Self Improvement"
            textSize = 10f
            setTextColor(Color.rgb(239, 221, 240))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        automationCard.addView(actionButton("OPEN AUTOMATION SCHEDULE  →") {
            startActivity(Intent(this, FridayAutomationActivity::class.java))
        }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
        content.addView(automationCard, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })

        content.addView(TextView(this).apply {
            text = "PROJECTS  •  CONTENT WORKSPACES"
            textSize = 11f
            letterSpacing = 0.1f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 102, 222))
            setPadding(dp(2), dp(3), 0, dp(7))
        })
        val projectScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val projectRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val projectItems = listOf(
            "YOUTUBE SERIES" to "Create an original YouTube series clip",
            "KIDS CARTOON" to "Create a colourful original kids cartoon clip",
            "GAMING" to "Create a gaming Shorts video",
            "FINANCE" to "Create a trader-stories educational video",
            "AI SHORTS" to "Create a vertical AI Shorts video"
        )
        projectItems.forEach { item ->
            val tile = featureCard(item.first, item.second, "OPEN") {
                FridayVideoGenerator.show(this, item.second)
            }
            projectRow.addView(tile, LinearLayout.LayoutParams(dp(168), dp(145)).apply {
                marginEnd = dp(8)
            })
        }
        projectScroll.addView(projectRow)
        content.addView(projectScroll, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        })

        // Attach the complete dashboard before adding the ScrollView to the root.
        // Without this, only the fixed bottom navigation is visible on device.
        scroll.addView(content, android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1).apply {
            bottomMargin = dp(66)
        })

        // Fixed bottom dock mirrors the reference and opens real app destinations.
        val navDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(Color.rgb(37, 6, 44), Color.rgb(7, 3, 13))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(255, 54, 213))
            }
        }
        fun navItem(label: String, action: () -> Unit): TextView = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 7.2f
            maxLines = 2
            includeFontPadding = false
            letterSpacing = 0.01f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(1), dp(5), dp(1), dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        navDock.addView(navItem("⌂\nHOME") { scroll.smoothScrollTo(0, 0) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("◇\nAGENTS") { startActivity(Intent(this, FridayAgentHubActivity::class.java)) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("▣\nSTUDIO") { FridayVideoGenerator.show(this) },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("∞\nAUTO") { startActivity(Intent(this, FridayAutomationActivity::class.java)) },
            LinearLayout.LayoutParams(0, -1, 1f))
        val coreButton = TextView(this).apply {
            text = "F"
            gravity = Gravity.CENTER
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                colors = intArrayOf(Color.rgb(255, 54, 218), Color.rgb(83, 7, 85))
                setStroke(dp(2), Color.rgb(255, 174, 242))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { listen() }
        }
        navDock.addView(coreButton, LinearLayout.LayoutParams(0, dp(44), 1.15f).apply {
            marginStart = dp(2); marginEnd = dp(2)
        })
        navDock.addView(navItem("▥\nDATA") {
            FridayYoutubeController.analytics(this) { message ->
                runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
            }
        }, LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("▦\nTOOLS") { drawerScroll.visibility = android.view.View.VISIBLE },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("▤\nFILES") { chooseVideo() },
            LinearLayout.LayoutParams(0, -1, 1f))
        navDock.addView(navItem("⚙\nSETTINGS") {
            startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
        }, LinearLayout.LayoutParams(0, -1, 1f))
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

    private fun showOwnerModeDialog() {
        val savedHash = voicePrefs.getString("owner_hash", null)
        val savedSalt = voicePrefs.getString("owner_salt", null)
        if (savedHash.isNullOrBlank() || savedSalt.isNullOrBlank()) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Set up FRIDAY Owner Mode")
                .setMessage("Owner Mode abhi configured nahi hai. Pehle apna private passphrase set karo.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Set passphrase") { _, _ -> showOwnerPassphraseDialog() }
                .show()
            return
        }

        val field = EditText(this).apply {
            hint = "Enter your private owner passphrase"
            inputType = 0x00000081
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY • Owner verification")
            .setMessage("Apna saved owner passphrase enter karo.")
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Unlock") { _, _ ->
                val phrase = field.text.toString().lowercase(Locale.ROOT)
                    .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
                    .replace(Regex("\\s+"), " ")
                val salt = runCatching { Base64.decode(savedSalt, Base64.NO_WRAP) }.getOrNull()
                val expected = runCatching { Base64.decode(savedHash, Base64.NO_WRAP) }.getOrNull()
                val valid = if (phrase.isNotBlank() && salt != null && expected != null) {
                    val spec = PBEKeySpec(phrase.toCharArray(), salt, 120000, 256)
                    try {
                        val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                            .generateSecret(spec).encoded
                        java.security.MessageDigest.isEqual(expected, actual)
                    } finally {
                        spec.clearPassword()
                    }
                } else false

                if (valid) {
                    voicePrefs.edit().putBoolean("owner_unlocked", true).apply()
                    android.app.AlertDialog.Builder(this)
                        .setTitle("Owner verification successful")
                        .setMessage("FRIDAY ne tumhara passphrase verify kar liya. Owner session is active on this device.")
                        .setPositiveButton("Continue", null)
                        .show()
                } else {
                    voicePrefs.edit().putBoolean("owner_unlocked", false).apply()
                    Toast.makeText(this, "Incorrect owner passphrase. Try again.", Toast.LENGTH_LONG).show()
                }
            }
            .show()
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

    @Suppress("DEPRECATION")
    private fun showSystemMonitor() {
        val memoryInfo = android.app.ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memoryInfo)
        val ramUsed = memoryInfo.totalMem - memoryInfo.availMem
        val ramPercent = if (memoryInfo.totalMem > 0L)
            (ramUsed * 100L / memoryInfo.totalMem).toInt() else 0
        val storage = android.os.StatFs(filesDir.absolutePath)
        val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryLevel = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batteryScale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (batteryLevel >= 0 && batteryScale > 0)
            "${batteryLevel * 100 / batteryScale}%" else "Unavailable"
        val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
        val activeNetwork = connectivity?.activeNetwork
        val capabilities = if (connectivity != null && activeNetwork != null)
            connectivity.getNetworkCapabilities(activeNetwork) else null
        val network = when {
            capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi connected"
            capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobile data connected"
            capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet connected"
            else -> "No active network detected"
        }
        val ai = if (FridayAiSession.isReady()) "Connected" else "Not signed in"
        val mic = if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            "Allowed" else "Not allowed"
        val phrase = if (!voicePrefs.getString("owner_hash", null).isNullOrBlank()) "Configured" else "Not configured"
        val accessibility = if (FridayAccessibilityService.instance != null) "Enabled" else "Not enabled"
        val message = """
            FRIDAY AI Brain: $ai
            RAM used: $ramPercent% (${android.text.format.Formatter.formatFileSize(this, ramUsed)} / ${android.text.format.Formatter.formatFileSize(this, memoryInfo.totalMem)})
            App-volume free storage: ${android.text.format.Formatter.formatFileSize(this, storage.availableBytes)}
            Battery: $batteryPercent
            Network: $network
            Microphone permission: $mic
            Owner passphrase: $phrase
            FRIDAY Accessibility bridge: $accessibility

            CPU/GPU temperature and utilisation are not exposed to ordinary Android apps here, so FRIDAY does not invent those readings.
        """.trimIndent()
        android.app.AlertDialog.Builder(this)
            .setTitle("FRIDAY • LIVE SYSTEM MONITOR")
            .setMessage(message)
            .setNegativeButton("CLOSE", null)
            .setPositiveButton("ACCESSIBILITY SETTINGS") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .show()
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
            override fun onBeginningOfSpeech() { runOnUiThread { status.text = "Awaaz mil gayi. FRIDAY samajh raha hai…"; tapVoiceDialogText?.text = "Awaaz mil gayi.\nFRIDAY samajh raha hai…" } }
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