package com.runtempo.android.ui.screens

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.runtempo.android.BuildConfig
import com.runtempo.android.model.AccentPreset
import com.runtempo.android.model.AppThemeMode
import com.runtempo.android.model.RunTempoUiState
import com.runtempo.android.ui.components.AlbumArtwork
import com.runtempo.android.ui.components.ItemOuterTitle
import com.runtempo.android.ui.components.RoundedColumn
import com.runtempo.android.ui.components.SaltDivider
import com.runtempo.android.ui.components.SaltItem
import com.runtempo.android.ui.components.SaltPillBadge
import com.runtempo.android.ui.components.SaltSwitcher
import com.runtempo.android.ui.components.formatBytes
import com.runtempo.android.ui.theme.SaltTheme
import com.runtempo.android.viewmodel.RunTempoViewModel

private data class OemGuide(val name: String, val tip: String)

private val OemGuides = listOf(
    OemGuide("MIUI / HyperOS", "应用信息 → 省电策略选择「无限制」；在多任务界面下拉锁定 RunTempo 卡片，并在自启动管理中开启允许。"),
    OemGuide("OriginOS (vivo)", "设置 → 电池 → 后台耗电管理 → 找到 RunTempo 选择「允许后台高耗电」，并在 i管家 中开启自启动。"),
    OemGuide("ColorOS (OPPO / 一加)", "应用信息 → 耗电管理 → 开启「允许完全后台行为」与「允许自启动」，多任务页面锁定应用。"),
    OemGuide("HarmonyOS / EMUI", "设置 → 应用 → 应用启动管理 → 关闭 RunTempo「自动管理」，手动开启允许自启动、关联启动与后台活动。"),
    OemGuide("Flyme (魅族)", "手机管家 → 权限管理 → 后台管理 → 将 RunTempo 设置为「允许后台运行」，防止熄屏跑步中断。")
)

