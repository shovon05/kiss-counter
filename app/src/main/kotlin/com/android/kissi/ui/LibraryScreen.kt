package com.android.kissi.ui

import android.media.MediaPlayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.kissi.R
import com.android.kissi.audio.RecordingMetadata
import com.android.kissi.audio.RecordingMode
import com.android.kissi.audio.WaveformMath
import com.android.kissi.audio.formatDuration
import com.android.kissi.audio.formatFileSize
import com.android.kissi.ui.components.CozyAmbientBackdrop
import com.android.kissi.ui.components.CozyCard
import com.android.kissi.ui.components.KissIcons
import com.android.kissi.ui.components.LocalCozyHaptics
import com.android.kissi.ui.components.PlaybackTimelineWithMarkers
import com.android.kissi.ui.components.cozyPressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    recordings: List<RecordingMetadata>,
    audioFileFor: (RecordingMetadata) -> File,
    denoisedFileFor: (RecordingMetadata) -> File?,
    exportingId: String?,
    cleaningNoiseId: String?,
    onRename: (id: String, newTitle: String) -> Unit,
    onDelete: (id: String) -> Unit,
    onCleanNoise: (RecordingMetadata) -> Unit,
    onShareWav: (RecordingMetadata, useClean: Boolean) -> Unit,
    onShareM4a: (RecordingMetadata, useClean: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCozyHaptics.current

    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var playerDurationMs by remember { mutableLongStateOf(0L) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var waveformCache by remember { mutableStateOf<Map<String, List<Float>>>(emptyMap()) }

    var renameTarget by remember { mutableStateOf<RecordingMetadata?>(null) }
    var deleteTarget by remember { mutableStateOf<RecordingMetadata?>(null) }
    var shareTarget by remember { mutableStateOf<RecordingMetadata?>(null) }
    var playCleanCopy by rememberSaveable { mutableStateOf(false) }
    var scrubPreviewFraction by remember { mutableStateOf<Float?>(null) }

    fun releasePlayer() {
        player?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (_: Throwable) {
            }
            try {
                it.release()
            } catch (_: Throwable) {
            }
        }
        player = null
        isPlaying = false
        positionMs = 0L
        playerDurationMs = 0L
    }

    DisposableEffect(Unit) {
        onDispose { releasePlayer() }
    }

    LaunchedEffect(selectedId) {
        val current = recordings.find { it.id == selectedId }
        if (current != null && !waveformCache.containsKey(current.id)) {
            val file = audioFileFor(current)
            val bars = withContext(Dispatchers.IO) {
                WaveformMath.extractWaveformBars(file, barCount = 56)
            }
            waveformCache = waveformCache + (current.id to bars)
        }
    }

    LaunchedEffect(isPlaying, selectedId) {
        while (isPlaying) {
            player?.let { mp ->
                positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
                playerDurationMs = runCatching { mp.duration.toLong() }.getOrDefault(playerDurationMs)
            }
            delay(80L)
        }
    }

    fun loadAndStartPlayer(
        item: RecordingMetadata,
        useClean: Boolean,
        startPositionMs: Long,
        autoPlay: Boolean
    ) {
        releasePlayer()
        selectedId = item.id
        val file = if (useClean) {
            denoisedFileFor(item)?.takeIf { it.exists() } ?: audioFileFor(item)
        } else {
            audioFileFor(item)
        }
        if (!file.exists()) return
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                isPlaying = false
                positionMs = 0L
                runCatching { it.seekTo(0) }
            }
            mp.prepare()
            val dur = mp.duration.toLong().coerceAtLeast(item.durationMs)
            val safePos = startPositionMs.coerceIn(0L, dur)
            if (safePos > 0L) {
                runCatching { mp.seekTo(safePos.toInt()) }
            }
            playerDurationMs = dur
            positionMs = safePos
            player = mp
            if (autoPlay) {
                mp.start()
                isPlaying = true
            }
        } catch (_: Throwable) {
            mp.release()
            releasePlayer()
        }
    }

    fun togglePlay(item: RecordingMetadata) {
        if (selectedId == item.id && player != null) {
            val mp = player ?: return
            if (isPlaying) {
                mp.pause()
                isPlaying = false
            } else {
                mp.start()
                isPlaying = true
            }
            return
        }
        val useCleanForItem = if (selectedId == item.id) playCleanCopy else false
        if (selectedId != item.id) {
            playCleanCopy = false
            scrubPreviewFraction = null
        }
        loadAndStartPlayer(
            item = item,
            useClean = useCleanForItem,
            startPositionMs = 0L,
            autoPlay = true
        )
    }

    fun switchSourceKeepingPosition(item: RecordingMetadata) {
        val resumePos = runCatching { player?.currentPosition?.toLong() }.getOrNull() ?: positionMs
        val wasPlaying = isPlaying
        val nextUseClean = !playCleanCopy
        playCleanCopy = nextUseClean
        if (selectedId == item.id && player != null) {
            loadAndStartPlayer(
                item = item,
                useClean = nextUseClean,
                startPositionMs = resumePos,
                autoPlay = wasPlaying
            )
        }
    }

    fun seekToMs(item: RecordingMetadata, targetMs: Long) {
        val safeTarget = targetMs.coerceAtLeast(0L)
        if (selectedId == item.id && player != null) {
            runCatching { player?.seekTo(safeTarget.toInt()) }
            positionMs = safeTarget
        } else {
            loadAndStartPlayer(
                item = item,
                useClean = playCleanCopy,
                startPositionMs = safeTarget,
                autoPlay = true
            )
        }
    }

    fun seekToFraction(item: RecordingMetadata, fraction: Float) {
        val targetDuration = if (selectedId == item.id && playerDurationMs > 0L) {
            playerDurationMs
        } else {
            item.durationMs
        }
        val targetMs = (fraction.coerceIn(0f, 1f) * targetDuration.toFloat()).toLong()
        seekToMs(item, targetMs)
    }

    CozyAmbientBackdrop(modifier = modifier, glowStrength = 0.06f) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.nav_library),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (recordings.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CozyCard(contentPadding = 28.dp) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = KissIcons.Library,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.library_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.library_empty_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(recordings, key = { it.id }) { item ->
                    val expanded = selectedId == item.id
                    val cardInteraction = remember { MutableInteractionSource() }
                    val dateText = remember(item.createdAtMs) {
                        SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault())
                            .format(Date(item.createdAtMs))
                    }
                    val totalDuration = if (expanded && playerDurationMs > 0L) {
                        playerDurationMs
                    } else {
                        item.durationMs
                    }
                    val progress = if (expanded && totalDuration > 0L) {
                        (positionMs.toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }

                    CozyCard(
                        modifier = Modifier
                            .cozyPressScale(cardInteraction, pressedScale = 0.98f)
                            .clip(RoundedCornerShape(30.dp))
                            .clickable(
                                interactionSource = cardInteraction,
                                indication = null
                            ) {
                                haptics?.softTap()
                                if (expanded) {
                                    releasePlayer()
                                    selectedId = null
                                } else {
                                    playCleanCopy = false
                                    scrubPreviewFraction = null
                                    selectedId = item.id
                                }
                            },
                        contentPadding = 18.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        haptics?.press()
                                        togglePlay(item)
                                    },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (expanded && isPlaying) {
                                            KissIcons.Pause
                                        } else {
                                            KissIcons.Play
                                        },
                                        contentDescription = if (expanded && isPlaying) {
                                            stringResource(R.string.btn_pause)
                                        } else {
                                            stringResource(R.string.btn_play)
                                        },
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$dateText · ${formatDuration(item.durationMs)} · ${formatFileSize(item.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Badges row
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (item.mode == RecordingMode.VOICE_AND_KISS || item.kissCount > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.tertiaryContainer
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = KissIcons.Heart,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = pluralStringResource(
                                                R.plurals.kisses_badge,
                                                item.kissCount,
                                                item.kissCount
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                }
                            } else {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = stringResource(R.string.mode_voice_only),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                val chLabel = if (item.channels >= 2) "Stereo" else "Mono"
                                Text(
                                    text = "${item.audioSourceName} · ${item.sampleRateHz / 1000} kHz $chLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        AnimatedVisibility(visible = expanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Spacer(modifier = Modifier.height(4.dp))
                                val displayPosMs = scrubPreviewFraction?.let { frac ->
                                    (frac * totalDuration.toFloat()).toLong()
                                } ?: positionMs
                                PlaybackTimelineWithMarkers(
                                    waveformBars = waveformCache[item.id].orEmpty(),
                                    progressFraction = progress,
                                    durationMs = totalDuration,
                                    kissMarkers = item.kissMarkers,
                                    onScrubPreview = { frac -> scrubPreviewFraction = frac },
                                    onSeekFraction = { frac ->
                                        haptics?.softTap()
                                        seekToFraction(item, frac)
                                    }
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = formatDuration(displayPosMs),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = if (scrubPreviewFraction != null) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    if (item.kissCount > 0) {
                                        Text(
                                            text = stringResource(R.string.timeline_markers_hint),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                    }
                                    Text(
                                        text = formatDuration(totalDuration),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (item.kissMarkers.isNotEmpty()) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        items(item.kissMarkers) { marker ->
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .semantics {
                                                        contentDescription = "Jump to kiss at ${formatDuration(marker.timestampMs)}"
                                                    }
                                                    .clickable {
                                                        haptics?.softTap()
                                                        // Slight pre-roll so user hears the full kiss
                                                        seekToMs(item, (marker.timestampMs - 250L).coerceAtLeast(0L))
                                                    }
                                            ) {
                                                Text(
                                                    text = formatDuration(marker.timestampMs),
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontFeatureSettings = "tnum"
                                                    ),
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                                // Noise-reduction copy control (always preserves original WAV)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (item.hasDenoisedCopy) {
                                        FilledTonalButton(
                                            onClick = {
                                                haptics?.softTap()
                                                switchSourceKeepingPosition(item)
                                            },
                                            shape = CircleShape,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = if (playCleanCopy) {
                                                    "Playing: ${stringResource(R.string.noise_source_clean)}"
                                                } else {
                                                    "Playing: ${stringResource(R.string.noise_source_original)}"
                                                },
                                                maxLines = 1
                                            )
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                haptics?.press()
                                                onCleanNoise(item)
                                            },
                                            enabled = cleaningNoiseId != item.id,
                                            shape = CircleShape,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            if (cleaningNoiseId == item.id) {
                                                CircularProgressIndicator(
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(stringResource(R.string.btn_cleaning_noise))
                                            } else {
                                                Text(stringResource(R.string.btn_clean_noise))
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    IconButton(
                                        onClick = {
                                            haptics?.softTap()
                                            renameTarget = item
                                        }
                                    ) {
                                        Icon(
                                            imageVector = KissIcons.Edit,
                                            contentDescription = stringResource(R.string.btn_rename),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            haptics?.softTap()
                                            shareTarget = item
                                        },
                                        enabled = exportingId != item.id
                                    ) {
                                        if (exportingId == item.id) {
                                            CircularProgressIndicator(
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = KissIcons.Share,
                                                contentDescription = stringResource(R.string.btn_share),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            haptics?.softTap()
                                            deleteTarget = item
                                        }
                                    ) {
                                        Icon(
                                            imageVector = KissIcons.Delete,
                                            contentDescription = stringResource(R.string.btn_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.rename_title)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(64) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        haptics?.softTap()
                        renameTarget = null
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics?.confirm()
                        onRename(target.id, text)
                        renameTarget = null
                    }
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_message, target.title)) },
            dismissButton = {
                TextButton(
                    onClick = {
                        haptics?.softTap()
                        deleteTarget = null
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics?.confirm()
                        if (selectedId == target.id) {
                            releasePlayer()
                            selectedId = null
                        }
                        onDelete(target.id)
                        deleteTarget = null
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

    shareTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { shareTarget = null },
            title = { Text(stringResource(R.string.share_format_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.share_format_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = {
                            haptics?.press()
                            shareTarget = null
                            onShareM4a(target, false)
                        },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.share_m4a))
                    }
                    OutlinedButton(
                        onClick = {
                            haptics?.press()
                            shareTarget = null
                            onShareWav(target, false)
                        },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.share_wav))
                    }
                    if (target.hasDenoisedCopy) {
                        FilledTonalButton(
                            onClick = {
                                haptics?.press()
                                shareTarget = null
                                onShareWav(target, true)
                            },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${stringResource(R.string.noise_cleaned_badge)} (WAV)")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics?.softTap()
                        shareTarget = null
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}
