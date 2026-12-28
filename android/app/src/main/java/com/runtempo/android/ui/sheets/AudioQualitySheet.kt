package com.runtempo.android.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.runtempo.android.model.NetEaseQuality
import com.runtempo.android.model.PlaybackResolution
import com.runtempo.android.ui.components.SaltDivider
import com.runtempo.android.ui.components.SaltPillBadge
import com.runtempo.android.ui.components.formatBytes
import com.runtempo.android.ui.theme.SaltTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioQualitySheet(
    selectedQuality: NetEaseQuality,
    currentResolution: PlaybackResolution?,
    isNetEaseTrack: Boolean,
    onSelectQuality: (NetEaseQuality) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SaltTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.56f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "网易云音质选择",
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "切换后将在当前播放进度无缝重新缓冲",
                        color = colors.textTertiary,
                        fontSize = 12.sp
                    )
                }
                SaltPillBadge(
                    text = selectedQuality.shortBadge,
                    color = colors.accent
                )
            }

            if (isNetEaseTrack && currentResolution != null) {
                ResolutionBanner(
                    resolution = currentResolution,
                    selectedQuality = selectedQuality
                )
            } else if (!isNetEaseTrack) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.card)
                        .border(0.8.dp, colors.border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "当前为本地歌曲，以下设置将在播放网易云歌曲时生效",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.card)
                    .border(0.8.dp, colors.border, RoundedCornerShape(18.dp))
            ) {
                NetEaseQuality.entries.forEachIndexed { index, quality ->
                    val isSelected = quality == selectedQuality
                    QualityRow(
                        quality = quality,
                        isSelected = isSelected,
                        onClick = {
                            onSelectQuality(quality)
                            onDismiss()
                        }
                    )
                    if (index < NetEaseQuality.entries.lastIndex) {
                        SaltDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                }
            }

            Text(
                text = "若账号或曲目版权不支持所选最高档位，播放器会自动回退至可用最高音质。",
                color = colors.textTertiary,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun ResolutionBanner(
    resolution: PlaybackResolution,
    selectedQuality: NetEaseQuality
) {
    val colors = SaltTheme.colors
    val requested = NetEaseQuality.fromLevel(resolution.requestedLevel)
    val resolved = NetEaseQuality.fromLevel(resolution.resolvedLevel)
    val isDowngraded = resolution.requestedLevel != resolution.resolvedLevel
    val bitrateKbps = if (resolution.bitrateBps > 0L) (resolution.bitrateBps / 1000L).toInt() else 0

    val summaryParts = buildList {
        add(resolution.ext.uppercase().ifBlank { resolved.encodeType.uppercase() })
        if (bitrateKbps > 0) add("$bitrateKbps kbps")
        if (resolution.fileSizeBytes > 0L) add(formatBytes(resolution.fileSizeBytes))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isDowngraded || resolution.isTrial) {
                    colors.warning.copy(alpha = 0.12f)
                } else {
                    colors.accentSoft
                }
            )
            .border(
                width = 0.8.dp,
                color = if (isDowngraded || resolution.isTrial) {
                    colors.warning.copy(alpha = 0.35f)
                } else {
                    colors.accent.copy(alpha = 0.28f)
                },
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = if (isDowngraded || resolution.isTrial) colors.warning else colors.accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "当前实际播放：${summaryParts.joinToString(" · ")}",
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (resolution.fromLocalCache) {
                SaltPillBadge(
                    text = "缓存",
                    color = colors.success
                )
            }
            if (resolution.isTrial) {
                SaltPillBadge(
                    text = "试听",
                    color = colors.warning
                )
            }
        }
        if (isDowngraded) {
            Text(
                text = "已请求 ${requested.label}，受账号权限或曲目源限制自动回退至 ${resolved.label}",
                color = colors.warning,
                fontSize = 11.5.sp
            )
        } else if (selectedQuality != resolved) {
            Text(
                text = "当前曲目流为 ${resolved.label}（${resolved.shortBadge}）",
                color = colors.textSecondary,
                fontSize = 11.5.sp
            )
        }
    }
}

@Composable
private fun QualityRow(
    quality: NetEaseQuality,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    val tierColor = when (quality.tierTag) {
        "SVIP" -> Color(0xFFF59E0B)
        "VIP" -> Color(0xFFF43F5E)
        else -> colors.textTertiary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(if (isSelected) colors.accent.copy(alpha = 0.14f) else Color.Transparent)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isSelected) colors.accent else colors.surfaceVariant
                )
                .border(
                    width = 0.8.dp,
                    color = if (isSelected) colors.accent else colors.border,
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = quality.shortBadge,
                color = if (isSelected) Color.White else colors.textSecondary,
                fontSize = if (quality.shortBadge.length >= 6) 9.5.sp else 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = quality.label,
                    color = colors.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                )
                if (quality.tierTag.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(tierColor.copy(alpha = 0.16f))
                            .border(0.6.dp, tierColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = quality.tierTag,
                            color = tierColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Text(
                text = quality.detail,
                color = if (isSelected) colors.textSecondary else colors.textTertiary,
                fontSize = 12.sp
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        if (isSelected) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "已选中",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        } else {
            Spacer(modifier = Modifier.height(26.dp).width(26.dp))
        }
    }
}
