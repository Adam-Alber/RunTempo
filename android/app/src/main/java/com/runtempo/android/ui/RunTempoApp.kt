package com.runtempo.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.runtempo.android.model.MainTab
import com.runtempo.android.model.NetEaseQuality
import com.runtempo.android.model.ToastEvent
import com.runtempo.android.ui.components.DynamicFlowBackground
import com.runtempo.android.ui.components.FloatingGlassBottomBar
import com.runtempo.android.ui.components.FloatingMiniPlayer
import com.runtempo.android.ui.screens.CadenceFxScreen
import com.runtempo.android.ui.screens.DiscoverScreen
import com.runtempo.android.ui.screens.LibraryScreen
import com.runtempo.android.ui.screens.PlayerSheet
import com.runtempo.android.ui.screens.SettingsScreen
import com.runtempo.android.ui.sheets.AudioQualitySheet
import com.runtempo.android.ui.sheets.QrLoginDialog
import com.runtempo.android.ui.sheets.QueueSheet
import com.runtempo.android.ui.sheets.SleepTimerSheet
import com.runtempo.android.ui.sheets.TrackEditDialog
import com.runtempo.android.ui.theme.RunTempoSaltTheme
import com.runtempo.android.ui.theme.SaltTheme
import com.runtempo.android.viewmodel.RunTempoViewModel
import kotlinx.coroutines.delay

