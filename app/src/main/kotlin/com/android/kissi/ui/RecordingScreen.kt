package com.android.kissi.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.kissi.R
import com.android.kissi.audio.LiveRecordingState
import com.android.kissi.audio.RecordingMode
import com.android.kissi.audio.RecordingStatus
import com.android.kissi.audio.formatDuration
import com.android.kissi.ui.components.CozyAmbientBackdrop
import com.android.kissi.ui.components.CozyCard
import com.android.kissi.ui.components.FloatingHeartsOverlay
import com.android.kissi.ui.components.KissIcons
import com.android.kissi.ui.components.LiveWaveformView
import com.android.kissi.ui.components.LocalCozyHaptics
import com.android.kissi.ui.components.LocalReducedMotion
import com.android.kissi.ui.components.cozyPressScale

@Composable
fun RecordingScreen(
    state: LiveRecordingState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCozyHaptics.current
    val reducedMotion = LocalReducedMotion.current
    val isPaused = state.status == RecordingStatus.PAUSED
    val isKissMode = state.mode == RecordingMode.VOICE_AND_KISS

    val heartScale = remember { Animatable(1f) }
    LaunchedEffect(state.burstTrigger, reducedMotion) {
        if (state.burstTrigger <= 0 || reducedMotion) return@LaunchedEffect
        heartScale.snapTo(1f)
        heartScale.animateTo(
            targetValue = 1.25f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            )
        )
        heartScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessLow
            )
        )
    }

    val pulseAlpha = if (reducedMotion || isPaused) {
        1f
    } else {
        rememberInfiniteTransition(label = "recPulse").animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(850),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseAlpha"
        ).value
    }

    val toggleInteraction = remember { MutableInteractionSource() }
    val stopInteraction = remember { MutableInteractionSource() }
    val levelScale by animateFloatAsState(
        targetValue = if (isPaused || reducedMotion) 1f else 0.92f + state.audioLevel.coerceIn(0f, 1f) * 0.24f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "timerGlowScale"
    )
    val glowColor = MaterialTheme.colorScheme.primary

    CozyAmbientBackdrop(modifier = modifier, glowStrength = 0.08f) {
        if (!isPaused) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .scale(levelScale)
            ) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = 0.07f + state.audioLevel.coerceIn(0f, 1f) * 0.08f),
                            Color.Transparent
                        ),
                        center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.36f),
                        radius = size.minDimension * 0.52f
                    ),
                    radius = size.minDimension * 0.52f,
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.36f)
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top status & mic badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .alpha(if (isPaused) 1f else pulseAlpha)
                                .clip(CircleShape)
                                .background(
                                    if (isPaused) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isPaused) {
                                stringResource(R.string.status_paused)
                            } else {
                                stringResource(R.string.status_recording)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val channelLabel = if (state.channels >= 2) "Stereo" else "Mono"
            Text(
                text = "${state.audioSourceName} · ${state.sampleRateHz / 1000} kHz $channelLabel PCM-16",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = state.noticeMessage != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = state.noticeMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))

            // Timer
            Text(
                text = formatDuration(state.elapsedMs),
                fontSize = 56.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.displayLarge.copy(
                    fontFeatureSettings = "tnum"
                )
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Live scrolling waveform card
            CozyCard(contentPadding = 18.dp) {
                LiveWaveformView(bars = state.waveformBars)
            }

            if (isKissMode) {
                Spacer(modifier = Modifier.height(22.dp))
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = KissIcons.Heart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(28.dp)
                                .scale(heartScale.value)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.kisses_detected,
                                    state.kissMarkers.size,
                                    state.kissMarkers.size
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            )
                            val lastMatch = state.lastMatchPercent
                            Text(
                                text = if (lastMatch != null) {
                                    stringResource(R.string.last_match, lastMatch)
                                } else {
                                    stringResource(R.string.no_match_yet)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))
            Spacer(modifier = Modifier.height(20.dp))

            // Plush bottom control bar: Pause/Resume & Stop
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .cozyPressScale(toggleInteraction, pressedScale = 0.95f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = toggleInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptics?.press()
                            if (isPaused) onResume() else onPause()
                        },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = 1.dp
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isPaused) KissIcons.Play else KissIcons.Pause,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isPaused) {
                                stringResource(R.string.btn_resume)
                            } else {
                                stringResource(R.string.btn_pause)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .cozyPressScale(stopInteraction, pressedScale = 0.95f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = stopInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptics?.confirm()
                            onStop()
                        },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = KissIcons.Stop,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.btn_stop),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }

        if (isKissMode && !reducedMotion) {
            FloatingHeartsOverlay(burstTrigger = state.burstTrigger)
        }
    }
}
