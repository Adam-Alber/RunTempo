package com.runtempo.android.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.FormatAlignLeft
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.runtempo.android.model.MainTab
import com.runtempo.android.model.NetEaseQuality
import com.runtempo.android.model.PlayMode
import com.runtempo.android.model.PlaybackPositionState
import com.runtempo.android.model.RunTempoUiState
import com.runtempo.android.ui.components.AlbumArtwork
import com.runtempo.android.ui.components.AudioSpectrumBars
import com.runtempo.android.ui.components.DynamicFlowBackground
import com.runtempo.android.ui.components.formatDurationMs
import com.runtempo.android.ui.theme.SaltTheme
import com.runtempo.android.viewmodel.RunTempoViewModel
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@Composable
fun PlayerSheet(
    uiState: RunTempoUiState,
    positionState: StateFlow<PlaybackPositionState>,
    spectrumState: StateFlow<FloatArray>,
    viewModel: RunTempoViewModel,
    onDismiss: () -> Unit
) {
    val colors = SaltTheme.colors
    val track = uiState.currentTrack
    var showLyrics by remember { mutableStateOf(false) }

    DynamicFlowBackground(
        primaryArgb = uiState.palettePrimaryArgb,
        secondaryArgb = uiState.paletteSecondaryArgb,
        enabled = uiState.dynamicFlow,
        isDark = colors.isDark,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "收起播放器",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (showLyrics) "歌词" else "正在播放",
                        color = colors.textTertiary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = uiState.activePlaylistName.ifBlank { "RunTempo" },
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = {
                        if (track != null) viewModel.setEditingTrack(track)
                    },
                    enabled = track != null
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "编辑歌曲信息",
                        tint = if (track != null) colors.textSecondary else colors.textTertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Cover / Lyrics main area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 6.dp)
            ) {
                AnimatedContent(
                    targetState = showLyrics,
                    transitionSpec = {
                        fadeIn(tween(240)) togetherWith fadeOut(tween(180))
                    },
                    label = "playerCoverLyrics"
                ) { lyricsVisible ->
                    if (lyricsVisible) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Lyrics mini controls
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                LyricMiniToggle(
                                    label = "译",
                                    active = uiState.showLyricTranslation,
                                    onClick = {
                                        viewModel.setShowLyricTranslation(!uiState.showLyricTranslation)
                                    }
                                )
                                LyricMiniToggle(
                                    label = "音",
                                    active = uiState.showLyricRomaji,
                                    onClick = {
                                        viewModel.setShowLyricRomaji(!uiState.showLyricRomaji)
                                    }
                                )
                                LyricMiniToggle(
                                    icon = if (uiState.lyricAlignCenter) {
                                        Icons.Rounded.FormatAlignCenter
                                    } else {
                                        Icons.Rounded.FormatAlignLeft
                                    },
                                    active = uiState.lyricAlignCenter,
                                    onClick = {
                                        viewModel.setLyricAlignCenter(!uiState.lyricAlignCenter)
                                    }
                                )
                                LyricMiniToggle(
                                    label = "A−",
                                    active = false,
                                    onClick = {
                                        viewModel.setLyricFontSize((uiState.lyricFontSizeSp - 2).coerceAtLeast(14))
                                    }
                                )
                                LyricMiniToggle(
                                    label = "A+",
                                    active = false,
                                    onClick = {
                                        viewModel.setLyricFontSize((uiState.lyricFontSizeSp + 2).coerceAtMost(32))
                                    }
                                )
                            }
                            LyricsView(
                                lyrics = uiState.lyrics,
                                positionState = positionState,
                                fontSizeSp = uiState.lyricFontSizeSp,
                                alignCenter = uiState.lyricAlignCenter,
                                showTranslation = uiState.showLyricTranslation,
                                showRomaji = uiState.showLyricRomaji,
                                accentColor = colors.accent,
                                onSeek = { viewModel.seekTo(it) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            PlayerCoverArtwork(
                                coverUrl = track?.coverUrl,
                                title = track?.title,
                                positionState = positionState,
                                onClick = { showLyrics = true },
                                onPaletteExtracted = { p, s ->
                                    viewModel.updateAlbumPalette(p, s)
                                }
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            PlayerSpectrumSection(
                                spectrumState = spectrumState,
                                color = colors.accent,
                                modifier = Modifier
                                    .fillMaxWidth(0.76f)
                                    .height(28.dp)
                            )
                        }
                    }
                }
            }

            // Cover / Lyrics switcher hint + Track Info row
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showLyrics = !showLyrics },
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = track?.title ?: "未选择歌曲",
                            color = colors.textPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                        val subtitle = buildString {
                            append(track?.artist ?: "等待播放")
                            if (!track?.album.isNullOrBlank()) {
                                append(" · ")
                                append(track?.album)
                            }
                        }
                        Text(
                            text = subtitle,
                            color = colors.textSecondary,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    IconButton(onClick = { showLyrics = !showLyrics }) {
                        Icon(
                            imageVector = if (showLyrics) Icons.Rounded.Translate else Icons.Rounded.Subtitles,
                            contentDescription = "切换歌词",
                            tint = if (showLyrics) colors.accent else colors.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            if (track != null) viewModel.toggleFavorite(track)
                        },
                        enabled = track != null
                    ) {
                        val isFav = track?.isFavorite == true
                        Icon(
                            imageVector = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFav) "取消收藏" else "收藏",
                            tint = if (isFav) Color(0xFFF43F5E) else colors.textSecondary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Audio Quality & Live Cadence capsules
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isNetEase = track?.sourceId == "netease"
                    QualityCapsule(
                        isNetEase = isNetEase,
                        isResolving = uiState.isResolvingTrack,
                        selectedQuality = uiState.neteaseQuality,
                        resolution = uiState.currentResolution,
                        localFormat = track?.format,
                        localBitrateKbps = track?.bitrateKbps ?: 0,
                        onClick = {
                            if (isNetEase) viewModel.setShowQualitySheet(true)
                        }
                    )

                    CadenceCapsule(
                        songBpm = track?.bpm,
                        targetBpm = uiState.targetBpm,
                        liveRate = uiState.liveRate,
                        syncLock = uiState.syncLock,
                        overLimit = uiState.overLimit,
                        onClick = {
                            viewModel.selectTab(MainTab.CADENCE)
                            onDismiss()
                        }
                    )
                }

                // Isolated Progress bar & time row
                PlayerProgressBar(
                    positionState = positionState,
                    accentColor = colors.accent,
                    onSeek = { viewModel.seekTo(it) }
                )

                // Transport controls
                PlayerTransportRow(
                    playMode = uiState.playMode,
                    positionState = positionState,
                    accentColor = colors.accent,
                    onCycleMode = { viewModel.cyclePlayMode() },
                    onPrev = { viewModel.playPrev() },
                    onTogglePlay = { viewModel.togglePlay() },
                    onNext = { viewModel.playNext() },
                    onOpenQueue = { viewModel.setShowQueueSheet(true) }
                )

                // Bottom quick-action pill row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    QuickActionPill(
                        label = "SALT FX",
                        icon = Icons.Rounded.GraphicEq,
                        active = uiState.audioFx.presetId != "flat",
                        onClick = {
                            viewModel.selectTab(MainTab.CADENCE)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    val timerLabel = if (uiState.sleepRemainingSec > 0) {
                        val min = (uiState.sleepRemainingSec + 59) / 60
                        "${min}m"
                    } else {
                        "定时"
                    }
                    QuickActionPill(
                        label = timerLabel,
                        icon = Icons.Rounded.Bedtime,
                        active = uiState.sleepRemainingSec > 0 || uiState.sleepStopAfterCurrent,
                        onClick = { viewModel.setShowSleepTimerSheet(true) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionPill(
                        label = "悬浮词",
                        icon = Icons.Rounded.Subtitles,
                        active = uiState.floatingLyricsEnabled,
                        onClick = {
                            viewModel.setFloatingLyricsEnabled(!uiState.floatingLyricsEnabled)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionPill(
                        label = if (track?.sourceId == "netease") {
                            uiState.neteaseQuality.shortBadge
                        } else {
                            "音质"
                        },
                        icon = Icons.Rounded.HighQuality,
                        active = track?.sourceId == "netease",
                        onClick = { viewModel.setShowQualitySheet(true) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerCoverArtwork(
    coverUrl: String?,
    title: String?,
    positionState: StateFlow<PlaybackPositionState>,
    onClick: () -> Unit,
    onPaletteExtracted: (Long, Long) -> Unit
) {
    val position by positionState.collectAsStateWithLifecycle()
    val scale by animateFloatAsState(
        targetValue = if (position.playing) 1.0f else 0.90f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "coverPlayScale"
    )
    val shadowElev = if (position.playing) 24.dp else 10.dp

    Box(
        modifier = Modifier
            .fillMaxWidth(0.86f)
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = shadowElev,
                shape = RoundedCornerShape(26.dp),
                ambientColor = Color.Black.copy(alpha = 0.45f),
                spotColor = Color.Black.copy(alpha = 0.45f)
            )
            .clip(RoundedCornerShape(26.dp))
            .clickable(onClick = onClick)
    ) {
        AlbumArtwork(
            model = coverUrl?.ifBlank { null },
            contentDescription = title,
            modifier = Modifier.fillMaxSize(),
            cornerRadius = 26.dp,
            onPaletteExtracted = onPaletteExtracted
        )
    }
}

@Composable
private fun PlayerSpectrumSection(
    spectrumState: StateFlow<FloatArray>,
    color: Color,
    modifier: Modifier = Modifier
) {
    val bars by spectrumState.collectAsStateWithLifecycle()
    AudioSpectrumBars(
        bars = bars,
        color = color.copy(alpha = 0.85f),
        modifier = modifier
    )
}

@Composable
private fun QualityCapsule(
    isNetEase: Boolean,
    isResolving: Boolean,
    selectedQuality: NetEaseQuality,
    resolution: com.runtempo.android.model.PlaybackResolution?,
    localFormat: String?,
    localBitrateKbps: Int,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    val text = if (isNetEase) {
        val resolved = resolution?.let { NetEaseQuality.fromLevel(it.resolvedLevel) } ?: selectedQuality
        val ext = resolution?.ext?.uppercase()?.ifBlank { resolved.encodeType.uppercase() }
            ?: resolved.encodeType.uppercase()
        val kbps = resolution?.bitrateBps?.takeIf { it > 0L }?.let { "${it / 1000L} kbps" }
        buildString {
            append(resolved.shortBadge)
            append(" · ")
            if (kbps != null) {
                append("$ext · $kbps")
            } else {
                append(resolved.label)
            }
            if (resolution?.fromLocalCache == true) append(" · 缓存")
            if (resolution?.isTrial == true) append(" · 试听")
            append(" ▾")
        }
    } else {
        val fmt = localFormat?.uppercase()?.ifBlank { "LOCAL" } ?: "LOCAL"
        if (localBitrateKbps > 0) "$fmt · $localBitrateKbps kbps" else fmt
    }

    val badgeColor = when {
        isNetEase && resolution?.isTrial == true -> colors.warning
        isNetEase && resolution?.fromLocalCache == true -> colors.success
        isNetEase -> colors.accent
        else -> colors.textSecondary
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(badgeColor.copy(alpha = 0.14f))
            .border(0.8.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable(enabled = isNetEase, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (isResolving) {
            CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = badgeColor
            )
        }
        Text(
            text = text,
            color = badgeColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CadenceCapsule(
    songBpm: Double?,
    targetBpm: Int,
    liveRate: Double,
    syncLock: Boolean,
    overLimit: Boolean,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    val tint = when {
        overLimit -> colors.warning
        syncLock -> colors.accent
        else -> colors.textSecondary
    }
    val rateStr = String.format(Locale.US, "%.2f×", liveRate)
    val label = if (songBpm != null && songBpm > 0.0) {
        "${songBpm.toInt()} BPM → $targetBpm · $rateStr"
    } else {
        "$targetBpm BPM · $rateStr"
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.14f))
            .border(0.8.dp, tint.copy(alpha = 0.32f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Speed,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun PlayerProgressBar(
    positionState: StateFlow<PlaybackPositionState>,
    accentColor: Color,
    onSeek: (Long) -> Unit
) {
    val colors = SaltTheme.colors
    val position by positionState.collectAsStateWithLifecycle()
    val durationMs = position.durationMs.coerceAtLeast(1L)

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val displayFraction = if (isDragging) {
        dragFraction
    } else {
        (position.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
    val displayPositionMs = if (isDragging) {
        (dragFraction * durationMs).toLong()
    } else {
        position.positionMs
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = displayFraction,
            onValueChange = {
                isDragging = true
                dragFraction = it
            },
            onValueChangeFinished = {
                val target = (dragFraction * durationMs).toLong().coerceIn(0L, durationMs)
                onSeek(target)
                isDragging = false
            },
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = colors.textTertiary.copy(alpha = 0.25f)
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatDurationMs(displayPositionMs),
                color = colors.textTertiary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = formatDurationMs(position.durationMs),
                color = colors.textTertiary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun PlayerTransportRow(
    playMode: PlayMode,
    positionState: StateFlow<PlaybackPositionState>,
    accentColor: Color,
    onCycleMode: () -> Unit,
    onPrev: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val colors = SaltTheme.colors
    val position by positionState.collectAsStateWithLifecycle()
    val modeIcon = when (playMode) {
        PlayMode.LIST_LOOP -> Icons.Rounded.Repeat
        PlayMode.SINGLE_LOOP -> Icons.Rounded.RepeatOne
        PlayMode.SHUFFLE -> Icons.Rounded.Shuffle
        PlayMode.SEQUENTIAL -> Icons.Rounded.PlaylistPlay
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(onClick = onCycleMode) {
            Icon(
                imageVector = modeIcon,
                contentDescription = playMode.label,
                tint = colors.textSecondary,
                modifier = Modifier.size(24.dp)
            )
        }
        IconButton(
            onClick = onPrev,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipPrevious,
                contentDescription = "上一首",
                tint = colors.textPrimary,
                modifier = Modifier.size(34.dp)
            )
        }
        Box(
            modifier = Modifier
                .size(68.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = CircleShape,
                    ambientColor = accentColor.copy(alpha = 0.55f),
                    spotColor = accentColor.copy(alpha = 0.55f)
                )
                .clip(CircleShape)
                .background(accentColor)
                .clickable(onClick = onTogglePlay),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (position.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (position.playing) "暂停" else "播放",
                tint = Color.White,
                modifier = Modifier.size(36.dp)
            )
        }
        IconButton(
            onClick = onNext,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = "下一首",
                tint = colors.textPrimary,
                modifier = Modifier.size(34.dp)
            )
        }
        IconButton(onClick = onOpenQueue) {
            Icon(
                imageVector = Icons.Rounded.QueueMusic,
                contentDescription = "播放队列",
                tint = colors.textSecondary,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    val tint = if (active) colors.accent else colors.textSecondary
    val bg = if (active) colors.accentSoft else colors.card.copy(alpha = 0.65f)
    val borderColor = if (active) colors.accent.copy(alpha = 0.35f) else colors.border

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(0.8.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun LyricMiniToggle(
    label: String? = null,
    icon: ImageVector? = null,
    active: Boolean,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    val bg = if (active) colors.accentSoft else colors.card.copy(alpha = 0.6f)
    val borderColor = if (active) colors.accent.copy(alpha = 0.4f) else colors.border
    val tint = if (active) colors.accent else colors.textSecondary

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(0.7.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp)
            )
        } else if (label != null) {
            Text(
                text = label,
                color = tint,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
