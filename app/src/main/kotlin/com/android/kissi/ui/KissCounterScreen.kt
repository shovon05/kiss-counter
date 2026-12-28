package com.android.kissi.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.kissi.R
import com.android.kissi.core.EngineState
import com.android.kissi.ui.components.FloatingHeartsOverlay
import com.android.kissi.ui.components.KissIcons

data class KissCounterUiState(
    val totalKisses: Int = 0,
    val todayKisses: Int = 0,
    val milestoneMessage: String = "",
    val lastMatchPercent: Int? = null,
    val errorMessage: String? = null,
    val engineState: EngineState = EngineState.IDLE,
    val hasAudioPermission: Boolean = false,
    val audioLevel: Float = 0f,
    val burstTrigger: Int = 0,
    val recipientName: String = "",
    val loveNote: String = "",
    val sensitivity: Float = 0.55f,
    val hapticsEnabled: Boolean = true
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KissCounterScreen(
    state: KissCounterUiState,
    onToggleListening: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val heartScale = remember { Animatable(1f) }
    LaunchedEffect(state.burstTrigger) {
        if (state.burstTrigger <= 0) return@LaunchedEffect
        heartScale.snapTo(1f)
        heartScale.animateTo(
            targetValue = 1.22f,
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

    val targetGlowScale = if (state.engineState == EngineState.RUNNING) {
        1f + state.audioLevel.coerceIn(0f, 1f) * 0.22f
    } else {
        1f
    }
    val glowScale by animateFloatAsState(
        targetValue = targetGlowScale,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "heartGlowScale"
    )

    val (statusLabel, statusDotColor) = when (state.engineState) {
        EngineState.RUNNING -> stringResource(R.string.status_listening) to Color(0xFF34D399)
        EngineState.ERROR -> stringResource(R.string.status_error) to MaterialTheme.colorScheme.error
        EngineState.IDLE, EngineState.STOPPED -> {
            if (state.hasAudioPermission) {
                stringResource(R.string.status_paused) to Color(0xFFFBBF24)
            } else {
                stringResource(R.string.status_permission_needed) to Color(0xFFFBBF24)
            }
        }
    }

    val primaryButtonLabel = when {
        !state.hasAudioPermission -> stringResource(R.string.btn_grant_permission)
        state.engineState == EngineState.RUNNING -> stringResource(R.string.btn_pause_listening)
        else -> stringResource(R.string.btn_start_listening)
    }

    val detailText = when {
        state.errorMessage != null -> state.errorMessage
        !state.hasAudioPermission -> stringResource(R.string.permission_rationale)
        state.lastMatchPercent != null -> stringResource(R.string.last_match, state.lastMatchPercent)
        else -> stringResource(R.string.no_match_yet)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = {
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = KissIcons.Settings,
                                contentDescription = stringResource(R.string.btn_open_settings)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent
                    )
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Status pill
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(statusDotColor)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f, fill = true))
                Spacer(modifier = Modifier.height(20.dp))

                // Heart centerpiece with live audio glow and count
                val heartContentDescription = stringResource(R.string.app_name)
                Box(
                    modifier = Modifier
                        .size(260.dp)
                        .semantics { contentDescription = heartContentDescription },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(250.dp)
                            .scale(glowScale)
                            .background(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.34f),
                                        Color.Transparent
                                    )
                                ),
                                shape = CircleShape
                            )
                    )

                    Icon(
                        imageVector = KissIcons.Heart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(196.dp)
                            .scale(heartScale.value)
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(bottom = 12.dp)
                    ) {
                        Text(
                            text = state.totalKisses.toString(),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 52.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = stringResource(R.string.today_count, state.todayKisses),
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = state.milestoneMessage,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                Spacer(modifier = Modifier.weight(1f, fill = true))
                Spacer(modifier = Modifier.height(24.dp))

                // Bottom action card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = onToggleListening,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                        ) {
                            Text(
                                text = primaryButtonLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        // Non-intercepting particle overlay above screen content
        FloatingHeartsOverlay(burstTrigger = state.burstTrigger)
    }
}
