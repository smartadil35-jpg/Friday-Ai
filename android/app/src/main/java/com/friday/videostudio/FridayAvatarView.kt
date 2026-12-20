package com.friday.videostudio

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.*

/** Purple digital-orb FRIDAY display with state-driven hologram reactions. */
class FridayAvatarView(context: Context) : FrameLayout(context) {
    private val overlay = HoloEffects(context)
    private var state = "idle"
    private var speechOpen = 0f

    init {
        setBackgroundColor(Color.rgb(3, 5, 15))
        // Use the existing hologram artwork as the visual base until the full-resolution
        // uploaded source is packaged as a drawable in the next asset commit.
        val fallback = ImageView(context).apply {
            setImageResource(R.drawable.friday_avatar)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            alpha = 0.12f
        }
        addView(fallback, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setSpeechState(speaking: Boolean, openness: Float) {
        speechOpen = openness.coerceIn(0f, 1f)
        if (speaking) setActivityState("speaking")
        else if (state == "speaking") setActivityState("idle")
    }

    fun setActivityState(value: String) {
        state = value.lowercase().let { if (it in setOf("idle","listening","thinking","speaking","success")) it else "idle" }
        overlay.setState(state, speechOpen)
    }

    fun setAnimationActive(active: Boolean) {
        if (active) overlay.start() else overlay.stop()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); overlay.start() }
    override fun onDetachedFromWindow() { overlay.stop(); super.onDetachedFromWindow() }

    private class HoloEffects(context: Context) : View(context) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG)
        private var mode = "idle"
        private var openness = 0f
        private var running = false
        private var phase = 0f
        private val randomDots = (0 until 90).map { i -> floatArrayOf((i * 73 % 997) / 997f, (i * 191 % 991) / 991f, 1f + (i % 4)) }

        fun setState(value: String, mouth: Float) { mode = value; openness = mouth; invalidate() }
        fun start() { running = true; postInvalidateOnAnimation() }
        fun stop() { running = false }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w=width.toFloat(); val h=height.toFloat()
            if (w<=0f || h<=0f) return
            val now=SystemClock.uptimeMillis()
            val t=now/1000f
            val cx=w/2f; val cy=h*.47f
            val base=min(w,h)*.34f
            val speed=when(mode) { "listening"->1.8f; "thinking"->2.8f; "speaking"->3.4f; "success"->.8f; else->.42f }
            val pulse=(.5f+.5f*sin(t*(if(mode=="speaking") 8f else 2.2f))).toFloat()
            val radius=base*(1f + if(mode=="listening") .025f*pulse else if(mode=="speaking") .055f*pulse else .012f*pulse)

            // Purple holographic energy sphere and rotating segmented rings.
            glow.shader=RadialGradient(cx,cy,radius*1.35f,
                intArrayOf(0x663F12A8,0x553E0BC0,0x223B00A8,0x003B00A8),
                floatArrayOf(0f,.48f,.78f,1f),Shader.TileMode.CLAMP)
            c.drawCircle(cx,cy,radius*1.35f,glow); glow.shader=null
            ring.color=0xCCB45CFF.toInt(); ring.strokeWidth=dp(2f); ring.alpha=210
            c.drawCircle(cx,cy,radius,ring)
            ring.color=0xFF8B35FF.toInt(); ring.strokeWidth=dp(3f)
            c.drawArc(RectF(cx-radius*1.12f,cy-radius*1.12f,cx+radius*1.12f,cy+radius*1.12f),
                phase*speed,105f,false,ring)
            ring.color=0xFFDAA6FF.toInt(); ring.strokeWidth=dp(1.4f)
            c.drawArc(RectF(cx-radius*.82f,cy-radius*.82f,cx+radius*.82f,cy+radius*.82f),
                -phase*speed*1.35f,74f,false,ring)
            ring.color=0x887C35FF.toInt(); ring.strokeWidth=dp(1f)
            c.drawCircle(cx,cy,radius*(.58f+.025f*pulse),ring)

            // Radial spokes and orbiting particles.
            for(i in 0 until 36) {
                val a=i*PI/18.0 + phase*speed*.25
                val r1=radius*(.72f + .05f*sin(t*2f+i.toFloat()).toFloat())
                val r2=radius*(.90f + .04f*cos(t*1.7f+i.toFloat()).toFloat())
                ring.color=0x668F43FF; ring.strokeWidth=dp(1f)
                c.drawLine(cx+cos(a).toFloat()*r1,cy+sin(a).toFloat()*r1,cx+cos(a).toFloat()*r2,cy+sin(a).toFloat()*r2,ring)
            }
            randomDots.forEachIndexed { i,d ->
                val a=i*2.399 + phase*speed*(if(i%2==0) .16 else -.12)
                val rr=radius*(.25f + d[0]*.78f)
                val x=cx+cos(a).toFloat()*rr
                val y=cy+sin(a).toFloat()*rr
                dot.color=if(i%3==0) 0xFFFFC36B.toInt() else 0xFFD4A1FF.toInt()
                dot.alpha=(90+130*(.5+.5*sin(t*3+i))).toInt().coerceIn(30,220)
                c.drawCircle(x,y,dp(d[2])*(.55f+.45f*pulse),dot)
            }

            // Horizontal scanner sweeps while listening/thinking; voice bars react to speech.
            if(mode=="listening" || mode=="thinking") {
                val y=cy-radius + ((t*(if(mode=="thinking") .8f else .42f))%2f)*radius*2f
                line.color=if(mode=="listening") 0xCCB85CFF.toInt() else 0xCCF0A4FF.toInt()
                line.strokeWidth=dp(2f); line.alpha=170
                c.drawLine(cx-radius*.82f,y,cx+radius*.82f,y,line)
            }
            if(mode=="speaking") {
                for(i in 0..24) {
                    val x=cx-radius*.75f+i*(radius*1.5f/24f)
                    val bar=dp(4f)+(radius*.14f)*(0.2f+openness)*abs(sin(t*10+i*.7)).toFloat()
                    ring.color=0xFFDA9AFF.toInt(); ring.strokeWidth=dp(2f)
                    c.drawLine(x,cy+radius*1.28f,x,cy+radius*1.28f-bar,ring)
                }
            }
            if(mode=="success") {
                ring.color=0xFFFFC36B.toInt(); ring.strokeWidth=dp(3f)
                c.drawCircle(cx,cy,radius*(1.12f+.12f*pulse),ring)
            }
            phase=(phase+0.022f)%360f
            if(running) postInvalidateDelayed(32L)
        }
        private fun dp(v:Float)=v*resources.displayMetrics.density
    }
}
