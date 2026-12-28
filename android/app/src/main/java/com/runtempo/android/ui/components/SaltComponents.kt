package com.runtempo.android.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.runtempo.android.model.MainTab
import com.runtempo.android.model.PlaybackPositionState
import com.runtempo.android.model.TrackItem
import com.runtempo.android.ui.theme.SaltTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private val CardShape = RoundedCornerShape(18.dp)
private val FloatingBarShape = RoundedCornerShape(28.dp)
private val MiniPlayerShape = RoundedCornerShape(22.dp)

@Composable
fun ItemOuterTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = SaltTheme.colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun RoundedColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape,
        color = colors.card,
        border = BorderStroke(0.8.dp, colors.border),
        tonalElevation = 0.dp,
        shadowElevation = if (colors.isDark) 0.dp else 1.5.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

@Composable
fun SaltDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = 16.dp),
        thickness = 0.6.dp,
        color = SaltTheme.colors.divider
    )
}

@Composable
fun SaltItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = SaltTheme.colors.accent,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = SaltTheme.colors
    val rowModifier = modifier
        .fillMaxWidth()
        .then(
            if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        )
        .padding(horizontal = 16.dp, vertical = 13.dp)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconTint.copy(alpha = if (colors.isDark) 0.14f else 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(10.dp))
            trailing()
        } else if (onClick != null) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun SaltSwitcher(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null
) {
    val colors = SaltTheme.colors
    SaltItem(
        title = title,
        subtitle = subtitle,
        icon = icon,
        modifier = modifier,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = colors.accent,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = colors.textSecondary,
                    uncheckedTrackColor = colors.surfaceVariant,
                    uncheckedBorderColor = colors.border
                )
            )
        }
    )
}

@Composable
fun SaltPillBadge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = SaltTheme.colors.accent,
    backgroundColor: Color = color.copy(alpha = 0.14f),
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(backgroundColor)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SaltSectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    val bgColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.card,
        animationSpec = tween(180),
        label = "chipBg"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) Color.White else colors.textSecondary,
        animationSpec = tween(180),
        label = "chipText"
    )
    val borderColor = if (selected) colors.accent.copy(alpha = 0.4f) else colors.border
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = BorderStroke(0.8.dp, borderColor),
        onClick = onClick
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
fun DynamicFlowBackground(
    primaryArgb: Long,
    secondaryArgb: Long,
    enabled: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val baseColor = SaltTheme.colors.background
    val primaryColor by animateColorAsState(
        targetValue = Color(primaryArgb),
        animationSpec = tween(900),
        label = "flowPrimary"
    )
    val secondaryColor by animateColorAsState(
        targetValue = Color(secondaryArgb),
        animationSpec = tween(900),
        label = "flowSecondary"
    )

    val phase = if (enabled) {
        val transition = rememberInfiniteTransition(label = "dynamicFlow")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 18000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "flowPhase"
        )
        value
    } else {
        0.7f
    }

    val primaryAlpha = if (isDark) 0.24f else 0.14f
    val secondaryAlpha = if (isDark) 0.18f else 0.10f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseColor)
            .drawBehind {
                if (!enabled) return@drawBehind
                val w = size.width
                val h = size.height
                val maxDim = max(w, h)

                val c1 = Offset(
                    x = w * (0.25f + 0.18f * cos(phase)),
                    y = h * (0.18f + 0.12f * sin(phase * 0.9f))
                )
                val c2 = Offset(
                    x = w * (0.78f + 0.16f * sin(phase + 1.4f)),
                    y = h * (0.46f + 0.18f * cos(phase * 0.8f))
                )
                val c3 = Offset(
                    x = w * (0.42f + 0.22f * cos(phase * 0.7f + 2.6f)),
                    y = h * (0.86f + 0.10f * sin(phase + 2.0f))
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryColor.copy(alpha = primaryAlpha), Color.Transparent),
                        center = c1,
                        radius = maxDim * 0.72f
                    ),
                    center = c1,
                    radius = maxDim * 0.72f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(secondaryColor.copy(alpha = secondaryAlpha), Color.Transparent),
                        center = c2,
                        radius = maxDim * 0.68f
                    ),
                    center = c2,
                    radius = maxDim * 0.68f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryColor.copy(alpha = primaryAlpha * 0.65f), Color.Transparent),
                        center = c3,
                        radius = maxDim * 0.62f
                    ),
                    center = c3,
                    radius = maxDim * 0.62f
                )
            },
        content = content
    )
}

