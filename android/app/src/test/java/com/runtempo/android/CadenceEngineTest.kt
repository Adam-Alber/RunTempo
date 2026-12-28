package com.runtempo.android

import com.runtempo.android.audio.CadenceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CadenceEngineTest {

    @Test
    fun planStretch_smartOctave_selectsNearestOctave() {
        // 1x octave (already close to target)
        val (m1, r1) = CadenceEngine.planStretch(songBpm = 170.0, targetBpm = 180.0, smart = true)
        assertEquals(1.0, m1, 1e-9)
        assertEquals(180.0 / 170.0, r1, 1e-9)

        // 2x octave (half-time track doubled to match running cadence)
        val (m2, r2) = CadenceEngine.planStretch(songBpm = 90.0, targetBpm = 180.0, smart = true)
        assertEquals(2.0, m2, 1e-9)
        assertEquals(1.0, r2, 1e-9)

        val (m2b, r2b) = CadenceEngine.planStretch(songBpm = 88.0, targetBpm = 180.0, smart = true)
        assertEquals(2.0, m2b, 1e-9)
        assertEquals(180.0 / 176.0, r2b, 1e-9)

        // 0.5x octave (double-time track halved to match running cadence)
        val (mHalf, rHalf) = CadenceEngine.planStretch(songBpm = 240.0, targetBpm = 120.0, smart = true)
        assertEquals(0.5, mHalf, 1e-9)
        assertEquals(1.0, rHalf, 1e-9)

        val (mHalfB, rHalfB) = CadenceEngine.planStretch(songBpm = 250.0, targetBpm = 130.0, smart = true)
        assertEquals(0.5, mHalfB, 1e-9)
        assertEquals(130.0 / 125.0, rHalfB, 1e-9)
    }

    @Test
    fun planStretch_smartDisabled_forcesUnitMultiplier() {
        val (mult, rate) = CadenceEngine.planStretch(songBpm = 90.0, targetBpm = 180.0, smart = false)
        assertEquals(1.0, mult, 1e-9)
        assertEquals(2.0, rate, 1e-9)
    }

    @Test(expected = IllegalArgumentException::class)
    fun planStretch_nonPositiveSongBpm_throws() {
        CadenceEngine.planStretch(songBpm = 0.0, targetBpm = 180.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun planStretch_nonPositiveTargetBpm_throws() {
        CadenceEngine.planStretch(songBpm = 120.0, targetBpm = -10.0)
    }

    @Test
    fun computePlaybackRate_syncLockOff_returnsBaseRateOne() {
        val res = CadenceEngine.computePlaybackRate(
            songBpm = 120.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            smart = true,
            syncLock = false,
            clampOverLimit = true,
            manualOffsetPct = 0.0
        )
        assertEquals(1.0, res.multiplier, 1e-9)
        assertEquals(1.0, res.rate, 1e-9)
        assertFalse(res.overLimit)
    }

    @Test
    fun computePlaybackRate_missingSongBpm_returnsBaseRateOne() {
        val resNull = CadenceEngine.computePlaybackRate(
            songBpm = null,
            targetBpm = 180.0,
            maxPct = 25.0,
            syncLock = true
        )
        assertEquals(1.0, resNull.multiplier, 1e-9)
        assertEquals(1.0, resNull.rate, 1e-9)
        assertFalse(resNull.overLimit)

        val resZero = CadenceEngine.computePlaybackRate(
            songBpm = 0.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            syncLock = true
        )
        assertEquals(1.0, resZero.rate, 1e-9)
        assertFalse(resZero.overLimit)
    }

    @Test
    fun computePlaybackRate_withinLimit_computesExpectedRate() {
        val res = CadenceEngine.computePlaybackRate(
            songBpm = 160.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            smart = true,
            syncLock = true
        )
        assertEquals(1.0, res.multiplier, 1e-9)
        assertEquals(1.125, res.rate, 1e-4)
        assertFalse(res.overLimit)
    }

    @Test
    fun computePlaybackRate_overLimitDefaultVsClamp() {
        // 130 BPM -> 180 BPM: raw rate = 180/130 ~= 1.3846 (+38.5%, exceeds 25% limit)
        val defaultRes = CadenceEngine.computePlaybackRate(
            songBpm = 130.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            smart = true,
            syncLock = true,
            clampOverLimit = false
        )
        assertTrue(defaultRes.overLimit)
        assertEquals(1.0, defaultRes.rate, 1e-4)

        val clampedHigh = CadenceEngine.computePlaybackRate(
            songBpm = 130.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            smart = true,
            syncLock = true,
            clampOverLimit = true
        )
        assertTrue(clampedHigh.overLimit)
        assertEquals(1.25, clampedHigh.rate, 1e-4)

        // Slow-down over-limit: 170 BPM -> 130 BPM: smart=true still picks 1x (0.7647 vs 0.5x=1.5294) -> clamped to 0.80
        val clampedLow = CadenceEngine.computePlaybackRate(
            songBpm = 170.0,
            targetBpm = 130.0,
            maxPct = 20.0,
            smart = true,
            syncLock = true,
            clampOverLimit = true
        )
        assertTrue(clampedLow.overLimit)
        assertEquals(1.0, clampedLow.multiplier, 1e-9)
        assertEquals(0.80, clampedLow.rate, 1e-4)

        // 190 BPM -> 130 BPM with smart=true picks 0.5x (95 -> 130, +36.8%) -> clamped high to 1.20
        val clampedHalfOctave = CadenceEngine.computePlaybackRate(
            songBpm = 190.0,
            targetBpm = 130.0,
            maxPct = 20.0,
            smart = true,
            syncLock = true,
            clampOverLimit = true
        )
        assertTrue(clampedHalfOctave.overLimit)
        assertEquals(0.5, clampedHalfOctave.multiplier, 1e-9)
        assertEquals(1.20, clampedHalfOctave.rate, 1e-4)
    }

    @Test
    fun computePlaybackRate_manualOffsetAndGlobalClamping() {
        val nudged = CadenceEngine.computePlaybackRate(
            songBpm = 180.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            smart = true,
            syncLock = true,
            manualOffsetPct = 5.0
        )
        assertEquals(1.05, nudged.rate, 1e-4)

        val nudgedOff = CadenceEngine.computePlaybackRate(
            songBpm = 180.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            syncLock = false,
            manualOffsetPct = -4.0
        )
        assertEquals(0.96, nudgedOff.rate, 1e-4)

        // Extreme positive nudge clamps at MAX_RATE (2.0)
        val clampedMax = CadenceEngine.computePlaybackRate(
            songBpm = 150.0,
            targetBpm = 180.0,
            maxPct = 30.0,
            syncLock = true,
            manualOffsetPct = 150.0
        )
        assertEquals(CadenceEngine.MAX_RATE, clampedMax.rate, 1e-4)

        // Extreme negative nudge clamps at MIN_RATE (0.5)
        val clampedMin = CadenceEngine.computePlaybackRate(
            songBpm = 180.0,
            targetBpm = 180.0,
            maxPct = 25.0,
            syncLock = true,
            manualOffsetPct = -80.0
        )
        assertEquals(CadenceEngine.MIN_RATE, clampedMin.rate, 1e-4)
    }

    @Test
    fun estimateTapBpm_lessThanTwoTaps_returnsNull() {
        assertNull(CadenceEngine.estimateTapBpm(emptyList()))
        assertNull(CadenceEngine.estimateTapBpm(listOf(1000L)))
    }

    @Test
    fun estimateTapBpm_steady180And120Bpm() {
        val taps180 = listOf(1000L, 1333L, 1667L, 2000L, 2333L, 2667L)
        val bpm180 = CadenceEngine.estimateTapBpm(taps180)
        assertNotNull(bpm180)
        assertTrue("Expected ~180 BPM, got $bpm180", bpm180 in 179..181)

        val taps120 = listOf(5000L, 5500L, 6000L, 6500L, 7000L)
        assertEquals(120, CadenceEngine.estimateTapBpm(taps120))
    }

    @Test
    fun estimateTapBpm_gapReset_discardsStaleSequence() {
        // First 3 taps are 120 BPM (500ms apart); gap of 4000ms resets; last 3 taps are 180 BPM
        val taps = listOf(1000L, 1500L, 2000L, 6000L, 6333L, 6667L)
        val bpm = CadenceEngine.estimateTapBpm(taps)
        assertNotNull(bpm)
        assertTrue("Expected ~180 BPM after reset, got $bpm", bpm in 179..181)

        // Only 1 tap after reset gap -> null
        val staleThenOne = listOf(1000L, 1500L, 2000L, 6000L)
        assertNull(CadenceEngine.estimateTapBpm(staleThenOne))
    }

    @Test
    fun estimateTapBpm_ignoresTooFastIntervalsAndClampsOutliers() {
        // All taps within 180ms bounce window should be ignored
        assertNull(CadenceEngine.estimateTapBpm(listOf(1000L, 1050L, 1100L, 1150L)))

        // Bounce tap 50ms after valid tap is ignored without corrupting 180 BPM cadence
        val debounced = CadenceEngine.estimateTapBpm(listOf(1000L, 1050L, 1333L, 1380L, 1667L, 2000L))
        assertNotNull(debounced)
        assertTrue("Expected ~180 BPM with bounce ignored, got $debounced", debounced in 179..181)

        // 200ms intervals -> raw 300 BPM, clamped to 240
        val fastClamped = CadenceEngine.estimateTapBpm(listOf(1000L, 1200L, 1400L, 1600L, 1800L))
        assertEquals(240, fastClamped)

        // 1900ms intervals -> raw ~31.6 BPM, clamped to 40
        val slowClamped = CadenceEngine.estimateTapBpm(listOf(1000L, 2900L, 4800L, 6700L))
        assertEquals(40, slowClamped)

        // One outlier interval mixed into steady 180 BPM taps should not skew result badly
        val withOutlier = listOf(1000L, 1333L, 1666L, 2666L, 2999L, 3332L, 3665L)
        val robustBpm = CadenceEngine.estimateTapBpm(withOutlier)
        assertNotNull(robustBpm)
        assertTrue("Expected ~180 BPM with outlier, got $robustBpm", robustBpm in 175..185)
    }
}
