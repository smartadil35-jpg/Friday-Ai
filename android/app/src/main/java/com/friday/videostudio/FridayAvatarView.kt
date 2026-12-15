package com.friday.videostudio

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Shows the approved front-facing FRIDAY artwork and a subtle mouth overlay.
 * TTS character-range events drive mouth shape when supported by the device voice.
 */
class FridayAvatarView(context: Context) : FrameLayout(context) {
    private val mouthOverlay = MouthOverlay(context)

    init {
        setBackgroundColor(0xFF03070D.toInt())
        val portrait = ImageView(context).apply {
            val bitmap = runCatching {
                val encoded = context.assets.open("friday_avatar_front.b64")
                    .bufferedReader().use { it.readText().trim() }
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
            if (bitmap != null) setImageBitmap(bitmap) else setImageResource(R.drawable.friday_avatar)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "FRIDAY AI assistant"
            setBackgroundColor(0xFF03070D.toInt())
        }
        addView(portrait, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(mouthOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setSpeechState(speaking: Boolean, openness: Float) {
        mouthOverlay.setSpeechState(speaking, openness)
    }

    private class MouthOverlay(context: Context) : View(context) {
        private var speaking = false
        private var targetOpenness = 0f
        private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val mouthRect = RectF()
        private val innerRect = RectF()

        fun setSpeechState(isSpeaking: Boolean, openness: Float) {
            speaking = isSpeaking
            targetOpenness = openness.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!speaking || width <= 0 || height <= 0) return

            // Artwork is 256 x 384 and uses the same CENTER_CROP transform as the image.
            val scale = max(width / 256f, height / 384f)
            val imageWidth = 256f * scale
            val imageHeight = 384f * scale
            val left = (width - imageWidth) / 2f
            val top = (height - imageHeight) / 2f
            val centerX = left + 128.5f * scale
            val centerY = top + 92.5f * scale

            // A small organic pulse keeps animation responsive on TTS voices
            // that do not expose character-range callbacks.
            val pulse = ((sin(SystemClock.uptimeMillis() / 105.0) + 1.0) * 0.5).toFloat()
            val openness = max(targetOpenness, pulse * 0.58f).coerceIn(0.08f, 1f)
            val mouthWidth = 12.5f * scale
            val mouthHeight = (1.8f + 7.5f * openness) * scale
            mouthRect.set(
                centerX - mouthWidth / 2f,
                centerY - mouthHeight / 2f,
                centerX + mouthWidth / 2f,
                centerY + mouthHeight / 2f
            )
            mouthPaint.color = 0xFF2A0916.toInt()
            canvas.drawOval(mouthRect, mouthPaint)

            val innerWidth = mouthWidth * 0.68f
            val innerHeight = mouthHeight * 0.40f
            innerRect.set(
                centerX - innerWidth / 2f,
                centerY - innerHeight / 2f,
                centerX + innerWidth / 2f,
                centerY + innerHeight / 2f
            )
            innerPaint.color = 0xFF8C2345.toInt()
            canvas.drawOval(innerRect, innerPaint)

            postInvalidateDelayed(55L)
        }
    }
}
