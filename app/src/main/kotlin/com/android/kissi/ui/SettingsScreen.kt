package com.android.kissi.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.kissi.GiftMilestones
import com.android.kissi.R
import com.android.kissi.audio.MicProbeResult
import com.android.kissi.audio.PersonalModelRecord
import com.android.kissi.ui.components.CozyAmbientBackdrop
import com.android.kissi.ui.components.CozyCard
import com.android.kissi.ui.components.KissIcons
import com.android.kissi.ui.components.LocalCozyHaptics
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    totalKisses: Int,
    recipientName: String,
    loveNote: String,
    sensitivity: Float,
    hapticsEnabled: Boolean,
    noiseReductionEnabled: Boolean,
    preferStereoMic: Boolean,
    usePersonalizedModel: Boolean,
    personalModelRecord: PersonalModelRecord?,
    micProbe: MicProbeResult,
    onSaveGift: (name: String, note: String) -> Unit,
    onSensitivityChanged: (Float) -> Unit,
    onHapticsToggled: (Boolean) -> Unit,
    onNoiseReductionToggled: (Boolean) -> Unit,
    onPreferStereoToggled: (Boolean) -> Unit,
    onModelModeChanged: (usePersonalized: Boolean) -> Unit,
    onStartPersonalization: () -> Unit,
    onDeletePersonalModel: () -> Unit,
    onResetCounts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCozyHaptics.current

    var nameInput by remember(recipientName) { mutableStateOf(recipientName) }
    var noteInput by remember(loveNote) { mutableStateOf(loveNote) }
    var showSavedHint by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showDeleteModelDialog by remember { mutableStateOf(false) }

    val sliderState = rememberSliderState(
        value = sensitivity,
        steps = 19,
        trackRange = 0f..1f
    )
    var lastStep by remember { mutableIntStateOf((sensitivity * 20f).roundToInt()) }
    LaunchedEffect(sensitivity) {
        if (sliderState.value != sensitivity) {
            sliderState.value = sensitivity
            lastStep = (sensitivity * 20f).roundToInt()
        }
    }

    val sensitivityLabel = when {
        sliderState.value < 0.35f -> stringResource(R.string.sensitivity_strict)
        sliderState.value > 0.70f -> stringResource(R.string.sensitivity_sensitive)
        else -> stringResource(R.string.sensitivity_balanced)
    }

    val milestones = remember { GiftMilestones.allMilestones() }

    CozyAmbientBackdrop(modifier = modifier, glowStrength = 0.06f) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        // Detection & Tactile Feel
        SectionGroup(title = stringResource(R.string.settings_detection_section)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.sensitivity_label),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = sensitivityLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Slider(
                state = sliderState,
                onValueChange = { value ->
                    sliderState.value = value
                    val step = (value * 20f).roundToInt()
                    if (step != lastStep) {
                        lastStep = step
                        haptics?.softTap()
                    }
                    onSensitivityChanged(value)
                },
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.haptics_title),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = stringResource(R.string.haptics_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = hapticsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) haptics?.press()
                        onHapticsToggled(enabled)
                    }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.model_title),
                    style = MaterialTheme.typography.bodyLarge
                )
                if (personalModelRecord == null) {
                    Text(
                        text = stringResource(R.string.model_generic_only_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = {
                            haptics?.press()
                            onStartPersonalization()
                        },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.model_setup_personal))
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!usePersonalizedModel) {
                            FilledTonalButton(
                                onClick = {
                                    haptics?.softTap()
                                    onModelModeChanged(false)
                                },
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.model_generic))
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics?.press()
                                    onModelModeChanged(true)
                                },
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.model_personalized))
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    haptics?.softTap()
                                    onModelModeChanged(false)
                                },
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.model_generic))
                            }
                            FilledTonalButton(
                                onClick = {
                                    haptics?.press()
                                    onModelModeChanged(true)
                                },
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.model_personalized))
                            }
                        }
                    }
                    Text(
                        text = stringResource(
                            R.string.model_personal_summary,
                            personalModelRecord.heldOutKissCaught,
                            personalModelRecord.heldOutKissTotal,
                            personalModelRecord.heldOutFalseCounts
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                haptics?.press()
                                onStartPersonalization()
                            },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.calibration_retrain))
                        }
                        TextButton(
                            onClick = {
                                haptics?.softTap()
                                showDeleteModelDialog = true
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(stringResource(R.string.btn_delete))
                        }
                    }
                }
            }
        }

        // Audio & Privacy
        SectionGroup(title = stringResource(R.string.settings_audio_section)) {
            if (micProbe.supportsStereoCapture) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.mic_choice_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = micProbe.statusSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    FilledTonalButton(
                        onClick = {
                            haptics?.softTap()
                            onPreferStereoToggled(!preferStereoMic)
                        },
                        shape = CircleShape
                    ) {
                        Text(
                            text = if (preferStereoMic) {
                                stringResource(R.string.mic_stereo)
                            } else {
                                stringResource(R.string.mic_auto)
                            }
                        )
                    }
                }
            } else {
                InfoRow(
                    title = stringResource(R.string.mic_choice_title),
                    subtitle = stringResource(R.string.mic_stereo_unavailable),
                    badge = stringResource(R.string.mic_auto)
                )
            }
            if (micProbe.physicalMics.isNotEmpty()) {
                Text(
                    text = micProbe.physicalMics.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.noise_reduction_title),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = stringResource(R.string.noise_reduction_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = noiseReductionEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) haptics?.press() else haptics?.softTap()
                        onNoiseReductionToggled(enabled)
                    }
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            InfoRow(
                title = stringResource(R.string.offline_title),
                subtitle = stringResource(R.string.offline_subtitle),
                badge = stringResource(R.string.offline_badge)
            )
        }

        // Personalization (name & love note)
        SectionGroup(title = stringResource(R.string.settings_personalization_section)) {
            Text(
                text = stringResource(R.string.title_for_recipient, recipientName),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = loveNote,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = nameInput,
                onValueChange = {
                    nameInput = it.take(32)
                    showSavedHint = false
                },
                label = { Text(stringResource(R.string.edit_name_hint)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = noteInput,
                onValueChange = {
                    noteInput = it.take(140)
                    showSavedHint = false
                },
                label = { Text(stringResource(R.string.edit_note_hint)) },
                minLines = 2,
                maxLines = 3,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showSavedHint) {
                    Text(
                        text = stringResource(R.string.saved),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                FilledTonalButton(
                    onClick = {
                        haptics?.confirm()
                        onSaveGift(nameInput, noteInput)
                        showSavedHint = true
                    },
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }

        // Milestones
        SectionGroup(title = stringResource(R.string.settings_milestones_section)) {
            milestones.forEachIndexed { index, (target, message) ->
                val reached = totalKisses >= target
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$target — $message",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (reached) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (reached) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (reached) {
                        Icon(
                            imageVector = KissIcons.Check,
                            contentDescription = stringResource(R.string.milestone_reached),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.milestone_remaining, target - totalKisses),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (index < milestones.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }

        // Reset data
        SectionGroup(title = stringResource(R.string.settings_data_section)) {
            OutlinedButton(
                onClick = {
                    haptics?.softTap()
                    showResetDialog = true
                },
                shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.btn_reset))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showDeleteModelDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteModelDialog = false },
            title = { Text(stringResource(R.string.model_delete_title)) },
            text = { Text(stringResource(R.string.model_delete_message)) },
            dismissButton = {
                TextButton(
                    onClick = {
                        haptics?.softTap()
                        showDeleteModelDialog = false
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics?.confirm()
                        showDeleteModelDialog = false
                        onDeletePersonalModel()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.btn_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.reset_confirm_title)) },
            text = { Text(stringResource(R.string.reset_confirm_message)) },
            dismissButton = {
                TextButton(
                    onClick = {
                        haptics?.softTap()
                        showResetDialog = false
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics?.confirm()
                        showResetDialog = false
                        onResetCounts()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.reset_confirm_yes),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        )
    }
}

@Composable
private fun SectionGroup(
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        CozyCard(contentPadding = 18.dp) {
            content()
        }
    }
}

@Composable
private fun InfoRow(
    title: String,
    subtitle: String,
    badge: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}
