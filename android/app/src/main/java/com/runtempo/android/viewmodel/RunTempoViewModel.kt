package com.runtempo.android.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.runtempo.android.audio.CadenceEngine
import com.runtempo.android.audio.FloatingLyricsService
import com.runtempo.android.audio.RunTempoPlaybackService
import com.runtempo.android.data.CacheManager
import com.runtempo.android.data.LocalMediaScanner
import com.runtempo.android.data.RunTempoDatabase
import com.runtempo.android.model.AccentPreset
import com.runtempo.android.model.AccountInfo
import com.runtempo.android.model.AppThemeMode
import com.runtempo.android.model.AudioFxConfig
import com.runtempo.android.model.LibrarySubTab
import com.runtempo.android.model.LyricsPayload
import com.runtempo.android.model.MainTab
import com.runtempo.android.model.MetronomeBeatEvent
import com.runtempo.android.model.MetronomeConfig
import com.runtempo.android.model.NetEaseQuality
import com.runtempo.android.model.PlayMode
import com.runtempo.android.model.PlaybackPositionState
import com.runtempo.android.model.PlaybackResolution
import com.runtempo.android.model.QrLoginState
import com.runtempo.android.model.RunTempoUiState
import com.runtempo.android.model.ToastEvent
import com.runtempo.android.model.TrackItem
import com.runtempo.android.model.TrackSortMode
import com.runtempo.android.netease.NetEaseClient
import com.runtempo.android.netease.QrCodeEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
import kotlin.random.Random

