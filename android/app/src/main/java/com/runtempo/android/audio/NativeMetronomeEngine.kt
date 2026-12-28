package com.runtempo.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import com.runtempo.android.model.MetronomeConfig
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * 原生低延迟节拍器引擎（运行于前台媒体服务线程，锁屏息屏跑步时依然精准打点）。
 * - 预合成并缓存重拍/轻拍 PCM 缓冲，仅在 sound/volume/accent 变化时重建
 * - 循环内零每拍分配，复用静音缓冲分块写入
 * - 使用 Double 分数样本累加器消除奇数 BPM（如 173 / 177）的累积漂移
 */
class NativeMetronomeEngine(
    private val onBeat: (beatIndex: Int, isAccent: Boolean) -> Unit = { _, _ -> }
) {
    companion object {
        private const val SAMPLE_RATE = 44100
        private const val SILENCE_CHUNK_SAMPLES = 1024
    }

    private class ClickCache(
        val sound: String,
        val volume: Int,
        val accent: Int,
        val accentBuffer: ShortArray,
        val normalBuffer: ShortArray
    )

    @Volatile
    private var config = MetronomeConfig()

    @Volatile
    private var clickCache: ClickCache = buildCache(MetronomeConfig())

    @Volatile
    private var musicPlaying = false

    @Volatile
    private var running = false

    private var workerThread: Thread? = null
    private val lock = Any()

    fun getConfig(): MetronomeConfig = config

    fun isActivelyTicking(): Boolean =
        config.enabled && (!config.followPlayback || musicPlaying)

    fun updateConfig(next: MetronomeConfig) {
        val sanitized = next.copy(
            bpm = next.bpm.coerceIn(120, 220),
            volume = next.volume.coerceIn(0, 100),
            accent = if (next.accent in listOf(0, 2, 4)) next.accent else 2,
            sound = if (next.sound in listOf("woodblock", "tick", "kick")) next.sound else "woodblock"
        )
        val cached = clickCache
        if (cached.sound != sanitized.sound ||
            cached.volume != sanitized.volume ||
            cached.accent != sanitized.accent
        ) {
            clickCache = buildCache(sanitized)
        }
        config = sanitized
        syncThreadState()
    }

    fun setBpm(bpm: Int) {
        config = config.copy(bpm = bpm.coerceIn(120, 220))
    }

    fun setMusicPlaying(playing: Boolean) {
        musicPlaying = playing
        syncThreadState()
    }

    private fun syncThreadState() {
        synchronized(lock) {
            if (isActivelyTicking()) {
                if (!running) startLocked()
            } else {
                stopLocked()
            }
        }
    }

    private fun startLocked() {
        running = true
        val t = Thread({ loopAudio() }, "RunTempo-NativeMetronome")
        t.start()
        workerThread = t
    }

    private fun stopLocked() {
        running = false
        workerThread?.interrupt()
        workerThread = null
    }

    fun destroy() {
        synchronized(lock) { stopLocked() }
    }

    private fun buildCache(cfg: MetronomeConfig): ClickCache {
        val baseGain = cfg.volume / 100f
        return ClickCache(
            sound = cfg.sound,
            volume = cfg.volume,
            accent = cfg.accent,
            accentBuffer = synthClick(cfg.sound, isAccent = true, gain = baseGain),
            normalBuffer = synthClick(cfg.sound, isAccent = false, gain = baseGain * 0.72f)
        )
    }

    private fun synthClick(sound: String, isAccent: Boolean, gain: Float): ShortArray {
        val durationMs = when (sound) {
            "kick" -> 115
            "tick" -> 32
            else -> 65
        }
        val samples = (SAMPLE_RATE * durationMs) / 1000
        val out = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toDouble() / SAMPLE_RATE
            val wave = when (sound) {
                "kick" -> {
                    val fStart = if (isAccent) 168.0 else 135.0
                    val fEnd = 48.0
                    val freq = fEnd + (fStart - fEnd) * exp(-t * 28.0)
                    sin(2.0 * PI * freq * t) * exp(-t * 20.0)
                }
                "tick" -> {
                    val freq = if (isAccent) 1980.0 else 1320.0
                    (sin(2.0 * PI * freq * t) + 0.25 * sin(4.0 * PI * freq * t)) * exp(-t * 140.0)
                }
                else -> {
                    val freq = if (isAccent) 1180.0 else 840.0
                    (sin(2.0 * PI * freq * t) + 0.35 * sin(2.0 * PI * freq * 1.52 * t)) * exp(-t * 58.0)
                }
            }
            val scaled = (wave * gain * 26000.0).coerceIn(-32767.0, 32767.0)
            out[i] = scaled.toInt().toShort()
        }
        return out
    }

    private fun loopAudio() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val builder = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }

        val track = runCatching { builder.build() }.getOrNull() ?: return
        val silenceChunk = ShortArray(SILENCE_CHUNK_SAMPLES)
        try {
            track.play()
            var beatIdx = 0
            var sampleError = 0.0

            while (running && isActivelyTicking()) {
                val cfg = config
                val cache = clickCache
                val isAccent = cfg.accent > 0 && (beatIdx % cfg.accent == 0)
                val click = if (isAccent) cache.accentBuffer else cache.normalBuffer

                val exactSamples = (SAMPLE_RATE * 60.0 / cfg.bpm.coerceIn(120, 220)) + sampleError
                val totalBeatSamples = exactSamples.toInt().coerceAtLeast(1)
                sampleError = exactSamples - totalBeatSamples

                onBeat(beatIdx, isAccent)

                val clickCount = min(click.size, totalBeatSamples)
                if (clickCount > 0) {
                    val res = track.write(click, 0, clickCount)
                    if (res < 0) break
                }

                var remaining = totalBeatSamples - clickCount
                while (remaining > 0 && running && isActivelyTicking()) {
                    val writeCount = min(remaining, SILENCE_CHUNK_SAMPLES)
                    val res = track.write(silenceChunk, 0, writeCount)
                    if (res < 0) {
                        remaining = -1
                        break
                    }
                    remaining -= writeCount
                }
                if (remaining < 0) break
                beatIdx++
            }
        } catch (_: InterruptedException) {
            // Normal stop
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
