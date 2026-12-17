package com.friday.videostudio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/**
 * Native FRIDAY network map and diagnostics screen.
 * API keys are never requested from or displayed in the Android app.
 */
object FridaySystemMonitor {
    private val worker = Executors.newSingleThreadExecutor()
    private val recentErrors = mutableListOf<String>()

    @Synchronized
    fun recordError(area: String, detail: String) {
        recentErrors.add(0, "${System.currentTimeMillis()} · $area: ${detail.take(300)}")
        while (recentErrors.size > 8) recentErrors.removeAt(recentErrors.lastIndex)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun card(context: Context, accent: Int = Color.rgb(39, 104, 139)): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
            background = GradientDrawable().apply {
                colors = intArrayOf(Color.rgb(8, 29, 49), Color.rgb(8, 19, 36))
                cornerRadius = dp(context, 14).toFloat()
                setStroke(dp(context, 1), accent)
            }
        }

    private fun label(context: Context, value: String, size: Float = 11f, color: Int = Color.rgb(215, 235, 248)) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            setLineSpacing(dp(context, 2).toFloat(), 1f)
        }

    private fun input(context: Context, hintText: String, value: String = "", password: Boolean = false) =
        EditText(context).apply {
            hint = hintText
            setText(value)
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(125, 153, 178))
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(5, 17, 31))
                cornerRadius = dp(context, 9).toFloat()
                setStroke(dp(context, 1), Color.rgb(44, 88, 119))
            }
            if (password) inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

    fun show(context: Context) {
        val prefs = context.getSharedPreferences("friday_brain", Context.MODE_PRIVATE)
        val videoPrefs = context.getSharedPreferences("friday_video", Context.MODE_PRIVATE)
        val activeSessionUrl = FridayAiSession.currentServerUrl().orEmpty()
        val savedUrl = activeSessionUrl.ifBlank {
            prefs.getString("server_url", videoPrefs.getString("server_url", "")).orEmpty()
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 16))
        }
        root.addView(label(context, "NEON NETWORK MAP  •  LIVE BACKEND DIAGNOSTICS", 10f, Color.rgb(94, 221, 245)))
        root.addView(label(context, "Diagnostics uses the same secure login session as AI Brain. Sign in once in AI Brain; no second username or password is needed here.", 10f, Color.rgb(143, 169, 192)))
        val server = input(context, "FRIDAY HTTPS backend URL", savedUrl).apply {
            isEnabled = activeSessionUrl.isBlank()
        }
        root.addView(server)
        val sessionStatus = label(
            context,
            if (FridayAiSession.isReady()) "● SHARED AI SESSION ACTIVE" else "AI Brain sign-in required",
            10f,
            if (FridayAiSession.isReady()) Color.rgb(49, 204, 166) else Color.rgb(225, 158, 65)
        )
        root.addView(sessionStatus)
        val signIn = Button(context).apply {
            text = "Sign in once via AI Brain"
            isAllCaps = false
            setOnClickListener { FridayBrain.show(context) }
        }
        if (!FridayAiSession.isReady()) root.addView(signIn)

        val connect = Button(context).apply {
            text = "Connect & run diagnostics"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                colors = intArrayOf(Color.rgb(8, 135, 166), Color.rgb(72, 76, 179))
                cornerRadius = dp(context, 12).toFloat()
            }
        }
        root.addView(connect, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(context, 8)
            bottomMargin = dp(context, 8)
        })
        val output = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(output)

        val dialog = AlertDialog.Builder(context)
            .setTitle("FRIDAY • Agent Network & Error Monitor")
            .setView(ScrollView(context).apply { addView(root) })
            .setNegativeButton("Close", null)
            .create()
        dialog.show()

        connect.setOnClickListener {
            val base = server.text.toString().trim().trimEnd('/')
            if (!base.startsWith("https://")) {
                addStatus(context, output, "INPUT CHECK", "Valid HTTPS backend URL required.", Color.rgb(220, 158, 65))
                return@setOnClickListener
            }
            val activeBase = FridayAiSession.currentServerUrl()
            val activeToken = FridayAiSession.currentBearerToken()
            if (activeBase != base || activeToken.isNullOrBlank()) {
                addStatus(context, output, "SIGN-IN REQUIRED", "Pehle AI Brain mein ek baar sign in karo. Diagnostics wahi shared session use karega.", Color.rgb(225, 158, 65))
                signIn.visibility = android.view.View.VISIBLE
                return@setOnClickListener
            }
            connect.isEnabled = false
            connect.text = "Checking FRIDAY…"
            output.removeAllViews()
            addStatus(context, output, "CONNECTION", "Connecting to the backend…", Color.rgb(45, 150, 192))

            worker.execute {
                try {
                    val token = FridayAiSession.currentBearerToken()
                        ?.takeIf { FridayAiSession.currentServerUrl() == base }
                        ?: throw IllegalStateException("AI Brain session expired. Sign in once via AI Brain and retry diagnostics.")
                    val health = getJson("$base/health", null)
                    val diagnostics = getJson("$base/system/diagnostics", token)
                    prefs.edit().putString("server_url", base).apply()
                    videoPrefs.edit().putString("server_url", base).apply()

                    (context as? android.app.Activity)?.runOnUiThread {
                        renderDiagnostics(context, output, health, diagnostics)
                        connect.text = "Refresh diagnostics"
                        connect.isEnabled = true
                    }
                } catch (error: Exception) {
                    if (error.message?.contains("HTTP 401") == true) FridayAiSession.clear()
                    recordError("System diagnostics", error.message ?: "Unknown connection error")
                    (context as? android.app.Activity)?.runOnUiThread {
                        output.removeAllViews()
                        addStatus(context, output, "SYSTEM ERROR", error.message ?: "Could not check FRIDAY.", Color.rgb(216, 67, 95))
                        connect.text = "Retry diagnostics"
                        connect.isEnabled = true
                    }
                }
            }
        }
    }

    private fun addStatus(context: Context, target: LinearLayout, title: String, detail: String, accent: Int) {
        val box = card(context, accent)
        box.addView(label(context, title, 9f, accent))
        box.addView(label(context, detail, 12f))
        target.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(context, 7) })
    }

    private fun renderDiagnostics(context: Context, output: LinearLayout, health: JSONObject, data: JSONObject) {
        output.removeAllViews()
        val ai = data.optJSONObject("ai") ?: JSONObject()
        val auth = data.optJSONObject("auth") ?: JSONObject()
        addStatus(context, output, "BACKEND API",
            if (health.optString("status") == "ok") "ONLINE · v${health.optString("version")}" else "UNHEALTHY",
            if (health.optString("status") == "ok") Color.rgb(49, 204, 166) else Color.rgb(225, 74, 100))
        addStatus(context, output, "AI ENGINE",
            if (ai.optBoolean("configured")) "${ai.optString("provider")} · key configured" else "AI provider key missing",
            if (ai.optBoolean("configured")) Color.rgb(49, 204, 166) else Color.rgb(225, 74, 100))
        addStatus(context, output, "SECURE SESSION",
            if (auth.optBoolean("configured")) "LOGIN CONFIGURED · 8 hour session" else "LOGIN NOT CONFIGURED",
            if (auth.optBoolean("configured")) Color.rgb(49, 204, 166) else Color.rgb(225, 158, 65))

        output.addView(label(context, "FRIDAY CORE  →  SPECIALIST NETWORK", 10f, Color.rgb(99, 225, 247)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(context, 10), 0, dp(context, 5))
        })
        val hub = card(context, Color.rgb(126, 93, 224))
        hub.gravity = Gravity.CENTER
        hub.addView(label(context, "◉  F R I D A Y  ◉", 15f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER })
        hub.addView(label(context, "FRIDAY CORE · API CONFIRMED", 8f, Color.rgb(174, 147, 255)).apply { gravity = Gravity.CENTER })
        output.addView(hub)
        val connector = android.view.View(context).apply { setBackgroundColor(Color.rgb(104, 91, 212)) }
        output.addView(connector, LinearLayout.LayoutParams(dp(context, 2), dp(context, 14)).apply { gravity = Gravity.CENTER })

        val agents = data.optJSONArray("agents")
        val lanes = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (agents != null) {
            for (i in 0 until agents.length()) {
                val agent = agents.optJSONObject(i) ?: continue
                val id = agent.optString("id")
                val name = agent.optString("name", id)
                val description = agent.optString("description")
                val glyph = when (id) {
                    "youtube" -> "▶"
                    "coding" -> "GH"
                    "social" -> "◎"
                    "research" -> "⌕"
                    "creative" -> "✦"
                    "trading" -> "↗"
                    "finance" -> "₹"
                    "security" -> "⬡"
                    else -> "F"
                }
                val accent = if (id == "youtube") Color.rgb(244, 65, 84) else Color.rgb(42, 157, 194)
                val node = card(context, accent)
                val heading = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val logo: android.view.View = when (id) {
                    "coding" -> ImageView(context).apply {
                        setImageResource(R.drawable.ic_github)
                        setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(28, 36, 46))
                            cornerRadius = dp(context, 8).toFloat()
                        }
                    }
                    "youtube" -> ImageView(context).apply {
                        setImageResource(R.drawable.ic_youtube)
                        setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(225, 0, 45))
                            cornerRadius = dp(context, 8).toFloat()
                        }
                    }
                    "social" -> ImageView(context).apply {
                        setImageResource(R.drawable.ic_instagram)
                        setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(53, 24, 57))
                            cornerRadius = dp(context, 8).toFloat()
                        }
                    }
                    else -> TextView(context).apply {
                        text = glyph
                        textSize = 15f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(Color.rgb(120, 233, 248))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(11, 49, 72))
                            cornerRadius = dp(context, 8).toFloat()
                        }
                    }
                }
                heading.addView(logo, LinearLayout.LayoutParams(dp(context, 30), dp(context, 30)))
                heading.addView(label(context, name, 10f).apply { setPadding(dp(context, 7), 0, 0, 0); typeface = Typeface.DEFAULT_BOLD })
                node.addView(heading)
                node.addView(label(context, description, 8f, Color.rgb(141, 169, 194)))
                node.addView(label(context, "● REGISTERED", 8f, Color.rgb(91, 225, 190)))
                (if (i % 2 == 0) left else right).addView(node,
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(context, 7); marginEnd = dp(context, 4) })
            }
        }
        lanes.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        lanes.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        output.addView(lanes)
        output.addView(label(context, "${data.optInt("agent_count")} registered specialist profiles. These are orchestrated prompt profiles, not separate autonomous servers.", 9f, Color.rgb(145, 171, 198)))

        output.addView(label(context, "PROVIDER CONFIGURATION", 10f, Color.rgb(99, 225, 247)).apply {
            setPadding(0, dp(context, 12), 0, dp(context, 6))
        })
        val providers = data.optJSONArray("providers")
        if (providers != null) {
            for (i in 0 until providers.length()) {
                val provider = providers.optJSONObject(i) ?: continue
                val configured = provider.optBoolean("configured")
                val statusText = if (configured) "KEY CONFIGURED" else "KEY MISSING"
                addStatus(context, output, provider.optString("name"), statusText,
                    if (configured) Color.rgb(49, 204, 166) else Color.rgb(225, 158, 65))
            }
        }

        output.addView(label(context, "PLATFORM CONNECTIONS", 10f, Color.rgb(99, 225, 247)).apply {
            setPadding(0, dp(context, 12), 0, dp(context, 6))
        })
        addPlatform(context, output, "▶", "YouTube", "DIRECT OAUTH UPLOAD NOT CONNECTED", Color.rgb(244, 0, 45))
        addPlatform(context, output, "◎", "Instagram", "REELS PUBLISHING NOT CONFIGURED", Color.rgb(220, 65, 120))

        output.addView(label(context, "CURRENT WARNINGS", 10f, Color.rgb(99, 225, 247)).apply {
            setPadding(0, dp(context, 12), 0, dp(context, 6))
        })
        val issues = mutableListOf<String>()
        if (!health.optBoolean("ai_configured")) issues.add("AI provider key missing in backend.")
        if (!auth.optBoolean("configured")) issues.add("Secure login secrets are not configured.")
        if (providers != null) {
            for (i in 0 until providers.length()) {
                val p = providers.optJSONObject(i) ?: continue
                if (!p.optBoolean("configured")) issues.add("${p.optString("name")}: key not configured.")
            }
        }
        if (issues.isEmpty()) addStatus(context, output, "NO CONFIGURATION WARNINGS", "No missing provider keys were reported.", Color.rgb(49, 204, 166))
        else issues.forEach { addStatus(context, output, "WARNING", it, Color.rgb(225, 158, 65)) }

        output.addView(label(context, "RECENT ERRORS (THIS APP SESSION)", 10f, Color.rgb(99, 225, 247)).apply {
            setPadding(0, dp(context, 12), 0, dp(context, 6))
        })
        val errors = synchronized(this) { recentErrors.toList() }
        if (errors.isEmpty()) addStatus(context, output, "NO LOCAL ERRORS RECORDED", "Errors from future FRIDAY tasks will appear here.", Color.rgb(60, 121, 159))
        else errors.forEach { addStatus(context, output, "ERROR", it, Color.rgb(225, 74, 100)) }
    }

    private fun addPlatform(context: Context, target: LinearLayout, glyph: String, name: String, state: String, brand: Int) {
        val box = card(context, brand)
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brandIcon = ImageView(context).apply {
            setImageResource(if (name == "YouTube") R.drawable.ic_youtube else R.drawable.ic_instagram)
            setPadding(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
        }
        row.addView(brandIcon, LinearLayout.LayoutParams(dp(context, 38), dp(context, 38)).apply {
            marginEnd = dp(context, 10)
        })
        val text = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label(context, name, 11f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD })
        text.addView(label(context, state, 8f, Color.rgb(255, 199, 126)))
        row.addView(text)
        box.addView(row)
        target.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(context, 7) })
    }

    private fun getJson(endpoint: String, token: String?): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 20000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        return readJson(connection)
    }

    private fun postJson(endpoint: String, body: JSONObject, token: String?): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        connection.outputStream.use {
            it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
        }
        return readJson(connection)
    }

    private fun readJson(connection: HttpURLConnection): JSONObject {
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                throw IllegalStateException("HTTP $code: $detail")
            }
            JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }
}
