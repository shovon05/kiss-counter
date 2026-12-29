package com.android.kissi.ui.components

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.kissi.audio.KissMarker
import com.android.kissi.audio.RecordingMode

/**
 * Composition local exposing the system reduced-motion setting (`ANIMATOR_DURATION_SCALE == 0f`).
 */
val LocalReducedMotion = compositionLocalOf { false }

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        } catch (_: Throwable) {
            1f
        }
        scale == 0f
    }
}

/**
 * Adds a gentle squishy spring scale whenever the control is pressed, making
 * taps feel soft, plush, and cozy. Disabled automatically when reduced motion is enabled.
 */
fun Modifier.cozyPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.95f
): Modifier = composed {
    val reducedMotion = LocalReducedMotion.current
    if (reducedMotion) {
        this
    } else {
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) pressedScale else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "cozyPressScale"
        )
        this.scale(scale)
    }
}

/**
 * Whisper-soft atmospheric glow behind screens so surfaces feel serene, warm,
 * and organic rather than flat or boxy.
 */
@Composable
fun CozyAmbientBackdrop(
    modifier: Modifier = Modifier,
    glowStrength: Float = 0.08f,
    content: @Composable BoxScope.() -> Unit
) {
    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = glowStrength)
    val tertiaryGlow = MaterialTheme.colorScheme.tertiary.copy(alpha = glowStrength * 0.65f)
    val bg = MaterialTheme.colorScheme.background

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryGlow, Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.16f),
                    radius = size.maxDimension * 0.58f
                ),
                radius = size.maxDimension * 0.58f,
                center = Offset(size.width * 0.5f, size.height * 0.16f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(tertiaryGlow, Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.88f),
                    radius = size.maxDimension * 0.45f
                ),
                radius = size.maxDimension * 0.45f,
                center = Offset(size.width * 0.85f, size.height * 0.88f)
            )
        }
        content()
    }
}

@Composable
fun CozyCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 20.dp,
    cornerRadius: Dp = 30.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
        ),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
fun CozyModeSelector(
    selectedMode: RecordingMode,
    onModeSelected: (RecordingMode) -> Unit,
    voiceOnlyLabel: String,
    voiceAndKissLabel: String,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCozyHaptics.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
        ),
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                RecordingMode.VOICE_ONLY to voiceOnlyLabel,
                RecordingMode.VOICE_AND_KISS to voiceAndKissLabel
            ).forEach { (mode, label) ->
                val selected = mode == selectedMode
                val interactionSource = remember { MutableInteractionSource() }
                val bgColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    label = "modeBg"
                )
                val fgColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    label = "modeFg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .cozyPressScale(interactionSource, pressedScale = 0.96f)
                        .clip(CircleShape)
                        .background(bgColor)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) {
                            haptics?.softTap()
                            if (selectedMode != mode) {
                                onModeSelected(mode)
                            }
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (mode == RecordingMode.VOICE_AND_KISS) {
                                KissIcons.Heart
                            } else {
                                KissIcons.Mic
                            },
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = fgColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LiveWaveformView(
    bars: List<Float>,
    modifier: Modifier = Modifier,
    height: Dp = 112.dp,
    maxBars: Int = 64
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val accentColor = MaterialTheme.colorScheme.tertiary
    val idleColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val guideLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val barSlot = size.width / maxBars.toFloat()
        val barWidth = (barSlot * 0.56f).coerceAtLeast(2.5f)
        val centerY = size.height / 2f
        val maxHalfHeight = size.height * 0.44f
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        // Quiet center horizon line gives a calm studio feel
        drawLine(
            color = guideLineColor,
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1.5f
        )

        val visible = if (bars.size > maxBars) bars.takeLast(maxBars) else bars
        val padCount = maxBars - visible.size

        for (i in 0 until maxBars) {
            val x = i * barSlot + (barSlot - barWidth) / 2f
            if (i < padCount) {
                val h = 5f
                drawRoundRect(
                    color = idleColor,
                    topLeft = Offset(x, centerY - h / 2f),
                    size = Size(barWidth, h),
                    cornerRadius = corner
                )
            } else {
                val amp = visible[i - padCount].coerceIn(0.05f, 1f)
                val halfH = maxOf(4f, amp * maxHalfHeight)
                val topY = centerY - halfH
                val barHeight = halfH * 2f
                val alpha = 0.42f + amp * 0.58f
                val brush = Brush.verticalGradient(
                    colors = listOf(
                        if (amp > 0.72f) accentColor.copy(alpha = alpha) else activeColor.copy(alpha = alpha),
                        activeColor.copy(alpha = alpha * 0.85f),
                        if (amp > 0.72f) accentColor.copy(alpha = alpha) else activeColor.copy(alpha = alpha)
                    ),
                    startY = topY,
                    endY = topY + barHeight
                )
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(x, topY),
                    size = Size(barWidth, barHeight),
                    cornerRadius = corner
                )
            }
        }
    }
}

