package com.stemsolo.app.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stemsolo.app.audio.EnginePreference
import com.stemsolo.app.audio.ExportFormat
import com.stemsolo.app.audio.LibraryFilter
import com.stemsolo.app.audio.MasterEqPreset
import com.stemsolo.app.audio.MasterEqSettings
import com.stemsolo.app.audio.MixPreset
import com.stemsolo.app.audio.PracticeMath
import com.stemsolo.app.audio.RecordingAlignment
import com.stemsolo.app.audio.RepeatMode
import com.stemsolo.app.audio.SavedTrack
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.SeparationProgress
import com.stemsolo.app.audio.StemType
import com.stemsolo.app.audio.VocalFxPreset
import com.stemsolo.app.lyrics.LrcParser
import com.stemsolo.app.lyrics.LyricLine
import com.stemsolo.app.ui.icons.StudioIcons
import com.stemsolo.app.ui.theme.AmberDrums
import com.stemsolo.app.ui.theme.AmberDrumsDim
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
import com.stemsolo.app.ui.theme.VioletBassDim

private enum class AppDestination {
    STUDIO,
    LIBRARY
}

private enum class StudioSubTab(val label: String) {
    MIXER("Mixer"),
    PRACTICE("Practice"),
    SING("Sing")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StemSoloScreen(viewModel: StemSoloViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var activeDestination by remember { mutableStateOf(AppDestination.STUDIO) }
    var activeStudioTab by remember { mutableStateOf(StudioSubTab.MIXER) }
    var showEngineSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var selectedExportFormat by remember { mutableStateOf(ExportFormat.M4A) }
    var trackPendingDelete by remember { mutableStateOf<SavedTrack?>(null) }
    var trackPendingRename by remember { mutableStateOf<SavedTrack?>(null) }
    var showPasteLyricsDialog by remember { mutableStateOf(false) }
    var showLyricsSearchSheet by remember { mutableStateOf(false) }
    var showFullScreenKaraoke by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            com.stemsolo.app.service.StemSoloService.startOrSync(context)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVocalRecording()
        } else {
            viewModel.onMicPermissionDenied()
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            activeDestination = AppDestination.STUDIO
            activeStudioTab = StudioSubTab.MIXER
            viewModel.onAudioSelected(uri)
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.onModelSelected(uri)
    }

