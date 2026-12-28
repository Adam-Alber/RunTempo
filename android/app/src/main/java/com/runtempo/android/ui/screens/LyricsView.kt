package com.runtempo.android.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.runtempo.android.model.LyricLine
import com.runtempo.android.model.LyricsPayload
import com.runtempo.android.model.PlaybackPositionState
import com.runtempo.android.ui.theme.SaltTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Salt Player 风格全屏歌词视图。
 * 内部自行收集 positionState，避免 250ms 播放进度 tick 触发外层 PlayerSheet 整页重组。
 */
@Composable
fun LyricsView(
    lyrics: LyricsPayload,
    positionState: StateFlow<PlaybackPositionState>,
    fontSizeSp: Int,
    alignCenter: Boolean,
    showTranslation: Boolean,
    showRomaji: Boolean,
    accentColor: Color,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    val lines = lyrics.lines

    if (lines.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Subtitles,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(40.dp)
                )
                Text(
                    text = "暂无歌词",
                    color = colors.textSecondary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "纯音乐或暂未匹配到歌词文本",
                    color = colors.textTertiary,
                    fontSize = 12.sp
                )
            }
        }
        return
    }

    val position by positionState.collectAsStateWithLifecycle()
    val posMs = position.positionMs
    val activeIndex = remember(lines, posMs) { findActiveLyricIndex(lines, posMs) }

    val listState = rememberLazyListState()
    var userDragging by remember { mutableStateOf(false) }
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    var scrollResumeTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            lastUserScrollMs = System.currentTimeMillis()
            userDragging = true
        } else if (userDragging) {
            scrollResumeTick++
        }
    }

    LaunchedEffect(scrollResumeTick) {
        if (userDragging && !listState.isScrollInProgress) {
            delay(3000L)
            if (System.currentTimeMillis() - lastUserScrollMs >= 2950L) {
                userDragging = false
            }
        }
    }

    LaunchedEffect(activeIndex, userDragging, lines.size) {
        if (userDragging || activeIndex < 0 || activeIndex >= lines.size) return@LaunchedEffect
        val viewportHeight = listState.layoutInfo.viewportSize.height
        val targetOffset = if (viewportHeight > 0) -(viewportHeight * 0.34f).toInt() else -180
        listState.animateScrollToItem(
            index = activeIndex,
            scrollOffset = targetOffset
        )
    }

    val textAlign = if (alignCenter) TextAlign.Center else TextAlign.Start
    val horizontalAlign = if (alignCenter) Alignment.CenterHorizontally else Alignment.Start
    val transformOrigin = remember(alignCenter) {
        if (alignCenter) TransformOrigin(0.5f, 0.5f) else TransformOrigin(0f, 0.5f)
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        lastUserScrollMs = System.currentTimeMillis()
                        userDragging = true
                    },
                    onDrag = { _, _ ->
                        lastUserScrollMs = System.currentTimeMillis()
                    }
                )
            },
        contentPadding = PaddingValues(top = 120.dp, bottom = 180.dp, start = 20.dp, end = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        itemsIndexed(
            items = lines,
            key = { index, line -> "${index}_${line.timeMs}" }
        ) { index, line ->
            val isActive = index == activeIndex
            val distance = if (activeIndex >= 0) kotlin.math.abs(index - activeIndex) else index
            LyricLineItem(
                line = line,
                isActive = isActive,
                distance = distance,
                positionMs = if (isActive) posMs else 0L,
                fontSizeSp = fontSizeSp,
                textAlign = textAlign,
                horizontalAlign = horizontalAlign,
                transformOrigin = transformOrigin,
                showTranslation = showTranslation,
                showRomaji = showRomaji,
                activeColor = colors.textPrimary,
                inactiveColor = colors.textSecondary,
                accentColor = accentColor,
                onClick = {
                    userDragging = false
                    onSeek(line.timeMs)
                }
            )
        }
    }
}

