package com.friday.videostudio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Lightweight animated FRIDAY HUD. This is a visual dashboard, not a physical hologram. */
class HologramView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private var phase = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val radius = minOf(w, h) * 0.31f

        canvas.drawColor(android.graphics.Color.rgb(3, 12, 24))
        p.color = 0xFF00E5FF.toInt()
        p.alpha = 35
        p.strokeWidth = 1f
        val step = 28f
        var x = 0f
        while (x < w) { canvas.drawLine(x, 0f, x, h, p); x += step }
        var y = 0f
        while (y < h) { canvas.drawLine(0f, y, w, y, p); y += step }

        p.alpha = 190
        p.strokeWidth = 2f
        canvas.drawCircle(cx, cy, radius, p)
        p.alpha = 110
        canvas.drawCircle(cx, cy, radius * 1.22f, p)
        p.alpha = 210
        p.strokeWidth = 3f
        canvas.drawArc(RectF(cx-radius*1.22f, cy-radius*1.22f, cx+radius*1.22f, cy+radius*1.22f),
            phase * 1.8f, 92f, false, p)
        p.color = 0xFF42F5C8.toInt()
        p.strokeWidth = 2f
        canvas.drawArc(RectF(cx-radius*1.08f, cy-radius*1.08f, cx+radius*1.08f, cy+radius*1.08f),
            180f-phase*1.2f, 55f, false, p)

        p.style = Paint.Style.FILL
        p.color = 0xFF00E5FF.toInt()
        p.alpha = 230
        p.textAlign = Paint.Align.CENTER
        p.textSize = 23f
        p.typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.BOLD)
        canvas.drawText("F R I D A Y", cx, cy + 8f, p)
        p.textSize = 9f
        p.alpha = 180
        canvas.drawText("PERSONAL AI SYSTEM  •  ONLINE", cx, cy + 28f, p)

        p.textAlign = Paint.Align.LEFT
        p.textSize = 9f
        p.alpha = 190
        canvas.drawText("VOICE CORE", 16f, 24f, p)
        canvas.drawText("NEURAL LINK", 16f, h - 18f, p)
        canvas.drawText("HUD / 01", w - 62f, 24f, p)

        p.strokeWidth = 2f
        for (i in 0..23) {
            val bx = w - 18f - i * 5f
            val bar = 5f + ((sin((phase + i * 17f) * 0.07f) + 1f) * 9f)
            p.alpha = 100 + (i % 3) * 45
            canvas.drawLine(bx, h - 18f, bx, h - 18f - bar, p)
        }
        p.style = Paint.Style.STROKE
        p.alpha = 150
        val sweepY = (phase % h)
        canvas.drawLine(0f, sweepY, w, sweepY, p)
        phase = (phase + 3f) % h
        postInvalidateDelayed(45)
    }
}
