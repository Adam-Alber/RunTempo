package com.runtempo.android.audio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.runtempo.android.MainActivity
import com.runtempo.android.R
import com.runtempo.android.model.AudioFxConfig
import com.runtempo.android.model.PlaybackResolution
import com.runtempo.android.model.TrackItem
import okhttp3.OkHttpClient
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin

/**
 * Media3 前台播放服务：支持锁屏/通知栏/蓝牙耳机控制、实时保调变速（Sonic）、
 * SALT FX 音效、平滑淡入淡出、频谱采集与原生息屏节拍器。
 */
@OptIn(UnstableApi::class)
class RunTempoPlaybackService : MediaSessionService() {

    interface PlaybackCallbacks {
        fun onPositionTick(positionMs: Long, durationMs: Long, playing: Boolean)
        fun onTrackEnded()
        fun onPlayerError(message: String)
        fun onMetronomeBeat(beatIndex: Int, isAccent: Boolean)
        fun onSleepTimerTick(remainingSec: Int)
        fun onSleepStopAfterCurrentTriggered() {}
        fun onSkipRequest(step: Int)
        fun onSpectrumUpdate(bars: FloatArray) {}
    }

    inner class LocalBinder : Binder() {
        fun getService(): RunTempoPlaybackService = this@RunTempoPlaybackService
    }

    companion object {
        private const val SPECTRUM_BAR_COUNT = 16
        private const val SPECTRUM_INTERVAL_MS = 50L
        private const val POS_TICK_PLAYING_MS = 250L
        private const val POS_TICK_IDLE_MS = 1000L
        private const val FADE_IN_MS = 250L
        private const val FADE_OUT_MS = 200L
        private const val FADE_STEP_MS = 16L
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fxController = AudioFxController()
    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var okHttpDataSourceFactory: OkHttpDataSource.Factory
    lateinit var metronome: NativeMetronomeEngine
        private set

    var callbacks: PlaybackCallbacks? = null

    private var currentSpeed = 1.0f
    private var currentPitchComp = true
    private var sleepRemainingSec = 0
    private var sleepStopAfterCurrent = false

    private var fadeInOut = true
    private var targetVolume = 0.85f
    private var volumeFadeRunnable: Runnable? = null
    private var isFadingOutToPause = false

    private var visualizer: Visualizer? = null
    private var visualizerFailed = false
    private var lastSpectrumEmitMs = 0L
    private val spectrumBars = FloatArray(SPECTRUM_BAR_COUNT)
    private var currentAudioSessionId = 0
    private var fallbackPhase = 0.0

    private val posTickRunnable = object : Runnable {
        override fun run() {
            if (::player.isInitialized) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                val playing = player.isPlaying
                callbacks?.onPositionTick(pos, dur, playing)
                mainHandler.postDelayed(this, if (playing) POS_TICK_PLAYING_MS else POS_TICK_IDLE_MS)
            } else {
                mainHandler.postDelayed(this, POS_TICK_IDLE_MS)
            }
        }
    }

