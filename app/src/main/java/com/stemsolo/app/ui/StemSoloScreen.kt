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
import androidx.core.content.ContextCompat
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stemsolo.app.audio.EnginePreference
import com.stemsolo.app.audio.ExportFormat
import com.stemsolo.app.audio.LibraryFilter
import com.stemsolo.app.audio.MixPreset
import com.stemsolo.app.audio.PracticeMath
import com.stemsolo.app.audio.RecordingAlignment
import com.stemsolo.app.audio.SavedTrack
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.SeparationProgress
import com.stemsolo.app.audio.StemType
import com.stemsolo.app.audio.VocalFxPreset
import kotlinx.coroutines.launch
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StemSoloScreen(viewModel: StemSoloViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()
    val uiScope = rememberCoroutineScope()
    var showEngineSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var selectedExportFormat by remember { mutableStateOf(ExportFormat.M4A) }
    var trackPendingDelete by remember { mutableStateOf<SavedTrack?>(null) }
    var trackPendingRename by remember { mutableStateOf<SavedTrack?>(null) }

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
        if (uri != null) viewModel.onAudioSelected(uri)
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
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(listOf(CyanInstrument, Color(0xFF0284C7)))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = StudioIcons.Instruments,
                                contentDescription = null,
                                tint = Color(0xFF042F38),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "StemSolo",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary
                            )
                            Text(
                                text = "On-Device Instrumental Isolator",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                        }
                    }
                },
                actions = {
                    Surface(
                        onClick = { showEngineSheet = true },
                        shape = RoundedCornerShape(20.dp),
                        color = StudioSurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (state.selectedModelName != null && state.enginePreference != EnginePreference.SPECTRAL_DSP) {
                                CyanInstrument.copy(alpha = 0.6f)
                            } else {
                                StudioOutline
                            }
                        ),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = StudioIcons.AiChip,
                                contentDescription = "Engine settings",
                                tint = CyanInstrument,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = state.activeEngineLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AnimatedVisibility(visible = state.errorMessage != null) {
                state.errorMessage?.let { error ->
                    ErrorBanner(message = error, onDismiss = viewModel::clearError)
                }
            }

            when {
                state.isProcessing && state.progress != null -> {
                    ProcessingCard(
                        progress = state.progress!!,
                        onCancel = viewModel::cancelSeparation
                    )
                }

                state.stems != null -> {
                    StudioMixerContent(
                        stems = state.stems!!,
                        state = state,
                        onPickNewSong = { audioPicker.launch(arrayOf("audio/*")) },
                        onTogglePlayPause = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            viewModel.togglePlayPause()
                        },
                        onSeekFraction = viewModel::seekToFraction,
                        onSkipBack = { viewModel.skipByMs(-10_000L) },
                        onSkipForward = { viewModel.skipByMs(10_000L) },
                        onSelectPreset = viewModel::selectPreset,
                        onStemVolumeChange = viewModel::setStemVolume,
                        onToggleStemMute = viewModel::toggleStemMute,
                        onToggleStemSolo = viewModel::toggleStemSolo,
                        onSpeedChange = viewModel::setPlaybackSpeed,
                        onAdjustPitch = viewModel::adjustPitchSemitones,
                        onResetPitch = viewModel::resetPitch,
                        onSetLoopA = viewModel::setLoopStart,
                        onSetLoopB = viewModel::setLoopEnd,
                        onToggleLoop = viewModel::toggleLoopEnabled,
                        onClearLoop = viewModel::clearLoop,
                        onToggleRecording = {
                            if (state.isRecording) {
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
                        },
                        onVocalTakeGainChange = viewModel::setVocalTakeGain,
                        onToggleVocalTakeMute = viewModel::toggleVocalTakeMute,
                        onVocalTakeOffsetChange = viewModel::setVocalTakeOffsetMs,
                        onResetVocalTakeOffset = viewModel::resetVocalTakeOffset,
                        onSelectVocalFxPreset = viewModel::selectVocalFxPreset,
                        onVocalReverbChange = viewModel::setVocalReverbMix,
                        onVocalClarityChange = viewModel::setVocalClarity,
                        onVocalCompressionChange = viewModel::setVocalCompression,
                        onToggleVocalMixGlue = viewModel::toggleVocalMixGlue,
                        onAuditionVocalTake = viewModel::auditionVocalTakeFromStart,
                        onDiscardVocalTake = viewModel::discardVocalTake,
                        onOpenExportSheet = { showExportSheet = true },
                        onQuickShare = { viewModel.shareCurrentMix(ExportFormat.M4A) }
                    )
                }

                else -> {
                    ImportHeroCard(
                        engineLabel = state.activeEngineLabel,
                        onPickSong = { audioPicker.launch(arrayOf("audio/*")) },
                        onOpenModelSettings = { showEngineSheet = true }
                    )
                }
            }

            if (state.savedTracks.isNotEmpty() && !state.isProcessing) {
                SavedLibrarySection(
                    allTracks = state.savedTracks,
                    filteredTracks = state.filteredSavedTracks,
                    activeTrackId = state.activeTrackId,
                    totalBytes = state.totalLibraryBytes,
                    query = state.libraryQuery,
                    selectedFilter = state.libraryFilter,
                    onQueryChange = viewModel::setLibraryQuery,
                    onSelectFilter = viewModel::setLibraryFilter,
                    onSelectTrack = { track ->
                        viewModel.openSavedTrack(track)
                        uiScope.launch { scrollState.animateScrollTo(0) }
                    },
                    onRequestRename = { trackPendingRename = it },
                    onRequestDelete = { trackPendingDelete = it }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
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
private fun ImportHeroCard(
    engineLabel: String,
    onPickSong: () -> Unit,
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
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(CyanInstrumentDim),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = StudioIcons.MusicNote,
                    contentDescription = null,
                    tint = CyanInstrument,
                    modifier = Modifier.size(34.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "Listen to the Instruments Only",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Import any song stored on your phone. StemSolo strips lead vocals locally on your device — offline, private, and with zero server costs.",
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
                    .height(52.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Upload,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Select Song from Device",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf("MP3", "WAV", "M4A", "FLAC", "OGG").forEach { fmt ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = StudioSurfaceElevated,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 6.dp)
                        ) {
                            Text(
                                text = fmt,
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                onClick = onOpenModelSettings,
                shape = RoundedCornerShape(14.dp),
                color = StudioSurfaceElevated,
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(14.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.AiChip,
                        contentDescription = null,
                        tint = CyanInstrument,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Active Engine: $engineLabel",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                        Text(
                            text = "Tap to load a custom .tflite neural separation model",
                            style = MaterialTheme.typography.labelMedium,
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
private fun StudioMixerContent(
    stems: SeparatedStems,
    state: StemSoloUiState,
    onPickNewSong: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onSelectPreset: (MixPreset) -> Unit,
    onStemVolumeChange: (StemType, Float) -> Unit,
    onToggleStemMute: (StemType) -> Unit,
    onToggleStemSolo: (StemType) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onAdjustPitch: (Int) -> Unit,
    onResetPitch: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onToggleLoop: () -> Unit,
    onClearLoop: () -> Unit,
    onToggleRecording: () -> Unit,
    onVocalTakeGainChange: (Float) -> Unit,
    onToggleVocalTakeMute: () -> Unit,
    onVocalTakeOffsetChange: (Int) -> Unit,
    onResetVocalTakeOffset: () -> Unit,
    onSelectVocalFxPreset: (VocalFxPreset) -> Unit,
    onVocalReverbChange: (Float) -> Unit,
    onVocalClarityChange: (Float) -> Unit,
    onVocalCompressionChange: (Float) -> Unit,
    onToggleVocalMixGlue: () -> Unit,
    onAuditionVocalTake: () -> Unit,
    onDiscardVocalTake: () -> Unit,
    onOpenExportSheet: () -> Unit,
    onQuickShare: () -> Unit
) {
    // 1. Track Info + Waveform + Transport
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stems.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${stems.sampleRate / 1000.0} kHz • ${stems.engineName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onPickNewSong,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Text("Change", color = TextPrimary)
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            val progressFraction = if (state.durationMs > 0L) {
                (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
            } else {
                0f
            }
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
                    .height(74.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatTime(state.positionMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanInstrument
                )
                Text(
                    text = formatTime(state.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onSkipBack,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.Rewind10,
                        contentDescription = "Back 10 seconds",
                        tint = TextPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.width(20.dp))

                val animatedMaster by animateFloatAsState(
                    targetValue = if (state.isPlaying) state.masterLevel else 0f,
                    animationSpec = tween(durationMillis = 90),
                    label = "masterHalo"
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(76.dp)
                ) {
                    if (animatedMaster > 0.02f) {
                        Box(
                            modifier = Modifier
                                .size((64f + animatedMaster * 12f).dp)
                                .clip(CircleShape)
                                .background(CyanInstrument.copy(alpha = (animatedMaster * 0.30f).coerceIn(0f, 0.32f)))
                        )
                    }
                    FilledIconButton(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = CyanInstrument,
                            contentColor = Color(0xFF042F38)
                        ),
                        modifier = Modifier.size(64.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) StudioIcons.Pause else StudioIcons.Play,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(20.dp))

                IconButton(
                    onClick = onSkipForward,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = StudioIcons.Forward10,
                        contentDescription = "Forward 10 seconds",
                        tint = TextPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }

    // 2. Quick Listening Mode Switcher
    if (stems.isFourStem) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PresetPill(
                label = "Instruments",
                selected = state.activePreset == MixPreset.INSTRUMENTS_ONLY,
                accent = CyanInstrument,
                onClick = { onSelectPreset(MixPreset.INSTRUMENTS_ONLY) },
                modifier = Modifier.width(106.dp)
            )
            PresetPill(
                label = "Original",
                selected = state.activePreset == MixPreset.ORIGINAL,
                accent = EmeraldSuccess,
                onClick = { onSelectPreset(MixPreset.ORIGINAL) },
                modifier = Modifier.width(88.dp)
            )
            PresetPill(
                label = "Drums",
                selected = state.activePreset == MixPreset.DRUMS_ONLY,
                accent = AmberDrums,
                onClick = { onSelectPreset(MixPreset.DRUMS_ONLY) },
                modifier = Modifier.width(84.dp)
            )
            PresetPill(
                label = "Bass",
                selected = state.activePreset == MixPreset.BASS_ONLY,
                accent = VioletBass,
                onClick = { onSelectPreset(MixPreset.BASS_ONLY) },
                modifier = Modifier.width(76.dp)
            )
            PresetPill(
                label = "Vocals",
                selected = state.activePreset == MixPreset.VOCALS_ONLY,
                accent = CoralVocal,
                onClick = { onSelectPreset(MixPreset.VOCALS_ONLY) },
                modifier = Modifier.width(84.dp)
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PresetPill(
                label = "Instruments",
                selected = state.activePreset == MixPreset.INSTRUMENTS_ONLY,
                accent = CyanInstrument,
                onClick = { onSelectPreset(MixPreset.INSTRUMENTS_ONLY) },
                modifier = Modifier.weight(1f)
            )
            PresetPill(
                label = "Original",
                selected = state.activePreset == MixPreset.ORIGINAL,
                accent = EmeraldSuccess,
                onClick = { onSelectPreset(MixPreset.ORIGINAL) },
                modifier = Modifier.weight(1f)
            )
            PresetPill(
                label = "Vocals Only",
                selected = state.activePreset == MixPreset.VOCALS_ONLY,
                accent = CoralVocal,
                onClick = { onSelectPreset(MixPreset.VOCALS_ONLY) },
                modifier = Modifier.weight(1f)
            )
        }
    }

    // 2b. Musician Practice Tools (A-B Loop, Tempo, Key Transpose)
    PracticeToolsCard(
        state = state,
        onSpeedChange = onSpeedChange,
        onAdjustPitch = onAdjustPitch,
        onResetPitch = onResetPitch,
        onSetLoopA = onSetLoopA,
        onSetLoopB = onSetLoopB,
        onToggleLoop = onToggleLoop,
        onClearLoop = onClearLoop
    )

    // 3. Individual Stem Faders (2-stem or 4-stem dynamically!)
    stems.orderedStems.forEach { stemType ->
        val (icon, accent, accentContainer) = stemVisualStyle(stemType)
        val rawVolume = state.stemVolumes[stemType] ?: 1f
        val isSolo = state.soloStem == stemType
        val isEffectivelyMuted = state.isEffectivelyMuted(stemType)
        val liveLevel = if (state.isPlaying && !isEffectivelyMuted) {
            state.stemLevels[stemType] ?: 0f
        } else {
            0f
        }
        StemChannelCard(
            title = stemType.label,
            subtitle = stemType.subtitle,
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
    }

    // 3b. Sing-Along / Vocal Recording Studio
    SingAlongStudioCard(
        state = state,
        onToggleRecording = onToggleRecording,
        onVocalTakeGainChange = onVocalTakeGainChange,
        onToggleVocalTakeMute = onToggleVocalTakeMute,
        onVocalTakeOffsetChange = onVocalTakeOffsetChange,
        onResetVocalTakeOffset = onResetVocalTakeOffset,
        onSelectVocalFxPreset = onSelectVocalFxPreset,
        onVocalReverbChange = onVocalReverbChange,
        onVocalClarityChange = onVocalClarityChange,
        onVocalCompressionChange = onVocalCompressionChange,
        onToggleVocalMixGlue = onToggleVocalMixGlue,
        onAuditionVocalTake = onAuditionVocalTake,
        onDiscardVocalTake = onDiscardVocalTake
    )

    // 4. Export & Share Actions
    if (state.isExporting) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurfaceElevated,
            border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                CircularProgressIndicator(
                    color = CyanInstrument,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = state.exportStatusLabel ?: "Exporting audio...",
                    style = MaterialTheme.typography.titleMedium,
                    color = CyanInstrument
                )
            }
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onOpenExportSheet,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CyanInstrument.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = StudioSurfaceElevated,
                    contentColor = CyanInstrument
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Download,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (state.hasActiveVocalTake) "Export Cover" else "Export Mix",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Button(
                onClick = onQuickShare,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanInstrument,
                    contentColor = Color(0xFF042F38)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
            ) {
                Icon(
                    imageVector = StudioIcons.Share,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (state.hasActiveVocalTake) "Share Cover" else "Share M4A",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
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
                "Mixes your synced Sing-Along vocal recording with your current stem levels for \"${stems.title}\"."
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
private fun SingAlongStudioCard(
    state: StemSoloUiState,
    onToggleRecording: () -> Unit,
    onVocalTakeGainChange: (Float) -> Unit,
    onToggleVocalTakeMute: () -> Unit,
    onVocalTakeOffsetChange: (Int) -> Unit,
    onResetVocalTakeOffset: () -> Unit,
    onSelectVocalFxPreset: (VocalFxPreset) -> Unit,
    onVocalReverbChange: (Float) -> Unit,
    onVocalClarityChange: (Float) -> Unit,
    onVocalCompressionChange: (Float) -> Unit,
    onToggleVocalMixGlue: () -> Unit,
    onAuditionVocalTake: () -> Unit,
    onDiscardVocalTake: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val isExpanded = expanded || state.isRecording || state.vocalTake != null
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

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            when {
                state.isRecording -> CoralVocal
                hasTake -> CoralVocal.copy(alpha = 0.55f)
                else -> StudioOutline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (!state.isRecording) expanded = !isExpanded
                    }
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (state.isRecording || hasTake) CoralVocalDim else StudioSurfaceElevated
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = StudioIcons.Vocals,
                        contentDescription = null,
                        tint = if (state.isRecording || hasTake) CoralVocal else CyanInstrument,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sing-Along Studio",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    val subtitleText = when {
                        state.isRecording -> "REC ${formatTime(state.recordedDurationMs)} • Recording over mix..."
                        state.vocalTake != null -> "Take ready (${formatTime(state.vocalTake.durationMs)}) • Start ${formatTime(state.vocalTake.startMs)}"
                        else -> "Record synced vocals & export your cover"
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            state.isRecording -> CoralVocal
                            hasTake -> EmeraldSuccess
                            else -> TextSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.isRecording) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CoralVocal
                    ) {
                        Text(
                            text = "REC",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else {
                    Text(
                        text = if (isExpanded) "Hide" else "Open",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = CoralVocal
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                ) {
                    if (!state.isRecording && !hasTake) {
                        Text(
                            text = "Tip: Use wired headphones for the cleanest vocal capture without backing-track bleed.",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                    }

                    // Live Mic Input Meter when recording
                    if (state.isRecording) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Mic Input Level",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CoralVocal
                                )
                                Text(
                                    text = formatTime(state.recordedDurationMs),
                                    style = MaterialTheme.typography.labelMedium,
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
                        }
                    }

                    // Primary Record / Stop CTA
                    Button(
                        onClick = onToggleRecording,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isRecording) CoralVocal else CoralVocalDim,
                            contentColor = if (state.isRecording) Color.White else CoralVocal
                        ),
                        border = BorderStroke(1.dp, CoralVocal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isRecording) StudioIcons.StopSquare else StudioIcons.RecordDot,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                state.isRecording -> "Stop Recording (${formatTime(state.recordedDurationMs)})"
                                hasTake -> "Re-record Vocal Take"
                                else -> "Record Vocals from ${formatTime(state.positionMs)}"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Recorded Vocal Take Mixer & Latency Sync
                    if (hasTake && !state.isRecording) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = StudioSurfaceElevated,
                            border = BorderStroke(1.dp, StudioOutline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "My Recorded Vocals",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = "Mixed live with stems & included in Cover export",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    val volPct = if (state.isVocalTakeMuted) 0 else (state.vocalTakeGain * 100).toInt()
                                    Text(
                                        text = "$volPct%",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (volPct > 0) CoralVocal else TextMuted,
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                    IconButton(
                                        onClick = onToggleVocalTakeMute,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (state.isVocalTakeMuted) StudioIcons.VolumeOff else StudioIcons.VolumeOn,
                                            contentDescription = "Mute recorded vocals",
                                            tint = if (state.isVocalTakeMuted) TextMuted else CoralVocal,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                StemLevelMeter(
                                    level = animatedTakeLevel,
                                    accent = CoralVocal,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                )

                                Slider(
                                    value = if (state.isVocalTakeMuted) 0f else state.vocalTakeGain,
                                    onValueChange = onVocalTakeGainChange,
                                    valueRange = 0f..1.5f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = CoralVocal,
                                        activeTrackColor = CoralVocal,
                                        inactiveTrackColor = StudioSurface
                                    )
                                )

                                // Latency Sync Alignment Slider
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Timing Sync: ${RecordingAlignment.formatOffsetLabel(state.vocalTakeOffsetMs)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (state.vocalTakeOffsetMs != RecordingAlignment.DEFAULT_OFFSET_MS) {
                                            TextButton(onClick = onResetVocalTakeOffset) {
                                                Text("Reset", color = CyanInstrument)
                                            }
                                        }
                                    }
                                    Slider(
                                        value = state.vocalTakeOffsetMs.toFloat(),
                                        onValueChange = { onVocalTakeOffsetChange((it / 10f).toInt() * 10) },
                                        valueRange = RecordingAlignment.MIN_OFFSET_MS.toFloat()..RecordingAlignment.MAX_OFFSET_MS.toFloat(),
                                        colors = SliderDefaults.colors(
                                            thumbColor = CyanInstrument,
                                            activeTrackColor = CyanInstrument,
                                            inactiveTrackColor = StudioSurface
                                        )
                                    )
                                }

                                // Studio Vocal FX & Mix Glue Rack
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Studio Vocal FX",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = TextPrimary
                                            )
                                            Text(
                                                text = state.vocalFx.preset.subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (!state.vocalFx.isBypassed) {
                                            Surface(
                                                onClick = onToggleVocalMixGlue,
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (state.vocalFx.mixGlueEnabled) EmeraldSuccess.copy(alpha = 0.18f) else StudioSurface,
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
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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
                                                modifier = Modifier.width(96.dp)
                                            )
                                        }
                                    }

                                    if (!state.vocalFx.isBypassed) {
                                        // Reverb Space Slider
                                        Column {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Reverb Space",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = TextSecondary
                                                )
                                                Text(
                                                    text = "${((state.vocalFx.reverbMix / 0.65f) * 100).toInt()}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = VioletBass
                                                )
                                            }
                                            Slider(
                                                value = state.vocalFx.reverbMix,
                                                onValueChange = onVocalReverbChange,
                                                valueRange = 0f..0.65f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = VioletBass,
                                                    activeTrackColor = VioletBass,
                                                    inactiveTrackColor = StudioSurface
                                                )
                                            )
                                        }

                                        // Clarity (EQ Presence + Mud Cleanup) Slider
                                        Column {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Studio Clarity (EQ)",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = TextSecondary
                                                )
                                                Text(
                                                    text = "${(state.vocalFx.clarity * 100).toInt()}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = CyanInstrument
                                                )
                                            }
                                            Slider(
                                                value = state.vocalFx.clarity,
                                                onValueChange = onVocalClarityChange,
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = CyanInstrument,
                                                    activeTrackColor = CyanInstrument,
                                                    inactiveTrackColor = StudioSurface
                                                )
                                            )
                                        }

                                        // Vocal Compression / Dynamics Glue Slider
                                        Column {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Vocal Compression",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = TextSecondary
                                                )
                                                Text(
                                                    text = "${(state.vocalFx.compression * 100).toInt()}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = EmeraldSuccess
                                                )
                                            }
                                            Slider(
                                                value = state.vocalFx.compression,
                                                onValueChange = onVocalCompressionChange,
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = EmeraldSuccess,
                                                    activeTrackColor = EmeraldSuccess,
                                                    inactiveTrackColor = StudioSurface
                                                )
                                            )
                                        }
                                    }
                                }

                                // Audition & Discard Row
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = onAuditionVocalTake,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = StudioIcons.Play,
                                            contentDescription = null,
                                            tint = EmeraldSuccess,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Audition Take", color = EmeraldSuccess)
                                    }
                                    OutlinedButton(
                                        onClick = onDiscardVocalTake,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, StudioOutline)
                                    ) {
                                        Icon(
                                            imageVector = StudioIcons.Trash,
                                            contentDescription = "Discard vocal take",
                                            tint = TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Discard", color = TextSecondary)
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

@Composable
private fun PracticeToolsCard(
    state: StemSoloUiState,
    onSpeedChange: (Float) -> Unit,
    onAdjustPitch: (Int) -> Unit,
    onResetPitch: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onToggleLoop: () -> Unit,
    onClearLoop: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val hasActivePractice = state.isLoopEnabled || state.playbackSpeed != 1.0f || state.pitchSemitones != 0

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            if (hasActivePractice) EmeraldSuccess.copy(alpha = 0.5f) else StudioOutline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (hasActivePractice) EmeraldSuccess.copy(alpha = 0.18f) else StudioSurfaceElevated
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = StudioIcons.RepeatLoop,
                        contentDescription = null,
                        tint = if (hasActivePractice) EmeraldSuccess else CyanInstrument,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Practice Tools",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    val summaryParts = buildList {
                        add("${formatSpeed(state.playbackSpeed)} tempo")
                        if (state.pitchSemitones != 0) {
                            val sign = if (state.pitchSemitones > 0) "+" else ""
                            add("${sign}${state.pitchSemitones} st")
                        }
                        if (state.isLoopEnabled && state.loopStartMs != null && state.loopEndMs != null) {
                            add("Loop ${formatTime(state.loopStartMs)}–${formatTime(state.loopEndMs)}")
                        } else {
                            add("A-B Loop")
                        }
                    }
                    Text(
                        text = summaryParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasActivePractice) EmeraldSuccess else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (expanded) "Hide" else "Open",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = CyanInstrument
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                ) {
                    // 1. A-B Loop Controls
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "A-B Loop Repeat",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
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
                                    modifier = Modifier.size(36.dp)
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

                    // 2. Pitch-Preserving Tempo Selector
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Tempo (Pitch Locked)",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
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

                    // 3. Key Transpose (Semitones)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Key Transpose (Semitones)",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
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
                            if (state.pitchSemitones != 0) {
                                TextButton(onClick = onResetPitch) {
                                    Text("Reset", color = TextSecondary)
                                }
                            }
                        }
                    }
                }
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

private fun formatSpeed(speed: Float): String {
    return if (kotlin.math.abs(speed - 1.0f) < 0.01f) {
        "1.0×"
    } else if (kotlin.math.abs(speed * 10f - kotlin.math.round(speed * 10f)) < 0.01f) {
        String.format("%.1f×", speed)
    } else {
        String.format("%.2f×", speed)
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
        val horizontalPadding = 12.dp.toPx()
        val usableWidth = (size.width - horizontalPadding * 2).coerceAtLeast(1f)
        val count = safePeaks.size
        val slotWidth = usableWidth / count
        val barWidth = (slotWidth * 0.62f).coerceAtLeast(2.dp.toPx())
        val centerY = size.height / 2f
        val maxBarHeight = size.height * 0.78f

        // A-B Loop Highlight Band behind bars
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

        // A and B marker lines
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

        // Vocal take region ribbon along bottom edge
        if (vocalTakeStartFraction != null && vocalTakeEndFraction != null && vocalTakeEndFraction > vocalTakeStartFraction) {
            val leftX = horizontalPadding + vocalTakeStartFraction * usableWidth
            val rightX = horizontalPadding + vocalTakeEndFraction * usableWidth
            val ribbonHeight = 4.dp.toPx()
            drawRoundRect(
                color = CoralVocal.copy(alpha = 0.85f),
                topLeft = Offset(leftX, size.height - ribbonHeight - 2.dp.toPx()),
                size = Size((rightX - leftX).coerceAtLeast(3.dp.toPx()), ribbonHeight),
                cornerRadius = CornerRadius(ribbonHeight / 2f, ribbonHeight / 2f)
            )
        }

        // Playhead indicator
        val playheadX = horizontalPadding + progressFraction * usableWidth
        drawLine(
            color = TextPrimary,
            start = Offset(playheadX, 6.dp.toPx()),
            end = Offset(playheadX, size.height - 6.dp.toPx()),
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
        shape = RoundedCornerShape(14.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else StudioSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else StudioOutline
        ),
        modifier = modifier.height(44.dp)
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
private fun StemChannelCard(
    title: String,
    subtitle: String,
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
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            1.dp,
            when {
                isSolo -> accent
                !effectivelyMuted && volume > 0.05f -> accent.copy(alpha = 0.4f)
                else -> StudioOutline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (showSoloButton) {
                    Surface(
                        onClick = onToggleSolo,
                        shape = RoundedCornerShape(8.dp),
                        color = if (isSolo) accent else StudioSurfaceElevated,
                        border = BorderStroke(1.dp, if (isSolo) accent else StudioOutline),
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Text(
                            text = "S",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isSolo) ObsidianBg else TextSecondary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
                Text(
                    text = "$effectivePercent%",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (effectivePercent > 0) accent else TextMuted,
                    modifier = Modifier.padding(end = 4.dp)
                )
                IconButton(onClick = onToggleMute) {
                    Icon(
                        imageVector = if (effectivelyMuted) StudioIcons.VolumeOff else StudioIcons.VolumeOn,
                        contentDescription = "Mute $title",
                        tint = if (effectivelyMuted) TextMuted else accent
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 18-segment Studio LED VU Meter
            StemLevelMeter(
                level = animatedLevel,
                accent = accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            )

            Spacer(modifier = Modifier.height(4.dp))

            Slider(
                value = if (effectivelyMuted) 0f else volume,
                onValueChange = onVolumeChange,
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = StudioSurfaceElevated
                )
            )
        }
    }
}

@Composable
private fun StemLevelMeter(
    level: Float,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val segments = 18
        val gap = 3.dp.toPx()
        val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(2f)
        val activeCount = (level * segments).toInt()
        val corner = CornerRadius(size.height / 2f, size.height / 2f)

        for (i in 0 until segments) {
            val left = i * (segWidth + gap)
            val isLit = i < activeCount
            val segColor = when {
                !isLit -> StudioSurfaceElevated
                i >= segments - 2 -> CoralVocal
                i >= segments - 5 -> AmberDrums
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
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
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

@Composable
private fun SavedLibrarySection(
    allTracks: List<SavedTrack>,
    filteredTracks: List<SavedTrack>,
    activeTrackId: String?,
    totalBytes: Long,
    query: String,
    selectedFilter: LibraryFilter,
    onQueryChange: (String) -> Unit,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSelectTrack: (SavedTrack) -> Unit,
    onRequestRename: (SavedTrack) -> Unit,
    onRequestDelete: (SavedTrack) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Icon(
                imageVector = StudioIcons.Library,
                contentDescription = null,
                tint = CyanInstrument,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Saved Library",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                modifier = Modifier.weight(1f)
            )
            val trackLabel = if (allTracks.size == 1) "1 song" else "${allTracks.size} songs"
            Text(
                text = "$trackLabel • ${formatBytes(totalBytes)}",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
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
                                    style = MaterialTheme.typography.labelMedium,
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
                                        style = MaterialTheme.typography.labelMedium,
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