@Composable
fun SettingsScreen(
    uiState: RunTempoUiState,
    viewModel: RunTempoViewModel,
    contentBottomPadding: Dp = 156.dp
) {
    val colors = SaltTheme.colors
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.refreshCacheInfo()
    }

    var blacklistExpanded by remember { mutableStateOf(false) }
    var cacheFilesExpanded by remember { mutableStateOf(false) }
    var oemGuideExpanded by remember { mutableStateOf(false) }
    var selectedCacheNames by remember { mutableStateOf(setOf<String>()) }

    // Slider draft states to avoid excessive DB writes during drag
    var lyricSizeDraft by remember(uiState.lyricFontSizeSp) {
        mutableFloatStateOf(uiState.lyricFontSizeSp.toFloat())
    }
    var scanMinDurDraft by remember(uiState.scanMinDurationSec) {
        mutableFloatStateOf(uiState.scanMinDurationSec.toFloat())
    }
    val cacheInfo = uiState.cacheInfo
    var cacheMaxMbDraft by remember(cacheInfo?.maxMb) {
        mutableFloatStateOf((cacheInfo?.maxMb ?: 0).toFloat())
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = contentBottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item(key = "header") {
            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
                Text(
                    text = "设置",
                    color = colors.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "音质、外观、缓存与跑步后台保活",
                    color = colors.textTertiary,
                    fontSize = 12.sp
                )
            }
        }

        // 1. Account & NetEase Audio Quality
        item(key = "section_account") {
            ItemOuterTitle(text = "账号与网易云音质")
            RoundedColumn {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (!uiState.account.loggedIn) viewModel.openQrLogin()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (uiState.account.loggedIn && uiState.account.avatarUrl.isNotBlank()) {
                        AlbumArtwork(
                            model = uiState.account.avatarUrl,
                            contentDescription = uiState.account.nickname,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape),
                            cornerRadius = 24.dp
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(colors.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (uiState.account.loggedIn) {
                                    uiState.account.nickname.ifBlank { "网易云用户" }
                                } else {
                                    "未登录网易云音乐"
                                },
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (uiState.account.loggedIn && uiState.account.vipType > 0) {
                                SaltPillBadge(
                                    text = if (uiState.account.vipType >= 11) "黑胶 VIP" else "VIP",
                                    color = Color(0xFFF59E0B),
                                    backgroundColor = Color(0xFFF59E0B).copy(alpha = 0.16f)
                                )
                            }
                        }
                        Text(
                            text = if (uiState.account.loggedIn) {
                                "已同步歌单与个性推荐"
                            } else {
                                "扫码或导入 Cookie 解锁无损 / Hi-Res"
                            },
                            color = colors.textTertiary,
                            fontSize = 12.sp
                        )
                    }
                    if (uiState.account.loggedIn) {
                        TextButton(onClick = { viewModel.logoutNetEase() }) {
                            Text("退出", color = colors.error, fontSize = 13.sp)
                        }
                    } else {
                        SaltPillBadge(text = "登录", onClick = { viewModel.openQrLogin() })
                    }
                }
                SaltDivider()
                SaltItem(
                    title = "默认网易云音质",
                    subtitle = uiState.neteaseQuality.detail,
                    icon = Icons.Rounded.HighQuality,
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SaltPillBadge(
                                text = "${uiState.neteaseQuality.label} · ${uiState.neteaseQuality.shortBadge}"
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    onClick = { viewModel.setShowQualitySheet(true) }
                )
            }
        }

        // 2. Appearance & Personalization
        item(key = "section_theme") {
            ItemOuterTitle(text = "外观与个性化")
            RoundedColumn {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "主题模式",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surface)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            val selected = uiState.themeMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) colors.accentSoft else Color.Transparent)
                                    .clickable { viewModel.setThemeMode(mode) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (selected) colors.accent else colors.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "强调色预设",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AccentPreset.entries.forEach { preset ->
                            val selected = uiState.accentPreset == preset
                            val swatchBrush = if (preset == AccentPreset.ALBUM_DYNAMIC) {
                                Brush.sweepGradient(
                                    listOf(
                                        Color(uiState.palettePrimaryArgb),
                                        Color(uiState.paletteSecondaryArgb),
                                        Color(0xFFF43F5E),
                                        Color(0xFF10B981),
                                        Color(uiState.palettePrimaryArgb)
                                    )
                                )
                            } else {
                                Brush.linearGradient(listOf(Color(preset.argb), Color(preset.argb)))
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.setAccentPreset(preset) }
                                    .padding(horizontal = 2.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(swatchBrush)
                                        .then(
                                            if (selected) {
                                                Modifier.border(2.dp, colors.textPrimary, CircleShape)
                                            } else Modifier
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = preset.label.replace("随封面取色", "封面色"),
                                    color = if (selected) colors.accent else colors.textTertiary,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                SaltDivider()
                SaltSwitcher(
                    title = "动态流光背景",
                    subtitle = "根据当前播放封面渲染低功耗渐变流光",
                    icon = Icons.Rounded.AutoAwesome,
                    checked = uiState.dynamicFlow,
                    onCheckedChange = viewModel::setDynamicFlow
                )
            }
        }

        // 3. Playback & Lyrics
        item(key = "section_playback") {
            ItemOuterTitle(text = "播放与歌词")
            RoundedColumn {
                SaltSwitcher(
                    title = "淡入淡出",
                    subtitle = "切歌与暂停时平滑过渡音量",
                    icon = Icons.Rounded.GraphicEq,
                    checked = uiState.audioFx.fadeInOut,
                    onCheckedChange = viewModel::setFadeInOut
                )
                SaltDivider()
                SaltSwitcher(
                    title = "桌面悬浮歌词",
                    subtitle = "在其他应用上方显示当前歌词（需悬浮窗权限）",
                    icon = Icons.Rounded.Subtitles,
                    checked = uiState.floatingLyricsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !Settings.canDrawOverlays(context)) {
                            viewModel.openOverlayPermissionSettings()
                        } else {
                            viewModel.setFloatingLyricsEnabled(enabled)
                        }
                    }
                )
                SaltDivider()
                SaltSwitcher(
                    title = "显示翻译歌词",
                    icon = Icons.Rounded.Translate,
                    checked = uiState.showLyricTranslation,
                    onCheckedChange = viewModel::setShowLyricTranslation
                )
                SaltDivider()
                SaltSwitcher(
                    title = "显示罗马音 / 音译",
                    icon = Icons.Rounded.Lyrics,
                    checked = uiState.showLyricRomaji,
                    onCheckedChange = viewModel::setShowLyricRomaji
                )
                SaltDivider()
                SaltSwitcher(
                    title = "歌词居中对齐",
                    icon = Icons.Rounded.FormatAlignCenter,
                    checked = uiState.lyricAlignCenter,
                    onCheckedChange = viewModel::setLyricAlignCenter
                )
                SaltDivider()
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.FormatSize,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "歌词字号",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        SaltPillBadge(text = "${lyricSizeDraft.toInt()} sp")
                    }
                    Slider(
                        value = lyricSizeDraft,
                        onValueChange = { lyricSizeDraft = it },
                        onValueChangeFinished = { viewModel.setLyricFontSize(lyricSizeDraft.toInt()) },
                        valueRange = 14f..30f,
                        steps = 15,
                        colors = saltSliderColors()
                    )
                }
                SaltDivider()
                val sleepText = when {
                    uiState.sleepStopAfterCurrent -> "播完本曲"
                    uiState.sleepRemainingSec > 0 -> "${(uiState.sleepRemainingSec + 59) / 60} 分钟后停止"
                    else -> "未开启"
                }
                SaltItem(
                    title = "睡眠定时",
                    subtitle = sleepText,
                    icon = Icons.Rounded.Bedtime,
                    trailing = {
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = { viewModel.setShowSleepTimerSheet(true) }
                )
            }
        }

        // 4. Local Scan & Filters
        item(key = "section_scan") {
            ItemOuterTitle(text = "本地扫描与过滤")
            RoundedColumn {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Timer,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "最小时长过滤",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        SaltPillBadge(
                            text = if (scanMinDurDraft.toInt() == 0) "不过滤" else "≥ ${scanMinDurDraft.toInt()} 秒"
                        )
                    }
                    Slider(
                        value = scanMinDurDraft,
                        onValueChange = { scanMinDurDraft = it },
                        onValueChangeFinished = { viewModel.setScanMinDurationSec(scanMinDurDraft.toInt()) },
                        valueRange = 0f..60f,
                        steps = 11,
                        colors = saltSliderColors()
                    )
                }
                SaltDivider()
                SaltItem(
                    title = "已屏蔽文件夹",
                    subtitle = "${uiState.blacklistedFolders.size} 个目录在扫描时将被跳过",
                    icon = Icons.Rounded.Block,
                    trailing = {
                        Icon(
                            imageVector = if (blacklistExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    onClick = { blacklistExpanded = !blacklistExpanded }
                )
                AnimatedVisibility(visible = blacklistExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (uiState.blacklistedFolders.isEmpty()) {
                            Text(
                                text = "当前无屏蔽目录。可在曲库「文件夹」标签页中一键屏蔽。",
                                color = colors.textTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        } else {
                            uiState.blacklistedFolders.forEach { folder ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.surface)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = folder,
                                        color = colors.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "恢复",
                                        color = colors.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.clickable { viewModel.toggleFolderBlacklist(folder) }
                                    )
                                }
                            }
                        }
                    }
                }
                SaltDivider()
                SaltItem(
                    title = "立即重新扫描本机音乐",
                    subtitle = "当前已扫描 ${uiState.scannedTracks.size} 首本地歌曲",
                    icon = Icons.Rounded.Refresh,
                    onClick = { viewModel.scanLocalMusic() }
                )
            }
        }

        // 5. Storage & Cache Management
        item(key = "section_cache") {
            ItemOuterTitle(
                text = "存储与缓存管理",
                trailing = {
                    IconButton(
                        onClick = { viewModel.refreshCacheInfo() },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新缓存",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            )
            RoundedColumn {
                // Storage location switch
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Storage,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "音频缓存位置",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val isExternal = cacheInfo?.location == "external"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surface)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        CacheLocationSegment(
                            label = "内部私有缓存",
                            selected = !isExternal,
                            enabled = true,
                            onClick = { viewModel.switchCacheLocation("internal") },
                            modifier = Modifier.weight(1f)
                        )
                        CacheLocationSegment(
                            label = if (cacheInfo?.externalAvailable == false) "外部缓存(不可用)" else "外部应用缓存",
                            selected = isExternal,
                            enabled = cacheInfo?.externalAvailable != false,
                            onClick = { viewModel.switchCacheLocation("external") },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CacheStatChip(
                            label = "音频缓存",
                            value = formatBytes(cacheInfo?.totalBytes ?: 0L),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        CacheStatChip(
                            label = "缓存文件",
                            value = "${cacheInfo?.fileCount ?: 0} 个",
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        CacheStatChip(
                            label = "BPM 缓存",
                            value = "${cacheInfo?.bpmCacheCount ?: 0} 条",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                SaltDivider()
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "缓存容量上限",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        SaltPillBadge(
                            text = if (cacheMaxMbDraft.toInt() < 50) "不限" else "${cacheMaxMbDraft.toInt()} MB"
                        )
                    }
                    Slider(
                        value = cacheMaxMbDraft,
                        onValueChange = { cacheMaxMbDraft = it },
                        onValueChangeFinished = {
                            val normalized = if (cacheMaxMbDraft.toInt() < 50) 0 else cacheMaxMbDraft.toInt()
                            viewModel.setCachePolicy(normalized, cacheInfo?.autoClean ?: true)
                        },
                        valueRange = 0f..4096f,
                        colors = saltSliderColors()
                    )
                }
                SaltDivider()
                SaltSwitcher(
                    title = "超限自动清理",
                    subtitle = "达到上限后优先移除最久未访问的音频缓存",
                    icon = Icons.Rounded.CleaningServices,
                    checked = cacheInfo?.autoClean ?: true,
                    onCheckedChange = { auto ->
                        viewModel.setCachePolicy(cacheInfo?.maxMb ?: 0, auto)
                    }
                )
                SaltDivider()
                SaltItem(
                    title = "缓存文件明细 (${cacheInfo?.files?.size ?: 0})",
                    subtitle = "支持勾选批量删除或仅保留所选",
                    icon = Icons.Rounded.MusicNote,
                    trailing = {
                        Icon(
                            imageVector = if (cacheFilesExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    onClick = { cacheFilesExpanded = !cacheFilesExpanded }
                )
                AnimatedVisibility(visible = cacheFilesExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val files = cacheInfo?.files.orEmpty()
                        if (files.isEmpty()) {
                            Text(
                                text = "当前缓存目录为空",
                                color = colors.textTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(8.dp)
                            )
                        } else {
                            files.forEach { file ->
                                val checked = selectedCacheNames.contains(file.name)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.surface)
                                        .clickable {
                                            selectedCacheNames = if (checked) {
                                                selectedCacheNames - file.name
                                            } else {
                                                selectedCacheNames + file.name
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            selectedCacheNames = if (isChecked) {
                                                selectedCacheNames + file.name
                                            } else {
                                                selectedCacheNames - file.name
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = colors.accent,
                                            uncheckedColor = colors.textTertiary
                                        )
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = file.name,
                                            color = colors.textPrimary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatBytes(file.sizeBytes)} · ${file.modifiedAt}",
                                            color = colors.textTertiary,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }
                            if (selectedCacheNames.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.deleteCacheFiles(selectedCacheNames.toList())
                                            selectedCacheNames = emptySet()
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(0.8.dp, colors.error.copy(alpha = 0.5f))
                                    ) {
                                        Text("删除选中 (${selectedCacheNames.size})", color = colors.error, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.keepOnlyCacheFiles(selectedCacheNames.toList())
                                            selectedCacheNames = emptySet()
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(0.8.dp, colors.accent.copy(alpha = 0.5f))
                                    ) {
                                        Text("仅保留选中", color = colors.accent, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                SaltDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.clearAllAudioCache()
                            selectedCacheNames = emptySet()
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.8.dp, colors.error.copy(alpha = 0.45f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("清空音频缓存", color = colors.error, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { viewModel.clearBpmCache() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.8.dp, colors.border)
                    ) {
                        Text("清空 BPM 缓存", color = colors.textPrimary, fontSize = 12.sp)
                    }
                }
            }
        }

        // 6. Background Keep-Alive Guide
        item(key = "section_keepalive") {
            ItemOuterTitle(text = "后台保活与跑步防杀指南")
            RoundedColumn {
                SaltItem(
                    title = "忽略电池优化",
                    subtitle = "防止熄屏跑步时系统中断播放或节拍器",
                    icon = Icons.Rounded.BatterySaver,
                    trailing = {
                        Button(
                            onClick = { viewModel.openBatterySettings() },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentSoft,
                                contentColor = colors.accent
                            )
                        ) {
                            Text("去设置", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    onClick = { viewModel.openBatterySettings() }
                )
                SaltDivider()
                SaltItem(
                    title = "各品牌 ROM 保活设置说明",
                    subtitle = "MIUI/HyperOS · OriginOS · ColorOS · HarmonyOS · Flyme",
                    icon = Icons.Rounded.Shield,
                    trailing = {
                        Icon(
                            imageVector = if (oemGuideExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    onClick = { oemGuideExpanded = !oemGuideExpanded }
                )
                AnimatedVisibility(visible = oemGuideExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OemGuides.forEach { guide ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surface)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = guide.name,
                                    color = colors.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = guide.tip,
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // 7. About RunTempo
        item(key = "section_about") {
            ItemOuterTitle(text = "关于 RunTempo")
            RoundedColumn {
                SaltItem(
                    title = "RunTempo 节奏跑步播放器",
                    subtitle = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    icon = Icons.Rounded.Info,
                    trailing = {
                        SaltPillBadge(text = "Native Compose")
                    }
                )
                SaltDivider()
                SaltItem(
                    title = "音频引擎",
                    subtitle = "AndroidX Media3 + Sonic 变速不变调实时步频同步",
                    icon = Icons.Rounded.Tune,
                    trailing = {
                        SaltPillBadge(
                            text = "Media3 Sonic",
                            color = colors.success,
                            backgroundColor = colors.success.copy(alpha = 0.14f)
                        )
                    }
                )
                SaltDivider()
                SaltItem(
                    title = "设计致谢",
                    subtitle = "界面风格致敬 Moriafly / SaltUI / SaltPlayerSource",
                    icon = Icons.Rounded.AutoAwesome
                )
            }
        }
    }
}

@Composable
private fun CacheLocationSegment(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) colors.accentSoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> colors.textTertiary.copy(alpha = 0.5f)
                selected -> colors.accent
                else -> colors.textSecondary
            },
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CacheStatChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(text = label, color = colors.textTertiary, fontSize = 10.sp)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun saltSliderColors() = SliderDefaults.colors(
    thumbColor = SaltTheme.colors.accent,
    activeTrackColor = SaltTheme.colors.accent,
    inactiveTrackColor = SaltTheme.colors.surfaceVariant
)
