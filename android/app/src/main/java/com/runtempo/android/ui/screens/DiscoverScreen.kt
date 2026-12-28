package com.runtempo.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.runtempo.android.model.DiscoverPlaylist
import com.runtempo.android.model.LibrarySubTab
import com.runtempo.android.model.MainTab
import com.runtempo.android.model.RunTempoUiState
import com.runtempo.android.model.TrackItem
import com.runtempo.android.ui.components.AlbumArtwork
import com.runtempo.android.ui.components.ItemOuterTitle
import com.runtempo.android.ui.components.RoundedColumn
import com.runtempo.android.ui.components.SaltDivider
import com.runtempo.android.ui.components.SaltPillBadge
import com.runtempo.android.ui.components.SaltSectionChip
import com.runtempo.android.ui.components.formatPlayCount
import com.runtempo.android.ui.theme.SaltTheme
import com.runtempo.android.viewmodel.RunTempoViewModel
import java.util.Locale

private val DiscoverCategories = listOf("全部", "运动", "电子", "欧美", "华语", "摇滚", "ACG", "民谣")

@Composable
fun DiscoverScreen(
    uiState: RunTempoUiState,
    viewModel: RunTempoViewModel,
    contentBottomPadding: Dp = 156.dp
) {
    val colors = SaltTheme.colors
    var keyword by remember { mutableStateOf(uiState.searchKeyword) }

    LaunchedEffect(Unit) {
        if (uiState.discover.playlists.isEmpty() && !uiState.discoverLoading) {
            viewModel.loadNetEaseDiscover("全部")
        }
    }

    val showingSearch = uiState.searchLoading || uiState.searchResults.isNotEmpty() || uiState.searchKeyword.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "发现推荐",
                    color = colors.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "探索网易云跑步歌单与热歌节奏",
                    color = colors.textTertiary,
                    fontSize = 12.sp
                )
            }
            Surface(
                shape = CircleShape,
                color = colors.card,
                border = BorderStroke(0.8.dp, colors.border),
                modifier = Modifier
                    .size(38.dp)
                    .clickable(enabled = !uiState.discoverLoading) {
                        viewModel.loadNetEaseDiscover(uiState.discover.category.ifBlank { "全部" })
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (uiState.discoverLoading) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新推荐",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        // NetEase search bar + Hot chart button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(14.dp),
                color = colors.card,
                border = BorderStroke(0.8.dp, colors.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (keyword.isEmpty()) {
                            Text(
                                text = "搜索网易云歌曲、歌手或歌单",
                                color = colors.textTertiary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = keyword,
                            onValueChange = { keyword = it },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    if (keyword.isNotBlank()) {
                                        viewModel.searchNetEase(keyword.trim())
                                    }
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (keyword.isNotEmpty() || uiState.searchKeyword.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                keyword = ""
                                viewModel.searchNetEase("")
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除搜索",
                                tint = colors.textTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            Surface(
                modifier = Modifier
                    .height(42.dp)
                    .clickable {
                        keyword = "热歌榜"
                        viewModel.loadNetEaseHot()
                    },
                shape = RoundedCornerShape(14.dp),
                color = colors.accentSoft,
                border = BorderStroke(0.8.dp, colors.accent.copy(alpha = 0.3f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocalFireDepartment,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "热歌榜",
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Clickable search history chips
        if (uiState.searchHistory.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                uiState.searchHistory.take(10).forEach { term ->
                    SaltPillBadge(
                        text = term,
                        color = colors.textSecondary,
                        backgroundColor = colors.card,
                        onClick = {
                            keyword = term
                            viewModel.searchNetEase(term)
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = contentBottomPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Active Search Results
            if (showingSearch) {
                item(key = "search_header", contentType = "title") {
                    ItemOuterTitle(
                        text = if (uiState.searchKeyword.isNotBlank()) {
                            "搜索结果 · ${uiState.searchKeyword} (${uiState.searchResults.size})"
                        } else {
                            "正在搜索…"
                        },
                        trailing = {
                            Text(
                                text = "返回推荐",
                                color = colors.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    keyword = ""
                                    viewModel.searchNetEase("")
                                }
                            )
                        }
                    )
                }

                if (uiState.searchLoading) {
                    item(key = "search_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.4.dp)
                        }
                    }
                } else if (uiState.searchResults.isEmpty()) {
                    item(key = "search_empty") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            RoundedColumn {
                                Text(
                                    text = "未找到相关网易云歌曲，换个关键词试试吧",
                                    color = colors.textSecondary,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(20.dp)
                                )
                            }
                        }
                    }
                } else {
                    item(key = "search_results_group") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            RoundedColumn {
                                uiState.searchResults.forEachIndexed { index, track ->
                                    if (index > 0) SaltDivider()
                                    DiscoverSongRow(
                                        track = track,
                                        isCurrent = uiState.currentTrack?.path == track.path,
                                        onPlay = { viewModel.playTrack(track, uiState.searchResults) },
                                        onAddToPlaylist = { viewModel.addTrackToLocalPlaylist(track, null) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Mode banner
            item(key = "mode_banner", contentType = "banner") {
                val personalized = uiState.discover.isPersonalized || uiState.account.loggedIn
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clickable {
                            if (!uiState.account.loggedIn) viewModel.openQrLogin()
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = if (personalized) colors.accentSoft else colors.card,
                    border = BorderStroke(
                        0.8.dp,
                        if (personalized) colors.accent.copy(alpha = 0.35f) else colors.border
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (personalized) colors.accent.copy(alpha = 0.2f) else colors.surfaceVariant
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (personalized) Icons.Rounded.AutoAwesome else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                tint = if (personalized) colors.accent else colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (personalized) "每日个性化推荐已解锁" else "公开首页推荐 · 登录后解锁每日推荐",
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (personalized) {
                                    "已关联 ${uiState.account.nickname.ifBlank { "网易云账号" }}，歌单与日推实时更新"
                                } else {
                                    "点击此处扫码登录网易云音乐账号"
                                },
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                        if (!personalized) {
                            SaltPillBadge(text = "去登录", onClick = { viewModel.openQrLogin() })
                        }
                    }
                }
            }

            // Category chips
            item(key = "categories", contentType = "chips") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiscoverCategories.forEach { cat ->
                        SaltSectionChip(
                            label = cat,
                            selected = uiState.discover.category == cat || (uiState.discover.category.isBlank() && cat == "全部"),
                            onClick = { viewModel.loadNetEaseDiscover(cat) }
                        )
                    }
                }
            }

            // 01 Recommended Playlists
            item(key = "playlists_title", contentType = "title") {
                ItemOuterTitle(text = "01 推荐歌单")
            }

            item(key = "playlists_carousel", contentType = "carousel") {
                if (uiState.discoverLoading && uiState.discover.playlists.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.4.dp)
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = uiState.discover.playlists,
                            key = { it.id },
                            contentType = { "discover_playlist" }
                        ) { playlist ->
                            DiscoverPlaylistCard(
                                playlist = playlist,
                                onClick = {
                                    viewModel.loadNetEasePlaylist(playlist.id)
                                    viewModel.selectLibrarySubTab(LibrarySubTab.SONGS)
                                    viewModel.selectTab(MainTab.LIBRARY)
                                }
                            )
                        }
                    }
                }
            }

            // 02 Recommended Songs
            item(key = "songs_title", contentType = "title") {
                ItemOuterTitle(
                    text = "02 推荐单曲 (${uiState.discover.songs.size})"
                )
            }

            if (uiState.discover.songs.isEmpty() && !uiState.discoverLoading) {
                item(key = "discover_songs_empty") {
                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        RoundedColumn {
                            Text(
                                text = "暂无推荐单曲，可点击右上角刷新重试",
                                color = colors.textSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                }
            } else {
                item(key = "discover_songs_group") {
                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        RoundedColumn {
                            uiState.discover.songs.forEachIndexed { index, track ->
                                if (index > 0) SaltDivider()
                                DiscoverSongRow(
                                    track = track,
                                    isCurrent = uiState.currentTrack?.path == track.path,
                                    onPlay = { viewModel.playTrack(track, uiState.discover.songs) },
                                    onAddToPlaylist = { viewModel.addTrackToLocalPlaylist(track, null) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverPlaylistCard(
    playlist: DiscoverPlaylist,
    onClick: () -> Unit
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = Modifier
            .width(152.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = colors.card,
        border = BorderStroke(0.8.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) {
                AlbumArtwork(
                    model = playlist.coverUrl,
                    contentDescription = playlist.name,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp
                )
                if (playlist.playCount > 0L) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.56f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = formatPlayCount(playlist.playCount),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = playlist.name,
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                minLines = 2,
                maxLines = 2,
                lineHeight = 18.sp,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = playlist.copywriter.ifBlank {
                    playlist.creator.ifBlank { playlist.tag.ifBlank { " " } }
                },
                color = colors.textTertiary,
                fontSize = 10.sp,
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DiscoverSongRow(
    track: TrackItem,
    isCurrent: Boolean,
    onPlay: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    val colors = SaltTheme.colors
    val bpm = track.bpm ?: track.detectedBpm

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            model = track.coverUrl.ifBlank { null },
            contentDescription = track.title,
            modifier = Modifier.size(46.dp),
            cornerRadius = 11.dp
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isCurrent) colors.accent else colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(track.artist)
                    if (track.album.isNotBlank()) append(" · ${track.album}")
                },
                color = colors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!track.recommendReason.isNullOrBlank() || (bpm != null && bpm > 0.0)) {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (!track.recommendReason.isNullOrBlank()) {
                        Text(
                            text = track.recommendReason,
                            color = colors.warning,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.warning.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        )
                    }
                    if (bpm != null && bpm > 0.0) {
                        Text(
                            text = "${String.format(Locale.US, "%.0f", bpm)} BPM",
                            color = colors.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.accentSoft)
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        )
                    }
                }
            }
        }
        IconButton(
            onClick = onPlay,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "播放",
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }
        IconButton(
            onClick = onAddToPlaylist,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "添加到本地歌单",
                tint = colors.accent,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