    val m4aExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFormat.M4A.mimeType)
    ) { uri ->
        if (uri != null) viewModel.exportCurrentMix(uri, ExportFormat.M4A)
    }

    val wavExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFormat.WAV.mimeType)
    ) { uri ->
        if (uri != null) viewModel.exportCurrentMix(uri, ExportFormat.WAV)
    }

    val lyricsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importLyricsFromUri(uri)
    }

    val handleToggleRecording: () -> Unit = {
        if (state.countInBeatRemaining != null) {
            viewModel.cancelCountIn()
        } else if (state.isRecording) {
            viewModel.stopVocalRecording()
        } else {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                viewModel.startVocalRecording()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val handlePlayPause: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.togglePlayPause()
    }

    LaunchedEffect(state.pendingShare) {
        val payload = state.pendingShare ?: return@LaunchedEffect
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = payload.mimeType
            putExtra(Intent.EXTRA_STREAM, payload.uri)
            putExtra(Intent.EXTRA_TITLE, payload.fileName)
            putExtra(Intent.EXTRA_SUBJECT, payload.fileName)
            clipData = ClipData.newRawUri(payload.fileName, payload.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share ${payload.fileName}"))
        viewModel.consumePendingShare()
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatus()
        }
    }

    Scaffold(
        containerColor = ObsidianBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ObsidianBg),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    Brush.linearGradient(listOf(CyanInstrument, Color(0xFF0284C7)))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = StudioIcons.Instruments,
                                contentDescription = null,
                                tint = Color(0xFF042F38),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "StemSolo",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary
                        )
                    }
                },
                actions = {
                    if (state.stems != null && !state.isProcessing) {
                        if (state.isExporting) {
                            CircularProgressIndicator(
                                color = CyanInstrument,
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .padding(end = 10.dp)
                                    .size(20.dp)
                            )
                        } else {
                            IconButton(onClick = { showExportSheet = true }) {
                                Icon(
                                    imageVector = StudioIcons.Share,
                                    contentDescription = "Export or share mix",
                                    tint = CyanInstrument,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = { showEngineSheet = true },
                        shape = RoundedCornerShape(18.dp),
                        color = StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.selectedModelName != null && state.enginePreference != EnginePreference.SPECTRAL_DSP) {
                                CyanInstrument.copy(alpha = 0.55f)
                            } else {
                                StudioOutline
                            }
                        ),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.AiChip,
                                contentDescription = "Engine settings",
                                tint = CyanInstrument,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = state.activeEngineLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Docked Mini-Player when browsing Library while a song is loaded
                if (activeDestination == AppDestination.LIBRARY && state.stems != null && !state.isProcessing) {
                    MiniPlayerBar(
                        title = state.stems!!.title,
                        isPlaying = state.isPlaying,
                        progressFraction = if (state.durationMs > 0L) {
                            (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                        } else 0f,
                        hasMultipleTracks = state.savedTracks.size > 1,
                        onOpenStudio = { activeDestination = AppDestination.STUDIO },
                        onTogglePlayPause = handlePlayPause,
                        onSkipNext = viewModel::skipToNextTrack
                    )
                }

                HorizontalDivider(color = StudioOutline.copy(alpha = 0.7f), thickness = 1.dp)
                NavigationBar(
                    containerColor = StudioSurface,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = activeDestination == AppDestination.STUDIO,
                        onClick = { activeDestination = AppDestination.STUDIO },
                        icon = {
                            Icon(
                                imageVector = StudioIcons.Sliders,
                                contentDescription = "Studio",
                                modifier = Modifier.size(21.dp)
                            )
                        },
                        label = {
                            Text(
                                text = "Studio",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (activeDestination == AppDestination.STUDIO) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = CyanInstrument,
                            selectedTextColor = CyanInstrument,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary,
                            indicatorColor = CyanInstrumentDim
                        )
                    )
                    NavigationBarItem(
                        selected = activeDestination == AppDestination.LIBRARY,
                        onClick = { activeDestination = AppDestination.LIBRARY },
                        icon = {
                            Icon(
                                imageVector = StudioIcons.Library,
                                contentDescription = "Library",
                                modifier = Modifier.size(21.dp)
                            )
                        },
                        label = {
                            val label = if (state.savedTracks.isNotEmpty()) {
                                "Library (${state.savedTracks.size})"
                            } else {
                                "Library"
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (activeDestination == AppDestination.LIBRARY) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = CyanInstrument,
                            selectedTextColor = CyanInstrument,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary,
                            indicatorColor = CyanInstrumentDim
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            AnimatedVisibility(visible = state.errorMessage != null) {
                state.errorMessage?.let { error ->
                    Box(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                        ErrorBanner(message = error, onDismiss = viewModel::clearError)
                    }
                }
            }

            when (activeDestination) {
                AppDestination.STUDIO -> {
                    when {
                        state.isProcessing && state.progress != null -> {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 16.dp)
                            ) {
                                ProcessingCard(
                                    progress = state.progress!!,
                                    onCancel = viewModel::cancelSeparation
                                )
                            }
                        }

                        state.stems != null -> {
                            StudioWorkspace(
                                stems = state.stems!!,
                                state = state,
                                activeSubTab = activeStudioTab,
                                onSelectSubTab = { activeStudioTab = it },
                                onPickNewSong = { audioPicker.launch(arrayOf("audio/*")) },
                                onTogglePlayPause = handlePlayPause,
                                onSeekFraction = viewModel::seekToFraction,
                                onSkipBack = { viewModel.skipByMs(-10_000L) },
                                onSkipForward = { viewModel.skipByMs(10_000L) },
                                onPreviousTrack = viewModel::skipToPreviousTrack,
                                onNextTrack = viewModel::skipToNextTrack,
                                onCycleRepeatMode = viewModel::cycleRepeatMode,
                                onToggleShuffle = viewModel::toggleShuffle,
                                onSelectPreset = viewModel::selectPreset,
                                onStemVolumeChange = viewModel::setStemVolume,
                                onToggleStemMute = viewModel::toggleStemMute,
                                onToggleStemSolo = viewModel::toggleStemSolo,
                                onSelectMasterEqPreset = viewModel::selectMasterEqPreset,
                                onMasterEqBandChange = viewModel::setMasterEqBand,
                                onSpeedChange = viewModel::setPlaybackSpeed,
                                onAdjustPitch = viewModel::adjustPitchSemitones,
                                onResetPitch = viewModel::resetPitch,
                                onSetLoopA = viewModel::setLoopStart,
                                onSetLoopB = viewModel::setLoopEnd,
                                onToggleLoop = viewModel::toggleLoopEnabled,
                                onClearLoop = viewModel::clearLoop,
                                onToggleMetronome = viewModel::toggleMetronomeEnabled,
                                onAdjustBpm = viewModel::adjustMetronomeBpm,
                                onTapTempo = viewModel::tapMetronomeTempo,
                                onMetronomeVolumeChange = viewModel::setMetronomeVolume,
                                onToggleRecording = handleToggleRecording,
                                onToggleCountIn = viewModel::toggleCountInEnabled,
                                onVocalTakeGainChange = viewModel::setVocalTakeGain,
                                onToggleVocalTakeMute = viewModel::toggleVocalTakeMute,
                                onVocalTakeOffsetChange = viewModel::setVocalTakeOffsetMs,
                                onResetVocalTakeOffset = viewModel::resetVocalTakeOffset,
                                onSelectVocalFxPreset = viewModel::selectVocalFxPreset,
                                onVocalReverbChange = viewModel::setVocalReverbMix,
                                onVocalClarityChange = viewModel::setVocalClarity,
                                onVocalCompressionChange = viewModel::setVocalCompression,
                                onVocalDeEsserChange = viewModel::setVocalDeEsser,
                                onVocalDoublerChange = viewModel::setVocalDoubler,
                                onToggleVocalMixGlue = viewModel::toggleVocalMixGlue,
                                onSelectVocalTake = viewModel::selectVocalTake,
                                onAuditionVocalTake = viewModel::auditionVocalTakeFromStart,
                                onDiscardVocalTake = viewModel::discardVocalTake,
                                onOpenOnlineLyricsSearch = {
                                    showLyricsSearchSheet = true
                                    viewModel.prepareAndSearchOnlineLyrics()
                                },
                                onImportLrcFile = { lyricsPicker.launch(arrayOf("*/*")) },
                                onOpenPasteLyrics = { showPasteLyricsDialog = true },
                                onOpenFullScreenKaraoke = { showFullScreenKaraoke = true },
                                onSeekToLyricLine = viewModel::seekToLyricLine,
                                onNudgeLyricsOffset = viewModel::nudgeLyricsOffset,
                                onResetLyricsOffset = viewModel::resetLyricsOffset,
                                onStartTapToSync = viewModel::startTapToSync,
                                onStampNextLyricLine = viewModel::stampNextLyricLine,
                                onUndoLyricStamp = viewModel::undoLastLyricStamp,
                                onFinishTapToSync = viewModel::finishTapToSync,
                                onCancelTapToSync = viewModel::cancelTapToSync,
                                onClearLyrics = viewModel::clearLyrics,
                                onOpenExportSheet = { showExportSheet = true }
                            )
                        }

                        else -> {
                            Column(
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 16.dp)
                            ) {
                                ImportHeroCard(
                                    engineLabel = state.activeEngineLabel,
                                    savedTrackCount = state.savedTracks.size,
                                    onPickSong = { audioPicker.launch(arrayOf("audio/*")) },
                                    onOpenLibrary = { activeDestination = AppDestination.LIBRARY },
                                    onOpenModelSettings = { showEngineSheet = true }
                                )
                            }
                        }
                    }
                }

                AppDestination.LIBRARY -> {
                    LibraryScreenContent(
                        allTracks = state.savedTracks,
                        filteredTracks = state.filteredSavedTracks,
                        activeTrackId = state.activeTrackId,
                        totalBytes = state.totalLibraryBytes,
                        query = state.libraryQuery,
                        selectedFilter = state.libraryFilter,
                        onImportNewSong = { audioPicker.launch(arrayOf("audio/*")) },
                        onQueryChange = viewModel::setLibraryQuery,
                        onSelectFilter = viewModel::setLibraryFilter,
                        onSelectTrack = { track ->
                            viewModel.openSavedTrack(track)
                            activeDestination = AppDestination.STUDIO
                        },
                        onRequestRename = { trackPendingRename = it },
                        onRequestDelete = { trackPendingDelete = it }
                    )
                }
            }
        }
    }

    trackPendingRename?.let { pending ->
        var draftTitle by remember(pending.id) { mutableStateOf(pending.title) }
        AlertDialog(
            onDismissRequest = { trackPendingRename = null },
            containerColor = StudioSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Rename Song") },
            text = {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    singleLine = true,
                    label = { Text("Song Title") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyanInstrument,
                        unfocusedBorderColor = StudioOutline,
                        focusedLabelColor = CyanInstrument,
                        unfocusedLabelColor = TextSecondary,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = CyanInstrument
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draftTitle.trim().isNotEmpty(),
                    onClick = {
                        viewModel.renameSavedTrack(pending, draftTitle)
                        trackPendingRename = null
                    }
                ) {
                    Text("Save", color = CyanInstrument, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { trackPendingRename = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    trackPendingDelete?.let { pending ->
        AlertDialog(
            onDismissRequest = { trackPendingDelete = null },
            containerColor = StudioSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Delete Saved Song?") },
            text = {
                Text(
                    "Remove \"${pending.title}\" from your local library? This frees ${formatBytes(pending.sizeBytes)} of storage."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSavedTrack(pending)
                        trackPendingDelete = null
                    }
                ) {
                    Text("Delete", color = CoralVocal, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { trackPendingDelete = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showLyricsSearchSheet) {
        val searchSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showLyricsSearchSheet = false },
            sheetState = searchSheetState,
            containerColor = StudioSurface
        ) {
            LyricsSearchSheetContent(
                state = state,
                onQueryChange = viewModel::updateLyricsSearchQuery,
                onSearch = { viewModel.searchOnlineLyrics() },
                onSelectResult = { result ->
                    showLyricsSearchSheet = false
                    viewModel.selectOnlineLyricsResult(result)
                },
                onFallbackPaste = {
                    showLyricsSearchSheet = false
                    showPasteLyricsDialog = true
                }
            )
        }
    }

    if (showPasteLyricsDialog) {
        val existingText = state.lyrics?.let { LrcParser.serializeToLrc(it) }.orEmpty()
        PasteLyricsDialog(
            initialText = existingText,
            onDismiss = { showPasteLyricsDialog = false },
            onSave = { raw ->
                showPasteLyricsDialog = false
                viewModel.savePastedLyrics(raw)
            }
        )
    }

    if (showFullScreenKaraoke && state.lyrics != null && state.stems != null) {
        KaraokeFullScreenStage(
            state = state,
            onDismiss = { showFullScreenKaraoke = false },
            onTogglePlayPause = handlePlayPause,
            onSkipBack = { viewModel.skipByMs(-10_000L) },
            onNextTrack = viewModel::skipToNextTrack,
            onToggleRecording = handleToggleRecording,
            onSeekToLine = viewModel::seekToLyricLine,
            onNudgeOffset = viewModel::nudgeLyricsOffset,
            onResetOffset = viewModel::resetLyricsOffset,
            onGuideVocalsChange = viewModel::setGuideVocalsLevel,
            onAdjustPitch = viewModel::adjustPitchSemitones
        )
    }

    if (showEngineSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showEngineSheet = false },
            sheetState = sheetState,
            containerColor = StudioSurface
        ) {
            EngineSettingsSheetContent(
                state = state,
                onSelectModel = viewModel::selectModel,
                onSelectSpectralDsp = { viewModel.setEnginePreference(EnginePreference.SPECTRAL_DSP) },
                onImportModel = { modelPicker.launch(arrayOf("*/*")) },
                onRemoveImportedModel = viewModel::removeImportedModel,
                onReprocessTrack = {
                    showEngineSheet = false
                    viewModel.reprocessCurrentTrack()
                }
            )
        }
    }

    if (showExportSheet && state.stems != null) {
        val exportSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showExportSheet = false },
            sheetState = exportSheetState,
            containerColor = StudioSurface
        ) {
            ExportMixSheetContent(
                stems = state.stems!!,
                includesVocalTake = state.hasActiveVocalTake,
                selectedFormat = selectedExportFormat,
                onSelectFormat = { selectedExportFormat = it },
                onSaveToDevice = {
                    showExportSheet = false
                    val suggested = viewModel.suggestedExportFilename(selectedExportFormat)
                    if (selectedExportFormat == ExportFormat.M4A) {
                        m4aExporter.launch(suggested)
                    } else {
                        wavExporter.launch(suggested)
                    }
                },
                onShare = {
                    showExportSheet = false
                    viewModel.shareCurrentMix(selectedExportFormat)
                }
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    title: String,
    isPlaying: Boolean,
    progressFraction: Float,
    hasMultipleTracks: Boolean,
    onOpenStudio: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit
) {
    Surface(
        color = StudioSurfaceElevated,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenStudio)
    ) {
        Column {
            LinearProgressIndicator(
                progress = { progressFraction },
                color = CyanInstrument,
                trackColor = StudioOutline,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(CyanInstrumentDim),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = StudioIcons.Instruments,
                        contentDescription = null,
                        tint = CyanInstrument,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isPlaying) "Playing in Studio • Tap to open" else "Paused • Tap to open Studio",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                FilledIconButton(
                    onClick = onTogglePlayPause,
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = CyanInstrument,
                        contentColor = Color(0xFF042F38)
                    ),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) StudioIcons.Pause else StudioIcons.Play,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (hasMultipleTracks) {
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.SkipNext,
                            contentDescription = "Next song",
                            tint = TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioWorkspace(
    stems: SeparatedStems,
    state: StemSoloUiState,
    activeSubTab: StudioSubTab,
    onSelectSubTab: (StudioSubTab) -> Unit,
    onPickNewSong: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPreviousTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onSelectPreset: (MixPreset) -> Unit,
    onStemVolumeChange: (StemType, Float) -> Unit,
    onToggleStemMute: (StemType) -> Unit,
    onToggleStemSolo: (StemType) -> Unit,
    onSelectMasterEqPreset: (MasterEqPreset) -> Unit,
    onMasterEqBandChange: (Float?, Float?, Float?) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onAdjustPitch: (Int) -> Unit,
    onResetPitch: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onToggleLoop: () -> Unit,
    onClearLoop: () -> Unit,
    onToggleMetronome: () -> Unit,
    onAdjustBpm: (Int) -> Unit,
    onTapTempo: () -> Unit,
    onMetronomeVolumeChange: (Float) -> Unit,
    onToggleRecording: () -> Unit,
    onToggleCountIn: () -> Unit,
    onVocalTakeGainChange: (Float) -> Unit,
    onToggleVocalTakeMute: () -> Unit,
    onVocalTakeOffsetChange: (Int) -> Unit,
    onResetVocalTakeOffset: () -> Unit,
    onSelectVocalFxPreset: (VocalFxPreset) -> Unit,
    onVocalReverbChange: (Float) -> Unit,
    onVocalClarityChange: (Float) -> Unit,
    onVocalCompressionChange: (Float) -> Unit,
    onVocalDeEsserChange: (Float) -> Unit,
    onVocalDoublerChange: (Float) -> Unit,
    onToggleVocalMixGlue: () -> Unit,
    onSelectVocalTake: (String) -> Unit,
    onAuditionVocalTake: () -> Unit,
    onDiscardVocalTake: () -> Unit,
    onOpenOnlineLyricsSearch: () -> Unit,
    onImportLrcFile: () -> Unit,
    onOpenPasteLyrics: () -> Unit,
    onOpenFullScreenKaraoke: () -> Unit,
    onSeekToLyricLine: (LyricLine) -> Unit,
    onNudgeLyricsOffset: (Int) -> Unit,
    onResetLyricsOffset: () -> Unit,
    onStartTapToSync: () -> Unit,
    onStampNextLyricLine: () -> Unit,
    onUndoLyricStamp: () -> Unit,
    onFinishTapToSync: () -> Unit,
    onCancelTapToSync: () -> Unit,
    onClearLyrics: () -> Unit,
    onOpenExportSheet: () -> Unit
) {
    val hasActivePractice = state.isLoopEnabled || state.playbackSpeed != 1.0f || state.pitchSemitones != 0 || state.metronomeEnabled
    val hasActiveSing = state.isRecording || state.countInBeatRemaining != null || state.vocalTake != null || state.lyrics != null

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 6.dp)
    ) {
        // 1. Pinned Compact Player Deck (Always visible above Mixer / Practice / Sing!)
        CompactPlayerDeck(
            stems = stems,
            state = state,
            onPickNewSong = onPickNewSong,
            onTogglePlayPause = onTogglePlayPause,
            onSeekFraction = onSeekFraction,
            onSkipBack = onSkipBack,
            onSkipForward = onSkipForward,
            onPreviousTrack = onPreviousTrack,
            onNextTrack = onNextTrack,
            onCycleRepeatMode = onCycleRepeatMode,
            onToggleShuffle = onToggleShuffle
        )

        // 2. Focused 3-Mode Studio Segmented Bar (Mixer | Practice | Sing)
        StudioSegmentedBar(
            activeTab = activeSubTab,
            practiceBadgeActive = hasActivePractice,
            singBadgeActive = hasActiveSing,
            isRecording = state.isRecording,
            onSelectTab = onSelectSubTab
        )

        // 3. Dedicated Scrollable Panel for ONLY the Active Studio Tab
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
        ) {
            when (activeSubTab) {
                StudioSubTab.MIXER -> {
                    MixerSubTabContent(
                        stems = stems,
                        state = state,
                        onSelectPreset = onSelectPreset,
                        onStemVolumeChange = onStemVolumeChange,
                        onToggleStemMute = onToggleStemMute,
                        onToggleStemSolo = onToggleStemSolo,
                        onSelectMasterEqPreset = onSelectMasterEqPreset,
                        onMasterEqBandChange = onMasterEqBandChange
                    )
                }

                StudioSubTab.PRACTICE -> {
                    PracticeSubTabContent(
                        state = state,
                        onSpeedChange = onSpeedChange,
                        onAdjustPitch = onAdjustPitch,
                        onResetPitch = onResetPitch,
                        onSetLoopA = onSetLoopA,
                        onSetLoopB = onSetLoopB,
                        onToggleLoop = onToggleLoop,
                        onClearLoop = onClearLoop,
                        onToggleMetronome = onToggleMetronome,
                        onAdjustBpm = onAdjustBpm,
                        onTapTempo = onTapTempo,
                        onMetronomeVolumeChange = onMetronomeVolumeChange
                    )
                }

                StudioSubTab.SING -> {
                    SingSubTabContent(
                        state = state,
                        onToggleRecording = onToggleRecording,
                        onToggleCountIn = onToggleCountIn,
                        onVocalTakeGainChange = onVocalTakeGainChange,
                        onToggleVocalTakeMute = onToggleVocalTakeMute,
                        onVocalTakeOffsetChange = onVocalTakeOffsetChange,
                        onResetVocalTakeOffset = onResetVocalTakeOffset,
                        onSelectVocalFxPreset = onSelectVocalFxPreset,
                        onVocalReverbChange = onVocalReverbChange,
                        onVocalClarityChange = onVocalClarityChange,
                        onVocalCompressionChange = onVocalCompressionChange,
                        onVocalDeEsserChange = onVocalDeEsserChange,
                        onVocalDoublerChange = onVocalDoublerChange,
                        onToggleVocalMixGlue = onToggleVocalMixGlue,
                        onSelectVocalTake = onSelectVocalTake,
                        onAuditionVocalTake = onAuditionVocalTake,
                        onDiscardVocalTake = onDiscardVocalTake,
                        onOpenOnlineLyricsSearch = onOpenOnlineLyricsSearch,
                        onImportLrcFile = onImportLrcFile,
                        onOpenPasteLyrics = onOpenPasteLyrics,
                        onOpenFullScreenKaraoke = onOpenFullScreenKaraoke,
                        onSeekToLyricLine = onSeekToLyricLine,
                        onNudgeLyricsOffset = onNudgeLyricsOffset,
                        onResetLyricsOffset = onResetLyricsOffset,
                        onStartTapToSync = onStartTapToSync,
                        onStampNextLyricLine = onStampNextLyricLine,
                        onUndoLyricStamp = onUndoLyricStamp,
                        onFinishTapToSync = onFinishTapToSync,
                        onCancelTapToSync = onCancelTapToSync,
                        onClearLyrics = onClearLyrics,
                        onOpenExportSheet = onOpenExportSheet
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactPlayerDeck(
    stems: SeparatedStems,
    state: StemSoloUiState,
    onPickNewSong: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPreviousTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            if (state.isRecording) CoralVocal.copy(alpha = 0.7f) else StudioOutline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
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
                    val metaParts = buildList {
                        add(if (stems.isFourStem) "4-Stem" else "2-Stem")
                        if (state.playbackSpeed != 1.0f) add(formatSpeed(state.playbackSpeed))
                        if (state.pitchSemitones != 0) {
                            val sign = if (state.pitchSemitones > 0) "+" else ""
                            add("${sign}${state.pitchSemitones} st")
                        }
                        if (state.isLoopEnabled) add("Loop")
                        if (state.isRecording) add("REC ${formatTime(state.recordedDurationMs)}")
                    }
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isRecording) CoralVocal else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    onClick = onPickNewSong,
                    shape = RoundedCornerShape(10.dp),
                    color = StudioSurfaceElevated,
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Plus,
                            contentDescription = "Import new song",
                            tint = CyanInstrument,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "New",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val progressFraction = if (state.durationMs > 0L) {
                (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else 0f
            val loopStartFrac = if (state.durationMs > 0L && state.loopStartMs != null) {
                (state.loopStartMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else null
            val loopEndFrac = if (state.durationMs > 0L && state.loopEndMs != null) {
                (state.loopEndMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else null
            val vocalTakeStartFrac = if (state.durationMs > 0L && state.vocalTake != null) {
                (state.vocalTake.startMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else null
            val vocalTakeEndFrac = if (state.durationMs > 0L && state.vocalTake != null) {
                ((state.vocalTake.startMs + state.vocalTake.durationMs).toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else null

            WaveformScrubber(
                peaks = stems.waveformPeaks,
                progressFraction = progressFraction,
                loopStartFraction = loopStartFrac,
                loopEndFraction = loopEndFrac,
                loopEnabled = state.isLoopEnabled,
                vocalTakeStartFraction = vocalTakeStartFrac,
                vocalTakeEndFraction = vocalTakeEndFrac,
                onSeekFraction = onSeekFraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Timestamp + Repeat Mode / Queue Position Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = formatTime(state.positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanInstrument,
                    modifier = Modifier.width(42.dp)
                )

                val repeatAccent = when (state.repeatMode) {
                    RepeatMode.ALL -> CyanInstrument
                    RepeatMode.ONE -> EmeraldSuccess
                    RepeatMode.OFF -> TextMuted
                }
                val trackIndex = state.activeTrackId?.let { id ->
                    state.savedTracks.indexOfFirst { it.id == id }
                } ?: -1
                val queueSuffix = if (state.savedTracks.size > 1 && trackIndex >= 0) {
                    " • ${trackIndex + 1}/${state.savedTracks.size}"
                } else ""

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.savedTracks.size > 1) {
                        val shuffleAccent = if (state.isShuffleEnabled) VioletBass else TextMuted
                        Surface(
                            onClick = onToggleShuffle,
                            shape = RoundedCornerShape(8.dp),
                            color = if (state.isShuffleEnabled) VioletBassDim else StudioSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (state.isShuffleEnabled) VioletBass.copy(alpha = 0.6f) else StudioOutline
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Icon(
                                    imageVector = StudioIcons.Shuffle,
                                    contentDescription = "Toggle shuffle",
                                    tint = shuffleAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Shuffle",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (state.isShuffleEnabled) FontWeight.Bold else FontWeight.Medium,
                                    color = shuffleAccent
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = onCycleRepeatMode,
                        shape = RoundedCornerShape(8.dp),
                        color = if (state.repeatMode == RepeatMode.OFF) StudioSurfaceElevated else repeatAccent.copy(alpha = 0.14f),
                        border = BorderStroke(
                            1.dp,
                            if (state.repeatMode == RepeatMode.OFF) StudioOutline else repeatAccent.copy(alpha = 0.5f)
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.RepeatLoop,
                                contentDescription = "Cycle repeat mode",
                                tint = repeatAccent,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "${state.repeatMode.shortLabel}$queueSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = repeatAccent
                            )
                        }
                    }
                }

                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier.width(42.dp)
                ) {
                    Text(
                        text = formatTime(state.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Symmetrical Studio Transport Row: Prev • -10s • Play/Pause • +10s • Next
            val canSkipTracks = !state.isRecording && state.savedTracks.isNotEmpty()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onPreviousTrack,
                    enabled = canSkipTracks,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.SkipPrevious,
                        contentDescription = "Previous song",
                        tint = if (canSkipTracks) TextPrimary else TextMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = onSkipBack,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.Rewind10,
                        contentDescription = "Back 10 seconds",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                val animatedMaster by animateFloatAsState(
                    targetValue = if (state.isPlaying) state.masterLevel else 0f,
                    animationSpec = tween(durationMillis = 90),
                    label = "masterHalo"
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(56.dp)
                ) {
                    if (animatedMaster > 0.02f) {
                        Box(
                            modifier = Modifier
                                .size((46f + animatedMaster * 10f).dp)
                                .clip(CircleShape)
                                .background(CyanInstrument.copy(alpha = (animatedMaster * 0.28f).coerceIn(0f, 0.3f)))
                        )
                    }
                    FilledIconButton(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (state.isRecording) CoralVocal else CyanInstrument,
                            contentColor = if (state.isRecording) Color.White else Color(0xFF042F38)
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                state.isRecording -> StudioIcons.StopSquare
                                state.isPlaying -> StudioIcons.Pause
                                else -> StudioIcons.Play
                            },
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onSkipForward,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.Forward10,
                        contentDescription = "Forward 10 seconds",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onNextTrack,
                    enabled = canSkipTracks,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.SkipNext,
                        contentDescription = "Next song",
                        tint = if (canSkipTracks) TextPrimary else TextMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioSegmentedBar(
    activeTab: StudioSubTab,
    practiceBadgeActive: Boolean,
    singBadgeActive: Boolean,
    isRecording: Boolean,
    onSelectTab: (StudioSubTab) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            StudioSubTab.entries.forEach { tab ->
                val selected = tab == activeTab
                val dotColor = when (tab) {
                    StudioSubTab.PRACTICE -> if (practiceBadgeActive) EmeraldSuccess else null
                    StudioSubTab.SING -> if (singBadgeActive) CoralVocal else null
                    StudioSubTab.MIXER -> null
                }
                val activeAccent = when (tab) {
                    StudioSubTab.MIXER -> CyanInstrument
                    StudioSubTab.PRACTICE -> EmeraldSuccess
                    StudioSubTab.SING -> CoralVocal
                }

                Surface(
                    onClick = { onSelectTab(tab) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) StudioSurfaceElevated else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, activeAccent.copy(alpha = 0.55f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Text(
                            text = if (tab == StudioSubTab.SING && isRecording) "REC" else tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) activeAccent else TextSecondary
                        )
                        if (dotColor != null) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MixerSubTabContent(
    stems: SeparatedStems,
    state: StemSoloUiState,
    onSelectPreset: (MixPreset) -> Unit,
    onStemVolumeChange: (StemType, Float) -> Unit,
    onToggleStemMute: (StemType) -> Unit,
    onToggleStemSolo: (StemType) -> Unit,
    onSelectMasterEqPreset: (MasterEqPreset) -> Unit,
    onMasterEqBandChange: (Float?, Float?, Float?) -> Unit
) {
    // Quick Listening Mode Pills
    if (stems.isFourStem) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PresetPill("Instruments", state.activePreset == MixPreset.INSTRUMENTS_ONLY, CyanInstrument, { onSelectPreset(MixPreset.INSTRUMENTS_ONLY) }, Modifier.width(102.dp))
            PresetPill("Original", state.activePreset == MixPreset.ORIGINAL, EmeraldSuccess, { onSelectPreset(MixPreset.ORIGINAL) }, Modifier.width(82.dp))
            PresetPill("Drums", state.activePreset == MixPreset.DRUMS_ONLY, AmberDrums, { onSelectPreset(MixPreset.DRUMS_ONLY) }, Modifier.width(78.dp))
            PresetPill("Bass", state.activePreset == MixPreset.BASS_ONLY, VioletBass, { onSelectPreset(MixPreset.BASS_ONLY) }, Modifier.width(70.dp))
            PresetPill("Vocals", state.activePreset == MixPreset.VOCALS_ONLY, CoralVocal, { onSelectPreset(MixPreset.VOCALS_ONLY) }, Modifier.width(78.dp))
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PresetPill("Instruments", state.activePreset == MixPreset.INSTRUMENTS_ONLY, CyanInstrument, { onSelectPreset(MixPreset.INSTRUMENTS_ONLY) }, Modifier.weight(1f))
            PresetPill("Original", state.activePreset == MixPreset.ORIGINAL, EmeraldSuccess, { onSelectPreset(MixPreset.ORIGINAL) }, Modifier.weight(1f))
            PresetPill("Vocals Only", state.activePreset == MixPreset.VOCALS_ONLY, CoralVocal, { onSelectPreset(MixPreset.VOCALS_ONLY) }, Modifier.weight(1f))
        }
    }

    // Unified Compact Mixer Console Card
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val ordered = stems.orderedStems
            ordered.forEachIndexed { index, stemType ->
                val (icon, accent, accentContainer) = stemVisualStyle(stemType)
                val rawVolume = state.stemVolumes[stemType] ?: 1f
                val isSolo = state.soloStem == stemType
                val isEffectivelyMuted = state.isEffectivelyMuted(stemType)
                val liveLevel = if (state.isPlaying && !isEffectivelyMuted) {
                    state.stemLevels[stemType] ?: 0f
                } else 0f

                CompactStemStrip(
                    title = stemType.label,
                    icon = icon,
                    accent = accent,
                    accentContainer = accentContainer,
                    volume = rawVolume,
                    liveLevel = liveLevel,
                    effectivelyMuted = isEffectivelyMuted,
                    isSolo = isSolo,
                    showSoloButton = stems.isFourStem,
                    onVolumeChange = { onStemVolumeChange(stemType, it) },
                    onToggleMute = { onToggleStemMute(stemType) },
                    onToggleSolo = { onToggleStemSolo(stemType) }
                )

                if (index < ordered.lastIndex) {
                    HorizontalDivider(
                        color = StudioOutline.copy(alpha = 0.55f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
            }
        }
    }

    // Collapsible 3-Band Master EQ & Speaker Presets Card
    MasterEqCard(
        eq = state.masterEq,
        onSelectPreset = onSelectMasterEqPreset,
        onBandChange = onMasterEqBandChange
    )
}

@Composable
private fun MasterEqCard(
    eq: MasterEqSettings,
    onSelectPreset: (MasterEqPreset) -> Unit,
    onBandChange: (Float?, Float?, Float?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            if (!eq.isFlat) CyanInstrument.copy(alpha = 0.5f) else StudioOutline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (!eq.isFlat) CyanInstrumentDim else StudioSurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = StudioIcons.Sliders,
                        contentDescription = null,
                        tint = if (!eq.isFlat) CyanInstrument else TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Master EQ",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        text = if (eq.isFlat) {
                            "Flat • Applied live & to exported mixes"
                        } else {
                            "${eq.summaryLabel} • Bass ${MasterEqSettings.formatDb(eq.bassDb)} • Treble ${MasterEqSettings.formatDb(eq.trebleDb)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!eq.isFlat) CyanInstrument else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (expanded) "Hide" else "Tune",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = CyanInstrument
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        MasterEqPreset.entries.forEach { preset ->
                            PracticeChip(
                                label = preset.label,
                                selected = eq.preset == preset,
                                accent = CyanInstrument,
                                onClick = { onSelectPreset(preset) },
                                modifier = Modifier.width(102.dp)
                            )
                        }
                    }

                    CompactFxSlider(
                        label = "Bass (120 Hz)",
                        valueText = MasterEqSettings.formatDb(eq.bassDb),
                        value = eq.bassDb,
                        valueRange = MasterEqSettings.MIN_DB..MasterEqSettings.MAX_DB,
                        accent = VioletBass,
                        onValueChange = { onBandChange((it * 2f).toInt() / 2f, null, null) }
                    )
                    CompactFxSlider(
                        label = "Mid (1 kHz)",
                        valueText = MasterEqSettings.formatDb(eq.midDb),
                        value = eq.midDb,
                        valueRange = MasterEqSettings.MIN_DB..MasterEqSettings.MAX_DB,
                        accent = EmeraldSuccess,
                        onValueChange = { onBandChange(null, (it * 2f).toInt() / 2f, null) }
                    )
                    CompactFxSlider(
                        label = "Treble (7.5 kHz)",
                        valueText = MasterEqSettings.formatDb(eq.trebleDb),
                        value = eq.trebleDb,
                        valueRange = MasterEqSettings.MIN_DB..MasterEqSettings.MAX_DB,
                        accent = CyanInstrument,
                        onValueChange = { onBandChange(null, null, (it * 2f).toInt() / 2f) },
                        trailingAction = if (!eq.isFlat) {
                            "Reset" to { onSelectPreset(MasterEqPreset.FLAT) }
                        } else null
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactStemStrip(
    title: String,
    icon: ImageVector,
    accent: Color,
    accentContainer: Color,
    volume: Float,
    liveLevel: Float,
    effectivelyMuted: Boolean,
    isSolo: Boolean,
    showSoloButton: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit
) {
    val effectivePercent = if (effectivelyMuted) 0 else (volume * 100).toInt()
    val animatedLevel by animateFloatAsState(
        targetValue = liveLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 85),
        label = "vu_$title"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (effectivelyMuted) TextMuted else TextPrimary,
                modifier = Modifier.width(78.dp),
                maxLines = 1
            )
            StemLevelMeter(
                level = animatedLevel,
                accent = accent,
                segments = 12,
                modifier = Modifier
                    .weight(1f)
                    .height(5.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (showSoloButton) {
                Surface(
                    onClick = onToggleSolo,
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSolo) accent else StudioSurfaceElevated,
                    border = BorderStroke(1.dp, if (isSolo) accent else StudioOutline),
                    modifier = Modifier.padding(end = 6.dp)
                ) {
                    Text(
                        text = "S",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isSolo) ObsidianBg else TextSecondary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = "$effectivePercent%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (effectivePercent > 0) accent else TextMuted,
                modifier = Modifier.width(36.dp)
            )
            IconButton(
                onClick = onToggleMute,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = if (effectivelyMuted) StudioIcons.VolumeOff else StudioIcons.VolumeOn,
                    contentDescription = "Mute $title",
                    tint = if (effectivelyMuted) TextMuted else accent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Slider(
            value = if (effectivelyMuted) 0f else volume,
            onValueChange = onVolumeChange,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = StudioSurfaceElevated
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
        )
    }
}

@Composable
private fun PracticeSubTabContent(
    state: StemSoloUiState,
    onSpeedChange: (Float) -> Unit,
    onAdjustPitch: (Int) -> Unit,
    onResetPitch: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onToggleLoop: () -> Unit,
    onClearLoop: () -> Unit,
    onToggleMetronome: () -> Unit,
    onAdjustBpm: (Int) -> Unit,
    onTapTempo: () -> Unit,
    onMetronomeVolumeChange: (Float) -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // 1. A-B Loop Controls
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "A–B Loop Repeat",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PracticeChip(
                        label = state.loopStartMs?.let { "A ${formatTime(it)}" } ?: "Set A",
                        selected = state.loopStartMs != null,
                        accent = EmeraldSuccess,
                        onClick = onSetLoopA,
                        modifier = Modifier.weight(1f)
                    )
                    PracticeChip(
                        label = state.loopEndMs?.let { "B ${formatTime(it)}" } ?: "Set B",
                        selected = state.loopEndMs != null,
                        accent = EmeraldSuccess,
                        onClick = onSetLoopB,
                        modifier = Modifier.weight(1f)
                    )
                    PracticeChip(
                        label = if (state.isLoopEnabled) "Loop On" else "Loop Off",
                        selected = state.isLoopEnabled,
                        accent = EmeraldSuccess,
                        onClick = onToggleLoop,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.loopStartMs != null || state.loopEndMs != null) {
                        IconButton(
                            onClick = onClearLoop,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.Close,
                                contentDescription = "Clear loop",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = StudioOutline.copy(alpha = 0.55f))

            // 2. Pitch-Preserving Tempo Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Tempo (Pitch Locked)",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    PracticeMath.SPEED_PRESETS.forEach { spd ->
                        val isSelected = kotlin.math.abs(state.playbackSpeed - spd) < 0.01f
                        PracticeChip(
                            label = formatSpeed(spd),
                            selected = isSelected,
                            accent = CyanInstrument,
                            onClick = { onSpeedChange(spd) },
                            modifier = Modifier.width(62.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = StudioOutline.copy(alpha = 0.55f))

            // 3. Key Transpose (Semitones)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Key Transpose",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.pitchSemitones != 0) {
                        Text(
                            text = "Reset",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyanInstrument,
                            modifier = Modifier
                                .clickable(onClick = onResetPitch)
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PracticeChip(
                        label = "− 1 st",
                        selected = false,
                        accent = VioletBass,
                        onClick = { onAdjustPitch(-1) },
                        modifier = Modifier.width(72.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.pitchSemitones != 0) VioletBass.copy(alpha = 0.6f) else StudioOutline
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            val keyText = when {
                                state.pitchSemitones == 0 -> "Original Key (0 st)"
                                state.pitchSemitones > 0 -> "+${state.pitchSemitones} Semitones"
                                else -> "${state.pitchSemitones} Semitones"
                            }
                            Text(
                                text = keyText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (state.pitchSemitones != 0) VioletBass else TextPrimary
                            )
                        }
                    }
                    PracticeChip(
                        label = "+ 1 st",
                        selected = false,
                        accent = VioletBass,
                        onClick = { onAdjustPitch(1) },
                        modifier = Modifier.width(72.dp)
                    )
                }
            }

            HorizontalDivider(color = StudioOutline.copy(alpha = 0.55f))

            // 4. Practice Metronome & Tap-Tempo BPM
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Metronome & BPM",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Also sets your 4-beat Sing-Along Count-In tempo",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                    Surface(
                        onClick = onToggleMetronome,
                        shape = RoundedCornerShape(8.dp),
                        color = if (state.metronomeEnabled) AmberDrumsDim else StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.metronomeEnabled) AmberDrums else StudioOutline
                        )
                    ) {
                        Text(
                            text = if (state.metronomeEnabled) "Click ON" else "Click OFF",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (state.metronomeEnabled) AmberDrums else TextSecondary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PracticeChip(
                        label = "−5",
                        selected = false,
                        accent = AmberDrums,
                        onClick = { onAdjustBpm(-5) },
                        modifier = Modifier.width(44.dp)
                    )
                    PracticeChip(
                        label = "−1",
                        selected = false,
                        accent = AmberDrums,
                        onClick = { onAdjustBpm(-1) },
                        modifier = Modifier.width(42.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.metronomeEnabled) AmberDrums.copy(alpha = 0.6f) else StudioOutline
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "${state.metronomeBpm} BPM",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (state.metronomeEnabled) AmberDrums else TextPrimary
                            )
                        }
                    }
                    PracticeChip(
                        label = "+1",
                        selected = false,
                        accent = AmberDrums,
                        onClick = { onAdjustBpm(1) },
                        modifier = Modifier.width(42.dp)
                    )
                    PracticeChip(
                        label = "Tap",
                        selected = false,
                        accent = CyanInstrument,
                        onClick = onTapTempo,
                        modifier = Modifier.width(54.dp)
                    )
                }

                if (state.metronomeEnabled) {
                    CompactFxSlider(
                        label = "Click Volume",
                        valueText = "${(state.metronomeVolume * 100).toInt()}%",
                        value = state.metronomeVolume,
                        valueRange = 0.1f..1f,
                        accent = AmberDrums,
                        onValueChange = onMetronomeVolumeChange
                    )
                }
            }
        }
    }
}

@Composable
private fun SingSubTabContent(
    state: StemSoloUiState,
    onToggleRecording: () -> Unit,
    onToggleCountIn: () -> Unit,
    onVocalTakeGainChange: (Float) -> Unit,
    onToggleVocalTakeMute: () -> Unit,
    onVocalTakeOffsetChange: (Int) -> Unit,
    onResetVocalTakeOffset: () -> Unit,
    onSelectVocalFxPreset: (VocalFxPreset) -> Unit,
    onVocalReverbChange: (Float) -> Unit,
    onVocalClarityChange: (Float) -> Unit,
    onVocalCompressionChange: (Float) -> Unit,
    onVocalDeEsserChange: (Float) -> Unit,
    onVocalDoublerChange: (Float) -> Unit,
    onToggleVocalMixGlue: () -> Unit,
    onSelectVocalTake: (String) -> Unit,
    onAuditionVocalTake: () -> Unit,
    onDiscardVocalTake: () -> Unit,
    onOpenOnlineLyricsSearch: () -> Unit,
    onImportLrcFile: () -> Unit,
    onOpenPasteLyrics: () -> Unit,
    onOpenFullScreenKaraoke: () -> Unit,
    onSeekToLyricLine: (LyricLine) -> Unit,
    onNudgeLyricsOffset: (Int) -> Unit,
    onResetLyricsOffset: () -> Unit,
    onStartTapToSync: () -> Unit,
    onStampNextLyricLine: () -> Unit,
    onUndoLyricStamp: () -> Unit,
    onFinishTapToSync: () -> Unit,
    onCancelTapToSync: () -> Unit,
    onClearLyrics: () -> Unit,
    onOpenExportSheet: () -> Unit
) {
    var showFineTune by remember { mutableStateOf(false) }
    val hasTake = state.vocalTake != null

    val animatedMicLevel by animateFloatAsState(
        targetValue = if (state.isRecording) state.micLevel else 0f,
        animationSpec = tween(durationMillis = 75),
        label = "micVu"
    )
    val animatedTakeLevel by animateFloatAsState(
        targetValue = if (state.isPlaying && !state.isVocalTakeMuted) state.vocalTakeLevel else 0f,
        animationSpec = tween(durationMillis = 85),
        label = "takeVu"
    )

    // 0. Auto-Scrolling Karaoke Lyrics & Tap-to-Sync Card
    KaraokeLyricsCard(
        state = state,
        onOpenOnlineSearch = onOpenOnlineLyricsSearch,
        onImportLrcFile = onImportLrcFile,
        onOpenPasteDialog = onOpenPasteLyrics,
        onOpenFullScreenStage = onOpenFullScreenKaraoke,
        onSeekToLine = onSeekToLyricLine,
        onNudgeOffset = onNudgeLyricsOffset,
        onResetOffset = onResetLyricsOffset,
        onStartTapToSync = onStartTapToSync,
        onStampNextLine = onStampNextLyricLine,
        onUndoStamp = onUndoLyricStamp,
        onFinishSync = onFinishTapToSync,
        onCancelSync = onCancelTapToSync,
        onClearLyrics = onClearLyrics
    )

    // 1. Recording Card
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            when {
                state.isRecording || state.countInBeatRemaining != null -> CoralVocal
                else -> StudioOutline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            if (state.isRecording) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recording Mic Input",
                        style = MaterialTheme.typography.titleSmall,
                        color = CoralVocal
                    )
                    Text(
                        text = formatTime(state.recordedDurationMs),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = CoralVocal
                    )
                }
                StemLevelMeter(
                    level = animatedMicLevel,
                    accent = EmeraldSuccess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (!hasTake) {
                            "Headphones recommended for clean capture"
                        } else {
                            "Vocal Recorder • ${state.metronomeBpm} BPM"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        onClick = onToggleCountIn,
                        shape = RoundedCornerShape(8.dp),
                        color = if (state.countInEnabled) CyanInstrumentDim else StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.countInEnabled) CyanInstrument.copy(alpha = 0.6f) else StudioOutline
                        )
                    ) {
                        Text(
                            text = if (state.countInEnabled) "Count-In: 4 Beats" else "Count-In: Off",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.countInEnabled) CyanInstrument else TextSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Button(
                onClick = onToggleRecording,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isRecording || state.countInBeatRemaining != null) CoralVocal else CoralVocalDim,
                    contentColor = if (state.isRecording || state.countInBeatRemaining != null) Color.White else CoralVocal
                ),
                border = BorderStroke(1.dp, CoralVocal),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = if (state.isRecording || state.countInBeatRemaining != null) StudioIcons.StopSquare else StudioIcons.RecordDot,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        state.countInBeatRemaining != null -> "Count-In: ${state.countInBeatRemaining}... (Tap to Cancel)"
                        state.isRecording -> "Stop Recording"
                        state.vocalTakes.size >= com.stemsolo.app.audio.TrackLibraryRepository.MAX_VOCAL_TAKES ->
                            "Record New Take (Replaces Oldest)"
                        hasTake -> "Record Take ${state.vocalTakes.size + 1} from ${formatTime(state.positionMs)}"
                        else -> "Record Vocals from ${formatTime(state.positionMs)}"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    // 2. Recorded Take + Studio Vocal FX Rack
    if (hasTake && !state.isRecording) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurface),
            border = BorderStroke(1.dp, CoralVocal.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                // Header + Quick Audition/Discard
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.vocalTakes.size > 1) {
                                "My Vocals • ${state.vocalTake!!.label}"
                            } else {
                                "My Vocals"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "${formatTime(state.vocalTake!!.durationMs)} take • starts ${formatTime(state.vocalTake.startMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                    val volPct = if (state.isVocalTakeMuted) 0 else (state.vocalTakeGain * 100).toInt()
                    Text(
                        text = "$volPct%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (volPct > 0) CoralVocal else TextMuted
                    )
                    IconButton(
                        onClick = onToggleVocalTakeMute,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isVocalTakeMuted) StudioIcons.VolumeOff else StudioIcons.VolumeOn,
                            contentDescription = "Mute recorded vocals",
                            tint = if (state.isVocalTakeMuted) TextMuted else CoralVocal,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Multi-Take A/B Switcher Pills (instant live hot-swap while playing!)
                if (state.vocalTakes.size > 1) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        state.vocalTakes.forEach { takeItem ->
                            val isSelected = takeItem.id == state.vocalTake?.id
                            PracticeChip(
                                label = "${takeItem.label} (${formatTime(takeItem.durationMs)})",
                                selected = isSelected,
                                accent = CoralVocal,
                                onClick = { onSelectVocalTake(takeItem.id) },
                                modifier = Modifier.width(106.dp)
                            )
                        }
                    }
                }

                StemLevelMeter(
                    level = animatedTakeLevel,
                    accent = CoralVocal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                )

                Slider(
                    value = if (state.isVocalTakeMuted) 0f else state.vocalTakeGain,
                    onValueChange = onVocalTakeGainChange,
                    valueRange = 0f..1.5f,
                    colors = SliderDefaults.colors(
                        thumbColor = CoralVocal,
                        activeTrackColor = CoralVocal,
                        inactiveTrackColor = StudioSurfaceElevated
                    ),
                    modifier = Modifier.height(30.dp)
                )

                HorizontalDivider(color = StudioOutline.copy(alpha = 0.55f))

                // Studio Vocal FX Presets
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Vocal FX",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (!state.vocalFx.isBypassed) {
                        Surface(
                            onClick = onToggleVocalMixGlue,
                            shape = RoundedCornerShape(8.dp),
                            color = if (state.vocalFx.mixGlueEnabled) EmeraldSuccess.copy(alpha = 0.16f) else StudioSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (state.vocalFx.mixGlueEnabled) EmeraldSuccess else StudioOutline
                            )
                        ) {
                            Text(
                                text = if (state.vocalFx.mixGlueEnabled) "Mix Glue ON" else "Mix Glue OFF",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (state.vocalFx.mixGlueEnabled) EmeraldSuccess else TextSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    VocalFxPreset.entries.forEach { preset ->
                        val isSelected = state.vocalFx.preset == preset
                        val chipAccent = if (preset == VocalFxPreset.RAW) TextSecondary else VioletBass
                        PracticeChip(
                            label = preset.label,
                            selected = isSelected,
                            accent = chipAccent,
                            onClick = { onSelectVocalFxPreset(preset) },
                            modifier = Modifier.width(92.dp)
                        )
                    }
                }

                // Collapsible Fine-Tune FX & Timing Sync Drawer
                Surface(
                    onClick = { showFineTune = !showFineTune },
                    shape = RoundedCornerShape(10.dp),
                    color = StudioSurfaceElevated,
                    border = BorderStroke(1.dp, StudioOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "Fine-Tune FX & Timing Sync (${RecordingAlignment.formatOffsetLabel(state.vocalTakeOffsetMs)})",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (showFineTune) "Hide" else "Adjust",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = CyanInstrument
                        )
                    }
                }

                AnimatedVisibility(visible = showFineTune) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // Timing Sync
                        CompactFxSlider(
                            label = "Timing Sync",
                            valueText = RecordingAlignment.formatOffsetLabel(state.vocalTakeOffsetMs),
                            value = state.vocalTakeOffsetMs.toFloat(),
                            valueRange = RecordingAlignment.MIN_OFFSET_MS.toFloat()..RecordingAlignment.MAX_OFFSET_MS.toFloat(),
                            accent = CyanInstrument,
                            onValueChange = { onVocalTakeOffsetChange((it / 10f).toInt() * 10) },
                            trailingAction = if (state.vocalTakeOffsetMs != RecordingAlignment.DEFAULT_OFFSET_MS) {
                                "Reset" to onResetVocalTakeOffset
                            } else null
                        )

                        if (!state.vocalFx.isBypassed) {
                            CompactFxSlider(
                                label = "Reverb Space",
                                valueText = "${((state.vocalFx.reverbMix / 0.65f) * 100).toInt()}%",
                                value = state.vocalFx.reverbMix,
                                valueRange = 0f..0.65f,
                                accent = VioletBass,
                                onValueChange = onVocalReverbChange
                            )
                            CompactFxSlider(
                                label = "Studio Clarity (EQ)",
                                valueText = "${(state.vocalFx.clarity * 100).toInt()}%",
                                value = state.vocalFx.clarity,
                                valueRange = 0f..1f,
                                accent = CyanInstrument,
                                onValueChange = onVocalClarityChange
                            )
                            CompactFxSlider(
                                label = "Vocal Compression",
                                valueText = "${(state.vocalFx.compression * 100).toInt()}%",
                                value = state.vocalFx.compression,
                                valueRange = 0f..1f,
                                accent = EmeraldSuccess,
                                onValueChange = onVocalCompressionChange
                            )
                            CompactFxSlider(
                                label = "De-Esser (Smooth S/T)",
                                valueText = "${(state.vocalFx.deEsser * 100).toInt()}%",
                                value = state.vocalFx.deEsser,
                                valueRange = 0f..1f,
                                accent = AmberDrums,
                                onValueChange = onVocalDeEsserChange
                            )
                            CompactFxSlider(
                                label = "Vocal Doubler (Stereo Width)",
                                valueText = "${(state.vocalFx.doubler * 100).toInt()}%",
                                value = state.vocalFx.doubler,
                                valueRange = 0f..1f,
                                accent = CoralVocal,
                                onValueChange = onVocalDoublerChange
                            )
                        }
                    }
                }

                // Bottom Action Row: Audition • Export Cover • Discard
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onAuditionVocalTake,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Play,
                            contentDescription = null,
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Audition", color = EmeraldSuccess, maxLines = 1)
                    }
                    Button(
                        onClick = onOpenExportSheet,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanInstrument,
                            contentColor = Color(0xFF042F38)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Share,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Export Cover", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    IconButton(
                        onClick = onDiscardVocalTake,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(StudioSurfaceElevated)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Trash,
                            contentDescription = "Discard vocal take",
                            tint = TextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactFxSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit,
    trailingAction: Pair<String, () -> Unit>? = null
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
                modifier = Modifier.weight(1f)
            )
            if (trailingAction != null) {
                Text(
                    text = trailingAction.first,
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanInstrument,
                    modifier = Modifier
                        .clickable(onClick = trailingAction.second)
                        .padding(end = 10.dp)
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = StudioSurfaceElevated
            ),
            modifier = Modifier.height(30.dp)
        )
    }
}

@Composable
private fun LibraryScreenContent(
    allTracks: List<SavedTrack>,
    filteredTracks: List<SavedTrack>,
    activeTrackId: String?,
    totalBytes: Long,
    query: String,
    selectedFilter: LibraryFilter,
    onImportNewSong: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSelectTrack: (SavedTrack) -> Unit,
    onRequestRename: (SavedTrack) -> Unit,
    onRequestDelete: (SavedTrack) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp, bottom = 20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Saved Library",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary
                )
                val trackLabel = if (allTracks.size == 1) "1 song" else "${allTracks.size} songs"
                Text(
                    text = "$trackLabel • ${formatBytes(totalBytes)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
            Button(
                onClick = onImportNewSong,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanInstrument,
                    contentColor = Color(0xFF042F38)
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Plus,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Import", fontWeight = FontWeight.Bold)
            }
        }

        if (allTracks.isEmpty()) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(28.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(CyanInstrumentDim),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = StudioIcons.Library,
                            contentDescription = null,
                            tint = CyanInstrument,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        text = "No Saved Songs Yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = "Every song you separate is automatically compressed and saved here for instant offline playback.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
            return
        }

        if (allTracks.size >= 2 || query.isNotEmpty() || selectedFilter != LibraryFilter.ALL) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = {
                    Text(
                        text = "Search saved songs...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = StudioIcons.Search,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                imageVector = StudioIcons.Close,
                                contentDescription = "Clear search",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = StudioSurface,
                    unfocusedContainerColor = StudioSurface,
                    focusedBorderColor = CyanInstrument.copy(alpha = 0.7f),
                    unfocusedBorderColor = StudioOutline,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = CyanInstrument
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                LibraryFilter.entries.forEach { filter ->
                    val count = allTracks.count { filter.matches(it) }
                    val accent = when (filter) {
                        LibraryFilter.ALL -> CyanInstrument
                        LibraryFilter.FOUR_STEM -> VioletBass
                        LibraryFilter.COVERS -> CoralVocal
                    }
                    PracticeChip(
                        label = "${filter.label} ($count)",
                        selected = selectedFilter == filter,
                        accent = accent,
                        onClick = { onSelectFilter(filter) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (filteredTracks.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurface,
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp, horizontal = 16.dp)
                ) {
                    Text(
                        text = if (query.isNotBlank()) {
                            "No songs match \"$query\""
                        } else {
                            "No songs in ${selectedFilter.label}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    TextButton(
                        onClick = {
                            onQueryChange("")
                            onSelectFilter(LibraryFilter.ALL)
                        }
                    ) {
                        Text("Show All Songs", color = CyanInstrument)
                    }
                }
            }
        }

        filteredTracks.forEach { track ->
            val isActive = track.id == activeTrackId
            Surface(
                onClick = { onSelectTrack(track) },
                shape = RoundedCornerShape(16.dp),
                color = if (isActive) StudioSurfaceElevated else StudioSurface,
                border = BorderStroke(
                    width = if (isActive) 1.5.dp else 1.dp,
                    color = if (isActive) CyanInstrument.copy(alpha = 0.7f) else StudioOutline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isActive) CyanInstrumentDim else StudioSurfaceElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isActive) StudioIcons.Instruments else StudioIcons.MusicNote,
                            contentDescription = null,
                            tint = if (isActive) CyanInstrument else TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (isActive) CyanInstrument else TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (track.isFourStem) VioletBassDim else CyanInstrumentDim
                            ) {
                                Text(
                                    text = if (track.isFourStem) "4-STEM" else "2-STEM",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (track.isFourStem) VioletBass else CyanInstrument,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                            if (track.hasVocalTake) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = CoralVocalDim
                                ) {
                                    Text(
                                        text = "COVER",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = CoralVocal,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${formatTime(track.durationMs)} • ${formatBytes(track.sizeBytes)} • ${track.engineName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onRequestRename(track) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.EditPencil,
                            contentDescription = "Rename ${track.title}",
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = { onRequestDelete(track) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = StudioIcons.Trash,
                            contentDescription = "Delete ${track.title}",
                            tint = TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportHeroCard(
    engineLabel: String,
    savedTrackCount: Int,
    onPickSong: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenModelSettings: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(CyanInstrumentDim),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = StudioIcons.MusicNote,
                    contentDescription = null,
                    tint = CyanInstrument,
                    modifier = Modifier.size(32.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Isolate Stems & Sing Along",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Split any song into Drums, Bass, Other & Vocals locally on your phone — offline, private, and studio-ready.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = onPickSong,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanInstrument,
                    contentColor = Color(0xFF042F38)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Upload,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Import Song from Device",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (savedTrackCount > 0) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenLibrary,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, StudioOutline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.Library,
                        contentDescription = null,
                        tint = CyanInstrument,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Open Saved Library ($savedTrackCount)",
                        color = TextPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                onClick = onOpenModelSettings,
                shape = RoundedCornerShape(12.dp),
                color = StudioSurfaceElevated,
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.AiChip,
                        contentDescription = null,
                        tint = CyanInstrument,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Engine: $engineLabel",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Tap to switch 4-Stem / 2-Stem AI or import .tflite",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessingCard(
    progress: SeparationProgress,
    onCancel: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(
                color = CyanInstrument,
                trackColor = StudioSurfaceElevated,
                strokeWidth = 4.dp,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Separating Audio Stems",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = progress.statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(18.dp))
            LinearProgressIndicator(
                progress = { progress.fraction.coerceIn(0f, 1f) },
                color = CyanInstrument,
                trackColor = StudioSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${(progress.fraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = CyanInstrument
            )
            Spacer(modifier = Modifier.height(14.dp))
            TextButton(onClick = onCancel) {
                Text("Cancel", color = CoralVocal)
            }
        }
    }
}

@Composable
private fun ExportMixSheetContent(
    stems: SeparatedStems,
    includesVocalTake: Boolean,
    selectedFormat: ExportFormat,
    onSelectFormat: (ExportFormat) -> Unit,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (includesVocalTake) "Export or Share Vocal Cover" else "Export or Share Mix",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary
        )
        Text(
            text = if (includesVocalTake) {
                "Mixes your synced Sing-Along vocal recording (with Studio Vocal FX) and current stem levels for \"${stems.title}\"."
            } else {
                "Renders your current fader levels, mutes, and solo settings for \"${stems.title}\"."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )

        ExportFormat.entries.forEach { format ->
            val estSize = formatBytes(format.estimateBytes(stems.durationMs, stems.sampleRate))
            EngineOptionRow(
                title = "${format.title} • ~$estSize",
                description = format.subtitle,
                selected = selectedFormat == format,
                onClick = { onSelectFormat(format) }
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onSaveToDevice,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Download,
                    contentDescription = null,
                    tint = CyanInstrument,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save File", color = CyanInstrument, fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = onShare,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanInstrument,
                    contentColor = Color(0xFF042F38)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Share,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Share", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PracticeChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else StudioSurfaceElevated,
        border = BorderStroke(1.dp, if (selected) accent else StudioOutline),
        modifier = modifier.height(36.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else TextPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun WaveformScrubber(
    peaks: List<Float>,
    progressFraction: Float,
    loopStartFraction: Float? = null,
    loopEndFraction: Float? = null,
    loopEnabled: Boolean = false,
    vocalTakeStartFraction: Float? = null,
    vocalTakeEndFraction: Float? = null,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val safePeaks = if (peaks.isEmpty()) List(64) { 0.2f } else peaks

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(StudioSurfaceElevated)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekFraction(fraction)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val fraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekFraction(fraction)
                }
            }
    ) {
        val horizontalPadding = 10.dp.toPx()
        val usableWidth = (size.width - horizontalPadding * 2).coerceAtLeast(1f)
        val count = safePeaks.size
        val slotWidth = usableWidth / count
        val barWidth = (slotWidth * 0.62f).coerceAtLeast(2.dp.toPx())
        val centerY = size.height / 2f
        val maxBarHeight = size.height * 0.76f

        if (loopStartFraction != null && loopEndFraction != null && loopEndFraction > loopStartFraction) {
            val leftX = horizontalPadding + loopStartFraction * usableWidth
            val rightX = horizontalPadding + loopEndFraction * usableWidth
            drawRect(
                color = EmeraldSuccess.copy(alpha = if (loopEnabled) 0.18f else 0.08f),
                topLeft = Offset(leftX, 0f),
                size = Size((rightX - leftX).coerceAtLeast(2f), size.height)
            )
        }

        for (i in 0 until count) {
            val barFraction = i.toFloat() / count
            val isPlayed = barFraction <= progressFraction
            val inLoop = loopEnabled && loopStartFraction != null && loopEndFraction != null &&
                barFraction in loopStartFraction..loopEndFraction
            val barHeight = (safePeaks[i].coerceIn(0.08f, 1f) * maxBarHeight)
            val left = horizontalPadding + i * slotWidth + (slotWidth - barWidth) / 2f
            val top = centerY - barHeight / 2f

            val barColor = when {
                isPlayed && inLoop -> EmeraldSuccess
                isPlayed -> CyanInstrument
                inLoop -> EmeraldSuccess.copy(alpha = 0.45f)
                else -> TextMuted.copy(alpha = 0.45f)
            }

            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }

        if (loopStartFraction != null) {
            val ax = horizontalPadding + loopStartFraction * usableWidth
            drawLine(
                color = EmeraldSuccess,
                start = Offset(ax, 2.dp.toPx()),
                end = Offset(ax, size.height - 2.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
        }
        if (loopEndFraction != null) {
            val bx = horizontalPadding + loopEndFraction * usableWidth
            drawLine(
                color = EmeraldSuccess,
                start = Offset(bx, 2.dp.toPx()),
                end = Offset(bx, size.height - 2.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
        }

        if (vocalTakeStartFraction != null && vocalTakeEndFraction != null && vocalTakeEndFraction > vocalTakeStartFraction) {
            val leftX = horizontalPadding + vocalTakeStartFraction * usableWidth
            val rightX = horizontalPadding + vocalTakeEndFraction * usableWidth
            val ribbonHeight = 3.5.dp.toPx()
            drawRoundRect(
                color = CoralVocal.copy(alpha = 0.85f),
                topLeft = Offset(leftX, size.height - ribbonHeight - 2.dp.toPx()),
                size = Size((rightX - leftX).coerceAtLeast(3.dp.toPx()), ribbonHeight),
                cornerRadius = CornerRadius(ribbonHeight / 2f, ribbonHeight / 2f)
            )
        }

        val playheadX = horizontalPadding + progressFraction * usableWidth
        drawLine(
            color = TextPrimary,
            start = Offset(playheadX, 5.dp.toPx()),
            end = Offset(playheadX, size.height - 5.dp.toPx()),
            strokeWidth = 2.dp.toPx()
        )
    }
}

@Composable
private fun PresetPill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else StudioSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else StudioOutline
        ),
        modifier = modifier.height(38.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else TextSecondary,
                maxLines = 1
            )
        }
    }
}

private fun stemVisualStyle(stemType: StemType): Triple<ImageVector, Color, Color> = when (stemType) {
    StemType.DRUMS -> Triple(StudioIcons.Drums, AmberDrums, AmberDrumsDim)
    StemType.BASS -> Triple(StudioIcons.Bass, VioletBass, VioletBassDim)
    StemType.VOCALS -> Triple(StudioIcons.Vocals, CoralVocal, CoralVocalDim)
    StemType.INSTRUMENTS, StemType.OTHER -> Triple(StudioIcons.Instruments, CyanInstrument, CyanInstrumentDim)
}

@Composable
private fun StemLevelMeter(
    level: Float,
    accent: Color,
    segments: Int = 18,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val gap = 2.5.dp.toPx()
        val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(2f)
        val activeCount = (level * segments).toInt()
        val corner = CornerRadius(size.height / 2f, size.height / 2f)

        for (i in 0 until segments) {
            val left = i * (segWidth + gap)
            val isLit = i < activeCount
            val segColor = when {
                !isLit -> StudioSurfaceElevated
                i >= segments - 2 -> CoralVocal
                i >= segments - 4 -> AmberDrums
                else -> accent
            }
            drawRoundRect(
                color = segColor,
                topLeft = Offset(left, 0f),
                size = Size(segWidth, size.height),
                cornerRadius = corner
            )
        }
    }
}

@Composable
private fun EngineSettingsSheetContent(
    state: StemSoloUiState,
    onSelectModel: (String) -> Unit,
    onSelectSpectralDsp: () -> Unit,
    onImportModel: () -> Unit,
    onRemoveImportedModel: () -> Unit,
    onReprocessTrack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "On-Device Separation Engine",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary
        )
        Text(
            text = "Choose between bundled 4-Stem AI (Drums, Bass, Other, Vocals), 2-Stem AI (faster), built-in Spectral DSP, or import your own .tflite model.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )

        val isDsp = state.enginePreference == EnginePreference.SPECTRAL_DSP
        state.availableModels.forEach { model ->
            val label = when {
                model.displayName.contains("4stem", ignoreCase = true) ->
                    "4-Stem AI (Drums • Bass • Other • Vocals)"
                model.displayName.contains("2stem", ignoreCase = true) ->
                    "2-Stem AI (Instruments • Vocals — Faster)"
                else -> "AI Model (${model.displayName})"
            }
            EngineOptionRow(
                title = label,
                description = model.displayName,
                selected = !isDsp && state.selectedModelName == model.displayName,
                onClick = { onSelectModel(model.displayName) }
            )
        }

        EngineOptionRow(
            title = "Spectral DSP (Built-in)",
            description = "Fast STFT Mid/Side vocal suppression that preserves bass & stereo instruments.",
            selected = isDsp,
            onClick = onSelectSpectralDsp
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = onImportModel,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanInstrument,
                    contentColor = Color(0xFF042F38)
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Import .tflite Model", fontWeight = FontWeight.Bold)
            }
            if (state.isImportedModel) {
                OutlinedButton(
                    onClick = onRemoveImportedModel,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CoralVocal.copy(alpha = 0.6f))
                ) {
                    Text("Remove", color = CoralVocal)
                }
            }
        }

        if (state.canReprocessCurrentTrack) {
            OutlinedButton(
                onClick = onReprocessTrack,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Re-process Current Song with Selected Engine", color = CyanInstrument)
            }
        }
    }
}

@Composable
private fun EngineOptionRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceElevated,
        border = BorderStroke(1.dp, if (selected) CyanInstrument else StudioOutline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(6.dp))
            Column {
                Text(text = title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(text = description, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CoralVocalDim,
        border = BorderStroke(1.dp, CoralVocal.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = StudioIcons.Close,
                    contentDescription = "Dismiss error",
                    tint = CoralVocal,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun formatSpeed(speed: Float): String {
    return if (kotlin.math.abs(speed - 1.0f) < 0.01f) {
        "1.0×"
    } else if (kotlin.math.abs(speed * 10f - kotlin.math.round(speed * 10f)) < 0.01f) {
        String.format("%.1f×", speed)
    } else {
        String.format("%.2f×", speed)
    }
}

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format("%.1f MB", mb)
    } else {
        String.format("%.0f KB", (bytes / 1024.0).coerceAtLeast(1.0))
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format("%d:%02d", minutes, seconds)
}