class RunTempoViewModel(application: Application) : AndroidViewModel(application),
    RunTempoPlaybackService.PlaybackCallbacks {

    private val appContext = application.applicationContext
    private val db = RunTempoDatabase(appContext)
    private val cacheManager = CacheManager(appContext, db)
    private val scanner = LocalMediaScanner(appContext)
    private val netease = NetEaseClient()

    private val _uiState = MutableStateFlow(RunTempoUiState())
    val uiState: StateFlow<RunTempoUiState> = _uiState.asStateFlow()

    private val _positionState = MutableStateFlow(PlaybackPositionState())
    val positionState: StateFlow<PlaybackPositionState> = _positionState.asStateFlow()

    private val _spectrumState = MutableStateFlow(FloatArray(16))
    val spectrumState: StateFlow<FloatArray> = _spectrumState.asStateFlow()

    private val _metronomeBeatState = MutableStateFlow(MetronomeBeatEvent())
    val metronomeBeatState: StateFlow<MetronomeBeatEvent> = _metronomeBeatState.asStateFlow()

    @Volatile
    private var service: RunTempoPlaybackService? = null
    private var onRequestAudioPermission: (() -> Unit)? = null

    private val toastSeq = AtomicLong(0L)
    private val playbackGen = AtomicLong(0L)
    private val wikiGen = AtomicInteger(0)
    private val pendingBpmUpdates = ConcurrentHashMap<String, Double>()

    @Volatile
    private var resolveJob: Job? = null
    private var qrJob: Job? = null
    private var lyricJob: Job? = null
    private var bpmFlushJob: Job? = null

    @Volatile
    private var favoritePaths: Set<String> = emptySet()

    @Volatile
    private var lastFloatingLineIdx: Int = -1

    @Volatile
    private var initialized = false

    init {
        viewModelScope.launch(Dispatchers.IO) {
            loadInitialData()
        }
    }

    private fun loadInitialData() {
        val savedCookie = db.getPluginCookie("netease")
        if (savedCookie.isNotBlank()) netease.configure(savedCookie)

        val targetBpm = db.getSetting("target_bpm", "180").toIntOrNull()?.coerceIn(120, 220) ?: 180
        val maxStretch = db.getSetting("max_stretch", "25").toIntOrNull()?.coerceIn(10, 40) ?: 25
        val smartOctave = db.getSetting("smart_octave", "1") == "1"
        val syncLock = db.getSetting("sync_lock", "1") == "1"
        val pitchComp = db.getSetting("pitch_compensation", "1") == "1"
        val clampOverLimit = db.getSetting("clamp_over_limit", "0") == "1"
        val volume = db.getSetting("volume", "85").toIntOrNull()?.coerceIn(0, 100) ?: 85
        val playMode = PlayMode.fromId(db.getSetting("play_mode", "list_loop"))
        val dynamicFlow = db.getSetting("dynamic_flow", "1") == "1"
        val themeMode = AppThemeMode.fromId(db.getSetting("theme_mode", "dark"))
        val accentPreset = AccentPreset.fromId(db.getSetting("accent_preset", "salt_blue"))
        val neteaseQuality = NetEaseQuality.fromLevel(db.getSetting("netease_quality", "exhigh"))
        val lyricFontSize = db.getSetting("lyric_font_size", "20").toIntOrNull()?.coerceIn(14, 30) ?: 20
        val lyricAlignCenter = db.getSetting("lyric_align_center", "1") == "1"
        val showTranslation = db.getSetting("show_lyric_translation", "1") == "1"
        val showRomaji = db.getSetting("show_lyric_romaji", "0") == "1"
        val floatingLyrics = db.getSetting("floating_lyrics_enabled", "0") == "1"
        val fadeInOut = db.getSetting("fade_in_out", "1") == "1"
        val scanMinDur = db.getSetting("scan_min_duration_sec", "15").toIntOrNull()?.coerceIn(0, 60) ?: 15
        val stopAfterCurrent = db.getSetting("sleep_stop_after_current", "0") == "1"

        val fxPreset = db.getSetting("fx_preset", "flat")
        val customBands = db.getSetting("eq_custom_bands", "0,0,0,0,0")
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .let { if (it.size == 5) it else listOf(0, 0, 0, 0, 0) }
        val fxBass = db.getSetting("fx_bass", "0").toIntOrNull()?.coerceIn(0, 1000) ?: 0
        val fxVirt = db.getSetting("fx_virtualizer", "0").toIntOrNull()?.coerceIn(0, 1000) ?: 0
        val fxLoud = db.getSetting("fx_loudness", "0").toIntOrNull()?.coerceIn(0, 1500) ?: 0
        val fxReverb = db.getSetting("fx_reverb", "0").toIntOrNull()?.coerceIn(0, 6) ?: 0
        val audioFx = AudioFxConfig(
            presetId = fxPreset,
            bandLevelsMb = customBands,
            bassStrength = fxBass,
            virtualizerStrength = fxVirt,
            loudnessGainMb = fxLoud,
            reverbPreset = fxReverb,
            fadeInOut = fadeInOut
        )

        val presets = db.listPresets().ifEmpty { listOf(160, 170, 175, 180, 185) }
        val playlists = db.listPlaylists()
        val firstPid = playlists.firstOrNull()?.id ?: 1L
        val firstName = playlists.firstOrNull()?.name ?: RunTempoDatabase.DEFAULT_PLAYLIST_NAME
        val favPaths = db.listFavoritePaths()
        favoritePaths = favPaths
        val history = db.listPlayHistory(50).map { it.copy(isFavorite = it.path in favPaths) }
        val blacklist = db.listBlacklistedFolders()
        val searchHist = db.listSearchHistory(15)
        val cacheInfo = runCatching { cacheManager.getCacheInfo() }.getOrNull()
        val rawSongs = db.listSongs(firstPid)

        _uiState.update { state ->
            val updated = state.copy(
                activePlaylistType = "local",
                activePlaylistId = firstPid.toString(),
                activePlaylistName = firstName,
                localPlaylists = playlists,
                activeTracks = rawSongs.map { enrichTrackInternal(it, targetBpm, maxStretch, smartOctave, syncLock, clampOverLimit, state.currentTrack?.path, favPaths) },
                recentTracks = history,
                favoriteTracks = buildFavoriteList(rawSongs, emptyList(), history, favPaths),
                blacklistedFolders = blacklist,
                searchHistory = searchHist,
                targetBpm = targetBpm,
                maxStretch = maxStretch,
                smartOctave = smartOctave,
                syncLock = syncLock,
                pitchComp = pitchComp,
                clampOverLimit = clampOverLimit,
                volume = volume,
                playMode = playMode,
                presets = presets,
                metronome = state.metronome.copy(bpm = targetBpm),
                audioFx = audioFx,
                neteaseQuality = neteaseQuality,
                dynamicFlow = dynamicFlow,
                themeMode = themeMode,
                accentPreset = accentPreset,
                lyricFontSizeSp = lyricFontSize,
                lyricAlignCenter = lyricAlignCenter,
                showLyricTranslation = showTranslation,
                showLyricRomaji = showRomaji,
                floatingLyricsEnabled = floatingLyrics && Settings.canDrawOverlays(appContext),
                sleepStopAfterCurrent = stopAfterCurrent,
                scanMinDurationSec = scanMinDur,
                cacheInfo = cacheInfo
            )
            updated
        }
        initialized = true
        service?.let(::syncServiceSettings)

        // Fetch NetEase account info asynchronously without delaying initial render
        if (savedCookie.isNotBlank()) {
            val info = runCatching { netease.getAccountInfo() }.getOrDefault(AccountInfo(loggedIn = false))
            val nePlaylists = if (info.loggedIn) {
                runCatching { netease.listUserPlaylists(info.uid) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            _uiState.update { it.copy(account = info, neteasePlaylists = nePlaylists) }
        }

        // Restore floating lyrics if user enabled it & overlay permission is granted
        if (floatingLyrics && Settings.canDrawOverlays(appContext)) {
            FloatingLyricsService.start(appContext)
        }
    }

    private fun syncServiceSettings(svc: RunTempoPlaybackService) {
        val s = _uiState.value
        svc.setVolume(s.volume)
        svc.setFadeInOut(s.audioFx.fadeInOut)
        svc.applyAudioFxConfig(s.audioFx)
        svc.setSleepStopAfterCurrent(s.sleepStopAfterCurrent)
        svc.metronome.setBpm(s.targetBpm)
    }

    // ---- Service Lifecycle Hooks ----
    fun attachService(service: RunTempoPlaybackService) {
        this.service = service
        service.callbacks = this
        if (initialized) {
            syncServiceSettings(service)
        }
        val liveFx = runCatching { service.getAudioFxConfig() }.getOrNull()
        if (liveFx != null && liveFx.bandFreqLabels.isNotEmpty()) {
            _uiState.update { it.copy(audioFx = it.audioFx.copy(bandFreqLabels = liveFx.bandFreqLabels)) }
        }
    }

    fun detachService() {
        service?.callbacks = null
        service = null
    }

    fun setOnRequestAudioPermission(callback: () -> Unit) {
        onRequestAudioPermission = callback
    }

    override fun onCleared() {
        qrJob?.cancel()
        resolveJob?.cancel()
        lyricJob?.cancel()
        bpmFlushJob?.cancel()
        detachService()
        db.close()
        super.onCleared()
    }

    // ---- PlaybackService Callbacks ----
    override fun onPositionTick(positionMs: Long, durationMs: Long, playing: Boolean) {
        _positionState.value = PlaybackPositionState(
            positionMs = positionMs,
            durationMs = durationMs,
            playing = playing
        )
        maybeUpdateFloatingLyric(positionMs)
    }

    override fun onTrackEnded() {
        val s = _uiState.value
        when (s.playMode) {
            PlayMode.SINGLE_LOOP -> service?.replayCurrent()
            PlayMode.SHUFFLE -> playShuffleNext()
            PlayMode.LIST_LOOP -> playAdjacent(1, wrap = true)
            PlayMode.SEQUENTIAL -> playAdjacent(1, wrap = false)
        }
    }

    override fun onPlayerError(message: String) {
        toast("error", "播放错误：$message")
    }

    override fun onMetronomeBeat(beatIndex: Int, isAccent: Boolean) {
        _metronomeBeatState.value = MetronomeBeatEvent(
            beatIndex = beatIndex,
            isAccent = isAccent,
            timestampMs = System.currentTimeMillis()
        )
    }

    override fun onSleepTimerTick(remainingSec: Int) {
        _uiState.update { it.copy(sleepRemainingSec = remainingSec) }
    }

    override fun onSleepStopAfterCurrentTriggered() {
        _uiState.update { it.copy(sleepStopAfterCurrent = false) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("sleep_stop_after_current", "0")
        }
        toast("info", "当前歌曲播放完毕，已自动暂停")
    }

    override fun onSkipRequest(step: Int) {
        if (step >= 0) playNext() else playPrev()
    }

    override fun onSpectrumUpdate(bars: FloatArray) {
        _spectrumState.value = bars.copyOf()
    }

    private fun maybeUpdateFloatingLyric(positionMs: Long) {
        val s = _uiState.value
        if (!s.floatingLyricsEnabled || !FloatingLyricsService.isRunning) return
        val lines = s.lyrics.lines
        if (lines.isEmpty()) return
        val idx = lines.indexOfLast { it.timeMs <= positionMs }
        if (idx >= 0 && idx != lastFloatingLineIdx) {
            lastFloatingLineIdx = idx
            val line = lines[idx]
            val trans = if (s.showLyricTranslation) line.translation else ""
            FloatingLyricsService.updateLyric(appContext, line.text, trans)
        }
    }

    // ---- Internal Helpers ----
    private fun toast(level: String, message: String) {
        _uiState.update {
            it.copy(latestToast = ToastEvent(id = toastSeq.incrementAndGet(), level = level, message = message))
        }
    }

    private fun computeRateFor(track: TrackItem?, s: RunTempoUiState = _uiState.value) =
        CadenceEngine.computePlaybackRate(
            songBpm = track?.bpm,
            targetBpm = s.targetBpm.toDouble(),
            maxPct = s.maxStretch.toDouble(),
            smart = s.smartOctave,
            syncLock = s.syncLock,
            clampOverLimit = s.clampOverLimit,
            manualOffsetPct = s.manualOffsetPct
        )

    private fun enrichTrackInternal(
        t: TrackItem,
        targetBpm: Int,
        maxStretch: Int,
        smartOctave: Boolean,
        syncLock: Boolean,
        clampOverLimit: Boolean,
        currentPath: String?,
        favPaths: Set<String>
    ): TrackItem {
        val bpm = t.bpm
        val rateRes = if (bpm != null && bpm > 0.0) {
            CadenceEngine.computePlaybackRate(
                songBpm = bpm,
                targetBpm = targetBpm.toDouble(),
                maxPct = maxStretch.toDouble(),
                smart = smartOctave,
                syncLock = syncLock,
                clampOverLimit = clampOverLimit,
                manualOffsetPct = 0.0
            )
        } else null

        val status = when {
            currentPath == t.path -> "playing"
            t.status == "analyzing" -> "analyzing"
            t.status == "error" -> "error"
            bpm == null -> "pending"
            rateRes?.overLimit == true -> "over_limit"
            !syncLock -> "standby"
            else -> "synced"
        }

        return t.copy(
            stretchMult = rateRes?.multiplier ?: 1.0,
            stretchRate = rateRes?.rate ?: 1.0,
            stretchPct = if (rateRes != null) (CadenceEngine.stretchPercent(rateRes.rate) * 10.0).roundToLong() / 10.0 else 0.0,
            overLimit = rateRes?.overLimit ?: false,
            syncStatus = status,
            isFavorite = t.path in favPaths
        )
    }

    private fun enrichTrack(t: TrackItem, s: RunTempoUiState = _uiState.value): TrackItem =
        enrichTrackInternal(
            t, s.targetBpm, s.maxStretch, s.smartOctave, s.syncLock, s.clampOverLimit, s.currentTrack?.path, favoritePaths
        )

    private fun buildFavoriteList(
        activeTracks: List<TrackItem>,
        scannedTracks: List<TrackItem>,
        recentTracks: List<TrackItem>,
        favPaths: Set<String>
    ): List<TrackItem> {
        if (favPaths.isEmpty()) return emptyList()
        val seen = LinkedHashMap<String, TrackItem>()
        for (list in listOf(activeTracks, scannedTracks, recentTracks)) {
            for (t in list) {
                if (t.path in favPaths && !seen.containsKey(t.path)) {
                    seen[t.path] = t.copy(isFavorite = true)
                }
            }
        }
        return seen.values.toList()
    }

    private fun applyLiveDsp() {
        val s = _uiState.value
        val rateRes = computeRateFor(s.currentTrack, s)
        service?.applyPlaybackRate(rateRes.rate, s.pitchComp)
        service?.metronome?.setBpm(s.targetBpm)
        _uiState.update { cur ->
            val updatedCurrent = cur.currentTrack?.let { enrichTrack(it, cur) }
            cur.copy(
                liveRate = rateRes.rate,
                overLimit = rateRes.overLimit,
                currentTrack = updatedCurrent,
                activeTracks = cur.activeTracks.map { enrichTrack(it, cur) },
                scannedTracks = cur.scannedTracks.map { enrichTrack(it, cur) },
                queue = cur.queue.map { enrichTrack(it, cur) },
                metronome = cur.metronome.copy(bpm = cur.targetBpm)
            )
        }
    }

    private fun reloadLocalTracksLocked(targetPlaylistId: Long? = null) {
        val playlists = db.listPlaylists()
        val curPid = targetPlaylistId
            ?: _uiState.value.activePlaylistId.toLongOrNull()
            ?: playlists.firstOrNull()?.id
            ?: 1L
        val resolvedPl = playlists.firstOrNull { it.id == curPid } ?: playlists.firstOrNull()
        val pid = resolvedPl?.id ?: 1L
        val pname = resolvedPl?.name ?: RunTempoDatabase.DEFAULT_PLAYLIST_NAME
        val songs = db.listSongs(pid)
        _uiState.update { s ->
            val enriched = songs.map { enrichTrack(it, s) }
            s.copy(
                activePlaylistType = "local",
                activePlaylistId = pid.toString(),
                activePlaylistName = pname,
                localPlaylists = playlists,
                activeTracks = enriched,
                favoriteTracks = buildFavoriteList(enriched, s.scannedTracks, s.recentTracks, favoritePaths)
            )
        }
    }

    // ---- Race-free BPM Hydration ----
    private fun hydrateWikiBpms(tracks: List<TrackItem>) {
        val gen = wikiGen.incrementAndGet()
        bpmFlushJob?.cancel()
        pendingBpmUpdates.clear()

        viewModelScope.launch(Dispatchers.IO) {
            val cached = db.getCachedBpms(tracks.map { it.path })
            val missing = mutableListOf<Pair<String, String>>()
            val initial = tracks.map { t ->
                val hit = cached[t.path]
                when {
                    hit != null -> t.copy(bpm = hit, detectedBpm = hit, status = "ready")
                    t.sourceId == "netease" && t.bpm == null && !t.remoteId.isNullOrBlank() -> {
                        missing.add(t.path to t.remoteId)
                        t.copy(status = "analyzing")
                    }
                    else -> t
                }
            }
            if (wikiGen.get() != gen) return@launch
            _uiState.update { s ->
                s.copy(activeTracks = initial.map { enrichTrack(it, s) })
            }
            if (missing.isEmpty()) return@launch

            val activeWorkers = AtomicInteger(0)
            bpmFlushJob = viewModelScope.launch(Dispatchers.Default) {
                while (wikiGen.get() == gen) {
                    delay(250L)
                    flushPendingBpms()
                    if (activeWorkers.get() <= 0 && pendingBpmUpdates.isEmpty()) break
                }
            }

            val chunks = missing.chunked(maxOf(1, (missing.size + 3) / 4))
            activeWorkers.set(chunks.size)
            chunks.forEach { chunk ->
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        for ((uri, rid) in chunk) {
                            if (wikiGen.get() != gen) return@launch
                            val bpm = netease.getSongBpm(rid)
                            if (wikiGen.get() != gen) return@launch
                            if (bpm != null) {
                                db.setCachedBpm(uri, bpm, "wiki")
                                pendingBpmUpdates[uri] = bpm
                            } else {
                                pendingBpmUpdates[uri] = -1.0 // sentinel for miss -> pending
                            }
                        }
                    } finally {
                        activeWorkers.decrementAndGet()
                    }
                }
            }
        }
    }

    private fun flushPendingBpms() {
        if (pendingBpmUpdates.isEmpty()) return
        val batch = HashMap<String, Double>()
        val iter = pendingBpmUpdates.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            batch[e.key] = e.value
            iter.remove()
        }
        if (batch.isEmpty()) return

        var currentBpmUpdated = false
        _uiState.update { s ->
            fun apply(t: TrackItem): TrackItem {
                val v = batch[t.path] ?: return t
                return if (v > 0.0) {
                    enrichTrack(t.copy(bpm = v, detectedBpm = v, status = "ready"), s)
                } else if (t.bpm == null) {
                    enrichTrack(t.copy(status = "pending"), s)
                } else {
                    t
                }
            }
            val updatedCurrent = s.currentTrack?.let { cur ->
                val v = batch[cur.path]
                if (v != null && v > 0.0) {
                    currentBpmUpdated = true
                    enrichTrack(cur.copy(bpm = v, detectedBpm = v, status = "ready"), s)
                } else cur
            }
            s.copy(
                activeTracks = s.activeTracks.map(::apply),
                queue = s.queue.map(::apply),
                currentTrack = updatedCurrent
            )
        }
        if (currentBpmUpdated) {
            applyLiveDsp()
        }
    }

    // ---- Navigation & Overlays ----
    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectLibrarySubTab(subTab: LibrarySubTab) {
        _uiState.update { it.copy(librarySubTab = subTab) }
    }

    fun setTrackSortMode(mode: TrackSortMode) {
        _uiState.update { it.copy(trackSortMode = mode) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setPlayerExpanded(expanded: Boolean) {
        _uiState.update { it.copy(isPlayerExpanded = expanded) }
    }

    fun setShowQualitySheet(show: Boolean) {
        _uiState.update { it.copy(showQualitySheet = show) }
    }

    fun setShowQueueSheet(show: Boolean) {
        _uiState.update { it.copy(showQueueSheet = show) }
    }

    fun setShowSleepTimerSheet(show: Boolean) {
        _uiState.update { it.copy(showSleepTimerSheet = show) }
    }

    fun setEditingTrack(track: TrackItem?) {
        _uiState.update { it.copy(editingTrack = track) }
    }

    fun clearToast() {
        _uiState.update { it.copy(latestToast = null) }
    }

    // ---- Playback & Queue ----
    fun playTrack(track: TrackItem, queueOverride: List<TrackItem>? = null) {
        val gen = playbackGen.incrementAndGet()
        resolveJob?.cancel()

        val s = _uiState.value
        val nextQueue = when {
            queueOverride != null && queueOverride.isNotEmpty() -> queueOverride
            s.queue.any { it.path == track.path } -> s.queue
            s.activeTracks.any { it.path == track.path } -> s.activeTracks
            else -> listOf(track) + s.queue
        }
        val enrichedTrack = enrichTrack(track, s)
        val rateRes = computeRateFor(enrichedTrack, s)
        lastFloatingLineIdx = -1

        _uiState.update { cur ->
            cur.copy(
                currentTrack = enrichedTrack,
                currentResolution = null,
                liveRate = rateRes.rate,
                overLimit = rateRes.overLimit,
                queue = nextQueue.map { enrichTrack(it, cur) },
                isResolvingTrack = track.sourceId == "netease",
                lyrics = if (cur.lyrics.trackPath == track.path) cur.lyrics else LyricsPayload(track.path)
            )
        }

        // Persist play history asynchronously
        viewModelScope.launch(Dispatchers.IO) {
            db.recordPlayHistory(track)
            val recent = db.listPlayHistory(50).map { it.copy(isFavorite = it.path in favoritePaths) }
            _uiState.update { cur ->
                cur.copy(
                    recentTracks = recent,
                    favoriteTracks = buildFavoriteList(cur.activeTracks, cur.scannedTracks, recent, favoritePaths)
                )
            }
        }

        loadLyricsForTrack(track)

        if (track.sourceId != "netease") {
            service?.playMedia(track, null, rateRes.rate, s.pitchComp, startPositionMs = 0L, autoPlay = true)
            return
        }

        resolveAndPlayNetEase(
            track = enrichedTrack,
            quality = s.neteaseQuality,
            gen = gen,
            startPositionMs = 0L,
            autoPlay = true,
            announceQualityChange = false
        )
    }

    private fun resolveAndPlayNetEase(
        track: TrackItem,
        quality: NetEaseQuality,
        gen: Long,
        startPositionMs: Long,
        autoPlay: Boolean,
        announceQualityChange: Boolean
    ) {
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val rid = track.remoteId ?: track.path.substringAfter("netease://")
                var resolvedTrack = track
                if (resolvedTrack.bpm == null) {
                    val bpm = db.getCachedBpm(track.path) ?: netease.getSongBpm(rid)
                    if (playbackGen.get() != gen) return@launch
                    if (bpm != null) {
                        db.setCachedBpm(track.path, bpm, "wiki")
                        resolvedTrack = resolvedTrack.copy(bpm = bpm, detectedBpm = bpm, status = "ready")
                    }
                }

                // 1. Check local audio cache first
                val cachedFile = cacheManager.findCachedAudio(rid, quality.level)
                val resolution: PlaybackResolution = if (cachedFile != null) {
                    PlaybackResolution(
                        url = Uri.fromFile(cachedFile).toString(),
                        headers = emptyMap(),
                        ext = cachedFile.extension.lowercase().ifBlank { quality.encodeType },
                        quality = quality.label,
                        isTrial = false,
                        requestedLevel = quality.level,
                        resolvedLevel = quality.level,
                        fileSizeBytes = cachedFile.length(),
                        fromLocalCache = true
                    )
                } else {
                    val remoteRes = runCatching { netease.resolvePlayback(rid, quality.level) }.getOrNull()
                    if (remoteRes == null) {
                        if (playbackGen.get() == gen) {
                            _uiState.update { it.copy(isResolvingTrack = false) }
                            toast("error", "获取音频播放地址失败")
                        }
                        return@launch
                    }
                    remoteRes
                }

                if (playbackGen.get() != gen) return@launch

                val s = _uiState.value
                val finalTrack = enrichTrack(
                    resolvedTrack.copy(
                        format = resolution.ext.uppercase(),
                        bitrateKbps = if (resolution.bitrateBps > 0L) (resolution.bitrateBps / 1000L).toInt() else resolvedTrack.bitrateKbps,
                        fileSizeBytes = if (resolution.fileSizeBytes > 0L) resolution.fileSizeBytes else resolvedTrack.fileSizeBytes
                    ),
                    s
                )
                val rateRes = computeRateFor(finalTrack, s)

                _uiState.update { cur ->
                    cur.copy(
                        currentTrack = finalTrack,
                        currentResolution = resolution,
                        liveRate = rateRes.rate,
                        overLimit = rateRes.overLimit,
                        isResolvingTrack = false
                    )
                }

                service?.playMedia(
                    track = finalTrack,
                    resolution = resolution,
                    speed = rateRes.rate,
                    pitchComp = s.pitchComp,
                    startPositionMs = startPositionMs,
                    autoPlay = autoPlay
                )

                if (resolution.isTrial) {
                    toast("info", "当前歌曲为 30 秒试听片段")
                } else if (announceQualityChange) {
                    val actualQuality = NetEaseQuality.fromLevel(resolution.resolvedLevel)
                    if (resolution.fromLocalCache) {
                        toast("success", "已切换至 ${quality.label}（本地缓存）")
                    } else if (resolution.resolvedLevel != quality.level) {
                        toast("info", "已请求 ${quality.label}，当前可用音质：${actualQuality.label}")
                    } else {
                        toast("success", "已切换至 ${quality.label}")
                    }
                }

                // 2. Cache audio stream in background on cache miss (non-trial only)
                if (!resolution.fromLocalCache && !resolution.isTrial && resolution.url.startsWith("http")) {
                    val cacheLevel = resolution.resolvedLevel.ifBlank { quality.level }
                    launch(Dispatchers.IO) {
                        runCatching {
                            val saved: File? = cacheManager.cacheAudioStream(
                                remoteId = rid,
                                level = cacheLevel,
                                ext = resolution.ext,
                                url = resolution.url,
                                headers = resolution.headers,
                                client = netease.httpClient
                            )
                            if (saved != null) {
                                val updatedInfo = cacheManager.getCacheInfo()
                                _uiState.update { it.copy(cacheInfo = updatedInfo) }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (playbackGen.get() == gen) {
                    _uiState.update { it.copy(isResolvingTrack = false) }
                    toast("error", e.message ?: "解析音频失败")
                }
            }
        }
    }

    fun setNetEaseQuality(quality: NetEaseQuality, applyImmediately: Boolean = true) {
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("netease_quality", quality.level)
        }
        val cur = _uiState.value.currentTrack
        _uiState.update { it.copy(neteaseQuality = quality) }
        if (applyImmediately && cur != null && cur.sourceId == "netease") {
            val gen = playbackGen.incrementAndGet()
            val resumePos = _positionState.value.positionMs
            val wasPlaying = _positionState.value.playing
            _uiState.update { it.copy(isResolvingTrack = true) }
            resolveAndPlayNetEase(
                track = cur,
                quality = quality,
                gen = gen,
                startPositionMs = resumePos,
                autoPlay = wasPlaying,
                announceQualityChange = true
            )
        } else {
            toast("success", "默认音质已设为 ${quality.label}")
        }
    }

    fun playQueueIndex(index: Int) {
        val q = _uiState.value.queue
        if (index in q.indices) {
            playTrack(q[index], queueOverride = q)
        }
    }

    fun playNextInQueue(track: TrackItem) {
        _uiState.update { s ->
            val mutable = s.queue.toMutableList()
            val existingIdx = mutable.indexOfFirst { it.path == track.path }
            if (existingIdx >= 0) mutable.removeAt(existingIdx)
            val curIdx = mutable.indexOfFirst { it.path == s.currentTrack?.path }
            val insertAt = if (curIdx >= 0) (curIdx + 1).coerceAtMost(mutable.size) else 0
            mutable.add(insertAt, enrichTrack(track, s))
            s.copy(queue = mutable)
        }
        toast("success", "已添加到下一首播放")
    }

    fun removeFromQueue(index: Int) {
        _uiState.update { s ->
            if (index !in s.queue.indices) return@update s
            val mutable = s.queue.toMutableList()
            mutable.removeAt(index)
            s.copy(queue = mutable)
        }
    }

    fun moveQueueItem(from: Int, to: Int) {
        _uiState.update { s ->
            if (from !in s.queue.indices || to !in s.queue.indices || from == to) return@update s
            val mutable = s.queue.toMutableList()
            val item = mutable.removeAt(from)
            mutable.add(to, item)
            s.copy(queue = mutable)
        }
    }

    fun clearQueue() {
        _uiState.update { it.copy(queue = emptyList()) }
        toast("info", "已清空播放队列")
    }

    fun saveQueueAsPlaylist(name: String) {
        val q = _uiState.value.queue
        if (q.isEmpty()) {
            toast("info", "播放队列为空")
            return
        }
        val clean = name.trim().ifBlank { "跑步队列 ${System.currentTimeMillis() % 1000}" }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val id = db.createPlaylist(clean)
                db.addSongs(id, q)
                val pls = db.listPlaylists()
                _uiState.update { it.copy(localPlaylists = pls) }
                toast("success", "已将队列存为歌单「$clean」")
            }.onFailure {
                toast("error", it.message ?: "保存歌单失败")
            }
        }
    }

    private fun playAdjacent(step: Int, wrap: Boolean) {
        val s = _uiState.value
        val list = s.queue.ifEmpty { s.activeTracks }
        if (list.isEmpty()) return
        val curIdx = list.indexOfFirst { it.path == s.currentTrack?.path }
        val nextIdx = if (curIdx < 0) {
            0
        } else {
            val raw = curIdx + step
            if (wrap) {
                ((raw % list.size) + list.size) % list.size
            } else {
                if (raw !in list.indices) return
                raw
            }
        }
        playTrack(list[nextIdx], queueOverride = list)
    }

    private fun playShuffleNext() {
        val s = _uiState.value
        val list = s.queue.ifEmpty { s.activeTracks }
        if (list.isEmpty()) return
        if (list.size == 1) {
            service?.replayCurrent()
            return
        }
        val curPath = s.currentTrack?.path
        val candidates = list.filter { it.path != curPath }
        val picked = candidates[Random.nextInt(candidates.size)]
        playTrack(picked, queueOverride = list)
    }

    fun togglePlay() {
        val s = _uiState.value
        if (s.currentTrack == null) {
            val first = s.queue.firstOrNull() ?: s.activeTracks.firstOrNull()
            if (first != null) playTrack(first)
            return
        }
        service?.togglePlay()
    }

    fun seekTo(ms: Long) {
        service?.seekTo(ms)
    }

    fun playNext() {
        if (_uiState.value.playMode == PlayMode.SHUFFLE) {
            playShuffleNext()
        } else {
            playAdjacent(1, wrap = true)
        }
    }

    fun playPrev() {
        if (_uiState.value.playMode == PlayMode.SHUFFLE) {
            playShuffleNext()
        } else {
            playAdjacent(-1, wrap = true)
        }
    }

    fun cyclePlayMode() {
        val modes = PlayMode.entries
        val cur = _uiState.value.playMode
        val next = modes[(modes.indexOf(cur) + 1) % modes.size]
        _uiState.update { it.copy(playMode = next) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("play_mode", next.id)
        }
        toast("info", "播放模式：${next.label}")
    }

    fun setVolume(vol: Int) {
        val v = vol.coerceIn(0, 100)
        _uiState.update { it.copy(volume = v) }
        service?.setVolume(v)
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("volume", v)
        }
    }

    fun toggleFavorite(track: TrackItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val nowFav = db.toggleFavorite(track.path)
            val favPaths = db.listFavoritePaths()
            favoritePaths = favPaths
            _uiState.update { s ->
                fun mark(t: TrackItem) = if (t.path == track.path) t.copy(isFavorite = nowFav) else t
                val updatedActive = s.activeTracks.map(::mark)
                val updatedScanned = s.scannedTracks.map(::mark)
                val updatedRecent = s.recentTracks.map(::mark)
                s.copy(
                    currentTrack = s.currentTrack?.let(::mark),
                    activeTracks = updatedActive,
                    scannedTracks = updatedScanned,
                    recentTracks = updatedRecent,
                    searchResults = s.searchResults.map(::mark),
                    queue = s.queue.map(::mark),
                    favoriteTracks = buildFavoriteList(updatedActive, updatedScanned, updatedRecent, favPaths)
                )
            }
            toast("info", if (nowFav) "已加入我喜欢的音乐" else "已取消收藏")
        }
    }

    // ---- Cadence & Metronome ----
    fun setTargetBpm(bpm: Int) {
        val clamped = bpm.coerceIn(120, 220)
        _uiState.update { it.copy(targetBpm = clamped, metronome = it.metronome.copy(bpm = clamped)) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("target_bpm", clamped)
        }
        applyLiveDsp()
    }

    fun addPreset(bpm: Int) {
        val clamped = bpm.coerceIn(120, 220)
        viewModelScope.launch(Dispatchers.IO) {
            db.addPreset(clamped)
            val list = db.listPresets()
            _uiState.update { it.copy(presets = list) }
            toast("success", "已添加预设 $clamped BPM")
        }
    }

    fun deletePreset(bpm: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            db.deletePreset(bpm)
            val list = db.listPresets()
            _uiState.update { it.copy(presets = list) }
        }
    }

    fun setSyncLock(enabled: Boolean) {
        _uiState.update { it.copy(syncLock = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("sync_lock", if (enabled) "1" else "0") }
        applyLiveDsp()
    }

    fun setPitchComp(enabled: Boolean) {
        _uiState.update { it.copy(pitchComp = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("pitch_compensation", if (enabled) "1" else "0") }
        applyLiveDsp()
    }

    fun setSmartOctave(enabled: Boolean) {
        _uiState.update { it.copy(smartOctave = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("smart_octave", if (enabled) "1" else "0") }
        applyLiveDsp()
    }

    fun setMaxStretch(pct: Int) {
        val clamped = pct.coerceIn(10, 40)
        _uiState.update { it.copy(maxStretch = clamped) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("max_stretch", clamped) }
        applyLiveDsp()
    }

    fun setClampOverLimit(enabled: Boolean) {
        _uiState.update { it.copy(clampOverLimit = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("clamp_over_limit", if (enabled) "1" else "0") }
        applyLiveDsp()
    }

    fun nudgeSpeed(deltaPct: Double) {
        _uiState.update { it.copy(manualOffsetPct = (it.manualOffsetPct + deltaPct).coerceIn(-30.0, 30.0)) }
        applyLiveDsp()
    }

    fun resetSpeedNudge() {
        _uiState.update { it.copy(manualOffsetPct = 0.0) }
        applyLiveDsp()
    }

    fun updateMetronome(config: MetronomeConfig) {
        val sanitized = config.copy(bpm = _uiState.value.targetBpm)
        service?.metronome?.updateConfig(sanitized)
        val actual = service?.metronome?.getConfig() ?: sanitized
        _uiState.update { it.copy(metronome = actual) }
    }

    fun applyTappedBpm(bpm: Int) {
        setTargetBpm(bpm.coerceIn(120, 220))
        toast("success", "测速已应用：${bpm.coerceIn(120, 220)} BPM")
    }

    // ---- SALT FX & Sleep Timer ----
    fun setAudioFxPreset(presetId: String) {
        service?.setAudioFxPreset(presetId)
        val updatedFx = service?.getAudioFxConfig()
            ?: _uiState.value.audioFx.copy(presetId = presetId)
        _uiState.update { it.copy(audioFx = updatedFx) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("fx_preset", presetId)
            db.setSetting("eq_custom_bands", updatedFx.bandLevelsMb.joinToString(","))
            db.setSetting("fx_bass", updatedFx.bassStrength)
            db.setSetting("fx_virtualizer", updatedFx.virtualizerStrength)
            db.setSetting("fx_loudness", updatedFx.loudnessGainMb)
            db.setSetting("fx_reverb", updatedFx.reverbPreset)
        }
        val label = when (presetId) {
            "run_bass" -> "跑步低音"
            "vocal_clear" -> "清晰人声"
            "electro_pulse" -> "电音律动"
            "pop" -> "流行"
            "rock" -> "摇滚"
            "classical" -> "古典"
            "acg" -> "ACG"
            "custom" -> "自定义"
            else -> "原声直通"
        }
        toast("info", "SALT FX：$label")
    }

    fun setCustomEqBand(bandIndex: Int, levelMb: Int) {
        service?.setCustomEqBand(bandIndex, levelMb)
        _uiState.update { s ->
            val bands = s.audioFx.bandLevelsMb.toMutableList()
            if (bandIndex in bands.indices) bands[bandIndex] = levelMb.coerceIn(-1500, 1500)
            s.copy(audioFx = s.audioFx.copy(presetId = "custom", bandLevelsMb = bands))
        }
        val savedBands = _uiState.value.audioFx.bandLevelsMb.joinToString(",")
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("fx_preset", "custom")
            db.setSetting("eq_custom_bands", savedBands)
        }
    }

    fun setBassStrength(strength: Int) {
        val v = strength.coerceIn(0, 1000)
        service?.setBassStrength(v)
        _uiState.update { it.copy(audioFx = it.audioFx.copy(bassStrength = v)) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("fx_bass", v) }
    }

    fun setVirtualizerStrength(strength: Int) {
        val v = strength.coerceIn(0, 1000)
        service?.setVirtualizerStrength(v)
        _uiState.update { it.copy(audioFx = it.audioFx.copy(virtualizerStrength = v)) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("fx_virtualizer", v) }
    }

    fun setLoudnessGain(gainMb: Int) {
        val v = gainMb.coerceIn(0, 1500)
        service?.setLoudnessGain(v)
        _uiState.update { it.copy(audioFx = it.audioFx.copy(loudnessGainMb = v)) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("fx_loudness", v) }
    }

    fun setReverbPreset(preset: Int) {
        val v = preset.coerceIn(0, 6)
        service?.setReverbPreset(v)
        _uiState.update { it.copy(audioFx = it.audioFx.copy(reverbPreset = v)) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("fx_reverb", v) }
    }

    fun setFadeInOut(enabled: Boolean) {
        service?.setFadeInOut(enabled)
        _uiState.update { it.copy(audioFx = it.audioFx.copy(fadeInOut = enabled)) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("fade_in_out", if (enabled) "1" else "0") }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        service?.setSleepTimerMinutes(minutes)
        _uiState.update { it.copy(sleepRemainingSec = minutes.coerceAtLeast(0) * 60) }
        toast("info", if (minutes > 0) "已设置 $minutes 分钟后暂停" else "已关闭睡眠定时")
    }

    fun setSleepStopAfterCurrent(enabled: Boolean) {
        service?.setSleepStopAfterCurrent(enabled)
        _uiState.update { it.copy(sleepStopAfterCurrent = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("sleep_stop_after_current", if (enabled) "1" else "0")
        }
    }

    // ---- Library & Local Scan ----
    fun scanLocalMusic() {
        onRequestAudioPermission?.invoke()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val s = _uiState.value
                val scanned = scanner.scanAudioTracks(
                    minDurationSec = s.scanMinDurationSec,
                    blacklistedFolders = s.blacklistedFolders
                )
                val cached = db.getCachedBpms(scanned.map { it.path })
                val hydrated = scanned.map { t ->
                    val hit = cached[t.path]
                    if (hit != null) t.copy(bpm = hit, detectedBpm = hit, status = "ready") else t
                }
                val albums = scanner.groupByAlbum(hydrated)
                val artists = scanner.groupByArtist(hydrated)
                val folders = scanner.groupByFolder(hydrated)
                _uiState.update { cur ->
                    val enriched = hydrated.map { enrichTrack(it, cur) }
                    cur.copy(
                        scannedTracks = enriched,
                        albumGroups = albums,
                        artistGroups = artists,
                        folderGroups = folders,
                        activePlaylistType = "scanned",
                        activePlaylistId = "mediastore",
                        activePlaylistName = "本机音乐",
                        activeTracks = enriched,
                        favoriteTracks = buildFavoriteList(enriched, enriched, cur.recentTracks, favoritePaths)
                    )
                }
                toast("success", "已扫描到 ${scanned.size} 首本机音频")
            } catch (e: Exception) {
                toast("error", "扫描本机音乐失败：${e.message}")
            }
        }
    }

    fun selectLocalPlaylist(id: String) {
        wikiGen.incrementAndGet()
        if (id == "mediastore") {
            _uiState.update { s ->
                s.copy(
                    activePlaylistType = "scanned",
                    activePlaylistId = "mediastore",
                    activePlaylistName = "本机音乐",
                    activeTracks = s.scannedTracks.map { enrichTrack(it, s) }
                )
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            reloadLocalTracksLocked(id.toLongOrNull())
        }
    }

    fun createPlaylist(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) {
            toast("error", "歌单名称不能为空")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val id = db.createPlaylist(clean)
                reloadLocalTracksLocked(id)
                toast("success", "已创建歌单「$clean」")
            }.onFailure {
                toast("error", it.message ?: "创建失败")
            }
        }
    }

    fun renamePlaylist(id: Long, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                db.renamePlaylist(id, name)
                reloadLocalTracksLocked()
            }.onFailure {
                toast("error", it.message ?: "重命名失败")
            }
        }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (db.listPlaylists().size <= 1) {
                toast("error", "至少保留一个本地歌单")
                return@launch
            }
            db.deletePlaylist(id)
            reloadLocalTracksLocked()
            toast("info", "已删除歌单")
        }
    }

    fun updateTrackMetadata(
        track: TrackItem,
        title: String,
        artist: String,
        album: String,
        bpm: Double?
    ) {
        val cleanBpm = bpm?.coerceIn(40.0, 250.0)?.let { (it * 10.0).roundToLong() / 10.0 }
        viewModelScope.launch(Dispatchers.IO) {
            if (track.id != null) {
                db.updateSongMetadata(track.id, title.trim(), artist.trim(), album.trim(), cleanBpm)
            }
            if (cleanBpm != null) {
                db.setCachedBpm(track.path, cleanBpm, "manual")
            }
            _uiState.update { s ->
                fun patch(t: TrackItem): TrackItem {
                    if (t.path != track.path) return t
                    return enrichTrack(
                        t.copy(
                            title = title.trim().ifBlank { t.title },
                            artist = artist.trim().ifBlank { t.artist },
                            album = album.trim(),
                            bpm = cleanBpm ?: t.bpm,
                            status = if (cleanBpm != null) "ready" else t.status
                        ),
                        s
                    )
                }
                s.copy(
                    currentTrack = s.currentTrack?.let(::patch),
                    activeTracks = s.activeTracks.map(::patch),
                    scannedTracks = s.scannedTracks.map(::patch),
                    queue = s.queue.map(::patch),
                    editingTrack = null
                )
            }
            applyLiveDsp()
            toast("success", "已保存曲目信息")
        }
    }

    fun scaleTrackBpm(track: TrackItem, factor: Double) {
        val bpm = track.bpm ?: return
        val scaled = ((bpm * factor).coerceIn(40.0, 250.0) * 10.0).roundToLong() / 10.0
        updateTrackMetadata(track, track.title, track.artist, track.album, scaled)
    }

    fun deleteLocalTracks(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.deleteSongs(ids)
            reloadLocalTracksLocked()
            toast("info", "已移除 ${ids.size} 首曲目")
        }
    }

    fun addTrackToLocalPlaylist(track: TrackItem, playlistId: Long? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val pid = playlistId
                ?: if (_uiState.value.activePlaylistType == "local") {
                    _uiState.value.activePlaylistId.toLongOrNull() ?: db.firstPlaylistId()
                } else {
                    db.firstPlaylistId()
                }
            val cached = db.getCachedBpm(track.path)
            val ready = if (cached != null) track.copy(bpm = cached, detectedBpm = cached, status = "ready") else track
            val added = db.addSongs(pid, listOf(ready))
            val playlists = db.listPlaylists()
            _uiState.update { it.copy(localPlaylists = playlists) }
            if (_uiState.value.activePlaylistType == "local" && _uiState.value.activePlaylistId == pid.toString()) {
                reloadLocalTracksLocked(pid)
            }
            toast(if (added.isNotEmpty()) "success" else "info", if (added.isNotEmpty()) "已加入本地歌单" else "曲目已在歌单中")
        }
    }

    fun toggleFolderBlacklist(folderPath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentlyBlacklisted = folderPath in _uiState.value.blacklistedFolders
            db.setFolderBlacklisted(folderPath, !currentlyBlacklisted)
            val updated = db.listBlacklistedFolders()
            _uiState.update { it.copy(blacklistedFolders = updated) }
            toast("info", if (!currentlyBlacklisted) "已屏蔽文件夹，下次扫描生效" else "已解除屏蔽")
        }
    }

    fun setScanMinDurationSec(sec: Int) {
        val clamped = sec.coerceIn(0, 60)
        _uiState.update { it.copy(scanMinDurationSec = clamped) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("scan_min_duration_sec", clamped)
        }
    }

    // ---- NetEase Auth, Playlists & Discover ----
    fun openQrLogin() {
        qrJob?.cancel()
        _uiState.update {
            it.copy(qrLogin = QrLoginState(visible = true, status = "loading", message = "正在生成二维码…"))
        }
        qrJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val begin = netease.qrLoginBegin()
                val unikey = begin["unikey"] ?: return@launch
                val qrUrl = begin["qr_url"].orEmpty().ifBlank { "https://music.163.com/login?codekey=$unikey" }
                val bmp = runCatching { QrCodeEncoder.qrToBitmap(qrUrl, 360) }.getOrNull()
                _uiState.update {
                    it.copy(
                        qrLogin = QrLoginState(
                            visible = true,
                            status = "waiting",
                            message = "请打开网易云音乐 App 扫码登录",
                            qrBitmap = bmp
                        )
                    )
                }
                while (true) {
                    delay(1600L)
                    val poll = try {
                        netease.qrLoginPoll(unikey)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        continue
                    }
                    val status = poll["status"]?.toString().orEmpty()
                    val msg = poll["message"]?.toString().orEmpty()
                    _uiState.update {
                        it.copy(
                            qrLogin = it.qrLogin.copy(
                                visible = status != "success",
                                status = status,
                                message = msg,
                                nickname = poll["nickname"]?.toString().orEmpty(),
                                avatarUrl = poll["avatar_url"]?.toString().orEmpty()
                            )
                        )
                    }
                    if (status == "expired") break
                    if (status == "success") {
                        val cookieStr = poll["cookie"]?.toString().orEmpty()
                        db.setPluginCookie("netease", cookieStr)
                        val fetched = runCatching { netease.getAccountInfo() }.getOrNull()
                        val acct = if (fetched != null && fetched.loggedIn) {
                            fetched
                        } else {
                            AccountInfo(
                                loggedIn = true,
                                uid = (poll["uid"] as? Number)?.toLong(),
                                nickname = poll["nickname"]?.toString().orEmpty().ifBlank { "网易云用户" },
                                avatarUrl = poll["avatar_url"]?.toString().orEmpty(),
                                vipType = (poll["vip_type"] as? Number)?.toInt() ?: 0
                            )
                        }
                        val nePls = runCatching { netease.listUserPlaylists(acct.uid) }.getOrDefault(emptyList())
                        _uiState.update { it.copy(account = acct, neteasePlaylists = nePls) }
                        toast("success", "已登录网易云账号：${acct.nickname}")
                        break
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(qrLogin = it.qrLogin.copy(status = "error", message = e.message ?: "生成二维码失败"))
                }
                toast("error", e.message ?: "生成二维码失败")
            }
        }
    }

    fun cancelQrLogin() {
        qrJob?.cancel()
        qrJob = null
        _uiState.update { it.copy(qrLogin = QrLoginState(visible = false)) }
    }

    fun loginWithCookie(cookie: String) {
        val trimmed = cookie.trim()
        if (trimmed.isEmpty()) {
            toast("error", "Cookie 不能为空")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            netease.configure(trimmed)
            val info = runCatching { netease.getAccountInfo() }.getOrDefault(AccountInfo(loggedIn = false))
            if (!info.loggedIn) {
                netease.logout()
                toast("error", "Cookie 无效或已过期，请确认包含 MUSIC_U")
                return@launch
            }
            db.setPluginCookie("netease", trimmed)
            val nePls = runCatching { netease.listUserPlaylists(info.uid) }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    account = info,
                    neteasePlaylists = nePls,
                    qrLogin = QrLoginState(visible = false)
                )
            }
            toast("success", "已通过 Cookie 登录：${info.nickname}")
        }
    }

    fun logoutNetEase() {
        qrJob?.cancel()
        netease.logout()
        viewModelScope.launch(Dispatchers.IO) {
            db.setPluginCookie("netease", "")
        }
        _uiState.update {
            it.copy(account = AccountInfo(loggedIn = false), neteasePlaylists = emptyList())
        }
        toast("info", "已退出网易云账号")
    }

    fun refreshNetEasePlaylists() {
        viewModelScope.launch(Dispatchers.IO) {
            val info = runCatching { netease.getAccountInfo() }.getOrDefault(AccountInfo(loggedIn = false))
            val pls = if (info.loggedIn) {
                runCatching { netease.listUserPlaylists(info.uid) }.getOrDefault(emptyList())
            } else emptyList()
            _uiState.update { it.copy(account = info, neteasePlaylists = pls) }
        }
    }

    fun loadNetEasePlaylist(playlistId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val (name, tracks) = netease.importPlaylist(playlistId)
                _uiState.update {
                    it.copy(
                        activePlaylistType = "netease",
                        activePlaylistId = playlistId,
                        activePlaylistName = name,
                        selectedTab = MainTab.LIBRARY,
                        librarySubTab = LibrarySubTab.SONGS
                    )
                }
                hydrateWikiBpms(tracks)
                toast("success", "已载入「$name」（${tracks.size} 首）")
            } catch (e: Exception) {
                toast("error", e.message ?: "载入歌单失败")
            }
        }
    }

    fun saveNetEasePlaylistToLocal(playlistId: String, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val (plName, tracks) = netease.importPlaylist(playlistId)
                val targetName = name.ifBlank { plName }
                val localId = runCatching { db.createPlaylist(targetName) }.getOrDefault(db.firstPlaylistId())
                val cached = db.getCachedBpms(tracks.map { it.path })
                val hydrated = tracks.map { t ->
                    val bpm = cached[t.path]
                    if (bpm != null) t.copy(bpm = bpm, detectedBpm = bpm, status = "ready") else t
                }
                db.addSongs(localId, hydrated)
                reloadLocalTracksLocked(localId)
                toast("success", "已保存 ${tracks.size} 首曲目到本地歌单")
            } catch (e: Exception) {
                toast("error", e.message ?: "保存歌单失败")
            }
        }
    }

    fun loadNetEaseDiscover(category: String) {
        _uiState.update { it.copy(discoverLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val payload = netease.getHomeRecommendations(playlistLimit = 18, songLimit = 20, category = category)
                val cached = db.getCachedBpms(payload.songs.map { it.path })
                val songs = payload.songs.map { s ->
                    val bpm = cached[s.path]
                    val base = if (bpm != null) s.copy(bpm = bpm, detectedBpm = bpm, status = "ready") else s
                    base.copy(isFavorite = base.path in favoritePaths)
                }
                _uiState.update {
                    it.copy(
                        discover = payload.copy(songs = songs),
                        discoverLoading = false
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(discoverLoading = false) }
                toast("error", e.message ?: "加载发现推荐失败")
            }
        }
    }

    fun searchNetEase(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) {
            _uiState.update { it.copy(searchKeyword = "", searchResults = emptyList(), searchLoading = false) }
            return
        }
        _uiState.update { it.copy(searchKeyword = kw, searchLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            db.addSearchHistory(kw)
            val hist = db.listSearchHistory(15)
            val tracks = runCatching { netease.search(kw, 30) }.getOrDefault(emptyList())
            val cached = db.getCachedBpms(tracks.map { it.path })
            val enriched = tracks.map { t ->
                val bpm = cached[t.path]
                val base = if (bpm != null) t.copy(bpm = bpm, status = "ready") else t
                base.copy(isFavorite = base.path in favoritePaths)
            }
            _uiState.update {
                it.copy(
                    searchResults = enriched,
                    searchHistory = hist,
                    searchLoading = false
                )
            }
        }
    }

    fun loadNetEaseHot() {
        _uiState.update { it.copy(searchKeyword = "热歌榜", searchLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = runCatching { netease.getFeatured(30) }.getOrDefault(emptyList())
            val cached = db.getCachedBpms(tracks.map { it.path })
            val enriched = tracks.map { t ->
                val bpm = cached[t.path]
                val base = if (bpm != null) t.copy(bpm = bpm, status = "ready") else t
                base.copy(isFavorite = base.path in favoritePaths)
            }
            _uiState.update { it.copy(searchResults = enriched, searchLoading = false) }
        }
    }

    // ---- Lyrics & Floating Lyrics ----
    private fun loadLyricsForTrack(track: TrackItem) {
        lyricJob?.cancel()
        lyricJob = viewModelScope.launch(Dispatchers.IO) {
            val payload = if (track.sourceId == "netease" && !track.remoteId.isNullOrBlank()) {
                runCatching { netease.getLyrics(track.remoteId, track.path) }
                    .getOrDefault(LyricsPayload(track.path))
            } else {
                val raw = scanner.loadLocalLyrics(track.localPath)
                val lines = NetEaseClient.parseLyrics(raw, null, null)
                LyricsPayload(track.path, if (lines.isNotEmpty()) "local" else "none", false, lines)
            }
            if (_uiState.value.currentTrack?.path == track.path) {
                lastFloatingLineIdx = -1
                _uiState.update { it.copy(lyrics = payload) }
                if (payload.lines.isNotEmpty()) {
                    maybeUpdateFloatingLyric(_positionState.value.positionMs)
                }
            }
        }
    }

    fun setLyricFontSize(sp: Int) {
        val v = sp.coerceIn(14, 30)
        _uiState.update { it.copy(lyricFontSizeSp = v) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("lyric_font_size", v) }
    }

    fun setLyricAlignCenter(enabled: Boolean) {
        _uiState.update { it.copy(lyricAlignCenter = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("lyric_align_center", if (enabled) "1" else "0") }
    }

    fun setShowLyricTranslation(enabled: Boolean) {
        _uiState.update { it.copy(showLyricTranslation = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("show_lyric_translation", if (enabled) "1" else "0") }
    }

    fun setShowLyricRomaji(enabled: Boolean) {
        _uiState.update { it.copy(showLyricRomaji = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("show_lyric_romaji", if (enabled) "1" else "0") }
    }

    fun setFloatingLyricsEnabled(enabled: Boolean) {
        if (enabled && !Settings.canDrawOverlays(appContext)) {
            toast("info", "请先授予悬浮窗权限")
            openOverlayPermissionSettings()
            return
        }
        _uiState.update { it.copy(floatingLyricsEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setSetting("floating_lyrics_enabled", if (enabled) "1" else "0")
        }
        if (enabled) {
            FloatingLyricsService.start(appContext)
            lastFloatingLineIdx = -1
            maybeUpdateFloatingLyric(_positionState.value.positionMs)
        } else {
            FloatingLyricsService.stop(appContext)
        }
    }

    // ---- Theme & Dynamic Palette ----
    fun setThemeMode(mode: AppThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("theme_mode", mode.id) }
    }

    fun setAccentPreset(preset: AccentPreset) {
        _uiState.update { it.copy(accentPreset = preset) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("accent_preset", preset.id) }
    }

    fun setDynamicFlow(enabled: Boolean) {
        _uiState.update { it.copy(dynamicFlow = enabled) }
        viewModelScope.launch(Dispatchers.IO) { db.setSetting("dynamic_flow", if (enabled) "1" else "0") }
    }

    fun updateAlbumPalette(primaryArgb: Long, secondaryArgb: Long) {
        _uiState.update {
            if (it.palettePrimaryArgb == primaryArgb && it.paletteSecondaryArgb == secondaryArgb) {
                it
            } else {
                it.copy(palettePrimaryArgb = primaryArgb, paletteSecondaryArgb = secondaryArgb)
            }
        }
    }

    // ---- Cache & System ----
    fun refreshCacheInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            val info = runCatching { cacheManager.getCacheInfo() }.getOrNull() ?: return@launch
            _uiState.update { it.copy(cacheInfo = info) }
        }
    }

    fun switchCacheLocation(location: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = cacheManager.switchCacheLocation(location)
            val info = cacheManager.getCacheInfo()
            _uiState.update { it.copy(cacheInfo = info) }
            toast("success", msg)
        }
    }

    fun setCachePolicy(maxMb: Int, autoClean: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = cacheManager.setCachePolicy(maxMb, autoClean)
            val info = cacheManager.getCacheInfo()
            _uiState.update { it.copy(cacheInfo = info) }
            if (removed > 0) {
                toast("info", "策略已保存，自动清理 $removed 个最旧缓存文件")
            } else {
                toast("success", "缓存策略已更新")
            }
        }
    }

    fun deleteCacheFiles(names: List<String>) {
        if (names.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val removed = cacheManager.deleteFiles(names)
            val info = cacheManager.getCacheInfo()
            _uiState.update { it.copy(cacheInfo = info) }
            toast("info", "已删除 $removed 个缓存文件")
        }
    }

    fun keepOnlyCacheFiles(names: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val (kept, removed) = cacheManager.keepOnlyFiles(names)
            val info = cacheManager.getCacheInfo()
            _uiState.update { it.copy(cacheInfo = info) }
            toast("success", "已保留 $kept 个文件，清理 $removed 个")
        }
    }

    fun clearAllAudioCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = cacheManager.clearAllAudioCache()
            val info = cacheManager.getCacheInfo()
            _uiState.update { it.copy(cacheInfo = info) }
            toast("info", "已清空 $removed 个音频缓存文件")
        }
    }

    fun clearBpmCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = cacheManager.clearBpmCache()
            val info = cacheManager.getCacheInfo()
            _uiState.update { it.copy(cacheInfo = info) }
            toast("info", "已清空 $removed 条 BPM 缓存")
        }
    }

    fun openBatterySettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${appContext.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }.onFailure {
            runCatching {
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(fallback)
            }
        }
    }

    fun openOverlayPermissionSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
    }
}
