package com.shovon.kisscounter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight custom View that spawns soft floating hearts rising upward when kisses are detected.
 */
class FloatingHeartsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class HeartParticle(
        var x: Float,
        var y: Float,
        val size: Float,
        val speedY: Float,
        val swayAmp: Float,
        val swayFreq: Float,
        val phase: Float,
        val color: Int,
        var ageMs: Float = 0f,
        val lifetimeMs: Float = 1800f
    )

    private val particles = mutableListOf<HeartParticle>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heartPath = Path()
    private val palette = intArrayOf(
        Color.parseColor("#FF4D79"),
        Color.parseColor("#FF85A6"),
        Color.parseColor("#FFB3C6"),
        Color.parseColor("#FFD166")
    )
    private var lastFrameTimeNanos = 0L
    private var animating = false

    private val frameRunnable = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            val dtMs = if (lastFrameTimeNanos == 0L) 16f else ((now - lastFrameTimeNanos) / 1_000_000f).coerceIn(1f, 50f)
            lastFrameTimeNanos = now

            val iter = particles.iterator()
            while (iter.hasNext()) {
                val p = iter.next()
                p.ageMs += dtMs
                p.y -= p.speedY * (dtMs / 1000f)
                if (p.ageMs >= p.lifetimeMs) {
                    iter.remove()
                }
            }

            invalidate()
            if (particles.isNotEmpty()) {
                postOnAnimation(this)
            } else {
                animating = false
                lastFrameTimeNanos = 0L
            }
        }
    }

    /** Spawns a burst of floating hearts from the center-lower area of the screen. */
    fun burst(count: Int = 7) {
        if (width == 0 || height == 0) return
        val originX = width * 0.5f
        val originY = height * 0.48f
        val density = resources.displayMetrics.density

        repeat(count) {
            particles.add(
                HeartParticle(
                    x = originX + (Random.nextFloat() - 0.5f) * 90f * density,
                    y = originY + (Random.nextFloat() - 0.5f) * 30f * density,
                    size = (12f + Random.nextFloat() * 14f) * density,
                    speedY = (110f + Random.nextFloat() * 110f) * density,
                    swayAmp = (12f + Random.nextFloat() * 20f) * density,
                    swayFreq = 2.5f + Random.nextFloat() * 2.5f,
                    phase = Random.nextFloat() * 6.28f,
                    color = palette[Random.nextInt(palette.size)],
                    lifetimeMs = 1400f + Random.nextFloat() * 700f
                )
            )
        }

        if (!animating) {
            animating = true
            lastFrameTimeNanos = System.nanoTime()
            postOnAnimation(frameRunnable)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (p in particles) {
            val progress = (p.ageMs / p.lifetimeMs).coerceIn(0f, 1f)
            val alpha = ((1f - progress) * 230).toInt().coerceIn(0, 255)
            val swayX = p.x + sin((p.ageMs / 1000f) * p.swayFreq + p.phase) * p.swayAmp

            paint.color = p.color
            paint.alpha = alpha
            drawHeart(canvas, swayX, p.y, p.size)
        }
    }

    private fun drawHeart(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val half = size * 0.5f
        heartPath.reset()
        heartPath.moveTo(cx, cy + half * 0.85f)
        heartPath.cubicTo(
            cx - size * 0.9f, cy + half * 0.1f,
            cx - size * 0.75f, cy - size * 0.65f,
            cx, cy - half * 0.2f
        )
        heartPath.cubicTo(
            cx + size * 0.75f, cy - size * 0.65f,
            cx + size * 0.9f, cy + half * 0.1f,
            cx, cy + half * 0.85f
        )
        heartPath.close()
        canvas.drawPath(heartPath, paint)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        particles.clear()
        animating = false
        super.onDetachedFromWindow()
    }
}