@Composable
fun RunTempoApp(viewModel: RunTempoViewModel) {
    // CRITICAL: Do NOT collect positionState here so 250ms ticks never recompose the entire app tree!
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    RunTempoSaltTheme(
        themeMode = uiState.themeMode,
        accentPreset = uiState.accentPreset,
        dynamicAccentArgb = uiState.palettePrimaryArgb
    ) {
        val colors = SaltTheme.colors

        val hasOverlayOpen = uiState.editingTrack != null ||
            uiState.qrLogin.visible ||
            uiState.showSleepTimerSheet ||
            uiState.showQueueSheet ||
            uiState.showQualitySheet ||
            uiState.isPlayerExpanded

        BackHandler(enabled = hasOverlayOpen) {
            when {
                uiState.editingTrack != null -> viewModel.setEditingTrack(null)
                uiState.qrLogin.visible -> viewModel.cancelQrLogin()
                uiState.showSleepTimerSheet -> viewModel.setShowSleepTimerSheet(false)
                uiState.showQueueSheet -> viewModel.setShowQueueSheet(false)
                uiState.showQualitySheet -> viewModel.setShowQualitySheet(false)
                uiState.isPlayerExpanded -> viewModel.setPlayerExpanded(false)
            }
        }

        val bottomPadding = if (uiState.currentTrack != null) 156.dp else 92.dp

        Box(modifier = Modifier.fillMaxSize()) {
            DynamicFlowBackground(
                primaryArgb = uiState.palettePrimaryArgb,
                secondaryArgb = uiState.paletteSecondaryArgb,
                enabled = uiState.dynamicFlow,
                isDark = colors.isDark
            ) {
                Crossfade(
                    targetState = uiState.selectedTab,
                    animationSpec = tween(durationMillis = 220),
                    label = "mainTabCrossfade",
                    modifier = Modifier.fillMaxSize()
                ) { tab ->
                    when (tab) {
                        MainTab.LIBRARY -> LibraryScreen(
                            uiState = uiState,
                            viewModel = viewModel,
                            contentBottomPadding = bottomPadding
                        )
                        MainTab.DISCOVER -> DiscoverScreen(
                            uiState = uiState,
                            viewModel = viewModel,
                            contentBottomPadding = bottomPadding
                        )
                        MainTab.CADENCE -> CadenceFxScreen(
                            uiState = uiState,
                            metronomeBeatState = viewModel.metronomeBeatState,
                            viewModel = viewModel,
                            contentBottomPadding = bottomPadding
                        )
                        MainTab.SETTINGS -> SettingsScreen(
                            uiState = uiState,
                            viewModel = viewModel,
                            contentBottomPadding = bottomPadding
                        )
                    }
                }

                // Detached Floating Mini Player + Floating Glass Bottom Bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedVisibility(
                        visible = uiState.currentTrack != null,
                        enter = fadeIn(tween(180)) + slideInVertically(
                            initialOffsetY = { it / 2 },
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                        ),
                        exit = fadeOut(tween(150)) + slideOutVertically(
                            targetOffsetY = { it / 2 },
                            animationSpec = tween(150)
                        )
                    ) {
                        val track = uiState.currentTrack
                        if (track != null) {
                            val badge = if (track.sourceId == "netease") {
                                val resLevel = uiState.currentResolution?.resolvedLevel
                                if (!resLevel.isNullOrBlank()) {
                                    NetEaseQuality.fromLevel(resLevel).shortBadge
                                } else {
                                    uiState.neteaseQuality.shortBadge
                                }
                            } else {
                                track.format.takeIf { it.isNotBlank() }
                            }
                            FloatingMiniPlayer(
                                track = track,
                                positionState = viewModel.positionState,
                                qualityBadge = badge,
                                liveRate = uiState.liveRate,
                                syncLock = uiState.syncLock,
                                onOpenPlayer = { viewModel.setPlayerExpanded(true) },
                                onTogglePlay = viewModel::togglePlay,
                                onNext = viewModel::playNext,
                                onOpenQueue = { viewModel.setShowQueueSheet(true) }
                            )
                        }
                    }

                    FloatingGlassBottomBar(
                        selectedTab = uiState.selectedTab,
                        onSelectTab = viewModel::selectTab
                    )
                }
            }

            // Fullscreen SaltUI Player Sheet
            AnimatedVisibility(
                visible = uiState.isPlayerExpanded && uiState.currentTrack != null,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow)
                ) + fadeIn(tween(180)),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(240)
                ) + fadeOut(tween(180))
            ) {
                PlayerSheet(
                    uiState = uiState,
                    positionState = viewModel.positionState,
                    spectrumState = viewModel.spectrumState,
                    viewModel = viewModel,
                    onDismiss = { viewModel.setPlayerExpanded(false) }
                )
            }

            // Bottom Sheets & Dialogs
            if (uiState.showQualitySheet) {
                AudioQualitySheet(
                    selectedQuality = uiState.neteaseQuality,
                    currentResolution = uiState.currentResolution,
                    isNetEaseTrack = uiState.currentTrack?.sourceId == "netease",
                    onSelectQuality = { quality ->
                        viewModel.setNetEaseQuality(quality, applyImmediately = true)
                        viewModel.setShowQualitySheet(false)
                    },
                    onDismiss = { viewModel.setShowQualitySheet(false) }
                )
            }

            if (uiState.showQueueSheet) {
                QueueSheet(
                    queue = uiState.queue,
                    currentTrack = uiState.currentTrack,
                    onPlayIndex = { idx -> viewModel.playQueueIndex(idx) },
                    onRemoveIndex = { idx -> viewModel.removeFromQueue(idx) },
                    onMoveItem = { from, to -> viewModel.moveQueueItem(from, to) },
                    onClear = viewModel::clearQueue,
                    onSaveAsPlaylist = viewModel::saveQueueAsPlaylist,
                    onDismiss = { viewModel.setShowQueueSheet(false) }
                )
            }

            if (uiState.showSleepTimerSheet) {
                SleepTimerSheet(
                    remainingSec = uiState.sleepRemainingSec,
                    stopAfterCurrent = uiState.sleepStopAfterCurrent,
                    onSelectMinutes = { mins -> viewModel.setSleepTimerMinutes(mins) },
                    onToggleStopAfterCurrent = { enabled -> viewModel.setSleepStopAfterCurrent(enabled) },
                    onDismiss = { viewModel.setShowSleepTimerSheet(false) }
                )
            }

            if (uiState.qrLogin.visible) {
                QrLoginDialog(
                    qrLogin = uiState.qrLogin,
                    onDismiss = viewModel::cancelQrLogin,
                    onRefreshQr = viewModel::openQrLogin,
                    onLoginCookie = viewModel::loginWithCookie
                )
            }

            val editing = uiState.editingTrack
            if (editing != null) {
                TrackEditDialog(
                    track = editing,
                    onDismiss = { viewModel.setEditingTrack(null) },
                    onSave = { title, artist, album, bpm ->
                        viewModel.updateTrackMetadata(editing, title, artist, album, bpm)
                    },
                    onScaleBpm = { factor ->
                        viewModel.scaleTrackBpm(editing, factor)
                        viewModel.setEditingTrack(null)
                    }
                )
            }

            // Floating Salt Toast Pill
            SaltToastOverlay(
                toast = uiState.latestToast,
                onDismiss = viewModel::clearToast,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 20.dp, end = 20.dp)
            )
        }
    }
}

@Composable
private fun SaltToastOverlay(
    toast: ToastEvent?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(toast?.id) {
        if (toast != null) {
            delay(2600L)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { -it }),
        exit = fadeOut(tween(180)) + slideOutVertically(targetOffsetY = { -it }),
        modifier = modifier
    ) {
        if (toast != null) {
            val colors = SaltTheme.colors
            val (icon, tint) = when (toast.level) {
                "success" -> Icons.Rounded.CheckCircle to colors.success
                "error" -> Icons.Rounded.ErrorOutline to colors.error
                else -> Icons.Rounded.Info to colors.accent
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (colors.isDark) Color(0xF01C2331) else Color(0xF5FFFFFF),
                border = BorderStroke(0.8.dp, tint.copy(alpha = 0.45f)),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = toast.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
