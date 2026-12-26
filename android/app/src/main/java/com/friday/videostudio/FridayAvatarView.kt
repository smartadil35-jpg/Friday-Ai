package com.friday.videostudio

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import kotlin.math.*

/**
 * FRIDAY's actual animated character is the foreground.
 * Holographic rings are kept behind the portrait so they never replace or hide her.
 */
class FridayAvatarView(context: Context) : FrameLayout(context) {
    private val effects = HoloEffects(context)
    private var state = "idle"
    private var speechOpen = 0f

    init {
        setBackgroundColor(Color.rgb(3, 5, 15))
        addView(effects, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(AvatarPortrait(context), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setSpeechState(speaking: Boolean, openness: Float) {
        speechOpen = openness.coerceIn(0f, 1f)
        if (speaking) setActivityState("speaking")
        else if (state == "speaking") setActivityState("idle")
    }

    fun setActivityState(value: String) {
        state = value.lowercase().let {
            if (it in setOf("idle", "listening", "thinking", "speaking", "success")) it else "idle"
        }
        effects.setState(state, speechOpen)
    }

    fun setAnimationActive(active: Boolean) {
        if (active) effects.start() else effects.stop()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        effects.start()
    }

    override fun onDetachedFromWindow() {
        effects.stop()
        super.onDetachedFromWindow()
    }

    private class AvatarPortrait(context: Context) : View(context) {
        private val movie: Movie? = runCatching {
            context.assets.open("friday_avatar_motion.gif").use { Movie.decodeStream(it) }
        }.getOrNull()
        private val fallback = BitmapFactory.decodeResource(resources, R.drawable.friday_avatar)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
        private var startedAt = 0L

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h * 0.48f
            val maxPortraitHeight = h * 0.64f
            val maxPortraitWidth = w * 0.88f

            val movieWidth = movie?.width()?.takeIf { it > 0 }?.toFloat()
                ?: fallback?.width?.toFloat() ?: 1f
            val movieHeight = movie?.height()?.takeIf { it > 0 }?.toFloat()
                ?: fallback?.height?.toFloat() ?: 1f
            val scale = min(maxPortraitWidth / movieWidth, maxPortraitHeight / movieHeight)
            val drawWidth = movieWidth * scale
            val drawHeight = movieHeight * scale
            val left = cx - drawWidth / 2f
            val top = cy - drawHeight / 2f

            halo.shader = RadialGradient(
                cx, cy, drawHeight * 0.62f,
                intArrayOf(0x553D16A8, 0x222B1680, 0x00101030),
                floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, drawHeight * 0.62f, halo)
            halo.shader = null

            if (movie != null && movie.width() > 0 && movie.height() > 0) {
                if (startedAt == 0L) startedAt = SystemClock.uptimeMillis()
                val duration = movie.duration().takeIf { it > 0 } ?: 1000
                movie.setTime(((SystemClock.uptimeMillis() - startedAt) % duration).toInt())
                canvas.save()
                canvas.translate(left, top)
                canvas.scale(scale, scale)
                movie.draw(canvas, 0f, 0f, paint)
                canvas.restore()
                postInvalidateDelayed(45L)
            } else if (fallback != null) {
                val dest = RectF(left, top, left + drawWidth, top + drawHeight)
                canvas.drawBitmap(fallback, null, dest, paint)
            }
        }
    }

    private class HoloEffects(context: Context) : View(context) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private var mode = "idle"
        private var openness = 0f
        private var running = false
        private var phase = 0f
        private val particles = (0 until 34).map { i ->
            floatArrayOf((i * 73 % 997) / 997f, (i * 191 % 991) / 991f, 1f + (i % 3))
        }

        fun setState(value: String, mouth: Float) {
            mode = value
            openness = mouth
            invalidate()
        }

        fun start() {
            running = true
            postInvalidateOnAnimation()
        }

        fun stop() {
            running = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val t = SystemClock.uptimeMillis() / 1000f
            val cx = w / 2f
            val cy = h * 0.48f
            val radius = min(w, h) * 0.285f
            val speed = when (mode) {
                "listening" -> 1.7f
                "thinking" -> 2.4f
                "speaking" -> 3.1f
                "success" -> 0.8f
                else -> 0.38f
            }
            val pulse = (0.5f + 0.5f * sin(t * 2.2f)).toFloat()

            glow.shader = RadialGradient(
                cx, cy, radius * 1.45f,
                intArrayOf(0x332D0C8A, 0x222B1680, 0x00101030),
                floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius * 1.45f, glow)
            glow.shader = null

            ring.color = 0x778D55E8
            ring.strokeWidth = dp(1.5f)
            canvas.drawCircle(cx, cy, radius, ring)
            ring.color = if (mode == "speaking") 0xCCDAA0FF.toInt() else 0x998B35FF.toInt()
            ring.strokeWidth = dp(2.2f)
            canvas.drawArc(
                RectF(cx - radius * 1.08f, cy - radius * 1.08f, cx + radius * 1.08f, cy + radius * 1.08f),
                phase * speed, 76f, false, ring
            )

            particles.forEachIndexed { i, particle ->
                val angle = i * 2.399 + phase * speed * if (i % 2 == 0) 0.12 else -0.10
                val orbit = radius * (0.82f + particle[0] * 0.42f)
                val x = cx + cos(angle).toFloat() * orbit
                val y = cy + sin(angle).toFloat() * orbit
                dot.color = if (i % 4 == 0) 0xFFFFC36B.toInt() else 0xFFD4A1FF.toInt()
                dot.alpha = (55 + 85 * (0.5 + 0.5 * sin(t * 2.4 + i))).toInt().coerceIn(25, 145)
                canvas.drawCircle(x, y, dp(particle[2]) * (0.6f + 0.4f * pulse), dot)
            }

            if (mode == "speaking") {
                ring.color = 0xBBDDA0FF.toInt()
                ring.strokeWidth = dp(2f)
                for (i in 0..18) {
                    val x = cx - radius * 0.72f + i * (radius * 1.44f / 18f)
                    val bar = dp(2f) + radius * 0.055f * (0.2f + openness) *
                        abs(sin(t * 10 + i * 0.7)).toFloat()
                    canvas.drawLine(x, cy + radius * 1.22f, x, cy + radius * 1.22f - bar, ring)
                }
            }
            phase = (phase + 0.022f) % 360f
            if (running) postInvalidateDelayed(40L)
        }

        private fun dp(value: Float) = value * resources.displayMetrics.density
    }
}