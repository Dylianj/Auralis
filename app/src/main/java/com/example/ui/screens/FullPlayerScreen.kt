package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.DownloadStatus
import com.example.domain.model.RepeatModeOption
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.playback.LyricsUiState
import com.example.playback.PlaybackUiState
import com.example.ui.components.AuralisPrimaryButton
import com.example.ui.components.AuralisSecondaryButton
import com.example.ui.components.StatusBanner
import com.example.ui.components.TrackArtwork
import com.example.ui.components.TrackCard
import com.example.ui.theme.AuralisLike
import com.example.ui.theme.AuralisSuccess
import com.example.ui.util.TimeFormat
import com.example.ui.util.bestOnColor

@Composable
fun FullPlayerScreen(
    state: PlaybackUiState,
    isLiked: Boolean,
    downloadStatus: DownloadStatus,
    isAlreadyDownloaded: Boolean,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleLike: (Track) -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onDownloadClick: (Track) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onRetryLyrics: () -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = state.currentTrack ?: return
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showLyrics by remember(track.id) { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    BackHandler(onBack = onDismiss)

    val bloomPrimary by animateColorAsState(
        targetValue = state.bloomPrimary,
        animationSpec = tween(durationMillis = 700),
        label = "bloom_primary",
    )
    val bloomSecondary by animateColorAsState(
        targetValue = state.bloomSecondary,
        animationSpec = tween(durationMillis = 700),
        label = "bloom_secondary",
    )

    val baseBg = MaterialTheme.colorScheme.background

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg),
    ) {
        // Dynamic Bloom Atmospheric Background
        Box(
            modifier = Modifier
                .fillMaxSize()
                .blur(70.dp)
                .background(
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to bloomPrimary.copy(alpha = 0.72f),
                            0.45f to bloomSecondary.copy(alpha = 0.44f),
                            1.0f to baseBg,
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            baseBg.copy(alpha = 0.42f),
                            baseBg.copy(alpha = 0.92f),
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 22.dp)
                .widthIn(max = 560.dp)
                .align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("player_close_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.player_close),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.player_now_playing).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = when (track.sourceType) {
                            TrackSourceType.APP_DOWNLOAD -> stringResource(R.string.badge_app_download)
                            TrackSourceType.LOCAL_EXTERNAL -> stringResource(R.string.badge_local_file)
                            TrackSourceType.ONLINE -> stringResource(R.string.source_online_badge)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                IconButton(
                    onClick = { showLyrics = !showLyrics },
                    modifier = Modifier.testTag("player_toggle_lyrics_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = stringResource(R.string.player_lyrics),
                        tint = if (showLyrics) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            if (state.errorMessage != null) {
                StatusBanner(
                    icon = Icons.Rounded.PlayArrow,
                    title = "Error de reproducción",
                    message = state.errorMessage,
                    accentColor = MaterialTheme.colorScheme.error,
                    actionLabel = stringResource(R.string.cancel),
                    onAction = onClearError,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            Spacer(Modifier.height(8.dp))

            // Tappable & swipeable Artwork <-> Lyrics stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = true)
                    .pointerInput(showLyrics) {
                        var dragSum = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragSum = 0f },
                            onDragEnd = {
                                if (dragSum < -90f) showLyrics = true
                                else if (dragSum > 90f && showLyrics) showLyrics = false
                            },
                            onVerticalDrag = { _, dragAmount -> dragSum += dragAmount },
                        )
                    }
                    .clip(RoundedCornerShape(28.dp))
                    .clickable { showLyrics = !showLyrics }
                    .testTag("player_artwork_lyrics_stage"),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = showLyrics,
                    transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(220)) },
                    label = "artwork_lyrics_crossfade",
                ) { lyricsVisible ->
                    if (!lyricsVisible) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            TrackArtwork(
                                artworkUrl = track.artworkUrl,
                                contentDescription = stringResource(R.string.cd_artwork, track.title),
                                shape = RoundedCornerShape(28.dp),
                                modifier = Modifier
                                    .fillMaxWidth(0.92f)
                                    .aspectRatio(1f)
                                    .shadow(
                                        elevation = 24.dp,
                                        shape = RoundedCornerShape(28.dp),
                                        ambientColor = bloomPrimary,
                                        spotColor = bloomPrimary,
                                    ),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.player_lyrics_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            )
                        }
                    } else {
                        LyricsPanel(
                            lyricsState = state.lyricsState,
                            positionMs = state.positionMs,
                            onRetry = onRetryLyrics,
                            onBackToCover = { showLyrics = false },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Track Metadata + Download trigger
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val heartScale by animateFloatAsState(
                    targetValue = if (isLiked) 1.15f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                    label = "player_heart_scale",
                )
                IconButton(
                    onClick = { onToggleLike(track) },
                    modifier = Modifier.testTag("player_like_btn"),
                ) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = stringResource(
                            if (isLiked) R.string.cd_unlike_track else R.string.cd_like_track,
                        ),
                        tint = if (isLiked) AuralisLike else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(26.dp)
                            .scale(heartScale),
                    )
                }
                if (track.sourceType == TrackSourceType.ONLINE) {
                    Spacer(Modifier.width(4.dp))
                    when (downloadStatus) {
                        is DownloadStatus.Running -> {
                            CircularProgressIndicator(
                                progress = { downloadStatus.progressPercent / 100f },
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }

                        is DownloadStatus.Completed -> {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = stringResource(R.string.download_completed),
                                tint = AuralisSuccess,
                                modifier = Modifier.size(26.dp),
                            )
                        }

                        else -> {
                            if (isAlreadyDownloaded) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = stringResource(R.string.player_downloaded),
                                    tint = AuralisSuccess,
                                    modifier = Modifier.size(26.dp),
                                )
                            } else {
                                Surface(
                                    onClick = { onDownloadClick(track) },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.testTag("player_download_btn"),
                                ) {
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = stringResource(R.string.player_download),
                                            tint = MaterialTheme.colorScheme.tertiary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Progress Slider
            val safeDuration = state.durationMs.coerceAtLeast(1L).toFloat()
            val sliderValue = if (isDraggingSlider) {
                dragPositionMs.coerceIn(0f, safeDuration)
            } else {
                state.positionMs.toFloat().coerceIn(0f, safeDuration)
            }

            Slider(
                value = sliderValue,
                onValueChange = {
                    isDraggingSlider = true
                    dragPositionMs = it
                },
                onValueChangeFinished = {
                    isDraggingSlider = false
                    onSeekTo(dragPositionMs.toLong())
                },
                valueRange = 0f..safeDuration,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.tertiary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("player_seek_slider"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = TimeFormat.formatDurationMs(sliderValue.toLong()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = TimeFormat.formatDurationMs(state.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))

            // Main Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onToggleShuffle,
                    modifier = Modifier.testTag("player_shuffle_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = stringResource(R.string.player_shuffle),
                        tint = if (state.shuffleEnabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(
                    onClick = onSkipPrevious,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("player_prev_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = stringResource(R.string.player_previous),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Surface(
                    onClick = onTogglePlayPause,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .size(68.dp)
                        .testTag("player_play_pause_btn"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 3.dp,
                                color = bestOnColor(MaterialTheme.colorScheme.primary),
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.isPlaying) stringResource(R.string.player_pause) else stringResource(R.string.player_play),
                                tint = bestOnColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onSkipNext,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("player_next_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = stringResource(R.string.player_next),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(
                    onClick = onCycleRepeat,
                    modifier = Modifier.testTag("player_repeat_btn"),
                ) {
                    Icon(
                        imageVector = when (state.repeatMode) {
                            RepeatModeOption.ONE -> Icons.Rounded.RepeatOne
                            else -> Icons.Rounded.Repeat
                        },
                        contentDescription = stringResource(R.string.player_repeat),
                        tint = if (state.repeatMode != RepeatModeOption.OFF) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Secondary actions: Up Next Queue & Sleep Timer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AuralisSecondaryButton(
                    text = stringResource(R.string.player_queue),
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        showQueueSheet = true
                    },
                    modifier = Modifier.weight(1f),
                    testTag = "player_queue_btn",
                )
                val sleepLabel = state.sleepTimerRemainingMs?.let {
                    stringResource(R.string.player_sleep_active, TimeFormat.formatDurationMs(it))
                } ?: stringResource(R.string.player_sleep_timer)
                AuralisSecondaryButton(
                    text = sleepLabel,
                    icon = Icons.Rounded.Bedtime,
                    onClick = { showSleepSheet = true },
                    modifier = Modifier.weight(1f),
                    testTag = "player_sleep_btn",
                )
            }
        }
    }

    if (showQueueSheet) {
        UpNextSheet(
            queue = state.queue,
            currentIndex = state.currentIndex,
            isPlaying = state.isPlaying,
            onDismiss = { showQueueSheet = false },
            onSelectIndex = { index ->
                onSelectQueueIndex(index)
                showQueueSheet = false
            },
        )
    }

    if (showSleepSheet) {
        SleepTimerSheet(
            activeRemainingMs = state.sleepTimerRemainingMs,
            onDismiss = { showSleepSheet = false },
            onSelectMinutes = { minutes ->
                onSetSleepTimer(minutes)
                showSleepSheet = false
            },
        )
    }
}

@Composable
private fun LyricsPanel(
    lyricsState: LyricsUiState,
    positionMs: Long,
    onRetry: () -> Unit,
    onBackToCover: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.62f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxSize(),
    ) {
        when (lyricsState) {
            LyricsUiState.Idle,
            LyricsUiState.Loading,
            -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.player_lyrics_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LyricsUiState.Empty -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.player_lyrics_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    AuralisSecondaryButton(
                        text = stringResource(R.string.player_cover_hint),
                        onClick = onBackToCover,
                    )
                }
            }

            is LyricsUiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = lyricsState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    AuralisPrimaryButton(
                        text = stringResource(R.string.retry),
                        onClick = onRetry,
                    )
                }
            }

            is LyricsUiState.Loaded -> {
                val synced = remember(lyricsState.lyrics.syncedLyrics) {
                    TrackValidators.parseLrc(lyricsState.lyrics.syncedLyrics)
                }
                if (synced.isNotEmpty()) {
                    val activeIdx = synced.indexOfLast { it.timestampMs <= positionMs }.coerceAtLeast(0)
                    val listState = rememberLazyListState()
                    LaunchedEffect(activeIdx) {
                        runCatching {
                            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
                        }
                    }
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(synced) { idx, line ->
                            val isActive = idx == activeIdx
                            Text(
                                text = line.text,
                                style = if (isActive) {
                                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                                } else {
                                    MaterialTheme.typography.bodyLarge
                                },
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.onBackground
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                },
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item {
                            Text(
                                text = lyricsState.lyrics.plainLyrics,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpNextSheet(
    queue: List<Track>,
    currentIndex: Int,
    isPlaying: Boolean,
    onDismiss: () -> Unit,
    onSelectIndex: (Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    LaunchedEffect(currentIndex, queue.size) {
        if (queue.isNotEmpty() && currentIndex in queue.indices) {
            runCatching { listState.scrollToItem(currentIndex) }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.player_up_next),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
            if (queue.isEmpty()) {
                Text(
                    text = stringResource(R.string.player_empty_queue),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.height(340.dp),
                ) {
                    itemsIndexed(queue, key = { idx, t -> "${idx}_${t.id}" }) { index, track ->
                        TrackCard(
                            track = track,
                            isCurrent = index == currentIndex,
                            isPlaying = isPlaying && index == currentIndex,
                            onPlay = { onSelectIndex(index) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimerSheet(
    activeRemainingMs: Long?,
    onDismiss: () -> Unit,
    onSelectMinutes: (Int?) -> Unit,
) {
    val options = listOf(15, 30, 45, 60)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.player_sleep_timer),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            options.forEach { minutes ->
                AuralisSecondaryButton(
                    text = stringResource(R.string.player_sleep_minutes, minutes),
                    icon = Icons.Rounded.Bedtime,
                    onClick = { onSelectMinutes(minutes) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (activeRemainingMs != null) {
                AuralisPrimaryButton(
                    text = stringResource(R.string.player_sleep_off),
                    onClick = { onSelectMinutes(null) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
