package com.stemsolo.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.stemsolo.app.audio.StemType
import com.stemsolo.app.lyrics.LrcParser
import com.stemsolo.app.lyrics.LrcSearchResult
import com.stemsolo.app.lyrics.LyricLine
import com.stemsolo.app.ui.icons.StudioIcons
import com.stemsolo.app.ui.theme.CoralVocal
import com.stemsolo.app.ui.theme.CoralVocalDim
import com.stemsolo.app.ui.theme.CyanInstrument
import com.stemsolo.app.ui.theme.CyanInstrumentDim
import com.stemsolo.app.ui.theme.EmeraldSuccess
import com.stemsolo.app.ui.theme.ObsidianBg
import com.stemsolo.app.ui.theme.StudioOutline
import com.stemsolo.app.ui.theme.StudioSurface
import com.stemsolo.app.ui.theme.StudioSurfaceElevated
import com.stemsolo.app.ui.theme.TextMuted
import com.stemsolo.app.ui.theme.TextPrimary
import com.stemsolo.app.ui.theme.TextSecondary
import com.stemsolo.app.ui.theme.VioletBass

@Composable
internal fun KaraokeLyricsCard(
    state: StemSoloUiState,
    onOpenOnlineSearch: () -> Unit,
    onImportLrcFile: () -> Unit,
    onOpenPasteDialog: () -> Unit,
    onOpenFullScreenStage: () -> Unit,
    onSeekToLine: (LyricLine) -> Unit,
    onNudgeOffset: (Int) -> Unit,
    onResetOffset: () -> Unit,
    onStartTapToSync: () -> Unit,
    onStampNextLine: () -> Unit,
    onUndoStamp: () -> Unit,
    onFinishSync: () -> Unit,
    onCancelSync: () -> Unit,
    onClearLyrics: () -> Unit
) {
    val lyrics = state.lyrics

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            when {
                state.isSyncingLyrics -> CyanInstrument
                lyrics != null && lyrics.isSynced -> CyanInstrument.copy(alpha = 0.45f)
                else -> StudioOutline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            // Header Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(CyanInstrumentDim),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = StudioIcons.Lyrics,
                        contentDescription = null,
                        tint = CyanInstrument,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Karaoke Lyrics",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    val subtitle = when {
                        state.isSyncingLyrics -> "Tap-to-Sync: Line ${state.syncCursorIndex + 1} of ${lyrics?.lines?.size ?: 0}"
                        lyrics == null -> "Auto-scrolling .LRC or Tap-to-Sync"
                        lyrics.isSynced -> "${lyrics.lines.size} synced lines • Tap line to jump"
                        else -> "${lyrics.lines.size} lines (unsynced)"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isSyncingLyrics) CyanInstrument else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (lyrics != null && !state.isSyncingLyrics) {
                    Surface(
                        onClick = onOpenFullScreenStage,
                        shape = RoundedCornerShape(9.dp),
                        color = CyanInstrumentDim,
                        border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.6f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.Fullscreen,
                                contentDescription = "Open full-screen karaoke stage",
                                tint = CyanInstrument,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Stage",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = CyanInstrument
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenOnlineSearch,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Search,
                            contentDescription = "Search different lyrics",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = onClearLyrics,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Trash,
                            contentDescription = "Remove lyrics",
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            when {
                // 1. Empty State — 1-tap Online Search + 2 offline pills
                lyrics == null -> {
                    Button(
                        onClick = onOpenOnlineSearch,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanInstrument,
                            contentColor = Color(0xFF042F38)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Search,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Find Synced Lyrics Online",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onImportLrcFile,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, StudioOutline),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = StudioIcons.Upload,
                                contentDescription = null,
                                tint = TextPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import .LRC", color = TextPrimary, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onOpenPasteDialog,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, StudioOutline),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = StudioIcons.EditPencil,
                                contentDescription = null,
                                tint = TextPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Paste Lyrics", color = TextPrimary, maxLines = 1)
                        }
                    }
                }

                // 2. Interactive Tap-to-Sync Mode
                state.isSyncingLyrics -> {
                    val idx = state.syncCursorIndex.coerceIn(0, (lyrics.lines.size - 1).coerceAtLeast(0))
                    val currentLine = lyrics.lines.getOrNull(idx)
                    val nextLine = lyrics.lines.getOrNull(idx + 1)

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = StudioSurfaceElevated,
                        border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Text(
                                text = "TAP WHEN THIS LINE STARTS",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanInstrument,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = currentLine?.text.orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                textAlign = TextAlign.Center
                            )
                            if (nextLine != null) {
                                Text(
                                    text = nextLine.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Button(
                        onClick = onStampNextLine,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanInstrument,
                            contentColor = Color(0xFF042F38)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(
                            text = "Stamp Line (${idx + 1}/${lyrics.lines.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onUndoStamp,
                            enabled = idx > 0,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StudioOutline),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Undo", color = if (idx > 0) TextPrimary else TextMuted)
                        }
                        OutlinedButton(
                            onClick = onFinishSync,
                            enabled = idx > 0,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save", color = if (idx > 0) EmeraldSuccess else TextMuted)
                        }
                        TextButton(onClick = onCancelSync) {
                            Text("Cancel", color = TextSecondary)
                        }
                    }
                }

                // 3. Auto-Scrolling Synced (or Plain) Lyrics Preview
                else -> {
                    val activeIndex = if (lyrics.isSynced) {
                        LrcParser.activeLineIndex(lyrics.lines, state.positionMs, lyrics.offsetMs)
                    } else -1
                    val listState = rememberLazyListState()

                    LaunchedEffect(activeIndex) {
                        if (activeIndex >= 0 && lyrics.isSynced) {
                            listState.animateScrollToItem(
                                index = (activeIndex - 1).coerceAtLeast(0)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(164.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ObsidianBg.copy(alpha = 0.65f))
                    ) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(lyrics.lines) { index, line ->
                                val isActive = lyrics.isSynced && index == activeIndex
                                val isPast = lyrics.isSynced && activeIndex >= 0 && index < activeIndex
                                val textColor by animateColorAsState(
                                    targetValue = when {
                                        isActive -> CyanInstrument
                                        isPast -> TextMuted
                                        else -> TextSecondary
                                    },
                                    animationSpec = tween(durationMillis = 180),
                                    label = "lyricColor"
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = line.isTimestamped) { onSeekToLine(line) }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                ) {
                                    if (isActive) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(18.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(CyanInstrument)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = line.text,
                                        style = if (isActive) {
                                            MaterialTheme.typography.titleSmall
                                        } else {
                                            MaterialTheme.typography.bodyMedium
                                        },
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                        color = textColor
                                    )
                                }
                            }
                        }
                    }

                    // Bottom Mini Controls: Timing nudge (if synced) or Tap-to-Sync CTA
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (lyrics.isSynced) {
                            Surface(
                                onClick = { onNudgeOffset(-LrcParser.OFFSET_STEP_MS) },
                                shape = RoundedCornerShape(8.dp),
                                color = StudioSurfaceElevated,
                                border = BorderStroke(1.dp, StudioOutline)
                            ) {
                                Text(
                                    text = "−0.25s",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                            Surface(
                                onClick = onResetOffset,
                                shape = RoundedCornerShape(8.dp),
                                color = StudioSurfaceElevated
                            ) {
                                Text(
                                    text = "Sync ${LrcParser.formatOffsetLabel(lyrics.offsetMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (lyrics.offsetMs != 0) CyanInstrument else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                            Surface(
                                onClick = { onNudgeOffset(LrcParser.OFFSET_STEP_MS) },
                                shape = RoundedCornerShape(8.dp),
                                color = StudioSurfaceElevated,
                                border = BorderStroke(1.dp, StudioOutline)
                            ) {
                                Text(
                                    text = "+0.25s",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = "Re-sync",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                modifier = Modifier
                                    .clickable(onClick = onStartTapToSync)
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        } else {
                            Button(
                                onClick = onStartTapToSync,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyanInstrument,
                                    contentColor = Color(0xFF042F38)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Tap-to-Sync Lyrics", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onOpenPasteDialog,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, StudioOutline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Edit", color = TextPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun KaraokeFullScreenStage(
    state: StemSoloUiState,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onNextTrack: () -> Unit,
    onToggleRecording: () -> Unit,
    onSeekToLine: (LyricLine) -> Unit,
    onNudgeOffset: (Int) -> Unit,
    onResetOffset: () -> Unit,
    onGuideVocalsChange: (Float) -> Unit,
    onAdjustPitch: (Int) -> Unit
) {
    val lyrics = state.lyrics ?: return
    val stems = state.stems ?: return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        // Keep phone screen awake while Karaoke Stage is open
        val view = LocalView.current
        val context = LocalContext.current
        DisposableEffect(view, context) {
            val dialogWindow = (view.parent as? DialogWindowProvider)?.window
            val activityWindow = context.findActivity()?.window
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activityWindow?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activityWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        val activeIndex = if (lyrics.isSynced) {
            LrcParser.activeLineIndex(lyrics.lines, state.positionMs, lyrics.offsetMs)
        } else -1
        val countdown = if (lyrics.isSynced && state.isPlaying) {
            LrcParser.countdownProgress(lyrics.lines, activeIndex, state.positionMs, lyrics.offsetMs)
        } else null
        val listState = rememberLazyListState()

        LaunchedEffect(activeIndex) {
            if (activeIndex >= 0 && lyrics.isSynced) {
                listState.animateScrollToItem(
                    index = (activeIndex - 2).coerceAtLeast(0)
                )
            }
        }

        val progressFraction = if (state.durationMs > 0L) {
            (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
        } else 0f

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF0A101B),
                            ObsidianBg,
                            Color(0xFF0D1422)
                        )
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 1. Top Stage Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stems.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val keyLabel = when {
                        state.pitchSemitones > 0 -> "Key +${state.pitchSemitones} st"
                        state.pitchSemitones < 0 -> "Key ${state.pitchSemitones} st"
                        else -> "Original Key"
                    }
                    Text(
                        text = if (state.isRecording) {
                            "REC ${formatStageTime(state.recordedDurationMs)} • $keyLabel"
                        } else {
                            "Karaoke Stage • $keyLabel"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isRecording) CoralVocal else CyanInstrument
                    )
                }

                if (lyrics.isSynced) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Surface(
                            onClick = { onNudgeOffset(-LrcParser.OFFSET_STEP_MS) },
                            shape = RoundedCornerShape(8.dp),
                            color = StudioSurfaceElevated
                        ) {
                            Text(
                                text = "−",
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = LrcParser.formatOffsetLabel(lyrics.offsetMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lyrics.offsetMs != 0) CyanInstrument else TextSecondary,
                            modifier = Modifier
                                .clickable(onClick = onResetOffset)
                                .padding(horizontal = 4.dp)
                        )
                        Surface(
                            onClick = { onNudgeOffset(LrcParser.OFFSET_STEP_MS) },
                            shape = RoundedCornerShape(8.dp),
                            color = StudioSurfaceElevated
                        ) {
                            Text(
                                text = "+",
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = StudioIcons.Close,
                        contentDescription = "Exit Karaoke Stage",
                        tint = TextPrimary
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progressFraction },
                color = if (state.isRecording) CoralVocal else CyanInstrument,
                trackColor = StudioOutline.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
            )

            // Intro / Interlude 3-dot Lead-In Countdown OR Recording 4-Beat Count-In
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
            ) {
                if (state.countInBeatRemaining != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CoralVocal
                    ) {
                        Text(
                            text = "COUNT-IN  ${state.countInBeatRemaining}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                        )
                    }
                } else if (countdown != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val litDots = when {
                            countdown >= 0.66f -> 3
                            countdown >= 0.33f -> 2
                            else -> 1
                        }
                        for (dot in 1..3) {
                            Box(
                                modifier = Modifier
                                    .size(if (dot <= litDots) 9.dp else 7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (dot <= litDots) CyanInstrument else TextMuted.copy(alpha = 0.4f)
                                    )
                            )
                        }
                    }
                }
            }

            // 2. Giant Centered Auto-Scrolling Lyrics
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 84.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                itemsIndexed(lyrics.lines) { index, line ->
                    val isActive = lyrics.isSynced && index == activeIndex
                    val isNext = lyrics.isSynced && index == activeIndex + 1
                    val isPast = lyrics.isSynced && activeIndex >= 0 && index < activeIndex
                    val color by animateColorAsState(
                        targetValue = when {
                            isActive -> Color.White
                            isNext -> CyanInstrument.copy(alpha = 0.78f)
                            isPast -> TextMuted.copy(alpha = 0.50f)
                            else -> TextSecondary.copy(alpha = 0.75f)
                        },
                        animationSpec = tween(durationMillis = 200),
                        label = "stageLyricColor"
                    )

                    Text(
                        text = line.text,
                        style = if (isActive) {
                            MaterialTheme.typography.headlineSmall
                        } else {
                            MaterialTheme.typography.titleMedium
                        },
                        fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium,
                        color = color,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = line.isTimestamped) { onSeekToLine(line) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            // 3. Floating Minimal Stage Dock (Guide Vocals + Key Transpose + Transport + REC)
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = StudioSurface,
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    val guideVocals = state.effectiveGain(StemType.VOCALS).coerceIn(0f, 0.5f)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Guide Vocals ${(guideVocals * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            modifier = Modifier.width(104.dp)
                        )
                        Slider(
                            value = guideVocals,
                            onValueChange = onGuideVocalsChange,
                            valueRange = 0f..0.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = CoralVocal,
                                activeTrackColor = CoralVocal,
                                inactiveTrackColor = StudioSurfaceElevated
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(26.dp)
                        )
                        Surface(
                            onClick = { onAdjustPitch(-1) },
                            shape = RoundedCornerShape(8.dp),
                            color = StudioSurfaceElevated,
                            border = BorderStroke(1.dp, StudioOutline)
                        ) {
                            Text(
                                text = "−1",
                                style = MaterialTheme.typography.labelSmall,
                                color = VioletBass,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            onClick = { onAdjustPitch(1) },
                            shape = RoundedCornerShape(8.dp),
                            color = StudioSurfaceElevated,
                            border = BorderStroke(1.dp, StudioOutline)
                        ) {
                            Text(
                                text = "+1",
                                style = MaterialTheme.typography.labelSmall,
                                color = VioletBass,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = StudioOutline.copy(alpha = 0.5f))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(onClick = onSkipBack) {
                            Icon(
                                imageVector = StudioIcons.Rewind10,
                                contentDescription = "Back 10 seconds",
                                tint = TextPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        FilledIconButton(
                            onClick = onTogglePlayPause,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = CyanInstrument,
                                contentColor = Color(0xFF042F38)
                            ),
                            modifier = Modifier.size(54.dp)
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) StudioIcons.Pause else StudioIcons.Play,
                                contentDescription = if (state.isPlaying) "Pause" else "Play",
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        FilledIconButton(
                            onClick = onToggleRecording,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = if (state.isRecording) CoralVocal else CoralVocalDim,
                                contentColor = if (state.isRecording) Color.White else CoralVocal
                            ),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (state.isRecording) StudioIcons.StopSquare else StudioIcons.RecordDot,
                                contentDescription = if (state.isRecording) "Stop recording" else "Record vocals",
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        if (state.savedTracks.size > 1 && !state.isRecording) {
                            IconButton(onClick = onNextTrack) {
                                Icon(
                                    imageVector = StudioIcons.SkipNext,
                                    contentDescription = "Next song",
                                    tint = TextPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PasteLyricsDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text("Paste Karaoke Lyrics") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste [mm:ss.xx] LRC lyrics for instant auto-scroll, or plain lyrics to use Tap-to-Sync.",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = "[00:12.50] First line of the song...\n[00:16.80] Second line...",
                            color = TextMuted
                        )
                    },
                    minLines = 6,
                    maxLines = 10,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyanInstrument,
                        unfocusedBorderColor = StudioOutline,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = CyanInstrument
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.trim().isNotEmpty(),
                onClick = { onSave(draft) }
            ) {
                Text("Save Lyrics", color = CyanInstrument, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
internal fun LyricsSearchSheetContent(
    state: StemSoloUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectResult: (LrcSearchResult) -> Unit,
    onFallbackPaste: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
    ) {
        Text(
            text = "Find Synced Lyrics",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary
        )
        Text(
            text = "Powered by LRCLIB • Downloaded lyrics are cached locally for 100% offline use.",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = state.lyricsSearchQuery,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text("Artist - Song Title", color = TextMuted) },
                leadingIcon = {
                    Icon(
                        imageVector = StudioIcons.Search,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = StudioSurfaceElevated,
                    unfocusedContainerColor = StudioSurfaceElevated,
                    focusedBorderColor = CyanInstrument,
                    unfocusedBorderColor = StudioOutline,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = CyanInstrument
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onSearch,
                enabled = !state.isSearchingLyrics && state.lyricsSearchQuery.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanInstrument,
                    contentColor = Color(0xFF042F38)
                ),
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.height(54.dp)
            ) {
                Text("Go", fontWeight = FontWeight.Bold)
            }
        }

        when {
            state.isSearchingLyrics -> {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp)
                ) {
                    CircularProgressIndicator(
                        color = CyanInstrument,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Searching synced lyrics...", color = TextSecondary)
                }
            }

            state.lyricsSearchError != null -> {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = StudioSurfaceElevated,
                    border = BorderStroke(1.dp, StudioOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = state.lyricsSearchError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                        TextButton(onClick = onFallbackPaste) {
                            Text("Paste or Tap-to-Sync Manually", color = CyanInstrument)
                        }
                    }
                }
            }

            state.lyricsSearchResults.isNotEmpty() -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                ) {
                    itemsIndexed(state.lyricsSearchResults) { _, item ->
                        Surface(
                            onClick = { onSelectResult(item) },
                            shape = RoundedCornerShape(14.dp),
                            color = StudioSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (item.hasSyncedLyrics) CyanInstrument.copy(alpha = 0.45f) else StudioOutline
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.trackName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = buildList {
                                        add(item.artistName)
                                        if (item.durationSec > 0) add(formatStageTime(item.durationSec * 1000L))
                                        if (item.albumName.isNotBlank()) add(item.albumName)
                                    }.joinToString(" • ")
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (item.hasSyncedLyrics) CyanInstrumentDim else StudioSurface
                                ) {
                                    Text(
                                        text = if (item.hasSyncedLyrics) "SYNCED" else "PLAIN",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (item.hasSyncedLyrics) CyanInstrument else TextMuted,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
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

private fun formatStageTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    return String.format("%d:%02d", totalSeconds / 60L, totalSeconds % 60L)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
