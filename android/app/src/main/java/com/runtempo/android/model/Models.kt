package com.runtempo.android.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import com.google.gson.annotations.SerializedName

enum class NetEaseQuality(
    val level: String,
    val label: String,
    val shortBadge: String,
    val detail: String,
    val encodeType: String,
    val tierTag: String
) {
    STANDARD("standard", "标准音质", "STD", "128 kbps · MP3", "mp3", ""),
    HIGHER("higher", "较高音质", "HQ", "192 kbps · MP3", "mp3", ""),
    EXHIGH("exhigh", "极高音质", "320K", "320 kbps · MP3", "mp3", ""),
    LOSSLESS("lossless", "无损音质", "SQ", "FLAC · 16bit/44.1kHz", "flac", "VIP"),
    HIRES("hires", "Hi-Res 音质", "HR", "FLAC · 24bit/96kHz", "flac", "VIP"),
    JYEFFECT("jyeffect", "高清环绕声", "FX", "空间音频 · FLAC", "flac", "VIP"),
    SKY("sky", "沉浸环绕声", "SKY", "全景沉浸声 · FLAC", "flac", "SVIP"),
    JYMASTER("jymaster", "超清母带", "MASTER", "24bit/192kHz · 母带", "flac", "SVIP");

    fun fallbackChain(): List<NetEaseQuality> {
        val ladder = listOf(HIRES, LOSSLESS, EXHIGH, HIGHER, STANDARD)
        val idx = ladder.indexOf(this)
        return if (idx >= 0) {
            ladder.subList(idx, ladder.size)
        } else {
            listOf(this) + ladder
        }
    }

    companion object {
        fun fromLevel(level: String?): NetEaseQuality {
            val normalized = level?.trim()?.lowercase()
            if (normalized.isNullOrEmpty()) return EXHIGH
            return entries.firstOrNull { it.level == normalized } ?: EXHIGH
        }
    }
}

enum class PlayMode(val id: String, val label: String) {
    LIST_LOOP("list_loop", "列表循环"),
    SINGLE_LOOP("single_loop", "单曲循环"),
    SHUFFLE("shuffle", "随机播放"),
    SEQUENTIAL("sequential", "顺序播放");

    companion object {
        fun fromId(id: String?): PlayMode {
            val normalized = id?.trim()?.lowercase()
            return entries.firstOrNull { it.id == normalized } ?: LIST_LOOP
        }
    }
}

enum class AppThemeMode(val id: String, val label: String) {
    DARK("dark", "深色"),
    OLED_BLACK("oled", "纯黑 OLED"),
    LIGHT("light", "浅色"),
    SYSTEM("system", "跟随系统");

    companion object {
        fun fromId(id: String?): AppThemeMode {
            val normalized = id?.trim()?.lowercase()
            return entries.firstOrNull { it.id == normalized } ?: DARK
        }
    }
}

enum class AccentPreset(val id: String, val label: String, val argb: Long) {
    SALT_BLUE("salt_blue", "椒盐蓝", 0xFF3B82F6),
    EMERALD("emerald", "律动绿", 0xFF10B981),
    SUNSET_ORANGE("sunset_orange", "落日橙", 0xFFF97316),
    ROSE("rose", "绯红粉", 0xFFF43F5E),
    VIOLET("violet", "星云紫", 0xFF8B5CF6),
    ALBUM_DYNAMIC("album_dynamic", "随封面取色", 0xFF3B82F6);

    companion object {
        fun fromId(id: String?): AccentPreset {
            val normalized = id?.trim()?.lowercase()
            return entries.firstOrNull { it.id == normalized } ?: SALT_BLUE
        }
    }
}

enum class MainTab(val label: String) {
    LIBRARY("曲库"),
    DISCOVER("发现"),
    CADENCE("步频"),
    SETTINGS("设置")
}

enum class LibrarySubTab(val label: String) {
    PLAYLISTS("歌单"),
    SONGS("歌曲"),
    ALBUMS("专辑"),
    ARTISTS("艺术家"),
    FOLDERS("文件夹"),
    FAVORITES("收藏")
}

enum class TrackSortMode(val id: String, val label: String) {
    DEFAULT("default", "默认排序"),
    TITLE("title", "按歌名"),
    ARTIST("artist", "按歌手"),
    BPM_ASC("bpm_asc", "BPM 从低到高"),
    BPM_DESC("bpm_desc", "BPM 从高到低"),
    DURATION("duration", "按时长")
}