@Composable
private fun LyricLineItem(
    line: LyricLine,
    isActive: Boolean,
    distance: Int,
    positionMs: Long,
    fontSizeSp: Int,
    textAlign: TextAlign,
    horizontalAlign: Alignment.Horizontal,
    transformOrigin: TransformOrigin,
    showTranslation: Boolean,
    showRomaji: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    accentColor: Color,
    onClick: () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.045f else 0.96f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "lyricScale"
    )
    val targetAlpha = when {
        isActive -> 1f
        distance == 1 -> 0.58f
        distance == 2 -> 0.42f
        else -> 0.28f
    }
    val alpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 240),
        label = "lyricAlpha"
    )
    val mainColor by animateColorAsState(
        targetValue = if (isActive) activeColor else inactiveColor,
        animationSpec = tween(durationMillis = 220),
        label = "lyricColor"
    )

    val hasWords = line.words.isNotEmpty()
    val wordAnnotated: AnnotatedString? = if (isActive && hasWords) {
        remember(line.words, positionMs, activeColor, accentColor, inactiveColor) {
            buildWordProgressAnnotatedString(
                line = line,
                positionMs = positionMs,
                sungColor = activeColor,
                activeWordColor = lerp(accentColor, activeColor, 0.35f),
                upcomingColor = inactiveColor.copy(alpha = 0.48f)
            )
        }
    } else {
        null
    }

    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                this.transformOrigin = transformOrigin
            },
        horizontalAlignment = horizontalAlign
    ) {
        if (showRomaji && line.romaji.isNotBlank()) {
            Text(
                text = line.romaji,
                color = if (isActive) accentColor.copy(alpha = 0.9f) else inactiveColor.copy(alpha = 0.72f),
                fontSize = (fontSizeSp * 0.58f).coerceAtLeast(11f).sp,
                lineHeight = (fontSizeSp * 0.78f).coerceAtLeast(15f).sp,
                fontWeight = FontWeight.Medium,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(2.dp))
        }

        val displayLineHeight = (fontSizeSp * 1.38f).sp
        if (wordAnnotated != null) {
            Text(
                text = wordAnnotated,
                fontSize = fontSizeSp.sp,
                lineHeight = displayLineHeight,
                fontWeight = FontWeight.Bold,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Text(
                text = line.text.ifBlank { "···" },
                color = mainColor,
                fontSize = fontSizeSp.sp,
                lineHeight = displayLineHeight,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (showTranslation && line.translation.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = line.translation,
                color = if (isActive) activeColor.copy(alpha = 0.78f) else inactiveColor.copy(alpha = 0.72f),
                fontSize = (fontSizeSp * 0.7f).coerceAtLeast(12f).sp,
                lineHeight = (fontSizeSp * 0.96f).coerceAtLeast(17f).sp,
                fontWeight = FontWeight.Normal,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun findActiveLyricIndex(lines: List<LyricLine>, posMs: Long): Int {
    if (lines.isEmpty()) return -1
    var lo = 0
    var hi = lines.lastIndex
    var ans = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].timeMs <= posMs) {
            ans = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return ans
}

private fun buildWordProgressAnnotatedString(
    line: LyricLine,
    positionMs: Long,
    sungColor: Color,
    activeWordColor: Color,
    upcomingColor: Color
): AnnotatedString = buildAnnotatedString {
    for (word in line.words) {
        val start = word.startMs
        val end = start + word.durationMs.coerceAtLeast(1L)
        val color = when {
            positionMs >= end -> sungColor
            positionMs <= start -> upcomingColor
            else -> {
                val fraction = ((positionMs - start).toFloat() / (end - start).toFloat())
                    .coerceIn(0f, 1f)
                // 对单个正在唱的词按时间插值过渡，呈现逐字扫光高亮效果
                lerp(activeWordColor, sungColor, fraction)
            }
        }
        val textStart = length
        append(word.text)
        val textEnd = length
        if (textEnd > textStart) {
            addStyle(
                style = SpanStyle(color = color),
                start = textStart,
                end = textEnd
            )
        }
    }
}