@Composable
fun AlbumArtwork(
    model: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    onPaletteExtracted: ((primaryArgb: Long, secondaryArgb: Long) -> Unit)? = null
) {
    val colors = SaltTheme.colors
    val shape = RoundedCornerShape(cornerRadius)
    val context = LocalContext.current
    var loadedModel by remember { mutableStateOf<String?>(null) }
    var hasFailed by remember(model) { mutableStateOf(false) }
    var pendingBitmap by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }

    LaunchedEffect(pendingBitmap, onPaletteExtracted) {
        val pair = pendingBitmap ?: return@LaunchedEffect
        val callback = onPaletteExtracted ?: return@LaunchedEffect
        val (url, bmp) = pair
        if (loadedModel == url) return@LaunchedEffect
        loadedModel = url
        val extracted = withContext(Dispatchers.Default) {
            runCatching {
                val safeBmp = if (bmp.config == Bitmap.Config.HARDWARE) {
                    bmp.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    bmp
                }
                val palette = Palette.from(safeBmp).maximumColorCount(12).generate()
                val p = palette.getVibrantColor(
                    palette.getDominantColor(0xFF3B82F6.toInt())
                )
                val s = palette.getMutedColor(
                    palette.getDarkVibrantColor(0xFF0EA5E9.toInt())
                )
                (p.toLong() and 0xFFFFFFFFL) to (s.toLong() and 0xFFFFFFFFL)
            }.getOrNull()
        }
        if (extracted != null) {
            callback(extracted.first, extracted.second)
        }
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        colors.accent.copy(alpha = if (colors.isDark) 0.24f else 0.16f),
                        colors.surfaceVariant
                    )
                )
            )
            .border(0.6.dp, colors.border, shape),
        contentAlignment = Alignment.Center
    ) {
        if (model.isNullOrBlank() || hasFailed) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = contentDescription,
                tint = colors.accent.copy(alpha = 0.72f),
                modifier = Modifier.size(22.dp)
            )
        } else {
            val request = remember(context, model, onPaletteExtracted != null) {
                ImageRequest.Builder(context)
                    .data(model)
                    .crossfade(true)
                    .apply {
                        if (onPaletteExtracted != null) {
                            allowHardware(false)
                        }
                    }
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { hasFailed = true },
                onSuccess = { state ->
                    hasFailed = false
                    if (onPaletteExtracted != null && loadedModel != model) {
                        val bmp = runCatching {
                            state.result.drawable.toBitmap(width = 64, height = 64)
                        }.getOrNull()
                        if (bmp != null) {
                            pendingBitmap = model to bmp
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun AudioSpectrumBars(
    bars: FloatArray,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val count = bars.size
        if (count == 0) return@Canvas
        val gap = size.width * 0.025f
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val radius = barWidth / 2f
        val minHeight = 3f.coerceAtMost(size.height)

        for (i in 0 until count) {
            val amp = bars[i].coerceIn(0f, 1f)
            val barH = (size.height * amp).coerceAtLeast(minHeight)
            val x = i * (barWidth + gap)
            val y = size.height - barH
            drawRoundRect(
                color = color.copy(alpha = 0.35f + 0.60f * amp),
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

@Composable
fun FloatingGlassBottomBar(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(
                elevation = if (colors.isDark) 14.dp else 16.dp,
                shape = FloatingBarShape,
                ambientColor = Color.Black.copy(alpha = 0.34f),
                spotColor = Color.Black.copy(alpha = 0.34f)
            ),
        shape = FloatingBarShape,
        color = colors.floatingBar,
        border = BorderStroke(
            width = 0.9.dp,
            color = if (colors.isDark) Color.White.copy(alpha = 0.16f) else Color(0x1A0F172A)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            MainTab.entries.forEach { tab ->
                val isSelected = tab == selectedTab
                val icon = when (tab) {
                    MainTab.LIBRARY -> Icons.Rounded.LibraryMusic
                    MainTab.DISCOVER -> Icons.Rounded.Explore
                    MainTab.CADENCE -> Icons.Rounded.Speed
                    MainTab.SETTINGS -> Icons.Rounded.Settings
                }
                val contentColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accent else colors.textSecondary,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "tabColor"
                )
                val pillBg by animateColorAsState(
                    targetValue = if (isSelected) colors.accentSoft else Color.Transparent,
                    animationSpec = tween(220),
                    label = "tabPill"
                )
                val interaction = remember { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(pillBg)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelectTab(tab) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = tab.label,
                            tint = contentColor,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 10.sp
                            ),
                            color = contentColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FloatingMiniPlayer(
    track: TrackItem,
    positionState: StateFlow<PlaybackPositionState>,
    qualityBadge: String?,
    liveRate: Double,
    syncLock: Boolean,
    onOpenPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(
                elevation = if (colors.isDark) 12.dp else 14.dp,
                shape = MiniPlayerShape,
                ambientColor = Color.Black.copy(alpha = 0.30f),
                spotColor = Color.Black.copy(alpha = 0.30f)
            )
            .clip(MiniPlayerShape)
            .clickable(onClick = onOpenPlayer),
        shape = MiniPlayerShape,
        color = colors.floatingBar,
        border = BorderStroke(
            width = 0.9.dp,
            color = if (colors.isDark) Color.White.copy(alpha = 0.15f) else Color(0x180F172A)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumArtwork(
                    model = track.coverUrl.takeIf { it.isNotBlank() },
                    contentDescription = track.title,
                    cornerRadius = 11.dp,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (!qualityBadge.isNullOrBlank()) {
                            Spacer(modifier = Modifier.width(6.dp))
                            SaltPillBadge(
                                text = qualityBadge,
                                color = colors.accent,
                                backgroundColor = colors.accentSoft
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(1.dp))
                    val subtitle = buildString {
                        append(track.artist)
                        if (syncLock && liveRate > 0.0 && kotlin.math.abs(liveRate - 1.0) >= 0.005) {
                            append(" · ")
                            append(String.format(Locale.US, "%.2f×", liveRate))
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MiniPlayerPlayButton(
                    positionState = positionState,
                    tint = colors.textPrimary,
                    onClick = onTogglePlay
                )
                IconButton(
                    onClick = onNext,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(23.dp)
                    )
                }
                IconButton(
                    onClick = onOpenQueue,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                        contentDescription = "播放队列",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            // Isolated 250ms progress bar so ticks NEVER recompose the whole mini player
            MiniPlayerProgressBar(
                positionState = positionState,
                accentColor = colors.accent,
                trackColor = colors.divider
            )
        }
    }
}

@Composable
private fun MiniPlayerPlayButton(
    positionState: StateFlow<PlaybackPositionState>,
    tint: Color,
    onClick: () -> Unit
) {
    val pos by positionState.collectAsStateWithLifecycle()
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(38.dp)
    ) {
        Icon(
            imageVector = if (pos.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (pos.playing) "暂停" else "播放",
            tint = tint,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
private fun MiniPlayerProgressBar(
    positionState: StateFlow<PlaybackPositionState>,
    accentColor: Color,
    trackColor: Color
) {
    val pos by positionState.collectAsStateWithLifecycle()
    val progress = if (pos.durationMs > 0L) {
        (pos.positionMs.toFloat() / pos.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .padding(bottom = 1.dp)
            .height(2.5.dp)
    ) {
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
        )
        if (progress > 0f) {
            drawRoundRect(
                color = accentColor,
                topLeft = Offset.Zero,
                size = Size(size.width * progress, size.height),
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
            )
        }
    }
}

fun formatDurationMs(ms: Long): String {
    val safeSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = safeSec / 3600L
    val m = (safeSec % 3600L) / 60L
    val s = safeSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatDurationSec(sec: Double): String {
    if (sec <= 0.0 || sec.isNaN() || sec.isInfinite()) return "00:00"
    return formatDurationMs((sec * 1000.0).toLong())
}

fun formatBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

fun formatPlayCount(count: Long): String {
    val safe = count.coerceAtLeast(0L)
    return when {
        safe >= 100_000_000L -> String.format(Locale.US, "%.1f亿", safe / 100_000_000.0)
        safe >= 10_000L -> String.format(Locale.US, "%.1f万", safe / 10_000.0)
        else -> safe.toString()
    }
}
