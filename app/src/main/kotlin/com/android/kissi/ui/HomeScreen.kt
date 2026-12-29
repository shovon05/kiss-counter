package com.android.kissi.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.kissi.R
import com.android.kissi.audio.RecordingMode
import com.android.kissi.ui.components.CozyAmbientBackdrop
import com.android.kissi.ui.components.CozyCard
import com.android.kissi.ui.components.CozyModeSelector
import com.android.kissi.ui.components.KissIcons
import com.android.kissi.ui.components.LocalCozyHaptics
import com.android.kissi.ui.components.LocalReducedMotion
import com.android.kissi.ui.components.cozyPressScale
import androidx.compose.ui.semantics.heading

@Composable
fun HomeScreen(
    selectedMode: RecordingMode,
    totalKisses: Int,
    todayKisses: Int,
    recordingsCount: Int,
    hasAudioPermission: Boolean,
    permissionPermanentlyDenied: Boolean = false,
    bannerMessage: String?,
    onDismissBanner: () -> Unit,
    onModeSelected: (RecordingMode) -> Unit,
    onStartRecording: () -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCozyHaptics.current
    val reducedMotion = LocalReducedMotion.current
    val recordInteraction = remember { MutableInteractionSource() }
    val breathe = if (reducedMotion) {
        1f
    } else {
        rememberInfiniteTransition(label = "recordBreathe").animateFloat(
            initialValue = 0.96f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400),
                repeatMode = RepeatMode.Reverse
            ),
            label = "breatheScale"
        ).value
    }

    CozyAmbientBackdrop(modifier = modifier, glowStrength = 0.09f) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        // Formal centered header
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        AnimatedVisibility(visible = bannerMessage != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = bannerMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            haptics?.softTap()
                            onDismissBanner()
                        }
                    ) {
                        Text(stringResource(R.string.dismiss))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Symmetric single-line mode pill toggle
        CozyModeSelector(
            selectedMode = selectedMode,
            onModeSelected = onModeSelected,
            voiceOnlyLabel = stringResource(R.string.mode_voice_only),
            voiceAndKissLabel = stringResource(R.string.mode_voice_and_kiss_short)
        )

        Spacer(modifier = Modifier.weight(1f, fill = true))
        Spacer(modifier = Modifier.height(24.dp))

        // Centered Record hero
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val recordDescription = when {
                permissionPermanentlyDenied -> stringResource(R.string.btn_open_app_settings)
                hasAudioPermission -> stringResource(R.string.btn_record)
                else -> stringResource(R.string.btn_grant_permission)
            }
            Box(
                modifier = Modifier.size(236.dp),
                contentAlignment = Alignment.Center
            ) {
                // Soft outer ambient halo
                Box(
                    modifier = Modifier
                        .size(228.dp)
                        .scale(breathe)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    Color.Transparent
                                )
                            ),
                            shape = CircleShape
                        )
                )
                // Gentle inner pillow halo
                Box(
                    modifier = Modifier
                        .size(182.dp)
                        .scale(if (reducedMotion) 1f else 0.98f + (breathe - 0.96f) * 0.45f)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                    Color.Transparent
                                )
                            ),
                            shape = CircleShape
                        )
                )

                Surface(
                    modifier = Modifier
                        .size(144.dp)
                        .cozyPressScale(recordInteraction, pressedScale = 0.92f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = recordInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptics?.confirm()
                            onStartRecording()
                        }
                        .semantics { contentDescription = recordDescription },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    tonalElevation = 4.dp
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (selectedMode == RecordingMode.VOICE_AND_KISS) {
                                KissIcons.Heart
                            } else {
                                KissIcons.Mic
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(38.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = when {
                                permissionPermanentlyDenied -> stringResource(R.string.btn_open_app_settings_short)
                                hasAudioPermission -> stringResource(R.string.btn_record)
                                else -> stringResource(R.string.btn_allow_mic_short)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = when {
                    permissionPermanentlyDenied -> stringResource(R.string.permission_permanently_denied_hint)
                    !hasAudioPermission -> stringResource(R.string.permission_rationale)
                    selectedMode == RecordingMode.VOICE_AND_KISS -> stringResource(R.string.home_hint_kiss_mode)
                    else -> stringResource(R.string.home_hint_voice_mode)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        Spacer(modifier = Modifier.weight(1f, fill = true))
        Spacer(modifier = Modifier.height(24.dp))

        // Formal 3-column symmetric summary card
        val cardInteraction = remember { MutableInteractionSource() }
        CozyCard(
            modifier = Modifier
                .cozyPressScale(cardInteraction, pressedScale = 0.97f)
                .clip(RoundedCornerShape(30.dp))
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null
                ) {
                    haptics?.softTap()
                    onOpenLibrary()
                },
            contentPadding = 18.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatColumn(
                    value = recordingsCount.toString(),
                    label = stringResource(R.string.stat_saved),
                    modifier = Modifier.weight(1f)
                )
                VerticalDivider(
                    modifier = Modifier.height(34.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                StatColumn(
                    value = todayKisses.toString(),
                    label = stringResource(R.string.stat_today),
                    modifier = Modifier.weight(1f)
                )
                VerticalDivider(
                    modifier = Modifier.height(34.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                StatColumn(
                    value = totalKisses.toString(),
                    label = stringResource(R.string.stat_total),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        }
    }
}

@Composable
private fun StatColumn(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
