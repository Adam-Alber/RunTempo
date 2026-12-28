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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.runtempo.android.model.AlbumGroup
import com.runtempo.android.model.ArtistGroup
import com.runtempo.android.model.FolderGroup
import com.runtempo.android.model.LibrarySubTab
import com.runtempo.android.model.MainTab
import com.runtempo.android.model.NetEasePlaylistItem
import com.runtempo.android.model.PlaylistItem
import com.runtempo.android.model.RunTempoUiState
import com.runtempo.android.model.TrackItem
import com.runtempo.android.model.TrackSortMode
import com.runtempo.android.ui.components.AlbumArtwork
import com.runtempo.android.ui.components.ItemOuterTitle
import com.runtempo.android.ui.components.RoundedColumn
import com.runtempo.android.ui.components.SaltDivider
import com.runtempo.android.ui.components.SaltPillBadge
import com.runtempo.android.ui.components.SaltSectionChip
import com.runtempo.android.ui.components.formatDurationSec
import com.runtempo.android.ui.theme.SaltTheme
import com.runtempo.android.viewmodel.RunTempoViewModel
import java.util.Locale
import kotlin.math.abs

@Composable
fun LibraryScreen(
    uiState: RunTempoUiState,
    viewModel: RunTempoViewModel,
    contentBottomPadding: Dp = 156.dp
) {
    val colors = SaltTheme.colors

    // In-place drill-down selections for Albums, Artists, Folders
    var selectedAlbumKey by remember { mutableStateOf<Pair<String, String>?>(null) }
    var selectedArtistName by remember { mutableStateOf<String?>(null) }
    var selectedFolderPath by remember { mutableStateOf<String?>(null) }
    var favoritesSegment by remember { mutableStateOf(0) } // 0 = favorites, 1 = recent

    // Dialog states
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var renamingPlaylist by remember { mutableStateOf<PlaylistItem?>(null) }
    var deletingPlaylist by remember { mutableStateOf<PlaylistItem?>(null) }
    var addToPlaylistTrack by remember { mutableStateOf<TrackItem?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }

    val favoritePathSet = remember(uiState.favoriteTracks) {
        uiState.favoriteTracks.map { it.path }.toHashSet()
    }

    val filteredSongs = remember(
        uiState.activeTracks,
        uiState.scannedTracks,
        uiState.searchQuery,
        uiState.trackSortMode,
        uiState.activePlaylistType
    ) {
        val base = if (uiState.activeTracks.isNotEmpty()) uiState.activeTracks else uiState.scannedTracks
        filterAndSortTracks(base, uiState.searchQuery, uiState.trackSortMode)
    }

    val filteredFavorites = remember(uiState.favoriteTracks, uiState.searchQuery, uiState.trackSortMode) {
        filterAndSortTracks(uiState.favoriteTracks, uiState.searchQuery, uiState.trackSortMode)
    }

    val filteredRecent = remember(uiState.recentTracks, uiState.searchQuery) {
        filterAndSortTracks(uiState.recentTracks, uiState.searchQuery, TrackSortMode.DEFAULT)
    }

    val filteredAlbums = remember(uiState.albumGroups, uiState.searchQuery) {
        val q = uiState.searchQuery.trim()
        if (q.isEmpty()) uiState.albumGroups
        else uiState.albumGroups.filter {
            it.name.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true)
        }
    }

    val filteredArtists = remember(uiState.artistGroups, uiState.searchQuery) {
        val q = uiState.searchQuery.trim()
        if (q.isEmpty()) uiState.artistGroups
        else uiState.artistGroups.filter { it.name.contains(q, ignoreCase = true) }
    }

    val filteredFolders = remember(uiState.folderGroups, uiState.searchQuery) {
        val q = uiState.searchQuery.trim()
        if (q.isEmpty()) uiState.folderGroups
        else uiState.folderGroups.filter {
            it.displayName.contains(q, ignoreCase = true) || it.path.contains(q, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "曲库",
                    color = colors.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "${uiState.activePlaylistName} · 目标 ${uiState.targetBpm} BPM",
                    color = colors.textTertiary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                Surface(
                    shape = CircleShape,
                    color = if (uiState.account.loggedIn) colors.card else colors.accentSoft,
                    border = BorderStroke(0.8.dp, if (uiState.account.loggedIn) colors.border else colors.accent.copy(alpha = 0.35f)),
                    modifier = Modifier.clickable {
                        if (uiState.account.loggedIn) {
                            showAccountMenu = true
                        } else {
                            viewModel.openQrLogin()
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (uiState.account.loggedIn && uiState.account.avatarUrl.isNotBlank()) {
                            AlbumArtwork(
                                model = uiState.account.avatarUrl,
                                contentDescription = uiState.account.nickname,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape),
                                cornerRadius = 10.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = if (uiState.account.loggedIn) colors.textPrimary else colors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (uiState.account.loggedIn) {
                                uiState.account.nickname.ifBlank { "网易云已登录" }
                            } else {
                                "登录网易云"
                            },
                            color = if (uiState.account.loggedIn) colors.textPrimary else colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                DropdownMenu(
                    expanded = showAccountMenu,
                    onDismissRequest = { showAccountMenu = false },
                    modifier = Modifier.background(colors.cardElevated)
                ) {
                    DropdownMenuItem(
                        text = { Text("前往设置与音质", color = colors.textPrimary) },
                        onClick = {
                            showAccountMenu = false
                            viewModel.selectTab(MainTab.SETTINGS)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("刷新网易云歌单", color = colors.textPrimary) },
                        onClick = {
                            showAccountMenu = false
                            viewModel.refreshNetEasePlaylists()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("退出登录", color = colors.error) },
                        onClick = {
                            showAccountMenu = false
                            viewModel.logoutNetEase()
                        }
                    )
                }
            }
        }

        // Sub-tab horizontal scrollable chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibrarySubTab.entries.forEach { tab ->
                SaltSectionChip(
                    label = tab.label,
                    selected = uiState.librarySubTab == tab,
                    onClick = {
                        selectedAlbumKey = null
                        selectedArtistName = null
                        selectedFolderPath = null
                        viewModel.selectLibrarySubTab(tab)
                    }
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Quick action row: Scan local music, + New Playlist, Sort dropdown
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuickActionPill(
                icon = Icons.Rounded.LibraryMusic,
                label = "扫描本机",
                onClick = { viewModel.scanLocalMusic() },
                modifier = Modifier.weight(1f)
            )
            QuickActionPill(
                icon = Icons.Rounded.Add,
                label = "新建歌单",
                onClick = { showCreatePlaylistDialog = true },
                modifier = Modifier.weight(1f)
            )
            Box {
                QuickActionPill(
                    icon = Icons.Rounded.Sort,
                    label = uiState.trackSortMode.label,
                    onClick = { showSortMenu = true }
                )
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false },
                    modifier = Modifier.background(colors.cardElevated)
                ) {
                    TrackSortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = mode.label,
                                    color = if (mode == uiState.trackSortMode) colors.accent else colors.textPrimary,
                                    fontWeight = if (mode == uiState.trackSortMode) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            trailingIcon = if (mode == uiState.trackSortMode) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                showSortMenu = false
                                viewModel.setTrackSortMode(mode)
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Instant search bar
        LibrarySearchBar(
            query = uiState.searchQuery,
            onQueryChange = viewModel::setSearchQuery,
            placeholder = when (uiState.librarySubTab) {
                LibrarySubTab.ALBUMS -> "筛选专辑或艺术家…"
                LibrarySubTab.ARTISTS -> "筛选艺术家…"
                LibrarySubTab.FOLDERS -> "筛选文件夹路径…"
                else -> "筛选曲名、歌手或专辑…"
            },
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(Modifier.height(8.dp))

        // Content area by sub-tab
        when (uiState.librarySubTab) {
            LibrarySubTab.PLAYLISTS -> {
                PlaylistsSubTabContent(
                    uiState = uiState,
                    contentBottomPadding = contentBottomPadding,
                    onSelectLocal = { id ->
                        viewModel.selectLocalPlaylist(id)
                        viewModel.selectLibrarySubTab(LibrarySubTab.SONGS)
                    },
                    onRenameLocal = { renamingPlaylist = it },
                    onDeleteLocal = { deletingPlaylist = it },
                    onSelectNetEase = { pl ->
                        viewModel.loadNetEasePlaylist(pl.id)
                        viewModel.selectLibrarySubTab(LibrarySubTab.SONGS)
                    },
                    onSaveNetEaseToLocal = { pl ->
                        viewModel.saveNetEasePlaylistToLocal(pl.id, pl.name)
                    },
                    onRefreshNetEase = { viewModel.refreshNetEasePlaylists() },
                    onOpenLogin = { viewModel.openQrLogin() }
                )
            }
            LibrarySubTab.SONGS -> {
                SongsListContent(
                    tracks = filteredSongs,
                    currentTrackPath = uiState.currentTrack?.path,
                    favoritePaths = favoritePathSet,
                    targetBpm = uiState.targetBpm,
                    maxStretchPct = uiState.maxStretch,
                    smartOctave = uiState.smartOctave,
                    headerTitle = uiState.activePlaylistName,
                    headerSubtitle = "${filteredSongs.size} 首歌曲",
                    emptyMessage = if (uiState.searchQuery.isNotBlank()) "没有匹配的歌曲" else "当前列表为空，可扫描本机音乐或选择歌单",
                    contentBottomPadding = contentBottomPadding,
                    onPlayTrack = { track -> viewModel.playTrack(track, filteredSongs) },
                    onPlayNext = viewModel::playNextInQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = { addToPlaylistTrack = it },
                    onEditTrack = { viewModel.setEditingTrack(it) },
                    onDeleteLocal = { track -> track.id?.let { viewModel.deleteLocalTracks(listOf(it)) } }
                )
            }
            LibrarySubTab.ALBUMS -> {
                val activeAlbum = selectedAlbumKey?.let { (name, artist) ->
                    uiState.albumGroups.firstOrNull { it.name == name && it.artist == artist }
                }
                if (activeAlbum != null) {
                    val albumTracks = remember(activeAlbum.tracks, uiState.searchQuery, uiState.trackSortMode) {
                        filterAndSortTracks(activeAlbum.tracks, uiState.searchQuery, uiState.trackSortMode)
                    }
                    SongsListContent(
                        tracks = albumTracks,
                        currentTrackPath = uiState.currentTrack?.path,
                        favoritePaths = favoritePathSet,
                        targetBpm = uiState.targetBpm,
                        maxStretchPct = uiState.maxStretch,
                        smartOctave = uiState.smartOctave,
                        headerTitle = activeAlbum.name,
                        headerSubtitle = "${activeAlbum.artist} · ${albumTracks.size} 首",
                        emptyMessage = "该专辑下暂无匹配歌曲",
                        contentBottomPadding = contentBottomPadding,
                        onBack = { selectedAlbumKey = null },
                        onPlayTrack = { track -> viewModel.playTrack(track, albumTracks) },
                        onPlayNext = viewModel::playNextInQueue,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        onEditTrack = { viewModel.setEditingTrack(it) },
                        onDeleteLocal = { track -> track.id?.let { viewModel.deleteLocalTracks(listOf(it)) } }
                    )
                } else {
                    AlbumsGridContent(
                        albums = filteredAlbums,
                        contentBottomPadding = contentBottomPadding,
                        onSelectAlbum = { selectedAlbumKey = it.name to it.artist }
                    )
                }
            }
            LibrarySubTab.ARTISTS -> {
                val activeArtist = selectedArtistName?.let { name ->
                    uiState.artistGroups.firstOrNull { it.name == name }
                }
                if (activeArtist != null) {
                    val artistTracks = remember(activeArtist.tracks, uiState.searchQuery, uiState.trackSortMode) {
                        filterAndSortTracks(activeArtist.tracks, uiState.searchQuery, uiState.trackSortMode)
                    }
                    SongsListContent(
                        tracks = artistTracks,
                        currentTrackPath = uiState.currentTrack?.path,
                        favoritePaths = favoritePathSet,
                        targetBpm = uiState.targetBpm,
                        maxStretchPct = uiState.maxStretch,
                        smartOctave = uiState.smartOctave,
                        headerTitle = activeArtist.name,
                        headerSubtitle = "${artistTracks.size} 首歌曲",
                        emptyMessage = "该艺术家下暂无匹配歌曲",
                        contentBottomPadding = contentBottomPadding,
                        onBack = { selectedArtistName = null },
                        onPlayTrack = { track -> viewModel.playTrack(track, artistTracks) },
                        onPlayNext = viewModel::playNextInQueue,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        onEditTrack = { viewModel.setEditingTrack(it) },
                        onDeleteLocal = { track -> track.id?.let { viewModel.deleteLocalTracks(listOf(it)) } }
                    )
                } else {
                    ArtistsListContent(
                        artists = filteredArtists,
                        contentBottomPadding = contentBottomPadding,
                        onSelectArtist = { selectedArtistName = it.name }
                    )
                }
            }
            LibrarySubTab.FOLDERS -> {
                val activeFolder = selectedFolderPath?.let { path ->
                    uiState.folderGroups.firstOrNull { it.path == path }
                }
                if (activeFolder != null) {
                    val folderTracks = remember(activeFolder.tracks, uiState.searchQuery, uiState.trackSortMode) {
                        filterAndSortTracks(activeFolder.tracks, uiState.searchQuery, uiState.trackSortMode)
                    }
                    SongsListContent(
                        tracks = folderTracks,
                        currentTrackPath = uiState.currentTrack?.path,
                        favoritePaths = favoritePathSet,
                        targetBpm = uiState.targetBpm,
                        maxStretchPct = uiState.maxStretch,
                        smartOctave = uiState.smartOctave,
                        headerTitle = activeFolder.displayName,
                        headerSubtitle = activeFolder.path,
                        emptyMessage = "该文件夹下暂无匹配歌曲",
                        contentBottomPadding = contentBottomPadding,
                        onBack = { selectedFolderPath = null },
                        onPlayTrack = { track -> viewModel.playTrack(track, folderTracks) },
                        onPlayNext = viewModel::playNextInQueue,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        onEditTrack = { viewModel.setEditingTrack(it) },
                        onDeleteLocal = { track -> track.id?.let { viewModel.deleteLocalTracks(listOf(it)) } }
                    )
                } else {
                    FoldersListContent(
                        folders = filteredFolders,
                        blacklistedFolders = uiState.blacklistedFolders,
                        contentBottomPadding = contentBottomPadding,
                        onSelectFolder = { selectedFolderPath = it.path },
                        onToggleBlacklist = { viewModel.toggleFolderBlacklist(it.path) }
                    )
                }
            }
            LibrarySubTab.FAVORITES -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Segmented switch between Favorites and Recent
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.card)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SegmentButton(
                            label = "我喜欢的音乐 (${uiState.favoriteTracks.size})",
                            selected = favoritesSegment == 0,
                            onClick = { favoritesSegment = 0 },
                            modifier = Modifier.weight(1f)
                        )
                        SegmentButton(
                            label = "最近播放 (${uiState.recentTracks.size})",
                            selected = favoritesSegment == 1,
                            onClick = { favoritesSegment = 1 },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val list = if (favoritesSegment == 0) filteredFavorites else filteredRecent
                    SongsListContent(
                        tracks = list,
                        currentTrackPath = uiState.currentTrack?.path,
                        favoritePaths = favoritePathSet,
                        targetBpm = uiState.targetBpm,
                        maxStretchPct = uiState.maxStretch,
                        smartOctave = uiState.smartOctave,
                        headerTitle = null,
                        headerSubtitle = null,
                        emptyMessage = if (favoritesSegment == 0) "点击歌曲右侧红心即可收藏" else "暂无最近播放记录",
                        contentBottomPadding = contentBottomPadding,
                        onPlayTrack = { track -> viewModel.playTrack(track, list) },
                        onPlayNext = viewModel::playNextInQueue,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = { addToPlaylistTrack = it },
                        onEditTrack = { viewModel.setEditingTrack(it) },
                        onDeleteLocal = { track -> track.id?.let { viewModel.deleteLocalTracks(listOf(it)) } }
                    )
                }
            }
        }
    }

    // Create playlist dialog
    if (showCreatePlaylistDialog) {
        PlaylistNameDialog(
            title = "新建本地歌单",
            initialName = "",
            confirmText = "创建",
            onDismiss = { showCreatePlaylistDialog = false },
            onConfirm = { name ->
                viewModel.createPlaylist(name)
                showCreatePlaylistDialog = false
            }
        )
    }

    // Rename playlist dialog
    renamingPlaylist?.let { playlist ->
        PlaylistNameDialog(
            title = "重命名歌单",
            initialName = playlist.name,
            confirmText = "保存",
            onDismiss = { renamingPlaylist = null },
            onConfirm = { name ->
                viewModel.renamePlaylist(playlist.id, name)
                renamingPlaylist = null
            }
        )
    }

    // Delete playlist confirm dialog
    deletingPlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deletingPlaylist = null },
            containerColor = colors.cardElevated,
            title = { Text("删除歌单", color = colors.textPrimary, fontWeight = FontWeight.SemiBold) },
            text = { Text("确定要删除本地歌单「${playlist.name}」吗？本机音频文件不会被删除。", color = colors.textSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deletePlaylist(playlist.id)
                        deletingPlaylist = null
                    }
                ) {
                    Text("删除", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPlaylist = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            }
        )
    }

    // Add track to local playlist picker dialog
    addToPlaylistTrack?.let { track ->
        AlertDialog(
            onDismissRequest = { addToPlaylistTrack = null },
            containerColor = colors.cardElevated,
            title = {
                Text(
                    text = "添加到歌单",
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column {
                    Text(
                        text = track.title,
                        color = colors.textTertiary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))
                    if (uiState.localPlaylists.isEmpty()) {
                        Text("暂无本地歌单，将添加到默认歌单。", color = colors.textSecondary, fontSize = 13.sp)
                    } else {
                        uiState.localPlaylists.forEach { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        viewModel.addTrackToLocalPlaylist(track, pl.id)
                                        addToPlaylistTrack = null
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QueueMusic,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = pl.name,
                                    color = colors.textPrimary,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${pl.songCount} 首",
                                    color = colors.textTertiary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.addTrackToLocalPlaylist(track, null)
                        addToPlaylistTrack = null
                    }
                ) {
                    Text("默认歌单", color = colors.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { addToPlaylistTrack = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun PlaylistsSubTabContent(
    uiState: RunTempoUiState,
    contentBottomPadding: Dp,
    onSelectLocal: (String) -> Unit,
    onRenameLocal: (PlaylistItem) -> Unit,
    onDeleteLocal: (PlaylistItem) -> Unit,
    onSelectNetEase: (NetEasePlaylistItem) -> Unit,
    onSaveNetEaseToLocal: (NetEasePlaylistItem) -> Unit,
    onRefreshNetEase: () -> Unit,
    onOpenLogin: () -> Unit
) {
    val colors = SaltTheme.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = contentBottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "local_title", contentType = "title") {
            ItemOuterTitle(
                text = "01 本地歌单 (${uiState.localPlaylists.size})"
            )
        }

        if (uiState.localPlaylists.isEmpty()) {
            item(key = "local_empty", contentType = "empty") {
                EmptyStateCard(
                    title = "暂无本地歌单",
                    subtitle = "点击上方「新建歌单」或「扫描本机」开始整理跑步曲库"
                )
            }
        } else {
            item(key = "local_group", contentType = "group") {
                RoundedColumn {
                    uiState.localPlaylists.forEachIndexed { index, playlist ->
                        if (index > 0) SaltDivider()
                        LocalPlaylistRow(
                            playlist = playlist,
                            isActive = uiState.activePlaylistType == "local" && uiState.activePlaylistId == playlist.id.toString(),
                            onClick = { onSelectLocal(playlist.id.toString()) },
                            onRename = { onRenameLocal(playlist) },
                            onDelete = { onDeleteLocal(playlist) }
                        )
                    }
                }
            }
        }

        item(key = "cloud_title", contentType = "title") {
            ItemOuterTitle(
                text = "02 网易云歌单 (${uiState.neteasePlaylists.size})",
                modifier = Modifier.padding(top = 8.dp),
                trailing = {
                    if (uiState.account.loggedIn) {
                        IconButton(
                            onClick = onRefreshNetEase,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新歌单",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            )
        }

        if (!uiState.account.loggedIn) {
            item(key = "cloud_login_prompt", contentType = "prompt") {
                RoundedColumn {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenLogin)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudQueue,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "连接网易云音乐账号",
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "扫码或导入 Cookie，同步我喜欢的歌单",
                                color = colors.textTertiary,
                                fontSize = 12.sp
                            )
                        }
                        SaltPillBadge(text = "登录", onClick = onOpenLogin)
                    }
                }
            }
        } else if (uiState.neteasePlaylists.isEmpty()) {
            item(key = "cloud_empty", contentType = "empty") {
                EmptyStateCard(
                    title = "未找到云端歌单",
                    subtitle = "点击右上角刷新按钮重新同步"
                )
            }
        } else {
            item(key = "cloud_group", contentType = "group") {
                RoundedColumn {
                    uiState.neteasePlaylists.forEachIndexed { index, pl ->
                        if (index > 0) SaltDivider()
                        NetEasePlaylistRow(
                            playlist = pl,
                            isActive = uiState.activePlaylistType == "netease" && uiState.activePlaylistId == pl.id,
                            onClick = { onSelectNetEase(pl) },
                            onSaveLocal = { onSaveNetEaseToLocal(pl) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalPlaylistRow(
    playlist: PlaylistItem,
    isActive: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SaltTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (isActive) colors.accentSoft else colors.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.QueueMusic,
                contentDescription = null,
                tint = if (isActive) colors.accent else colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                color = if (isActive) colors.accent else colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${playlist.songCount} 首歌曲",
                color = colors.textTertiary,
                fontSize = 12.sp
            )
        }
        if (isActive) {
            SaltPillBadge(text = "当前")
            Spacer(Modifier.width(4.dp))
        }
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "歌单选项",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(colors.cardElevated)
            ) {
                DropdownMenuItem(
                    text = { Text("重命名", color = colors.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = colors.textSecondary) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    }
                )
                DropdownMenuItem(
                    text = { Text("删除歌单", color = colors.error) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = colors.error) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@Composable
private fun NetEasePlaylistRow(
    playlist: NetEasePlaylistItem,
    isActive: Boolean,
    onClick: () -> Unit,
    onSaveLocal: () -> Unit
) {
    val colors = SaltTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            model = playlist.coverUrl,
            contentDescription = playlist.name,
            modifier = Modifier.size(46.dp),
            cornerRadius = 11.dp
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                color = if (isActive) colors.accent else colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append("${playlist.trackCount} 首")
                    if (playlist.creator.isNotBlank()) {
                        append(" · ${playlist.creator}")
                    }
                },
                color = colors.textTertiary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onSaveLocal,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = "保存到本地",
                tint = colors.accent,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun SongsListContent(
    tracks: List<TrackItem>,
    currentTrackPath: String?,
    favoritePaths: Set<String>,
    targetBpm: Int,
    maxStretchPct: Int,
    smartOctave: Boolean,
    headerTitle: String?,
    headerSubtitle: String?,
    emptyMessage: String,
    contentBottomPadding: Dp,
    onBack: (() -> Unit)? = null,
    onPlayTrack: (TrackItem) -> Unit,
    onPlayNext: (TrackItem) -> Unit,
    onToggleFavorite: (TrackItem) -> Unit,
    onAddToPlaylist: (TrackItem) -> Unit,
    onEditTrack: (TrackItem) -> Unit,
    onDeleteLocal: (TrackItem) -> Unit
) {
    val colors = SaltTheme.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = contentBottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (headerTitle != null || onBack != null) {
            item(key = "songs_header", contentType = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowBackIosNew,
                                contentDescription = "返回",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        if (headerTitle != null) {
                            Text(
                                text = headerTitle,
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!headerSubtitle.isNullOrBlank()) {
                            Text(
                                text = headerSubtitle,
                                color = colors.textTertiary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (tracks.isEmpty()) {
            item(key = "songs_empty", contentType = "empty") {
                EmptyStateCard(
                    title = emptyMessage,
                    subtitle = "可尝试清空搜索词或切换其他分类"
                )
            }
        } else {
            items(
                items = tracks,
                key = { it.path },
                contentType = { "track" }
            ) { track ->
                val isPlaying = currentTrackPath == track.path
                val isFav = track.isFavorite || favoritePaths.contains(track.path)
                TrackListRow(
                    track = track,
                    isCurrent = isPlaying,
                    isFavorite = isFav,
                    targetBpm = targetBpm,
                    maxStretchPct = maxStretchPct,
                    smartOctave = smartOctave,
                    onClick = { onPlayTrack(track) },
                    onPlayNext = { onPlayNext(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                    onEdit = { onEditTrack(track) },
                    onDeleteLocal = { onDeleteLocal(track) }
                )
            }
        }
    }
}

@Composable
private fun TrackListRow(
    track: TrackItem,
    isCurrent: Boolean,
    isFavorite: Boolean,
    targetBpm: Int,
    maxStretchPct: Int,
    smartOctave: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onEdit: () -> Unit,
    onDeleteLocal: () -> Unit
) {
    val colors = SaltTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val effectiveBpm = track.bpm ?: track.detectedBpm
    val stretchInfo = remember(effectiveBpm, targetBpm, maxStretchPct, smartOctave) {
        computeStretchPreview(effectiveBpm, targetBpm, maxStretchPct, smartOctave)
    }

    val formatText = remember(track.format, track.path, track.sourceId) {
        when {
            track.format.isNotBlank() -> track.format.uppercase(Locale.US)
            track.sourceId == "netease" -> "CLOUD"
            else -> track.path.substringAfterLast('.', "").uppercase(Locale.US)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (isCurrent) colors.accentSoft.copy(alpha = if (colors.isDark) 0.55f else 0.7f) else colors.card,
        border = BorderStroke(
            0.8.dp,
            if (isCurrent) colors.accent.copy(alpha = 0.45f) else colors.border
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(
                model = track.coverUrl.ifBlank { null },
                contentDescription = track.title,
                modifier = Modifier.size(46.dp),
                cornerRadius = 11.dp
            )
            Spacer(Modifier.width(11.dp))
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (formatText.isNotBlank()) {
                        Text(
                            text = formatText,
                            color = colors.textTertiary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceVariant)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = buildString {
                            append(track.artist)
                            if (track.duration > 0.0) {
                                append(" · ${formatDurationSec(track.duration)}")
                            }
                        },
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                if (effectiveBpm != null && effectiveBpm > 0.0) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${String.format(Locale.US, "%.0f", effectiveBpm)} BPM",
                            color = colors.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.accentSoft)
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        )
                        if (stretchInfo != null) {
                            val badgeColor = if (stretchInfo.second) colors.warning else colors.success
                            Text(
                                text = String.format(Locale.US, "%.2f×", stretchInfo.first),
                                color = badgeColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(badgeColor.copy(alpha = 0.14f))
                                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (isFavorite) "取消收藏" else "收藏",
                    tint = if (isFavorite) Color(0xFFF43F5E) else colors.textTertiary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(colors.cardElevated)
                ) {
                    DropdownMenuItem(
                        text = { Text("下一首播放", color = colors.textPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.QueuePlayNext, null, tint = colors.textSecondary) },
                        onClick = {
                            menuExpanded = false
                            onPlayNext()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("添加到歌单", color = colors.textPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null, tint = colors.textSecondary) },
                        onClick = {
                            menuExpanded = false
                            onAddToPlaylist()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("编辑信息 / BPM", color = colors.textPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = colors.textSecondary) },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isFavorite) "取消收藏" else "收藏歌曲", color = colors.textPrimary) },
                        leadingIcon = {
                            Icon(
                                if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                null,
                                tint = if (isFavorite) Color(0xFFF43F5E) else colors.textSecondary
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleFavorite()
                        }
                    )
                    if (track.sourceId != "netease" && track.id != null) {
                        DropdownMenuItem(
                            text = { Text("从歌单移除", color = colors.error) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = colors.error) },
                            onClick = {
                                menuExpanded = false
                                onDeleteLocal()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumsGridContent(
    albums: List<AlbumGroup>,
    contentBottomPadding: Dp,
    onSelectAlbum: (AlbumGroup) -> Unit
) {
    val colors = SaltTheme.colors
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = contentBottomPadding
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (albums.isEmpty()) {
            item(span = { GridItemSpan(2) }, key = "albums_empty") {
                EmptyStateCard(
                    title = "暂无专辑分组",
                    subtitle = "扫描本机音乐或加载歌单后将自动按专辑归类"
                )
            }
        } else {
            items(
                items = albums,
                key = { "${it.name}|${it.artist}" },
                contentType = { "album" }
            ) { album ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectAlbum(album) },
                    shape = RoundedCornerShape(18.dp),
                    color = colors.card,
                    border = BorderStroke(0.8.dp, colors.border)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        AlbumArtwork(
                            model = album.coverUrl.ifBlank { null },
                            contentDescription = album.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f),
                            cornerRadius = 12.dp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = album.name.ifBlank { "未知专辑" },
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${album.artist} · ${album.tracks.size} 首",
                            color = colors.textTertiary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistsListContent(
    artists: List<ArtistGroup>,
    contentBottomPadding: Dp,
    onSelectArtist: (ArtistGroup) -> Unit
) {
    val colors = SaltTheme.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = contentBottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (artists.isEmpty()) {
            item(key = "artists_empty") {
                EmptyStateCard(
                    title = "暂无艺术家分组",
                    subtitle = "扫描本机音乐或加载歌单后将自动按艺术家归类"
                )
            }
        } else {
            item(key = "artists_group") {
                RoundedColumn {
                    artists.forEachIndexed { index, artist ->
                        if (index > 0) SaltDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectArtist(artist) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AlbumArtwork(
                                model = artist.coverUrl.ifBlank { null },
                                contentDescription = artist.name,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape),
                                cornerRadius = 22.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = artist.name.ifBlank { "未知艺术家" },
                                    color = colors.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${artist.tracks.size} 首歌曲",
                                    color = colors.textTertiary,
                                    fontSize = 12.sp
                                )
                            }
                            SaltPillBadge(
                                text = "${artist.tracks.size}",
                                color = colors.textSecondary,
                                backgroundColor = colors.surfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldersListContent(
    folders: List<FolderGroup>,
    blacklistedFolders: Set<String>,
    contentBottomPadding: Dp,
    onSelectFolder: (FolderGroup) -> Unit,
    onToggleBlacklist: (FolderGroup) -> Unit
) {
    val colors = SaltTheme.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = contentBottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (folders.isEmpty()) {
            item(key = "folders_empty") {
                EmptyStateCard(
                    title = "暂无文件夹记录",
                    subtitle = "扫描本机音乐后可按目录浏览或屏蔽铃声目录"
                )
            }
        } else {
            item(key = "folders_group") {
                RoundedColumn {
                    folders.forEachIndexed { index, folder ->
                        if (index > 0) SaltDivider()
                        val isBlocked = blacklistedFolders.contains(folder.path)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectFolder(folder) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        if (isBlocked) colors.error.copy(alpha = 0.14f) else colors.accentSoft
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = if (isBlocked) colors.error else colors.accent,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.displayName,
                                    color = if (isBlocked) colors.textTertiary else colors.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${folder.tracks.size} 首 · ${folder.path}",
                                    color = colors.textTertiary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onToggleBlacklist(folder) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Block,
                                    contentDescription = if (isBlocked) "取消屏蔽" else "屏蔽此文件夹",
                                    tint = if (isBlocked) colors.error else colors.textTertiary,
                                    modifier = Modifier.size(18.dp)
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
private fun QuickActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier
            .height(38.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = colors.card,
        border = BorderStroke(0.8.dp, colors.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LibrarySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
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
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = colors.textTertiary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = colors.textPrimary,
                        fontSize = 13.sp
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除",
                        tint = colors.textTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SaltTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.accentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) colors.accent else colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    subtitle: String
) {
    val colors = SaltTheme.colors
    RoundedColumn {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Album,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(34.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = colors.textTertiary,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun PlaylistNameDialog(
    title: String,
    initialName: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val colors = SaltTheme.colors
    var name by remember { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardElevated,
        title = { Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text("例如：晨跑节奏 180", color = colors.textTertiary) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.border,
                    cursorColor = colors.accent
                )
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = Color.White
                )
            ) {
                Text(confirmText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.textSecondary)
            }
        }
    )
}

private fun filterAndSortTracks(
    tracks: List<TrackItem>,
    query: String,
    sortMode: TrackSortMode
): List<TrackItem> {
    val trimmed = query.trim()
    val filtered = if (trimmed.isEmpty()) {
        tracks
    } else {
        tracks.filter {
            it.title.contains(trimmed, ignoreCase = true) ||
                it.artist.contains(trimmed, ignoreCase = true) ||
                it.album.contains(trimmed, ignoreCase = true)
        }
    }
    return when (sortMode) {
        TrackSortMode.DEFAULT -> filtered
        TrackSortMode.TITLE -> filtered.sortedBy { it.title.lowercase(Locale.ROOT) }
        TrackSortMode.ARTIST -> filtered.sortedBy { it.artist.lowercase(Locale.ROOT) }
        TrackSortMode.BPM_ASC -> filtered.sortedBy { it.bpm ?: it.detectedBpm ?: Double.MAX_VALUE }
        TrackSortMode.BPM_DESC -> filtered.sortedByDescending { it.bpm ?: it.detectedBpm ?: -1.0 }
        TrackSortMode.DURATION -> filtered.sortedByDescending { it.duration }
    }
}

private fun computeStretchPreview(
    trackBpm: Double?,
    targetBpm: Int,
    maxStretchPct: Int,
    smartOctave: Boolean
): Pair<Double, Boolean>? {
    if (trackBpm == null || trackBpm <= 0.0 || targetBpm <= 0) return null
    val rawMult = targetBpm.toDouble() / trackBpm
    val candidates = if (smartOctave) listOf(rawMult * 0.5, rawMult, rawMult * 2.0) else listOf(rawMult)
    val best = candidates.minByOrNull { abs(it - 1.0) } ?: rawMult
    val limit = maxStretchPct.coerceAtLeast(1) / 100.0
    val overLimit = abs(best - 1.0) > limit + 1e-6
    return best.coerceIn(0.5, 2.0) to overLimit
}