@Immutable
data class TrackItem(
    val id: Long? = null,
    @SerializedName("playlist_id") val playlistId: Long? = null,
    val path: String,
    val title: String,
    val artist: String = "未知艺术家",
    val album: String = "",
    val duration: Double = 0.0,
    @SerializedName("detected_bpm") val detectedBpm: Double? = null,
    val bpm: Double? = null,
    val status: String = "pending",
    @SerializedName("source_id") val sourceId: String = "local",
    @SerializedName("remote_id") val remoteId: String? = null,
    @SerializedName("cover_url") val coverUrl: String = "",
    val format: String = "",
    @SerializedName("local_path") val localPath: String? = null,
    @SerializedName("recommend_reason") val recommendReason: String? = null,
    @SerializedName("stretch_mult") val stretchMult: Double = 1.0,
    @SerializedName("stretch_rate") val stretchRate: Double = 1.0,
    @SerializedName("stretch_pct") val stretchPct: Double = 0.0,
    @SerializedName("over_limit") val overLimit: Boolean = false,
    @SerializedName("sync_status") val syncStatus: String = "pending",
    val bitrateKbps: Int = 0,
    val fileSizeBytes: Long = 0L,
    val folderPath: String = "",
    val isFavorite: Boolean = false
)

@Immutable
data class PlaylistItem(
    val id: Long,
    val name: String,
    @SerializedName("song_count") val songCount: Int = 0
)

@Immutable
data class NetEasePlaylistItem(
    val id: String,
    val name: String,
    @SerializedName("track_count") val trackCount: Int = 0,
    @SerializedName("cover_url") val coverUrl: String = "",
    val creator: String = "",
    @SerializedName("is_mine") val isMine: Boolean = false
)

@Immutable
data class DiscoverPlaylist(
    val id: String,
    val name: String,
    @SerializedName("cover_url") val coverUrl: String = "",
    @SerializedName("play_count") val playCount: Long = 0,
    @SerializedName("track_count") val trackCount: Int = 0,
    val copywriter: String = "",
    val creator: String = "",
    val tag: String = "首页推荐"
)

@Immutable
data class DiscoverPayload(
    @SerializedName("is_personalized") val isPersonalized: Boolean = false,
    @SerializedName("logged_in") val loggedIn: Boolean = false,
    val category: String = "全部",
    val playlists: List<DiscoverPlaylist> = emptyList(),
    val songs: List<TrackItem> = emptyList()
)

@Immutable
data class LyricWord(
    val startMs: Long,
    val durationMs: Long,
    val text: String
)

@Immutable
data class LyricLine(
    @SerializedName("time_ms") val timeMs: Long,
    val text: String,
    val translation: String = "",
    val romaji: String = "",
    val words: List<LyricWord> = emptyList()
)

@Immutable
data class LyricsPayload(
    @SerializedName("track_path") val trackPath: String,
    val source: String = "none",
    @SerializedName("has_word_timing") val hasWordTiming: Boolean = false,
    val lines: List<LyricLine> = emptyList()
)

@Immutable
data class CacheFileEntry(
    val name: String,
    @SerializedName("size_bytes") val sizeBytes: Long,
    @SerializedName("modified_ts") val modifiedTs: Long,
    @SerializedName("modified_at") val modifiedAt: String,
    val ext: String
)

@Immutable
data class CacheInfoPayload(
    val location: String,
    @SerializedName("cache_dir") val cacheDir: String,
    @SerializedName("external_available") val externalAvailable: Boolean,
    @SerializedName("total_bytes") val totalBytes: Long,
    @SerializedName("file_count") val fileCount: Int,
    @SerializedName("max_mb") val maxMb: Int,
    @SerializedName("auto_clean") val autoClean: Boolean,
    @SerializedName("bpm_cache_count") val bpmCacheCount: Int,
    @SerializedName("db_size_bytes") val dbSizeBytes: Long,
    val files: List<CacheFileEntry>
)

@Immutable
data class AccountInfo(
    @SerializedName("logged_in") val loggedIn: Boolean = false,
    val uid: Long? = null,
    val nickname: String = "",
    @SerializedName("avatar_url") val avatarUrl: String = "",
    @SerializedName("vip_type") val vipType: Int = 0
)

@Immutable
data class MetronomeConfig(
    val enabled: Boolean = false,
    val bpm: Int = 180,
    val sound: String = "woodblock",
    val accent: Int = 2,
    val volume: Int = 70,
    @SerializedName("follow_playback") val followPlayback: Boolean = false
)

@Immutable
data class PlaybackResolution(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val ext: String = "mp3",
    val quality: String = "标准音质",
    @SerializedName("is_trial") val isTrial: Boolean = false,
    @SerializedName("requested_level") val requestedLevel: String = "exhigh",
    @SerializedName("resolved_level") val resolvedLevel: String = "exhigh",
    @SerializedName("bitrate_bps") val bitrateBps: Long = 0L,
    @SerializedName("file_size_bytes") val fileSizeBytes: Long = 0L,
    @SerializedName("from_local_cache") val fromLocalCache: Boolean = false
)

@Immutable
data class RateResult(
    val multiplier: Double,
    val rate: Double,
    val overLimit: Boolean
)

