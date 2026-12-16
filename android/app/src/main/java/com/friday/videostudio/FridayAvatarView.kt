package com.friday.videostudio

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Animated FRIDAY avatar using the user's approved artwork without regenerating
 * or altering the face image. The whole portrait gently floats/breathes while
 * the overlay adds eyelid blinks, a pulsing chest core, energy glints and TTS mouth motion.
 */
class FridayAvatarView(context: Context) : FrameLayout(context) {
    private val characterLayer = FrameLayout(context)
    private val motionOverlay = MotionOverlay(context)
    private var idleAnimator: ValueAnimator? = null
    private var animatedPortrait: AnimatedImageDrawable? = null

    init {
        setBackgroundColor(0xFF03070D.toInt())

        val portrait = ImageView(context).apply {
            val animated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    ImageDecoder.decodeDrawable(
                        ImageDecoder.createSource(context.assets, "friday_avatar_motion.gif")
                    ) as? AnimatedImageDrawable
                }.getOrNull()
            } else null

            if (animated != null) {
                animated.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                animatedPortrait = animated
                setImageDrawable(animated)
            } else {
                // Older Android versions keep the approved still image as a safe fallback.
                val bitmap = runCatching {
                    val encoded = context.assets.open("friday_avatar_front.b64")
                        .bufferedReader().use { it.readText().trim() }
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
                if (bitmap != null) setImageBitmap(bitmap) else setImageResource(R.drawable.friday_avatar)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "FRIDAY animated AI assistant"
            setBackgroundColor(0xFF03070D.toInt())
        }

        characterLayer.addView(portrait, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        characterLayer.addView(motionOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(characterLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setSpeechState(speaking: Boolean, openness: Float) {
        motionOverlay.setSpeechState(speaking, openness)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animatedPortrait?.start()
        startIdleAnimation()
        motionOverlay.startEffects()
    }

    override fun onDetachedFromWindow() {
        idleAnimator?.cancel()
        idleAnimator = null
        animatedPortrait?.stop()
        motionOverlay.stopEffects()
        super.onDetachedFromWindow()
    }

    private fun startIdleAnimation() {
        if (idleAnimator?.isRunning == true) return
        idleAnimator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 6_400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                val phase = animator.animatedValue as Float
                // No zoom/pulse scaling: keep the portrait at a fixed size.
                // Use a gentle vertical hover only; animate the holographic effects separately.
                // The packaged frame animation moves the character itself; keep only a tiny hover.
                characterLayer.translationY = dp(1.2f) * sin(phase)
                characterLayer.translationX = 0f
                characterLayer.scaleX = 1f
                characterLayer.scaleY = 1f
                characterLayer.rotation = 0f
                motionOverlay.setIdlePhase(phase)
            }
            start()
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private class MotionOverlay(context: Context) : View(context) {
        private var speaking = false
        private var targetOpenness = 0f
        private var idlePhase = 0f
        private var effectsRunning = false
        private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val eyelidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val eyelidLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val mouthRect = RectF()
        private val innerRect = RectF()
        private val eyeRect = RectF()

        fun setSpeechState(isSpeaking: Boolean, openness: Float) {
            speaking = isSpeaking
            targetOpenness = openness.coerceIn(0f, 1f)
            invalidate()
        }

        fun setIdlePhase(phase: Float) {
            idlePhase = phase
            invalidate()
        }

        fun startEffects() {
            effectsRunning = true
            invalidate()
        }

        fun stopEffects() {
            effectsRunning = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return

            // Keep every overlay point aligned with the image's CENTER_CROP transform.
            val scale = max(width / 256f, height / 384f)
            val imageWidth = 256f * scale
            val imageHeight = 384f * scale
            val left = (width - imageWidth) / 2f
            val top = (height - imageHeight) / 2f
            fun px(x: Float) = left + x * scale
            fun py(y: Float) = top + y * scale

            val now = SystemClock.uptimeMillis()
            val pulse = (0.5f + 0.5f * sin(now / 520.0)).toFloat()
            val glowStrength = 0.42f + 0.58f * pulse
            drawChestCore(canvas, px(128f), py(158f), 29f * scale, glowStrength)

            // Independent energy particles orbit the still portrait, so the motion
            // reads as holographic activity rather than a picture zooming in/out.
            val orbit = now / 780f
            drawSpark(canvas, px(128f + 43f * cos(orbit)), py(158f + 25f * sin(orbit)), 2.3f * scale, glowStrength, 0xFFFF38B7.toInt())
            drawSpark(canvas, px(128f + 34f * cos(orbit + 2.1f)), py(158f + 20f * sin(orbit + 2.1f)), 1.8f * scale, 1f - pulse * 0.35f, 0xFF62EDFF.toInt())
            drawSpark(canvas, px(128f + 48f * cos(orbit + 4.2f)), py(158f + 29f * sin(orbit + 4.2f)), 1.5f * scale, pulse, 0xFFFF4DAE.toInt())

            // Natural periodic double-blink. The eye slits are subtle overlays;
            // they do not replace or regenerate the face artwork.
            val blinkCycle = now % 5_200L
            val blink = when {
                blinkCycle in 2_650L..2_790L ->
                    1f - kotlin.math.abs((blinkCycle - 2_720L) / 70f)
                blinkCycle in 2_920L..3_060L ->
                    1f - kotlin.math.abs((blinkCycle - 2_990L) / 70f)
                else -> 0f
            }.coerceIn(0f, 1f)
            if (blink > 0f) {
                drawBlink(canvas, px(118.5f), py(96f), scale, blink)
                drawBlink(canvas, px(137.5f), py(96f), scale, blink)
            }

            if (speaking) drawMouth(canvas, px(128f), py(113.5f), scale, now)

            if (effectsRunning) postInvalidateDelayed(40L)
        }

        private fun drawChestCore(canvas: Canvas, cx: Float, cy: Float, radius: Float, strength: Float) {
            glowPaint.alpha = (36f + 28f * strength).toInt().coerceIn(0, 90)
            glowPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(0xFFFF35B8.toInt(), 0x99FF25A9.toInt(), 0x00FF25A9),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, glowPaint)
            glowPaint.shader = null
            glowPaint.alpha = 255
        }

        private fun drawSpark(canvas: Canvas, cx: Float, cy: Float, radius: Float, strength: Float, color: Int) {
            sparkPaint.color = color
            sparkPaint.alpha = (70f + 150f * strength).toInt().coerceIn(0, 220)
            canvas.drawCircle(cx, cy, radius * (0.8f + 0.3f * strength), sparkPaint)
            sparkPaint.alpha = 255
        }

        private fun drawBlink(canvas: Canvas, cx: Float, cy: Float, scale: Float, amount: Float) {
            val w = 4.8f * scale
            val h = (0.8f + 2.8f * amount) * scale
            eyeRect.set(cx - w, cy - h / 2f, cx + w, cy + h / 2f)
            eyelidPaint.color = 0xFFE3B0B4.toInt()
            eyelidPaint.alpha = (215f * amount).toInt().coerceIn(0, 215)
            canvas.drawRoundRect(eyeRect, h, h, eyelidPaint)
            eyelidLinePaint.color = 0xFF8E6273.toInt()
            eyelidLinePaint.strokeWidth = 0.8f * scale
            eyelidLinePaint.alpha = (180f * amount).toInt().coerceIn(0, 180)
            canvas.drawLine(cx - w * 0.72f, cy, cx + w * 0.72f, cy, eyelidLinePaint)
            eyelidPaint.alpha = 255
            eyelidLinePaint.alpha = 255
        }

        private fun drawMouth(canvas: Canvas, cx: Float, cy: Float, scale: Float, now: Long) {
            // TTS range callbacks set the opening; a tiny pulse covers engines with no range support.
            val fallbackPulse = (0.5f + 0.5f * sin(now / 95.0)).toFloat()
            val openness = max(targetOpenness, fallbackPulse * 0.46f).coerceIn(0.08f, 1f)
            val mouthWidth = 4.8f * scale
            val mouthHeight = (0.9f + 4.2f * openness) * scale
            mouthRect.set(cx - mouthWidth, cy - mouthHeight / 2f, cx + mouthWidth, cy + mouthHeight / 2f)
            mouthPaint.color = 0xFF350C1D.toInt()
            canvas.drawOval(mouthRect, mouthPaint)

            val innerWidth = mouthWidth * 0.62f
            val innerHeight = mouthHeight * 0.38f
            innerRect.set(cx - innerWidth, cy - innerHeight / 2f, cx + innerWidth, cy + innerHeight / 2f)
            innerPaint.color = 0xFF9D3157.toInt()
            canvas.drawOval(innerRect, innerPaint)
        }
    }
}
