package com.android.kissi.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlin.math.sin
import kotlin.random.Random

private data class HeartParticle(
    val x: Float,
    var y: Float,
    val size: Float,
    val speedY: Float,
    val swayAmp: Float,
    val swayFreq: Float,
    val phase: Float,
    val color: Color,
    var ageMs: Float = 0f,
    val lifetimeMs: Float
)

private val HeartPalette = listOf(
    Color(0xFFFF4D79),
    Color(0xFFFF85A6),
    Color(0xFFFFB3C6),
    Color(0xFFFFD166)
)

/**
 * Compose port of the floating hearts particle overlay.
 *
 * Spawns rising, gently swaying hearts whenever [burstTrigger] increments.
 * Runs a frame loop only while particles are alive to avoid idle CPU usage.
 */
@Composable
fun FloatingHeartsOverlay(
    burstTrigger: Int,
    modifier: Modifier = Modifier,
    burstCount: Int = 7
) {
    val density = LocalDensity.current.density
    val particles = remember { mutableStateListOf<HeartParticle>() }
    val heartPath = remember { Path() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var frameTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(burstTrigger) {
        if (burstTrigger <= 0 || canvasSize.width == 0 || canvasSize.height == 0) return@LaunchedEffect

        val originX = canvasSize.width * 0.5f
        val originY = canvasSize.height * 0.48f

        repeat(burstCount) {
            particles.add(
                HeartParticle(
                    x = originX + (Random.nextFloat() - 0.5f) * 90f * density,
                    y = originY + (Random.nextFloat() - 0.5f) * 30f * density,
                    size = (12f + Random.nextFloat() * 14f) * density,
                    speedY = (110f + Random.nextFloat() * 110f) * density,
                    swayAmp = (12f + Random.nextFloat() * 20f) * density,
                    swayFreq = 2.5f + Random.nextFloat() * 2.5f,
                    phase = Random.nextFloat() * 6.28f,
                    color = HeartPalette[Random.nextInt(HeartPalette.size)],
                    lifetimeMs = 1400f + Random.nextFloat() * 700f
                )
            )
        }
    }

    LaunchedEffect(particles.isNotEmpty()) {
        if (particles.isEmpty()) return@LaunchedEffect

        var lastFrameNanos = 0L
        while (particles.isNotEmpty()) {
            withFrameNanos { nowNanos ->
                val dtMs = if (lastFrameNanos == 0L) {
                    16f
                } else {
                    ((nowNanos - lastFrameNanos) / 1_000_000f).coerceIn(1f, 50f)
                }
                lastFrameNanos = nowNanos

                var i = particles.lastIndex
                while (i >= 0) {
                    val p = particles[i]
                    p.ageMs += dtMs
                    p.y -= p.speedY * (dtMs / 1000f)
                    if (p.ageMs >= p.lifetimeMs) {
                        particles.removeAt(i)
                    }
                    i--
                }
                frameTick++
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
    ) {
        // Read frameTick so Canvas invalidates on every animation step while particles move.
        val tick = frameTick
        if (tick < 0 || particles.isEmpty()) return@Canvas

        for (p in particles) {
            val progress = (p.ageMs / p.lifetimeMs).coerceIn(0f, 1f)
            val alpha = ((1f - progress) * 0.9f).coerceIn(0f, 1f)
            val swayX = p.x + sin((p.ageMs / 1000f) * p.swayFreq + p.phase) * p.swayAmp
            drawHeart(
                path = heartPath,
                cx = swayX,
                cy = p.y,
                size = p.size,
                color = p.color.copy(alpha = alpha)
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHeart(
    path: Path,
    cx: Float,
    cy: Float,
    size: Float,
    color: Color
) {
    val half = size * 0.5f
    path.reset()
    path.moveTo(cx, cy + half * 0.85f)
    path.cubicTo(
        cx - size * 0.9f, cy + half * 0.1f,
        cx - size * 0.75f, cy - size * 0.65f,
        cx, cy - half * 0.2f
    )
    path.cubicTo(
        cx + size * 0.75f, cy - size * 0.65f,
        cx + size * 0.9f, cy + half * 0.1f,
        cx, cy + half * 0.85f
    )
    path.close()
    drawPath(path = path, color = color)
}