@Immutable
data class AudioFxConfig(
    val presetId: String = "flat",
    val bandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val bandFreqLabels: List<String> = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz"),
    val bassStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val loudnessGainMb: Int = 0,
    val reverbPreset: Int = 0,
    val fadeInOut: Boolean = true
)

@Immutable
data class PlaybackPositionState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false
)

@Immutable
data class MetronomeBeatEvent(
    val beatIndex: Int = 0,
    val isAccent: Boolean = false,
    val timestampMs: Long = 0L
)

@Immutable
data class AlbumGroup(
    val name: String,
    val artist: String,
    val coverUrl: String,
    val tracks: List<TrackItem>
)

@Immutable
data class ArtistGroup(
    val name: String,
    val coverUrl: String,
    val tracks: List<TrackItem>
)

@Immutable
data class FolderGroup(
    val path: String,
    val displayName: String,
    val tracks: List<TrackItem>
)

@Immutable
data class QrLoginState(
    val visible: Boolean = false,
    val status: String = "idle",
    val message: String = "",
    val qrBitmap: Bitmap? = null,
    val nickname: String = "",
    val avatarUrl: String = ""
)

@Immutable
data class ToastEvent(
    val id: Long = 0L,
    val level: String = "info",
    val message: String = ""
)

@Immutable
data class RunTempoUiState(
    val selectedTab: MainTab = MainTab.LIBRARY,
    val librarySubTab: LibrarySubTab = LibrarySubTab.PLAYLISTS,
    val trackSortMode: TrackSortMode = TrackSortMode.DEFAULT,
    val searchQuery: String = "",
    val activePlaylistType: String = "local",
    val activePlaylistId: String = "1",
    val activePlaylistName: String = "我的跑步歌单",
    val localPlaylists: List<PlaylistItem> = emptyList(),
    val neteasePlaylists: List<NetEasePlaylistItem> = emptyList(),
    val activeTracks: List<TrackItem> = emptyList(),
    val scannedTracks: List<TrackItem> = emptyList(),
    val favoriteTracks: List<TrackItem> = emptyList(),
    val recentTracks: List<TrackItem> = emptyList(),
    val albumGroups: List<AlbumGroup> = emptyList(),
    val artistGroups: List<ArtistGroup> = emptyList(),
    val folderGroups: List<FolderGroup> = emptyList(),
    val blacklistedFolders: Set<String> = emptySet(),
    val queue: List<TrackItem> = emptyList(),
    val currentTrack: TrackItem? = null,
    val currentResolution: PlaybackResolution? = null,
    val lyrics: LyricsPayload = LyricsPayload(""),
    val discover: DiscoverPayload = DiscoverPayload(),
    val discoverLoading: Boolean = false,
    val searchResults: List<TrackItem> = emptyList(),
    val searchKeyword: String = "",
    val searchHistory: List<String> = emptyList(),
    val searchLoading: Boolean = false,
    val account: AccountInfo = AccountInfo(),
    val qrLogin: QrLoginState = QrLoginState(),
    val targetBpm: Int = 180,
    val liveRate: Double = 1.0,
    val overLimit: Boolean = false,
    val syncLock: Boolean = true,
    val pitchComp: Boolean = true,
    val smartOctave: Boolean = true,
    val maxStretch: Int = 25,
    val clampOverLimit: Boolean = false,
    val manualOffsetPct: Double = 0.0,
    val playMode: PlayMode = PlayMode.LIST_LOOP,
    val volume: Int = 85,
    val presets: List<Int> = listOf(160, 170, 175, 180, 185),
    val metronome: MetronomeConfig = MetronomeConfig(),
    val audioFx: AudioFxConfig = AudioFxConfig(),
    val neteaseQuality: NetEaseQuality = NetEaseQuality.EXHIGH,
    val dynamicFlow: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val accentPreset: AccentPreset = AccentPreset.SALT_BLUE,
    val lyricFontSizeSp: Int = 20,
    val lyricAlignCenter: Boolean = true,
    val showLyricTranslation: Boolean = true,
    val showLyricRomaji: Boolean = false,
    val floatingLyricsEnabled: Boolean = false,
    val sleepRemainingSec: Int = 0,
    val sleepStopAfterCurrent: Boolean = false,
    val scanMinDurationSec: Int = 15,
    val cacheInfo: CacheInfoPayload? = null,
    val palettePrimaryArgb: Long = 0xFF3B82F6,
    val paletteSecondaryArgb: Long = 0xFF0EA5E9,
    val isPlayerExpanded: Boolean = false,
    val showQualitySheet: Boolean = false,
    val showQueueSheet: Boolean = false,
    val showSleepTimerSheet: Boolean = false,
    val editingTrack: TrackItem? = null,
    val isResolvingTrack: Boolean = false,
    val latestToast: ToastEvent? = null
)