    private val sleepTickRunnable = object : Runnable {
        override fun run() {
            if (sleepRemainingSec <= 0) {
                callbacks?.onSleepTimerTick(0)
                return
            }
            sleepRemainingSec--
            callbacks?.onSleepTimerTick(sleepRemainingSec)
            if (sleepRemainingSec == 0) {
                if (::player.isInitialized) {
                    cancelVolumeFade()
                    player.pause()
                    player.volume = targetVolume
                }
                metronome.setMusicPlaying(false)
            } else {
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val spectrumFallbackRunnable = object : Runnable {
        override fun run() {
            if (!::player.isInitialized || !player.isPlaying) {
                emitZeroSpectrum()
                return
            }
            fallbackPhase += 0.14
            for (i in 0 until SPECTRUM_BAR_COUNT) {
                val wave = 0.5 + 0.5 * sin(fallbackPhase + i * 0.45)
                val taper = 1.0 - (abs(i - (SPECTRUM_BAR_COUNT - 1) / 2.0) / SPECTRUM_BAR_COUNT) * 0.55
                spectrumBars[i] = (0.04 + 0.10 * wave * taper).toFloat().coerceIn(0f, 1f)
            }
            callbacks?.onSpectrumUpdate(spectrumBars.copyOf())
            mainHandler.postDelayed(this, SPECTRUM_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        metronome = NativeMetronomeEngine { idx, accent ->
            callbacks?.onMetronomeBeat(idx, accent)
        }

        val okHttp = OkHttpClient.Builder()
            .followRedirects(true)
            .build()
        okHttpDataSourceFactory = OkHttpDataSource.Factory(okHttp)
        val dataSourceFactory = DefaultDataSource.Factory(this, okHttpDataSourceFactory)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.volume = targetVolume

        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                currentAudioSessionId = audioSessionId
                fxController.attach(audioSessionId)
                visualizerFailed = false
                if (player.isPlaying) {
                    startSpectrumCapture()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                metronome.setMusicPlaying(isPlaying)
                if (isPlaying) {
                    startSpectrumCapture()
                } else {
                    stopSpectrumCapture()
                }
                callbacks?.onPositionTick(
                    player.currentPosition.coerceAtLeast(0L),
                    player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L,
                    isPlaying
                )
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (sleepStopAfterCurrent) {
                        sleepStopAfterCurrent = false
                        cancelVolumeFade()
                        player.pause()
                        player.volume = targetVolume
                        stopSpectrumCapture()
                        callbacks?.onSleepStopAfterCurrentTriggered()
                    } else {
                        callbacks?.onTrackEnded()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                stopSpectrumCapture()
                callbacks?.onPlayerError(formatPlayerError(error))
            }
        })

        val sessionPlayer = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                    )
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = true

            override fun hasPreviousMediaItem(): Boolean = true

            override fun seekToNext() {
                callbacks?.onSkipRequest(1)
            }

            override fun seekToNextMediaItem() {
                callbacks?.onSkipRequest(1)
            }

            override fun seekToPrevious() {
                callbacks?.onSkipRequest(-1)
            }

            override fun seekToPreviousMediaItem() {
                callbacks?.onSkipRequest(-1)
            }
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(openAppIntent)
            .build()

        mainHandler.post(posTickRunnable)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                "runtempo_playback",
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm?.createNotificationChannel(ch)
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == SERVICE_INTERFACE) {
            super.onBind(intent)
        } else {
            binder
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    fun playMedia(
        track: TrackItem,
        resolution: PlaybackResolution?,
        speed: Double,
        pitchComp: Boolean,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true
    ) {
        mainHandler.post {
            if (!::player.isInitialized) return@post
            val uriString = resolution?.url ?: track.path
            val isLocal = uriString.startsWith("file://") ||
                uriString.startsWith("content://") ||
                uriString.startsWith("/")

            val headers = if (!isLocal && resolution != null && resolution.headers.isNotEmpty()) {
                resolution.headers
            } else {
                emptyMap()
            }
            okHttpDataSourceFactory.setDefaultRequestProperties(headers)

            val uri = if (uriString.startsWith("/")) {
                Uri.fromFile(File(uriString))
            } else {
                Uri.parse(uriString)
            }

            val metadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .apply {
                    if (track.coverUrl.startsWith("http")) {
                        setArtworkUri(Uri.parse(track.coverUrl))
                    }
                }
                .build()

            val item = MediaItem.Builder()
                .setUri(uri)
                .setMediaId(track.path)
                .setMediaMetadata(metadata)
                .build()

            cancelVolumeFade()
            if (autoPlay && fadeInOut) {
                player.volume = 0f
            } else {
                player.volume = targetVolume
            }

            player.setMediaItem(item, startPositionMs.coerceAtLeast(0L))
            currentSpeed = speed.toFloat().coerceIn(0.5f, 2.0f)
            currentPitchComp = pitchComp
            val pitch = if (pitchComp) 1.0f else currentSpeed
            player.playbackParameters = PlaybackParameters(currentSpeed, pitch)
            player.prepare()
            player.playWhenReady = autoPlay

            if (autoPlay && fadeInOut) {
                startVolumeFade(targetVolume, FADE_IN_MS)
            }
        }
    }

    fun replayCurrent() {
        mainHandler.post {
            if (!::player.isInitialized) return@post
            cancelVolumeFade()
            player.seekTo(0L)
            if (fadeInOut) {
                player.volume = 0f
                player.play()
                startVolumeFade(targetVolume, FADE_IN_MS)
            } else {
                player.volume = targetVolume
                player.play()
            }
        }
    }

    fun applyPlaybackRate(speed: Double, pitchComp: Boolean) {
        mainHandler.post {
            if (!::player.isInitialized) return@post
            currentSpeed = speed.toFloat().coerceIn(0.5f, 2.0f)
            currentPitchComp = pitchComp
            val pitch = if (pitchComp) 1.0f else currentSpeed
            player.playbackParameters = PlaybackParameters(currentSpeed, pitch)
        }
    }

    fun togglePlay() {
        mainHandler.post {
            if (!::player.isInitialized) return@post
            if (player.isPlaying && !isFadingOutToPause) {
                if (fadeInOut) {
                    isFadingOutToPause = true
                    startVolumeFade(0f, FADE_OUT_MS) {
                        isFadingOutToPause = false
                        if (::player.isInitialized) {
                            player.pause()
                            player.volume = targetVolume
                        }
                    }
                } else {
                    player.pause()
                }
            } else {
                val resumingFromFade = isFadingOutToPause
                cancelVolumeFade()
                if (fadeInOut) {
                    if (!resumingFromFade) {
                        player.volume = 0f
                    }
                    player.play()
                    startVolumeFade(targetVolume, FADE_IN_MS)
                } else {
                    player.volume = targetVolume
                    player.play()
                }
            }
        }
    }

    fun seekTo(ms: Long) {
        mainHandler.post {
            if (!::player.isInitialized) return@post
            player.seekTo(ms.coerceAtLeast(0L))
        }
    }

    fun setVolume(vol0to100: Int) {
        mainHandler.post {
            targetVolume = (vol0to100.coerceIn(0, 100) / 100f)
            if (::player.isInitialized && !isFadingOutToPause) {
                cancelVolumeFade()
                player.volume = targetVolume
            }
        }
    }

    fun setFadeInOut(enabled: Boolean) {
        mainHandler.post {
            fadeInOut = enabled
            if (!enabled) {
                val wasFadingOut = isFadingOutToPause
                cancelVolumeFade()
                if (::player.isInitialized) {
                    if (wasFadingOut) player.pause()
                    player.volume = targetVolume
                }
            }
        }
    }

    fun applyAudioFxConfig(config: AudioFxConfig) {
        mainHandler.post {
            fadeInOut = config.fadeInOut
            fxController.applyConfig(config)
        }
    }

    fun setAudioFxPreset(presetId: String) {
        mainHandler.post {
            fxController.applyPreset(presetId)
        }
    }

    fun setCustomEqBand(bandIndex: Int, levelMb: Int) {
        mainHandler.post {
            fxController.setCustomBandLevel(bandIndex, levelMb)
        }
    }

    fun setBassStrength(strength: Int) {
        mainHandler.post {
            fxController.setBassStrength(strength)
        }
    }

    fun setVirtualizerStrength(strength: Int) {
        mainHandler.post {
            fxController.setVirtualizerStrength(strength)
        }
    }

    fun setLoudnessGain(gainMb: Int) {
        mainHandler.post {
            fxController.setLoudnessGain(gainMb)
        }
    }

    fun setReverbPreset(preset: Int) {
        mainHandler.post {
            fxController.setReverbPreset(preset)
        }
    }

    fun getAudioFxConfig(): AudioFxConfig = fxController.getConfig().copy(fadeInOut = fadeInOut)

    fun setSleepTimerMinutes(minutes: Int) {
        mainHandler.post {
            mainHandler.removeCallbacks(sleepTickRunnable)
            sleepRemainingSec = (minutes.coerceAtLeast(0)) * 60
            callbacks?.onSleepTimerTick(sleepRemainingSec)
            if (sleepRemainingSec > 0) {
                mainHandler.postDelayed(sleepTickRunnable, 1000L)
            }
        }
    }

    fun setSleepStopAfterCurrent(enabled: Boolean) {
        mainHandler.post {
            sleepStopAfterCurrent = enabled
        }
    }

    fun getPositionMs(): Long = if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
    fun getDurationMs(): Long = if (::player.isInitialized) player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L else 0L
    fun isPlaying(): Boolean = ::player.isInitialized && player.isPlaying

    private fun cancelVolumeFade() {
        volumeFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        volumeFadeRunnable = null
        isFadingOutToPause = false
    }

    private fun startVolumeFade(toVolume: Float, durationMs: Long, onDone: (() -> Unit)? = null) {
        volumeFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        if (!::player.isInitialized) return
        val startVol = player.volume
        val startTime = SystemClock.uptimeMillis()
        val target = toVolume.coerceIn(0f, 1f)

        val runnable = object : Runnable {
            override fun run() {
                if (!::player.isInitialized) {
                    volumeFadeRunnable = null
                    return
                }
                val elapsed = SystemClock.uptimeMillis() - startTime
                val fraction = (elapsed.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                player.volume = startVol + (target - startVol) * fraction
                if (fraction < 1f) {
                    mainHandler.postDelayed(this, FADE_STEP_MS)
                } else {
                    volumeFadeRunnable = null
                    onDone?.invoke()
                }
            }
        }
        volumeFadeRunnable = runnable
        mainHandler.post(runnable)
    }

    private fun startSpectrumCapture() {
        mainHandler.removeCallbacks(spectrumFallbackRunnable)
        if (!::player.isInitialized || !player.isPlaying) return

        val sessionId = currentAudioSessionId.takeIf { it > 0 }
            ?: runCatching { player.audioSessionId }.getOrDefault(0)

        if (!visualizerFailed && sessionId > 0) {
            val attached = runCatching {
                if (visualizer == null) {
                    val range = Visualizer.getCaptureSizeRange()
                    val captureSize = (if (range[1] >= 256) 256 else range[0]).coerceAtLeast(128)
                    val vz = Visualizer(sessionId)
                    vz.captureSize = captureSize
                    vz.setDataCaptureListener(
                        object : Visualizer.OnDataCaptureListener {
                            override fun onWaveFormDataCapture(
                                visualizer: Visualizer?,
                                waveform: ByteArray?,
                                samplingRate: Int
                            ) = Unit

                            override fun onFftDataCapture(
                                visualizer: Visualizer?,
                                fft: ByteArray?,
                                samplingRate: Int
                            ) {
                                if (fft == null || fft.size < 4) return
                                val now = SystemClock.uptimeMillis()
                                if (now - lastSpectrumEmitMs < SPECTRUM_INTERVAL_MS) return
                                lastSpectrumEmitMs = now
                                updateBarsFromFft(fft)
                                val snapshot = spectrumBars.copyOf()
                                mainHandler.post {
                                    if (::player.isInitialized && player.isPlaying) {
                                        callbacks?.onSpectrumUpdate(snapshot)
                                    }
                                }
                            }
                        },
                        (Visualizer.getMaxCaptureRate() / 2).coerceAtLeast(10000),
                        false,
                        true
                    )
                    visualizer = vz
                }
                visualizer?.enabled = true
                true
            }.getOrDefault(false)

            if (attached) return
            visualizerFailed = true
            releaseVisualizer()
        }

        mainHandler.post(spectrumFallbackRunnable)
    }

    private fun updateBarsFromFft(fft: ByteArray) {
        val bins = fft.size / 2
        val maxUsableBin = (bins - 1).coerceAtLeast(1)
        val groupSize = (maxUsableBin / SPECTRUM_BAR_COUNT).coerceAtLeast(1)
        for (i in 0 until SPECTRUM_BAR_COUNT) {
            val startBin = (i * groupSize + 1).coerceAtMost(maxUsableBin)
            val endBin = (startBin + groupSize).coerceAtMost(bins)
            var sum = 0.0
            var count = 0
            for (b in startBin until endBin) {
                val reIdx = b * 2
                val imIdx = reIdx + 1
                if (imIdx >= fft.size) break
                val re = fft[reIdx].toDouble()
                val im = fft[imIdx].toDouble()
                sum += hypot(re, im)
                count++
            }
            val avg = if (count > 0) sum / count else 0.0
            val normalized = (ln(1.0 + avg * 0.45) / ln(1.0 + 48.0)).toFloat().coerceIn(0f, 1f)
            spectrumBars[i] = spectrumBars[i] * 0.45f + normalized * 0.55f
        }
    }

    private fun stopSpectrumCapture() {
        mainHandler.removeCallbacks(spectrumFallbackRunnable)
        runCatching { visualizer?.enabled = false }
        emitZeroSpectrum()
    }

    private fun emitZeroSpectrum() {
        var hadNonZero = false
        for (i in spectrumBars.indices) {
            if (spectrumBars[i] > 0.001f) hadNonZero = true
            spectrumBars[i] = 0f
        }
        if (hadNonZero) {
            callbacks?.onSpectrumUpdate(FloatArray(SPECTRUM_BAR_COUNT))
        }
    }

    private fun releaseVisualizer() {
        runCatching { visualizer?.enabled = false }
        runCatching { visualizer?.release() }
        visualizer = null
    }

    private fun formatPlayerError(error: PlaybackException): String {
        val cause = error.cause
        return when (cause) {
            is HttpDataSource.InvalidResponseCodeException -> {
                val code = cause.responseCode
                when (code) {
                    403 -> "音频访问被拒绝 (HTTP 403)，链接可能已过期"
                    404 -> "音频资源不存在 (HTTP 404)"
                    416 -> "音频分片范围无效 (HTTP 416)"
                    in 500..599 -> "音频服务器异常 (HTTP $code)"
                    else -> "音频请求失败 (HTTP $code)"
                }
            }
            is HttpDataSource.HttpDataSourceException -> "网络连接异常，无法加载音频流"
            else -> when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "网络连接超时，请检查网络"
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "本地音频文件不存在或已被移除"
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FAILED -> "音频解码失败，格式可能不受支持"
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "不支持的音频容器格式"
                else -> error.localizedMessage?.takeIf { it.isNotBlank() } ?: "音频播放失败 (${error.errorCodeName})"
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        cancelVolumeFade()
        releaseVisualizer()
        fxController.release()
        if (::metronome.isInitialized) metronome.destroy()
        mediaSession?.release()
        mediaSession = null
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }
}
