package com.friday.videostudio

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Small, user-authorized companion panel shown after the FRIDAY wake word. */
object FridayFloatingWindow {
    private var windowManager: WindowManager? = null
    private var panel: android.view.View? = null

    fun show(context: Context, message: String) {
        if (Build.VERSION.SDK_INT < 23 || !Settings.canDrawOverlays(context)) return
        val app = context.applicationContext
        val manager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = manager
        if (panel != null) {
            (panel?.findViewWithTag<TextView>("friday_message"))?.text = message
            return
        }

        val container = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 12, 12, 12)
            background = GradientDrawable().apply {
                setColor(Color.rgb(5, 20, 36))
                cornerRadius = 48f
                setStroke(2, Color.rgb(0, 205, 230))
            }
            elevation = 12f
        }
        val label = TextView(app).apply {
            tag = "friday_message"
            text = message
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 14, 0)
            setOnClickListener {
                val launch = Intent(app, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { app.startActivity(launch) }
                hide()
            }
        }
        val close = TextView(app).apply {
            text = "×"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(100, 225, 245))
            setPadding(12, 0, 8, 0)
            contentDescription = "Close FRIDAY floating panel"
            setOnClickListener { hide() }
        }
        container.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(close, LinearLayout.LayoutParams(-2, -2))
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 72
        }
        runCatching {
            manager.addView(container, params)
            panel = container
        }
    }

    fun hide() {
        val current = panel ?: return
        runCatching { windowManager?.removeView(current) }
        panel = null
    }
}
