package com.android.kissi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.kissi.R
import com.android.kissi.audio.CalibrationRoundSpec
import com.android.kissi.audio.CalibrationStep
import com.android.kissi.audio.CalibrationUiState
import com.android.kissi.ui.components.CozyAmbientBackdrop
import com.android.kissi.ui.components.CozyCard
import com.android.kissi.ui.components.KissIcons
import com.android.kissi.ui.components.LiveWaveformView
import com.android.kissi.ui.components.LocalCozyHaptics
import com.android.kissi.ui.components.cozyPressScale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationScreen(
    state: CalibrationUiState,
    rounds: List<CalibrationRoundSpec>,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onMarkManualKiss: () -> Unit,
    onRedoRound: () -> Unit,
    onSkipRest: () -> Unit,
    onAcceptModel: () -> Unit,
    onKeepGeneric: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCozyHaptics.current
    var showDiscardDialog by remember { mutableStateOf(false) }
    val hasProgress = state.step == CalibrationStep.CAPTURING_KISS_ROUND ||
        state.step == CalibrationStep.REST_BETWEEN_ROUNDS ||
        state.step == CalibrationStep.CAPTURING_NEGATIVES

    val requestExit = {
        if (hasProgress && (state.roundIndex > 0 || state.capturedInRound > 0)) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }
    BackHandler(onBack = requestExit)

    LaunchedEffect(state.burstTrigger) {
        if (state.burstTrigger > 0) {
            haptics?.softTap()
        }
    }

    val currentRound = rounds.getOrNull(state.roundIndex) ?: rounds.first()
    val nextRound = rounds.getOrNull(state.roundIndex + 1)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.calibration_title),
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics?.softTap()
                            requestExit()
                        }
                    ) {
                        Icon(
                            imageVector = KissIcons.Close,
                            contentDescription = stringResource(R.string.cancel)
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        }
    ) { innerPadding ->
        CozyAmbientBackdrop(glowStrength = 0.08f) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            AnimatedContent(
                targetState = state.step,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier.weight(1f),
                label = "calibrationStep"
            ) { step ->
                when (step) {
                    CalibrationStep.INTRO -> IntroStep(
                        onStart = {
                            haptics?.confirm()
                            onStart()
                        }
                    )

                    CalibrationStep.CAPTURING_KISS_ROUND -> CaptureRoundStep(
                        round = currentRound,
                        captured = state.capturedInRound,
                        target = state.targetInRound,
                        audioLevel = state.audioLevel,
                        waveformBars = state.waveformBars,
                        feedbackMessage = state.feedbackMessage,
                        onMarkManual = {
                            haptics?.press()
                            onMarkManualKiss()
                        },
                        onRedo = {
                            haptics?.softTap()
                            onRedoRound()
                        }
                    )

                    CalibrationStep.REST_BETWEEN_ROUNDS -> RestStep(
                        secondsLeft = state.restRemainingSeconds,
                        nextRound = nextRound,
                        onStartNow = {
                            haptics?.press()
                            onSkipRest()
                        }
                    )

                    CalibrationStep.CAPTURING_NEGATIVES -> NegativeRoundStep(
                        round = currentRound,
                        secondsLeft = state.negativeRemainingSeconds,
                        audioLevel = state.audioLevel,
                        waveformBars = state.waveformBars
                    )

                    CalibrationStep.TRAINING -> TrainingStep()

                    CalibrationStep.RESULT -> ResultStep(
                        caught = state.trainingResult?.heldOutKissCaught ?: 0,
                        total = state.trainingResult?.heldOutKissTotal ?: 10,
                        falseCounts = state.trainingResult?.heldOutFalseCounts ?: 0,
                        onAccept = {
                            haptics?.confirm()
                            onAcceptModel()
                        },
                        onRetrain = {
                            haptics?.press()
                            onStart()
                        },
                        onKeepGeneric = {
                            haptics?.softTap()
                            onKeepGeneric()
                        }
                    )

                    CalibrationStep.ERROR -> ErrorStep(
                        message = state.errorMessage ?: "Something interrupted calibration.",
                        onRetry = {
                            haptics?.press()
                            onStart()
                        },
                        onClose = {
                            haptics?.softTap()
                            onBack()
                        }
                    )
                }
            }

            if (state.step == CalibrationStep.CAPTURING_KISS_ROUND ||
                state.step == CalibrationStep.REST_BETWEEN_ROUNDS ||
                state.step == CalibrationStep.CAPTURING_NEGATIVES
            ) {
                Spacer(modifier = Modifier.height(12.dp))
                RoundStepDots(
                    totalSteps = rounds.size,
                    activeIndex = state.roundIndex
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Leave calibration?") },
            text = { Text("Your current rounds won't be saved yet.") },
            dismissButton = {
                TextButton(
                    onClick = {
                        haptics?.softTap()
                        showDiscardDialog = false
                    }
                ) {
                    Text("Keep going")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics?.confirm()
                        showDiscardDialog = false
                        onBack()
                    }
                ) {
                    Text(
                        text = "Leave",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        )
    }
}

@Composable
private fun IntroStep(onStart: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(92.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = KissIcons.Heart,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(40.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.calibration_intro_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.calibration_intro_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Spacer(modifier = Modifier.height(28.dp))
        CozyCard(contentPadding = 18.dp) {
            Text(
                text = stringResource(R.string.calibration_plan_kisses),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(R.string.calibration_plan_negatives),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(R.string.calibration_plan_offline),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(28.dp))
        Button(
            onClick = onStart,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Text(
                text = stringResource(R.string.calibration_start),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun CaptureRoundStep(
    round: CalibrationRoundSpec,
    captured: Int,
    target: Int,
    audioLevel: Float,
    waveformBars: List<Float>,
    feedbackMessage: String?,
    onMarkManual: () -> Unit,
    onRedo: () -> Unit
) {
    val progress by animateFloatAsState(
        targetValue = (captured.toFloat() / target.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "roundProgress"
    )
    val tapInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Round ${round.index + 1} of 5",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = round.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = round.instruction,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        Spacer(modifier = Modifier.height(22.dp))

        ProgressRing(
            progress = progress,
            audioLevel = audioLevel,
            centerText = "$captured / $target",
            subText = "kisses captured"
        )

        Spacer(modifier = Modifier.height(14.dp))
        LiveWaveformView(
            bars = waveformBars,
            height = 48.dp,
            maxBars = 36,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier.height(30.dp),
            contentAlignment = Alignment.Center
        ) {
            if (feedbackMessage != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = feedbackMessage,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .cozyPressScale(tapInteraction, pressedScale = 0.96f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = tapInteraction,
                    indication = null,
                    onClick = onMarkManual
                ),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.calibration_mark_kiss),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onRedo) {
            Text(stringResource(R.string.calibration_redo_round))
        }
    }
}

@Composable
private fun RestStep(
    secondsLeft: Int,
    nextRound: CalibrationRoundSpec?,
    onStartNow: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.calibration_rest_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = nextRound?.let { "Next up: ${it.title}. ${it.instruction}" }
                ?: "Next up: background sounds round.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(modifier = Modifier.height(32.dp))
        Text(
            text = "$secondsLeft",
            fontSize = 64.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(32.dp))
        FilledTonalButton(
            onClick = onStartNow,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Text(stringResource(R.string.calibration_start_next))
        }
    }
}

@Composable
private fun NegativeRoundStep(
    round: CalibrationRoundSpec,
    secondsLeft: Int,
    audioLevel: Float,
    waveformBars: List<Float>
) {
    val progress by animateFloatAsState(
        targetValue = ((15 - secondsLeft).toFloat() / 15f).coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "negProgress"
    )
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Final round",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.tertiary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = round.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = round.instruction,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(modifier = Modifier.height(28.dp))
        ProgressRing(
            progress = progress,
            audioLevel = audioLevel,
            centerText = "${secondsLeft}s",
            subText = "left"
        )
        Spacer(modifier = Modifier.height(20.dp))
        LiveWaveformView(
            bars = waveformBars,
            height = 52.dp,
            maxBars = 36,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
    }
}

@Composable
private fun TrainingStep() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(strokeWidth = 5.dp, modifier = Modifier.size(56.dp))
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.calibration_training_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.calibration_plan_offline),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ResultStep(
    caught: Int,
    total: Int,
    falseCounts: Int,
    onAccept: () -> Unit,
    onRetrain: () -> Unit,
    onKeepGeneric: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.calibration_result_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.calibration_result_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        CozyCard(contentPadding = 22.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$caught / $total",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.calibration_caught_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$falseCounts",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (falseCounts == 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        }
                    )
                    Text(
                        text = stringResource(R.string.calibration_false_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (caught < 7 || falseCounts > 2) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Score looks low. Try moving closer or recording in a quieter spot, then retrain.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onAccept,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Text(
                text = stringResource(R.string.calibration_use_model),
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onRetrain,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Text(stringResource(R.string.calibration_retrain))
        }
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(onClick = onKeepGeneric) {
            Text(stringResource(R.string.calibration_keep_generic))
        }
    }
}

@Composable
private fun ErrorStep(
    message: String,
    onRetry: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Calibration stopped",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onRetry, shape = CircleShape) {
            Text(stringResource(R.string.calibration_retrain))
        }
        TextButton(onClick = onClose) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@Composable
private fun ProgressRing(
    progress: Float,
    audioLevel: Float,
    centerText: String,
    subText: String
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val fillColor = MaterialTheme.colorScheme.primary
    val pulseColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f + audioLevel.coerceIn(0f, 1f) * 0.2f)

    Box(
        modifier = Modifier.size(220.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 14.dp.toPx()
            val inset = stroke / 2f
            drawCircle(
                color = pulseColor,
                radius = size.minDimension * (0.34f + audioLevel.coerceIn(0f, 1f) * 0.08f)
            )
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            drawArc(
                color = fillColor,
                startAngle = -90f,
                sweepAngle = progress.coerceIn(0f, 1f) * 360f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerText,
                fontSize = 38.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum")
            )
            Text(
                text = subText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RoundStepDots(totalSteps: Int, activeIndex: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until totalSteps) {
            val isActive = i == activeIndex
            val isDone = i < activeIndex
            Box(
                modifier = Modifier
                    .width(if (isActive) 22.dp else 8.dp)
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isActive -> MaterialTheme.colorScheme.primary
                            isDone -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                    )
            )
        }
    }
}
