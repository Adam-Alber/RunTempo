package com.runtempo.android.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.runtempo.android.audio.CadenceEngine
import com.runtempo.android.model.MetronomeBeatEvent
import com.runtempo.android.model.RunTempoUiState
import com.runtempo.android.ui.components.ItemOuterTitle
import com.runtempo.android.ui.components.RoundedColumn
import com.runtempo.android.ui.components.SaltDivider
import com.runtempo.android.ui.components.SaltPillBadge
import com.runtempo.android.ui.components.SaltSectionChip
import com.runtempo.android.ui.components.SaltSwitcher
import com.runtempo.android.ui.theme.SaltTheme
import com.runtempo.android.viewmodel.RunTempoViewModel
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.roundToInt

private val fxPresets = listOf(
    "flat" to "原声直通",
    "run_bass" to "跑步低音",
    "vocal_clear" to "清晰人声",
    "electro_pulse" to "电音律动",
    "pop" to "流行",
    "rock" to "摇滚",
    "classical" to "古典",
    "acg" to "ACG"
)

private val metronomeSounds = listOf(
    "woodblock" to "木鱼",
    "tick" to "滴答",
    "kick" to "底鼓"
)

private val metronomeAccents = listOf(
    2 to "2/4 重拍",
    4 to "4/4 重拍",
    0 to "无重拍"
)

