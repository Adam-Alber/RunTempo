package com.runtempo.android.audio

import com.runtempo.android.model.RateResult
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 实时保调变速倍率规划器（与桌面端 RunTempo/audio_engine.py 算法 1:1 保持一致）。
 */
object CadenceEngine {

    const val MIN_TARGET_BPM = 120
    const val MAX_TARGET_BPM = 220
    const val MIN_SONG_BPM = 40.0
    const val MAX_SONG_BPM = 250.0
    const val MIN_MAX_STRETCH = 10
    const val MAX_MAX_STRETCH = 40
    const val MIN_RATE = 0.5
    const val MAX_RATE = 2.0

    private const val MIN_TAP_BPM = 40
    private const val MAX_TAP_BPM = 240
    private const val MIN_TAP_INTERVAL_MS = 180L
    private const val MAX_TAP_INTERVAL_MS = 2000L
    private const val MAX_TAP_INTERVAL_COUNT = 11

    fun planStretch(
        songBpm: Double,
        targetBpm: Double,
        smart: Boolean = true
    ): Pair<Double, Double> {
        require(songBpm > 0.0 && targetBpm > 0.0) { "BPM 必须大于 0" }
        val multipliers = if (smart) doubleArrayOf(0.5, 1.0, 2.0) else doubleArrayOf(1.0)
        var bestMult = 1.0
        var bestRate = targetBpm / songBpm
        var bestCost = Double.POSITIVE_INFINITY

        for (m in multipliers) {
            val rate = targetBpm / (songBpm * m)
            val cost = abs(ln(rate))
            if (cost < bestCost) {
                bestCost = cost
                bestMult = m
                bestRate = rate
            }
        }
        return bestMult to bestRate
    }

    fun stretchPercent(rate: Double): Double = (rate - 1.0) * 100.0

    fun withinLimit(rate: Double, maxPct: Double): Boolean =
        abs(stretchPercent(rate)) <= maxPct + 1e-6

    fun computePlaybackRate(
        songBpm: Double?,
        targetBpm: Double,
        maxPct: Double,
        smart: Boolean = true,
        syncLock: Boolean = true,
        clampOverLimit: Boolean = false,
        manualOffsetPct: Double = 0.0
    ): RateResult {
        val mult: Double
        val baseRate: Double
        val overLimit: Boolean

        if (!syncLock || songBpm == null || songBpm <= 0.0) {
            mult = 1.0
            baseRate = 1.0
            overLimit = false
        } else {
            val planned = planStretch(songBpm, targetBpm, smart = smart)
            mult = planned.first
            val rate = planned.second
            overLimit = !withinLimit(rate, maxPct)
            baseRate = if (overLimit) {
                if (clampOverLimit) {
                    val lo = 1.0 - maxPct / 100.0
                    val hi = 1.0 + maxPct / 100.0
                    max(lo, min(hi, rate))
                } else {
                    1.0
                }
            } else {
                rate
            }
        }

        val rawFinal = baseRate * (1.0 + manualOffsetPct / 100.0)
        val clamped = max(MIN_RATE, min(MAX_RATE, rawFinal))
        val rounded = (clamped * 10000.0).roundToLong() / 10000.0
        return RateResult(multiplier = mult, rate = rounded, overLimit = overLimit)
    }

    /**
     * 根据连续点击时间戳估算实时 BPM：
     * - 忽略 < 180ms 的误触抖动间隔
     * - 间隔 > 2000ms 时重置序列
     * - 使用近期有效间隔的中位数抑制单次失误
     * - 返回 40..240 之间的整数 BPM；有效点击不足 2 次时返回 null
     */
    fun estimateTapBpm(tapTimestampsMs: List<Long>): Int? {
        if (tapTimestampsMs.size < 2) return null

        val intervals = ArrayList<Long>(MAX_TAP_INTERVAL_COUNT)
        var lastValidTs: Long? = null

        for (ts in tapTimestampsMs) {
            val prev = lastValidTs
            if (prev == null) {
                lastValidTs = ts
                continue
            }
            val delta = ts - prev
            if (delta > MAX_TAP_INTERVAL_MS) {
                intervals.clear()
                lastValidTs = ts
                continue
            }
            if (delta < MIN_TAP_INTERVAL_MS) {
                continue
            }
            intervals.add(delta)
            lastValidTs = ts
            if (intervals.size > MAX_TAP_INTERVAL_COUNT) {
                intervals.removeAt(0)
            }
        }

        if (intervals.isEmpty()) return null

        val sorted = intervals.sorted()
        val n = sorted.size
        val medianMs = if (n % 2 == 1) {
            sorted[n / 2].toDouble()
        } else {
            (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
        }

        if (medianMs <= 0.0) return null
        return (60_000.0 / medianMs).roundToInt().coerceIn(MIN_TAP_BPM, MAX_TAP_BPM)
    }
}
