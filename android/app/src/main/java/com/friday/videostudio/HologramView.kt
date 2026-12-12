package com.friday.videostudio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.sin

/** Animated magenta FRIDAY core HUD. Visual interface only; it is not a physical hologram. */
class HologramView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private var phase = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val radius = minOf(w, h) * 0.30f
        canvas.drawColor(0xFF07030D.toInt())

        // Subtle magenta technical grid.
        paint.color = 0xFFFF28D7.toInt()
        paint.alpha = 22
        paint.strokeWidth = 1f
        var x = 0f
        while (x < w) { canvas.drawLine(x, 0f, x, h, paint); x += 30f }
        var y = 0f
        while (y < h) { canvas.drawLine(0f, y, w, y, paint); y += 30f }

        // Multiple rotating rings and scanning arcs create the reactive core effect.
        paint.color = 0xFFFF20D0.toInt()
        paint.alpha = 44
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, radius * 1.48f, paint)
        paint.style = Paint.Style.STROKE
        paint.alpha = 185
        paint.strokeWidth = 2f
        canvas.drawCircle(cx, cy, radius, paint)
        paint.alpha = 115
        canvas.drawCircle(cx, cy, radius * 1.18f, paint)
        paint.alpha = 220
        paint.strokeWidth = 3f
        canvas.drawArc(RectF(cx-radius*1.42f, cy-radius*1.42f, cx+radius*1.42f, cy+radius*1.42f),
            phase * 1.45f, 104f, false, paint)
        paint.color = 0xFFFF78E8.toInt()
        paint.alpha = 205
        paint.strokeWidth = 2f
        canvas.drawArc(RectF(cx-radius*1.26f, cy-radius*1.26f, cx+radius*1.26f, cy+radius*1.26f),
            185f-phase*1.1f, 62f, false, paint)
        paint.color = 0xFFB700FF.toInt()
        paint.alpha = 180
        canvas.drawArc(RectF(cx-radius*1.08f, cy-radius*1.08f, cx+radius*1.08f, cy+radius*1.08f),
            phase*0.7f, 42f, false, paint)

        // Center FRIDAY mark.
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        paint.alpha = 245
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = minOf(w * 0.095f, 30f)
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        paint.setShadowLayer(18f, 0f, 0f, 0xFFFF21D0.toInt())
        canvas.drawText("FRIDAY", cx, cy + 8f, paint)
        paint.clearShadowLayer()
        paint.textSize = 9f
        paint.alpha = 190
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        canvas.drawText("AI  •  PERSONAL ASSISTANT", cx, cy + 28f, paint)

        // Voice waveform at the base of the core.
        paint.textAlign = Paint.Align.LEFT
        paint.color = 0xFFFF45DB.toInt()
        paint.strokeWidth = 2f
        for (i in 0..32) {
            val bx = cx - 80f + i * 5f
            val wave = 4f + ((sin((phase + i * 13f) * 0.075f) + 1f) * 11f)
            paint.alpha = 100 + (i % 4) * 38
            canvas.drawLine(bx, h - 24f, bx, h - 24f - wave, paint)
        }

        paint.color = 0xFFFF8BEA.toInt()
        paint.alpha = 120
        paint.strokeWidth = 1.5f
        val sweepY = (phase % h)
        canvas.drawLine(0f, sweepY, w, sweepY, paint)
        phase = (phase + 2.4f) % h
        postInvalidateDelayed(45)
    }
}
