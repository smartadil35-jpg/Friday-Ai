package com.friday.videostudio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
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
    private val selectedFridayLogo: Drawable? =
        context.getDrawable(R.drawable.friday_neural_logo)

    private fun drawAndroidAvatar(canvas: Canvas, cx: Float, centerY: Float) {
        val face = RectF(cx - 43f, centerY - 57f, cx + 43f, centerY + 56f)

        paint.style = Paint.Style.FILL
        paint.color = 0x44210D36
        paint.alpha = 255
        paint.setShadowLayer(22f, 0f, 0f, 0xFFFF24D2.toInt())
        canvas.drawOval(face, paint)
        paint.clearShadowLayer()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f
        paint.color = 0xFFFF83E8.toInt()
        paint.alpha = 235
        canvas.drawOval(face, paint)

        // Flowing luminous hair silhouette and side panels.
        val hair = android.graphics.Path().apply {
            moveTo(cx - 43f, centerY - 13f)
            cubicTo(cx - 68f, centerY - 93f, cx + 57f, centerY - 111f, cx + 48f, centerY - 23f)
            cubicTo(cx + 73f, centerY + 22f, cx + 54f, centerY + 69f, cx + 47f, centerY + 82f)
            moveTo(cx - 43f, centerY - 13f)
            cubicTo(cx - 70f, centerY + 22f, cx - 55f, centerY + 63f, cx - 47f, centerY + 82f)
            moveTo(cx - 28f, centerY - 65f)
            cubicTo(cx - 2f, centerY - 86f, cx + 22f, centerY - 80f, cx + 39f, centerY - 58f)
        }
        paint.color = 0xFFFF3AD6.toInt()
        paint.alpha = 220
        paint.strokeWidth = 4f
        canvas.drawPath(hair, paint)

        // Android ear modules.
        paint.color = 0xFFFF5CE2.toInt()
        paint.alpha = 230
        paint.strokeWidth = 3f
        canvas.drawCircle(cx - 48f, centerY + 1f, 11f, paint)
        canvas.drawCircle(cx + 48f, centerY + 1f, 11f, paint)
        paint.color = 0xFFFFB8F2.toInt()
        paint.strokeWidth = 2f
        canvas.drawCircle(cx - 48f, centerY + 1f, 4f, paint)
        canvas.drawCircle(cx + 48f, centerY + 1f, 4f, paint)

        // Brows and calm illuminated eyes.
        paint.color = 0xFFFFB4EF.toInt()
        paint.alpha = 225
        paint.strokeWidth = 2.4f
        canvas.drawArc(RectF(cx - 30f, centerY - 25f, cx - 5f, centerY - 13f), 195f, 150f, false, paint)
        canvas.drawArc(RectF(cx + 5f, centerY - 25f, cx + 30f, centerY - 13f), 195f, 150f, false, paint)
        paint.color = 0xFFFF49DB.toInt()
        paint.strokeWidth = 3f
        canvas.drawLine(cx - 25f, centerY - 4f, cx - 8f, centerY - 4f, paint)
        canvas.drawLine(cx + 8f, centerY - 4f, cx + 25f, centerY - 4f, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        paint.alpha = 240
        canvas.drawCircle(cx - 16f, centerY - 4f, 2.5f, paint)
        canvas.drawCircle(cx + 16f, centerY - 4f, 2.5f, paint)

        // Small bridge, smile and forehead FRIDAY light.
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFFF9CEA.toInt()
        paint.strokeWidth = 1.8f
        canvas.drawLine(cx, centerY + 1f, cx - 3f, centerY + 18f, paint)
        canvas.drawArc(RectF(cx - 18f, centerY + 17f, cx + 18f, centerY + 39f), 12f, 156f, false, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        paint.textSize = 11f
        paint.color = 0xFFFFFFFF.toInt()
        paint.alpha = 240
        paint.setShadowLayer(9f, 0f, 0f, 0xFFFF20D0.toInt())
        canvas.drawText("F", cx, centerY - 36f, paint)
        paint.clearShadowLayer()

        // Neck and shoulders of the holographic android.
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFFF63DF.toInt()
        paint.alpha = 210
        paint.strokeWidth = 3f
        canvas.drawLine(cx - 17f, centerY + 55f, cx - 21f, centerY + 72f, paint)
        canvas.drawLine(cx + 17f, centerY + 55f, cx + 21f, centerY + 72f, paint)
        canvas.drawArc(RectF(cx - 83f, centerY + 59f, cx + 83f, centerY + 151f), 190f, 160f, false, paint)
        paint.color = 0xFFB700FF.toInt()
        paint.strokeWidth = 1.5f
        canvas.drawArc(RectF(cx - 65f, centerY + 73f, cx + 65f, centerY + 145f), 198f, 144f, false, paint)
    }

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

        // Owner-selected female Android mark sits inside the animated pink core.
        // The launcher icon, home header and hologram now share the same logo asset.
        val logo = selectedFridayLogo
        if (logo != null) {
            val logoSize = radius * 1.72f
            val logoRect = RectF(
                cx - logoSize / 2f,
                cy - logoSize / 2f,
                cx + logoSize / 2f,
                cy + logoSize / 2f
            )
            paint.style = Paint.Style.FILL
            paint.alpha = 242
            paint.color = 0xFFFFFFFF.toInt()
            val save = canvas.save()
            canvas.clipRect(logoRect)
            logo.setBounds(
                logoRect.left.toInt(), logoRect.top.toInt(),
                logoRect.right.toInt(), logoRect.bottom.toInt()
            )
            logo.draw(canvas)
            canvas.restoreToCount(save)
        } else {
            drawAndroidAvatar(canvas, cx, cy - 24f)
        }

        // FRIDAY brand badge beneath the holographic avatar.
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        paint.alpha = 245
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = minOf(w * 0.085f, 27f)
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        paint.setShadowLayer(18f, 0f, 0f, 0xFFFF21D0.toInt())
        canvas.drawText("FRIDAY", cx, h - 43f, paint)
        paint.clearShadowLayer()
        paint.textSize = 8f
        paint.alpha = 190
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        canvas.drawText("AI  •  PERSONAL ASSISTANT", cx, h - 29f, paint)

        // Voice waveform at the base of the core.
        paint.textAlign = Paint.Align.LEFT
        paint.color = 0xFFFF45DB.toInt()
        paint.strokeWidth = 2f
        for (i in 0..32) {
            val bx = cx - 80f + i * 5f
            val wave = 4f + ((sin((phase + i * 13f) * 0.075f) + 1f) * 11f)
            paint.alpha = 100 + (i % 4) * 38
            canvas.drawLine(bx, h - 9f, bx, h - 9f - wave * 0.55f, paint)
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