@Composable
fun PlaybackTimelineWithMarkers(
    waveformBars: List<Float>,
    progressFraction: Float,
    durationMs: Long,
    kissMarkers: List<KissMarker>,
    onSeekFraction: (Float) -> Unit,
    onScrubPreview: (Float?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val playedColor = MaterialTheme.colorScheme.primary
    val unplayedColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val markerColor = MaterialTheme.colorScheme.tertiary
    val markerOutline = MaterialTheme.colorScheme.surfaceContainerLow
    val thumbBorder = MaterialTheme.colorScheme.surfaceContainerLowest

    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val thumbScale by animateFloatAsState(
        targetValue = if (dragFraction != null) 1.32f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "seekThumbScale"
    )

    val displayedProgress = (dragFraction ?: progressFraction).coerceIn(0f, 1f)
    val seekSummary = if (durationMs > 0L) {
        "Playback timeline, ${(displayedProgress * 100).toInt()} percent, ${kissMarkers.size} kiss markers"
    } else {
        "Playback timeline"
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp)
            .semantics { contentDescription = seekSummary }
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeekFraction(frac)
                }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        dragFraction = frac
                        onScrubPreview(frac)
                    },
                    onDragEnd = {
                        val finalFrac = dragFraction
                        dragFraction = null
                        onScrubPreview(null)
                        if (finalFrac != null) {
                            onSeekFraction(finalFrac)
                        }
                    },
                    onDragCancel = {
                        dragFraction = null
                        onScrubPreview(null)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        dragFraction = frac
                        onScrubPreview(frac)
                    }
                )
            }
    ) {
        val horizontalPad = 12.dp.toPx()
        val trackWidth = (size.width - horizontalPad * 2f).coerceAtLeast(1f)
        val barCount = if (waveformBars.isNotEmpty()) waveformBars.size else 52
        val barSlot = trackWidth / barCount.toFloat()
        val barWidth = (barSlot * 0.54f).coerceAtLeast(2.5f)
        val centerY = size.height * 0.42f
        val maxHalfH = size.height * 0.27f
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        // Subtle baseline track
        drawRoundRect(
            color = unplayedColor.copy(alpha = 0.25f),
            topLeft = Offset(horizontalPad, centerY - 2f),
            size = Size(trackWidth, 4f),
            cornerRadius = CornerRadius(2f, 2f)
        )

        for (i in 0 until barCount) {
            val amp = waveformBars.getOrNull(i)?.coerceIn(0.08f, 1f) ?: 0.14f
            val x = horizontalPad + i * barSlot + (barSlot - barWidth) / 2f
            val frac = i / barCount.toFloat()
            val halfH = maxOf(4f, amp * maxHalfH)
            drawRoundRect(
                color = if (frac <= displayedProgress) {
                    playedColor.copy(alpha = 0.72f + amp * 0.28f)
                } else {
                    unplayedColor
                },
                topLeft = Offset(x, centerY - halfH),
                size = Size(barWidth, halfH * 2f),
                cornerRadius = corner
            )
        }

        // Kiss markers along bottom rail with subtle vertical tick
        if (durationMs > 0L) {
            val markerY = size.height * 0.87f
            for (marker in kissMarkers) {
                val frac = (marker.timestampMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                val mx = horizontalPad + frac * trackWidth
                drawLine(
                    color = markerColor.copy(alpha = 0.45f),
                    start = Offset(mx, size.height * 0.68f),
                    end = Offset(mx, markerY - 6f),
                    strokeWidth = 2.5f
                )
                drawCircle(color = markerOutline, radius = 9.5f, center = Offset(mx, markerY))
                drawCircle(color = markerColor, radius = 6.5f, center = Offset(mx, markerY))
            }
        }

        // Prominent draggable playhead line + soft glowing circular thumb knob
        val playheadX = horizontalPad + displayedProgress * trackWidth
        drawRoundRect(
            color = playedColor,
            topLeft = Offset(playheadX - 2.5f, size.height * 0.08f),
            size = Size(5f, size.height * 0.66f),
            cornerRadius = CornerRadius(2.5f, 2.5f)
        )
        val thumbRadius = 8.5.dp.toPx() * thumbScale
        if (dragFraction != null) {
            drawCircle(
                color = playedColor.copy(alpha = 0.16f),
                radius = thumbRadius + 8.dp.toPx(),
                center = Offset(playheadX, centerY)
            )
        }
        drawCircle(
            color = thumbBorder,
            radius = thumbRadius + 2.5.dp.toPx(),
            center = Offset(playheadX, centerY)
        )
        drawCircle(
            color = playedColor,
            radius = thumbRadius,
            center = Offset(playheadX, centerY)
        )
    }
}