private val reverbPresets = listOf(
    0 to "无混响",
    1 to "小房间",
    2 to "中房间",
    3 to "大房间",
    4 to "中厅",
    5 to "大厅",
    6 to "板式"
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun CadenceFxScreen(
    uiState: RunTempoUiState,
    metronomeBeatState: StateFlow<MetronomeBeatEvent>,
    viewModel: RunTempoViewModel,
    contentBottomPadding: Dp = 156.dp
) {
    val colors = SaltTheme.colors
    val tapTimestamps = remember { mutableStateListOf<Long>() }
    var lastTapBpm by remember { mutableStateOf<Int?>(null) }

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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "步频与音效",
                        color = colors.textPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val songBpmText = uiState.currentTrack?.bpm?.takeIf { it > 0.0 }?.let {
                        "当前曲目 ${it.roundToInt()} BPM"
                    } ?: "实时保调变速 · 原生节拍器 · SALT FX"
                    Text(
                        text = songBpmText,
                        color = colors.textTertiary,
                        fontSize = 12.sp
                    )
                }
                val rateLabel = String.format(Locale.US, "%.3f×", uiState.liveRate)
                SaltPillBadge(
                    text = if (uiState.overLimit) "$rateLabel 超限" else rateLabel,
                    color = if (uiState.overLimit) colors.warning else colors.accent
                )
            }
        }

        // Hero Cadence Ring card
        item(key = "hero_cadence") {
            RoundedColumn {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CadenceRingCanvas(
                        targetBpm = uiState.targetBpm,
                        metronomeBeatState = metronomeBeatState,
                        accentColor = if (uiState.overLimit) colors.warning else colors.accent,
                        trackColor = colors.surfaceVariant,
                        textColor = colors.textPrimary,
                        subtitleColor = colors.textTertiary
                    )

                    // Thumb stepper buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BpmStepButton(label = "−5") {
                            viewModel.setTargetBpm(
                                (uiState.targetBpm - 5).coerceIn(
                                    CadenceEngine.MIN_TARGET_BPM,
                                    CadenceEngine.MAX_TARGET_BPM
                                )
                            )
                        }
                        BpmStepButton(label = "−1", large = true) {
                            viewModel.setTargetBpm(
                                (uiState.targetBpm - 1).coerceIn(
                                    CadenceEngine.MIN_TARGET_BPM,
                                    CadenceEngine.MAX_TARGET_BPM
                                )
                            )
                        }
                        BpmStepButton(label = "+1", large = true) {
                            viewModel.setTargetBpm(
                                (uiState.targetBpm + 1).coerceIn(
                                    CadenceEngine.MIN_TARGET_BPM,
                                    CadenceEngine.MAX_TARGET_BPM
                                )
                            )
                        }
                        BpmStepButton(label = "+5") {
                            viewModel.setTargetBpm(
                                (uiState.targetBpm + 5).coerceIn(
                                    CadenceEngine.MIN_TARGET_BPM,
                                    CadenceEngine.MAX_TARGET_BPM
                                )
                            )
                        }
                    }

                    // Tap BPM button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.accentSoft)
                            .border(0.8.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .clickable {
                                val now = System.currentTimeMillis()
                                if (tapTimestamps.isNotEmpty() && now - tapTimestamps.last() > 2000L) {
                                    tapTimestamps.clear()
                                }
                                tapTimestamps.add(now)
                                if (tapTimestamps.size > 12) {
                                    tapTimestamps.removeAt(0)
                                }
                                val estimated = CadenceEngine.estimateTapBpm(tapTimestamps.toList())
                                if (estimated != null) {
                                    lastTapBpm = estimated
                                    viewModel.applyTappedBpm(estimated)
                                }
                            }
                            .padding(vertical = 11.dp, horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = "点击测速",
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (lastTapBpm != null) {
                                "Tap 测速 · 已识别 $lastTapBpm BPM（继续轻点校准）"
                            } else {
                                "Tap 测速（随跑步节奏连续轻点）"
                            },
                            color = colors.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Presets wrap cleanly with zero clipping
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.presets.forEach { presetBpm ->
                            val selected = presetBpm == uiState.targetBpm
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (selected) colors.accent else colors.surfaceVariant)
                                    .border(
                                        width = 0.8.dp,
                                        color = if (selected) colors.accent else colors.border,
                                        shape = RoundedCornerShape(50)
                                    )
                                    .combinedClickable(
                                        onClick = { viewModel.setTargetBpm(presetBpm) },
                                        onLongClick = { viewModel.deletePreset(presetBpm) }
                                    )
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = "$presetBpm",
                                    color = if (selected) Color.White else colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                        val canAdd = uiState.targetBpm !in uiState.presets
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.cardElevated)
                                .border(0.8.dp, colors.border, RoundedCornerShape(50))
                                .clickable(enabled = canAdd) {
                                    viewModel.addPreset(uiState.targetBpm)
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "存为预设",
                                tint = if (canAdd) colors.accent else colors.textTertiary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "存为预设",
                                color = if (canAdd) colors.accent else colors.textTertiary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Text(
                        text = "长按预设数字可删除",
                        color = colors.textTertiary,
                        fontSize = 10.5.sp
                    )
                }
            }
        }

        // Metronome section
        item(key = "metronome") {
            ItemOuterTitle(text = "锁屏原生节拍器")
            RoundedColumn {
                val metro = uiState.metronome
                SaltSwitcher(
                    title = "启用节拍器",
                    subtitle = "原生 AudioTrack 零漂移节拍，息屏稳定运行",
                    checked = metro.enabled,
                    onCheckedChange = { viewModel.updateMetronome(metro.copy(enabled = it)) },
                    icon = Icons.Rounded.MusicNote
                )
                SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                SaltSwitcher(
                    title = "跟随音乐播放启停",
                    subtitle = "暂停音乐时自动静音节拍器",
                    checked = metro.followPlayback,
                    onCheckedChange = { viewModel.updateMetronome(metro.copy(followPlayback = it)) }
                )
                SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "节拍音色",
                        color = colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        metronomeSounds.forEach { (id, label) ->
                            SaltSectionChip(
                                label = label,
                                selected = metro.sound == id,
                                onClick = { viewModel.updateMetronome(metro.copy(sound = id)) }
                            )
                        }
                    }

                    Text(
                        text = "重拍拍号",
                        color = colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        metronomeAccents.forEach { (accent, label) ->
                            SaltSectionChip(
                                label = label,
                                selected = metro.accent == accent,
                                onClick = { viewModel.updateMetronome(metro.copy(accent = accent)) }
                            )
                        }
                    }

                    SliderRow(
                        label = "节拍音量",
                        valueText = "${metro.volume}%",
                        icon = Icons.Rounded.VolumeUp,
                        value = metro.volume.toFloat(),
                        valueRange = 0f..100f,
                        onValueChange = { viewModel.updateMetronome(metro.copy(volume = it.roundToInt())) }
                    )
                }
            }
        }

        // Tempo & pitch stretch parameters
        item(key = "tempo_params") {
            ItemOuterTitle(text = "保调变速参数")
            RoundedColumn {
                SaltSwitcher(
                    title = "步频锁定",
                    subtitle = "自动匹配当前歌曲倍率至目标步频",
                    checked = uiState.syncLock,
                    onCheckedChange = { viewModel.setSyncLock(it) },
                    icon = Icons.Rounded.Speed
                )
                SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                SaltSwitcher(
                    title = "保调补偿 (Sonic)",
                    subtitle = "变速时保持原曲人声与乐器音高不变",
                    checked = uiState.pitchComp,
                    onCheckedChange = { viewModel.setPitchComp(it) }
                )
                SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                SaltSwitcher(
                    title = "智能半/倍拍",
                    subtitle = "自动对 90/180 等倍频曲目选择最自然倍率",
                    checked = uiState.smartOctave,
                    onCheckedChange = { viewModel.setSmartOctave(it) }
                )
                SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                SaltSwitcher(
                    title = "超限钳制",
                    subtitle = "超出最大幅度时钳制到边界而非回退 1.0×",
                    checked = uiState.clampOverLimit,
                    onCheckedChange = { viewModel.setClampOverLimit(it) }
                )
                SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SliderRow(
                        label = "最大变速幅度",
                        valueText = "±${uiState.maxStretch}%",
                        icon = Icons.Rounded.Tune,
                        value = uiState.maxStretch.toFloat(),
                        valueRange = CadenceEngine.MIN_MAX_STRETCH.toFloat()..CadenceEngine.MAX_MAX_STRETCH.toFloat(),
                        onValueChange = { viewModel.setMaxStretch(it.roundToInt()) }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "实时微调",
                            color = colors.textSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        val offsetStr = String.format(Locale.US, "%+.1f%%", uiState.manualOffsetPct)
                        Text(
                            text = offsetStr,
                            color = if (uiState.manualOffsetPct != 0.0) colors.accent else colors.textTertiary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NudgeButton(label = "−5%", modifier = Modifier.weight(1f)) {
                            viewModel.nudgeSpeed(-5.0)
                        }
                        NudgeButton(label = "−1%", modifier = Modifier.weight(1f)) {
                            viewModel.nudgeSpeed(-1.0)
                        }
                        NudgeButton(
                            label = "重置",
                            icon = Icons.Rounded.Refresh,
                            modifier = Modifier.weight(1.1f)
                        ) {
                            viewModel.resetSpeedNudge()
                        }
                        NudgeButton(label = "+1%", modifier = Modifier.weight(1f)) {
                            viewModel.nudgeSpeed(1.0)
                        }
                        NudgeButton(label = "+5%", modifier = Modifier.weight(1f)) {
                            viewModel.nudgeSpeed(5.0)
                        }
                    }
                }
            }
        }

        // SALT FX Audio Engine
        item(key = "salt_fx") {
            val fx = uiState.audioFx
            ItemOuterTitle(
                text = "SALT FX 声学引擎",
                trailing = if (fx.presetId == "custom") {
                    { SaltPillBadge(text = "自定义", color = colors.accent) }
                } else {
                    null
                }
            )
            RoundedColumn {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        fxPresets.forEach { (id, label) ->
                            SaltSectionChip(
                                label = label,
                                selected = fx.presetId == id,
                                onClick = { viewModel.setAudioFxPreset(id) }
                            )
                        }
                        if (fx.presetId == "custom") {
                            SaltSectionChip(
                                label = "自定义",
                                selected = true,
                                onClick = {}
                            )
                        }
                    }

                    SaltDivider()

                    // 5-band Equalizer sliders
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "5 段均衡器 (EQ)",
                            color = colors.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    val labels = fx.bandFreqLabels
                    val levels = fx.bandLevelsMb
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until minOf(labels.size, levels.size)) {
                            val dbValue = levels[i] / 100f
                            val dbText = String.format(Locale.US, "%+.1f dB", dbValue)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = labels[i],
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.width(50.dp)
                                )
                                Slider(
                                    value = levels[i].toFloat().coerceIn(-1500f, 1500f),
                                    onValueChange = { viewModel.setCustomEqBand(i, it.roundToInt()) },
                                    valueRange = -1500f..1500f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.accent,
                                        activeTrackColor = colors.accent,
                                        inactiveTrackColor = colors.surfaceVariant
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = dbText,
                                    color = if (levels[i] != 0) colors.accent else colors.textTertiary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.width(54.dp)
                                )
                            }
                        }
                    }

                    SaltDivider()

                    SliderRow(
                        label = "低音增强 (BassBoost)",
                        valueText = "${fx.bassStrength / 10}%",
                        value = fx.bassStrength.toFloat(),
                        valueRange = 0f..1000f,
                        onValueChange = { viewModel.setBassStrength(it.roundToInt()) }
                    )
                    SliderRow(
                        label = "空间环绕 (Virtualizer)",
                        valueText = "${fx.virtualizerStrength / 10}%",
                        value = fx.virtualizerStrength.toFloat(),
                        valueRange = 0f..1000f,
                        onValueChange = { viewModel.setVirtualizerStrength(it.roundToInt()) }
                    )
                    SliderRow(
                        label = "响度增强 (Loudness)",
                        valueText = String.format(Locale.US, "+%.1f dB", fx.loudnessGainMb / 100f),
                        value = fx.loudnessGainMb.toFloat(),
                        valueRange = 0f..1500f,
                        onValueChange = { viewModel.setLoudnessGain(it.roundToInt()) }
                    )

                    Text(
                        text = "混响预设 (PresetReverb)",
                        color = colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        reverbPresets.forEach { (preset, label) ->
                            SaltSectionChip(
                                label = label,
                                selected = fx.reverbPreset == preset,
                                onClick = { viewModel.setReverbPreset(preset) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 隔离的节拍圆环 Canvas：仅该子组件订阅 metronomeBeatState，避免每拍触发整个 CadenceFxScreen 重组。
 */
@Composable
private fun CadenceRingCanvas(
    targetBpm: Int,
    metronomeBeatState: StateFlow<MetronomeBeatEvent>,
    accentColor: Color,
    trackColor: Color,
    textColor: Color,
    subtitleColor: Color
) {
    val beat by metronomeBeatState.collectAsStateWithLifecycle()
    val pulse = remember { Animatable(0f) }

    LaunchedEffect(beat.timestampMs) {
        if (beat.timestampMs > 0L) {
            pulse.snapTo(if (beat.isAccent) 1f else 0.65f)
            pulse.animateTo(0f, animationSpec = tween(durationMillis = 280))
        }
    }

    val progress = ((targetBpm - CadenceEngine.MIN_TARGET_BPM).toFloat() /
        (CadenceEngine.MAX_TARGET_BPM - CadenceEngine.MIN_TARGET_BPM).toFloat())
        .coerceIn(0f, 1f)
    val animatedSweep by animateFloatAsState(
        targetValue = progress * 260f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "cadenceArcSweep"
    )

    Box(
        modifier = Modifier.size(196.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 14.dp.toPx()
            val inset = strokePx / 2f + 10.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)
            val center = Offset(size.width / 2f, size.height / 2f)
            val pulseVal = pulse.value

            // Beat pulse glow ring
            if (pulseVal > 0.01f) {
                drawCircle(
                    color = accentColor.copy(alpha = 0.24f * pulseVal),
                    radius = (size.minDimension / 2f - 4.dp.toPx()) * (0.94f + 0.06f * pulseVal),
                    center = center
                )
            }

            // Track arc
            drawArc(
                color = trackColor,
                startAngle = 140f,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Active progress arc
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.65f),
                        accentColor
                    ),
                    start = Offset(0f, size.height),
                    end = Offset(size.width, 0f)
                ),
                startAngle = 140f,
                sweepAngle = animatedSweep.coerceAtLeast(2f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "目标步频",
                color = subtitleColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "$targetBpm",
                color = textColor,
                fontSize = 48.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "BPM",
                color = accentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun BpmStepButton(
    label: String,
    large: Boolean = false,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    Box(
        modifier = Modifier
            .size(if (large) 56.dp else 46.dp)
            .clip(CircleShape)
            .background(if (large) colors.accentSoft else colors.surfaceVariant)
            .border(
                width = 0.8.dp,
                color = if (large) colors.accent.copy(alpha = 0.35f) else colors.border,
                shape = CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (label == "−1") {
            Icon(
                imageVector = Icons.Rounded.Remove,
                contentDescription = "减 1",
                tint = colors.accent,
                modifier = Modifier.size(22.dp)
            )
        } else if (label == "+1") {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "加 1",
                tint = colors.accent,
                modifier = Modifier.size(22.dp)
            )
        } else {
            Text(
                text = label,
                color = colors.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun NudgeButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(colors.surfaceVariant)
            .border(0.8.dp, colors.border, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = colors.textSecondary,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    val colors = SaltTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = label,
                    color = colors.textSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Text(
                text = valueText,
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
