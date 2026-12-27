package com.friday.videostudio

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen native holographic agent command centre.
 * Agent identities and registration states come from authenticated backend diagnostics.
 * The current API does not expose per-agent execution telemetry, so this screen never
 * invents a running task or execution history.
 */
object FridayCommandCentre {
    private data class Agent(
        val id: String,
        val name: String,
        val description: String,
        val backendStatus: String
    )

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val expected = listOf(
        "research" to "RESEARCH",
        "coding" to "CODING",
        "creative" to "CREATOR",
        "trading" to "TRADING",
        "youtube" to "YOUTUBE",
        "quality" to "QUALITY"
    )

    fun show(context: Context) {
        val activity = context as? android.app.Activity ?: return
        val dialog = Dialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(2, 5, 16))
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 10))
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(activity).apply {
            text = "F  FRIDAY  /  COMMAND CENTRE"
            textSize = 15f
            letterSpacing = .08f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        header.addView(brand, LinearLayout.LayoutParams(0, dp(activity, 42), 1f))
        val system = TextView(activity).apply {
            text = "● CONNECTING"
            textSize = 9f
            setTextColor(Color.rgb(93, 218, 240))
            gravity = Gravity.CENTER
        }
        header.addView(system)
        val close = TextView(activity).apply {
            text = "×"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(activity, 10), 0, dp(activity, 4), 0)
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(close)
        root.addView(header)

        val sub = TextView(activity).apply {
            text = "NEURAL AGENT NETWORK  •  LIVE REGISTERED PROFILES"
            textSize = 9f
            letterSpacing = .10f
            setTextColor(Color.rgb(77, 179, 218))
            setPadding(dp(activity, 2), 0, 0, dp(activity, 5))
        }
        root.addView(sub)

        val network = AgentNetworkView(activity)
        root.addView(network, LinearLayout.LayoutParams(-1, 0, 1f))

        val state = TextView(activity).apply {
            text = "CORE STANDBY  •  Agent execution telemetry not exposed by backend"
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(128, 164, 193))
            setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4), dp(activity, 4))
        }
        root.addView(state)

        val commandRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val command = EditText(activity).apply {
            hint = "Give FRIDAY a command…"
            textSize = 13f
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(100, 135, 160))
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 8), dp(activity, 8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(7, 19, 37))
                cornerRadius = dp(activity, 16).toFloat()
                setStroke(dp(activity, 1), Color.rgb(20, 118, 166))
            }
        }
        commandRow.addView(command, LinearLayout.LayoutParams(0, dp(activity, 46), 1f))
        val send = Button(activity).apply {
            text = "SEND"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            setOnClickListener {
                val message = command.text.toString().trim()
                if (message.isBlank()) {
                    command.error = "Enter a command"
                    return@setOnClickListener
                }
                command.text?.clear()
                state.text = "FRIDAY THINKING…"
                network.setCoreState("thinking")
                FridayAiSession.ask(message) { reply ->
                    activity.runOnUiThread {
                        state.text = reply.take(150)
                        network.setCoreState("success")
                    }
                }
            }
        }
        commandRow.addView(send, LinearLayout.LayoutParams(dp(activity, 74), dp(activity, 46)).apply {
            marginStart = dp(activity, 6)
        })
        root.addView(commandRow)

        val voice = Button(activity).apply {
            text = "◉  OPEN FRIDAY VOICE / AI BRAIN"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setOnClickListener { dialog.dismiss(); FridayBrain.show(activity) }
        }
        root.addView(voice, LinearLayout.LayoutParams(-1, dp(activity, 44)).apply {
            topMargin = dp(activity, 5)
        })

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.rgb(2, 5, 16)
            navigationBarColor = Color.rgb(2, 5, 16)
        }
        dialog.show()
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)

        if (!FridayAiSession.isReady()) {
            system.text = "● SIGN-IN REQUIRED"
            state.text = "Sign in once through FRIDAY AI Brain to load live agent profiles."
            network.setAgents(emptyList(), "SIGN IN REQUIRED")
            return
        }
        val base = FridayAiSession.currentServerUrl().orEmpty()
        val token = FridayAiSession.currentBearerToken().orEmpty()
        system.text = "● AUTHENTICATING"
        io.execute {
            try {
                val connection = (URL("$base/system/diagnostics").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 25000
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val json = try {
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw IllegalStateException("HTTP $code: " + JSONObject(raw).optString("detail"))
                    JSONObject(raw)
                } finally {
                    connection.disconnect()
                }
                val profiles = json.optJSONArray("agents")
                val found = mutableMapOf<String, Agent>()
                if (profiles != null) for (i in 0 until profiles.length()) {
                    val item = profiles.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    if (id.isNotBlank()) found[id] = Agent(
                        id, item.optString("name", id), item.optString("description"),
                        item.optString("status", "registered")
                    )
                }
                val agents = expected.mapNotNull { (id, _) -> found[id] }
                main.post {
                    if (!dialog.isShowing) return@post
                    network.setAgents(agents, "BACKEND CONNECTED")
                    system.text = "● BACKEND CONNECTED"
                    state.text = "${agents.size}/6 profiles registered  •  Idle/running task telemetry unavailable"
                }
            } catch (error: Exception) {
                main.post {
                    if (!dialog.isShowing) return@post
                    system.text = "● CONNECTION ERROR"
                    state.text = error.message?.take(130) ?: "Could not load agent profiles."
                    network.setAgents(emptyList(), "CONNECTION ERROR")
                }
            }
        }

        network.onAgentSelected = { agent ->
            val details = """
                ${agent.name}

                ${agent.description}

                Backend registration: ${agent.backendStatus.uppercase()}
                Current task: Not exposed by the current backend API.
                Execution history: Not exposed by the current backend API.

                This profile is a specialist prompt in FRIDAY's shared AI backend, not a separate always-running server.
            """.trimIndent()
            android.app.AlertDialog.Builder(activity)
                .setTitle("AGENT DETAILS")
                .setMessage(details)
                .setPositiveButton("Ask FRIDAY") { _, _ ->
                    FridayBrain.show(activity)
                }
                .setNegativeButton("Close", null)
                .show()
        }
        network.onCoreSelected = { dialog.dismiss(); FridayBrain.show(activity) }
    }

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private class AgentNetworkView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 4200L
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }
        private var phase = 0f
        private var coreState = "idle"
        private var profiles: List<Agent> = emptyList()
        private var connectionLabel = "WAITING FOR BACKEND"
        var onAgentSelected: ((Agent) -> Unit)? = null
        var onCoreSelected: (() -> Unit)? = null

        init {
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            animator.start()
        }

        fun setAgents(value: List<Agent>, label: String) {
            profiles = value
            connectionLabel = label
            invalidate()
        }

        fun setCoreState(value: String) { coreState = value; invalidate() }

        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }

        private fun glow(color: Int, radius: Float) {
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.8f * density
            paint.maskFilter = android.graphics.BlurMaskFilter(radius * density, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            canvas.drawColor(Color.rgb(2, 5, 16))
            val unit = min(w, h)
            val cx = w * .5f
            val cy = h * .49f
            val orbit = unit * .335f
            val coreR = unit * .145f
            val nodeR = unit * .092f
            val points = (0 until 6).map { index ->
                val angle = (-90.0 + index * 60.0) * PI / 180.0
                cx + cos(angle).toFloat() * orbit to cy + sin(angle).toFloat() * orbit
            }

            // Six energy conduits with moving cyan/violet pulses.
            points.forEachIndexed { index, point ->
                val (x, y) = point
                val color = if (index % 2 == 0) Color.rgb(0, 205, 255) else Color.rgb(157, 79, 255)
                val path = Path().apply {
                    moveTo(cx, cy)
                    cubicTo(cx + (x - cx) * .25f, cy + (y - cy) * .12f,
                        cx + (x - cx) * .76f, cy + (y - cy) * .82f, x, y)
                }
                glow(color, 9f); canvas.drawPath(path, paint)
                paint.maskFilter = null
                paint.color = Color.argb(170, 39, 160, 236)
                paint.strokeWidth = 1.1f * density
                canvas.drawPath(path, paint)
                val t = ((phase + index * .145f) % 1f)
                val px = cx + (x - cx) * t
                val py = cy + (y - cy) * t
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                paint.setShadowLayer(9f * density, 0f, 0f, color)
                canvas.drawCircle(px, py, 3f * density, paint)
                paint.clearShadowLayer()
            }

            // Core rings.
            for (ring in 0..3) {
                val r = coreR * (1.05f + ring * .23f)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (if (ring == 0) 2.2f else 1f) * density
                paint.color = if (ring % 2 == 0) Color.argb(190, 27, 209, 255) else Color.argb(145, 142, 85, 255)
                paint.setShadowLayer((5f + ring * 2f) * density, 0f, 0f, paint.color)
                canvas.drawCircle(cx, cy, r, paint)
                paint.clearShadowLayer()
            }
            val breathe = 1f + .035f * sin(phase * 2f * PI.toFloat())
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(cx, cy, coreR * breathe,
                intArrayOf(Color.rgb(92, 239, 255), Color.rgb(38, 90, 207), Color.rgb(10, 18, 56), Color.TRANSPARENT),
                floatArrayOf(0f, .32f, .78f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, coreR * 1.35f, paint)
            paint.shader = null
            paint.color = Color.rgb(223, 250, 255)
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
            paint.textSize = coreR * .76f
            canvas.drawText("F", cx, cy + coreR * .22f, paint)
            paint.textSize = 8f * density
            paint.color = Color.rgb(116, 228, 255)
            canvas.drawText("FRIDAY CORE", cx, cy + coreR * .62f, paint)
            paint.textSize = 7f * density
            canvas.drawText(coreState.uppercase(), cx, cy + coreR * .82f, paint)

            // Six agent hologram platforms and compact robot glyphs.
            points.forEachIndexed { index, point ->
                val (x, y) = point
                val id = expected[index].first
                val profile = profiles.firstOrNull { it.id == id }
                val name = expected[index].second
                val registered = profile != null
                val color = if (registered) Color.rgb(40, 209, 244) else Color.rgb(118, 133, 154)
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(34, 22, 145, 220)
                paint.setShadowLayer(12f * density, 0f, 0f, color)
                canvas.drawCircle(x, y, nodeR, paint)
                paint.clearShadowLayer()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f * density
                paint.color = color
                canvas.drawCircle(x, y, nodeR, paint)
                canvas.drawOval(x - nodeR * .92f, y + nodeR * .53f, x + nodeR * .92f, y + nodeR * .83f, paint)
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(115, 225, 255)
                canvas.drawRoundRect(x - 8f * density, y - 13f * density, x + 8f * density, y + 1f * density,
                    4f * density, 4f * density, paint)
                paint.color = Color.rgb(2, 20, 38)
                canvas.drawCircle(x - 3f * density, y - 7f * density, 1.4f * density, paint)
                canvas.drawCircle(x + 3f * density, y - 7f * density, 1.4f * density, paint)
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                paint.textSize = 8f * density
                paint.color = Color.WHITE
                canvas.drawText(name, x, y + nodeR * 1.17f, paint)
                paint.textSize = 6.3f * density
                paint.color = if (registered) Color.rgb(94, 225, 190) else Color.rgb(238, 177, 105)
                canvas.drawText(if (registered) "AVAILABLE" else "NOT FOUND", x, y + nodeR * 1.42f, paint)
                paint.textSize = 5.8f * density
                paint.color = Color.rgb(138, 166, 190)
                canvas.drawText("IDLE · NO TASK DATA", x, y + nodeR * 1.65f, paint)
            }
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 7f * density
            paint.color = Color.rgb(91, 154, 191)
            canvas.drawText(connectionLabel, cx, h - 5f * density, paint)
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (event.action != android.view.MotionEvent.ACTION_UP) return true
            val unit = min(width.toFloat(), height.toFloat())
            val cx = width * .5f
            val cy = height * .49f
            val orbit = unit * .335f
            val coreR = unit * .145f
            val nodeR = unit * .12f
            val dx = event.x - cx
            val dy = event.y - cy
            if (dx * dx + dy * dy <= coreR * coreR * 1.7f) {
                onCoreSelected?.invoke()
                return true
            }
            for (index in 0 until 6) {
                val angle = (-90.0 + index * 60.0) * PI / 180.0
                val x = cx + cos(angle).toFloat() * orbit
                val y = cy + sin(angle).toFloat() * orbit
                val tx = event.x - x
                val ty = event.y - y
                if (tx * tx + ty * ty <= nodeR * nodeR) {
                    profiles.firstOrNull { it.id == expected[index].first }?.let { onAgentSelected?.invoke(it) }
                    return true
                }
            }
            return true
        }
    }
}
