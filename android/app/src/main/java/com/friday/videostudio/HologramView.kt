package com.friday.videostudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Animated pink neural HUD inspired by the user's hologram reference. */
class HologramView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val artwork: Bitmap? by lazy { BitmapFactory.decodeResource(resources, R.drawable.friday_hologram_pink) }
    private var phase = 0f
    private var listening = false
    private var audioLevel = 0f

    fun setListening(active: Boolean) {
        listening = active
        invalidate()
    }

    fun setAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.48f
        val base = minOf(w, h) * 0.34f
        val pulse = (0.5f + 0.5f * sin(phase * 0.035f)).toFloat()
        val response = if (listening) 1f else 0.28f
        val energy = (pulse * 0.55f + audioLevel * 0.45f) * response

        canvas.drawColor(0xFF03020A.toInt())
        artwork?.let { bitmap ->
            val scale = maxOf(w / bitmap.width.toFloat(), h / bitmap.height.toFloat())
            val dw = bitmap.width * scale
            val dh = bitmap.height * scale
            paint.style = Paint.Style.FILL
            paint.alpha = 205
            canvas.drawBitmap(bitmap, null, RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f), paint)
            paint.alpha = 255
        }
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(cx, cy, base * 2.25f,
            intArrayOf(0x553A0A35, 0x223B0731, 0x00000000),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        paint.color = 0x25FF38B9
        paint.strokeWidth = 0.7f
        paint.style = Paint.Style.STROKE
        val grid = 30f
        var gx = 0f
        while (gx < w) { canvas.drawLine(gx, 0f, gx, h, paint); gx += grid }
        var gy = 0f
        while (gy < h) { canvas.drawLine(0f, gy, w, gy, paint); gy += grid }

        // Radial data orbit based on the supplied circular hologram image.
        for (ring in 0..4) {
            val r = base * (0.56f + ring * 0.22f) * (1f + energy * 0.025f)
            paint.color = if (ring % 2 == 0) 0xAFFF36BC.toInt() else 0x668E36FF
            paint.strokeWidth = if (ring == 2) 2.3f else 1.0f
            paint.alpha = if (ring == 2) 210 else 110
            canvas.drawCircle(cx, cy, r, paint)
        }

        paint.color = 0xFFFF42C4.toInt()
        paint.strokeWidth = 2.4f
        paint.alpha = 230
        val outer = base * 1.46f
        val bounds = RectF(cx - outer, cy - outer, cx + outer, cy + outer)
        canvas.drawArc(bounds, phase * 1.2f, 105f, false, paint)
        canvas.drawArc(bounds, 185f - phase * 0.7f, 58f, false, paint)
        paint.color = 0xFF9D54FF.toInt()
        canvas.drawArc(RectF(cx - outer * 0.91f, cy - outer * 0.91f,
            cx + outer * 0.91f, cy + outer * 0.91f), 90f + phase, 42f, false, paint)

        // Fine radial scan marks and particles.
        for (i in 0 until 72) {
            val angle = Math.toRadians((i * 5.0) + phase * (if (i % 2 == 0) 0.35 else -0.2))
            val inner = base * 1.18f
            val out = base * (1.24f + (i % 4) * 0.025f)
            val x1 = cx + cos(angle).toFloat() * inner
            val y1 = cy + sin(angle).toFloat() * inner
            val x2 = cx + cos(angle).toFloat() * out
            val y2 = cy + sin(angle).toFloat() * out
            paint.color = if (i % 3 == 0) 0xFFFF66CF.toInt() else 0x668E35FF
            paint.strokeWidth = if (i % 6 == 0) 2f else 0.8f
            paint.alpha = 90 + (i % 5) * 22
            canvas.drawLine(x1, y1, x2, y2, paint)
            if (i % 4 == 0) canvas.drawCircle(x2, y2, 1.7f, paint)
        }

        // Center core and a pulsing energy waveform.
        paint.style = Paint.Style.FILL
        paint.color = 0x552D0B42
        canvas.drawCircle(cx, cy, base * 0.64f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFFF68D2.toInt()
        paint.strokeWidth = 2.4f
        paint.alpha = 225
        canvas.drawCircle(cx, cy, base * (0.52f + energy * 0.045f), paint)

        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFD9F4.toInt()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = base * 0.30f
        paint.typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.BOLD)
        canvas.drawText("F", cx, cy + base * 0.11f, paint)
        paint.textSize = 10.5f
        paint.color = 0xFFFF8BDD.toInt()
        canvas.drawText(if (listening) "FRIDAY  /  LISTENING" else "FRIDAY  /  NEURAL CORE", cx, h * 0.88f, paint)

        val waveY = h * 0.78f
        val count = 44
        val spacing = (w * 0.72f) / count
        paint.color = 0xFFFF55C8.toInt()
        paint.strokeWidth = 2.2f
        for (i in 0 until count) {
            val x = (w - spacing * count) / 2f + i * spacing
            val distance = kotlin.math.abs(i - count / 2f) / (count / 2f)
            val variation = (0.35f + 0.65f * kotlin.math.abs(sin(phase * 0.08f + i * 0.62f)))
            val bar = (5f + 24f * (1f - distance) * variation) * (0.72f + energy * 0.6f)
            canvas.drawLine(x, waveY - bar, x, waveY + bar, paint)
        }

        // Scanning beam moves continuously while the screen remains simple.
        paint.color = 0x35FF45C2
        paint.strokeWidth = 1.2f
        val scanY = (phase * 2.2f) % h
        canvas.drawLine(0f, scanY, w, scanY, paint)
        phase = (phase + 1.8f) % 10000f
        postInvalidateDelayed(40)
    }
}