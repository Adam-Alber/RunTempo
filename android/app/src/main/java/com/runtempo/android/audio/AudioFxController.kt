package com.runtempo.android.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import com.runtempo.android.model.AudioFxConfig
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 参考 Salt Player（SALT FX）设计的系统音效引擎。
 * 支持 Equalizer / BassBoost / Virtualizer / LoudnessEnhancer / PresetReverb，
 * 全部硬件调用均安全包裹 runCatching，兼容模拟器与无硬件音效机型。
 */
class AudioFxController {

    private data class PresetSpec(
        val bandsMb: List<Int>,
        val bassStrength: Int,
        val virtualizerStrength: Int,
        val loudnessGainMb: Int,
        val reverbPreset: Int
    )

    companion object {
        private val DEFAULT_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
        private const val FALLBACK_MIN_MB = -1500
        private const val FALLBACK_MAX_MB = 1500
        private const val MAX_BASS_VIRTUALIZER = 1000
        private const val MAX_LOUDNESS_MB = 1500
        private const val MAX_REVERB_PRESET = 6

        private val PRESETS: Map<String, PresetSpec> = mapOf(
            "flat" to PresetSpec(listOf(0, 0, 0, 0, 0), 0, 0, 0, PresetReverb.PRESET_NONE.toInt()),
            "run_bass" to PresetSpec(listOf(420, 280, 50, 100, 180), 450, 150, 200, PresetReverb.PRESET_NONE.toInt()),
            "vocal_clear" to PresetSpec(listOf(-100, 50, 320, 300, 120), 100, 120, 150, PresetReverb.PRESET_NONE.toInt()),
            "electro_pulse" to PresetSpec(listOf(360, 180, -60, 220, 340), 380, 280, 200, PresetReverb.PRESET_SMALLROOM.toInt()),
            "pop" to PresetSpec(listOf(150, 280, 220, 120, 200), 200, 180, 120, PresetReverb.PRESET_NONE.toInt()),
            "rock" to PresetSpec(listOf(420, 220, -100, 280, 380), 320, 220, 180, PresetReverb.PRESET_MEDIUMROOM.toInt()),
            "classical" to PresetSpec(listOf(250, 120, 0, 150, 280), 80, 360, 0, PresetReverb.PRESET_LARGEHALL.toInt()),
            "acg" to PresetSpec(listOf(240, 80, 180, 300, 380), 220, 260, 120, PresetReverb.PRESET_SMALLROOM.toInt())
        )
    }

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var presetReverb: PresetReverb? = null

    private var currentSessionId: Int = 0
    private var config: AudioFxConfig = AudioFxConfig()

    fun attach(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if (audioSessionId == currentSessionId && hasAnyEffect()) return
        release()
        currentSessionId = audioSessionId

        runCatching { equalizer = Equalizer(0, audioSessionId) }
        runCatching { bassBoost = BassBoost(0, audioSessionId) }
        runCatching { virtualizer = Virtualizer(0, audioSessionId) }
        runCatching { loudnessEnhancer = LoudnessEnhancer(audioSessionId) }
        runCatching { presetReverb = PresetReverb(0, audioSessionId) }

        val labels = readBandFreqLabels()
        val bandCount = getEffectiveBandCount()
        val normalizedBands = resampleBands(config.bandLevelsMb, bandCount)
        config = config.copy(
            bandFreqLabels = labels,
            bandLevelsMb = normalizedBands
        )
        pushConfigToHardware()
    }

    fun applyPreset(presetId: String) {
        val normalizedId = presetId.trim().lowercase(Locale.ROOT)
        if (normalizedId == "custom") {
            config = config.copy(presetId = "custom")
            pushConfigToHardware()
            return
        }

        val spec = PRESETS[normalizedId] ?: PRESETS.getValue("flat")
        val resolvedId = if (PRESETS.containsKey(normalizedId)) normalizedId else "flat"
        val bandCount = getEffectiveBandCount()
        config = config.copy(
            presetId = resolvedId,
            bandLevelsMb = resampleBands(spec.bandsMb, bandCount),
            bandFreqLabels = getBandFreqLabels(),
            bassStrength = spec.bassStrength.coerceIn(0, MAX_BASS_VIRTUALIZER),
            virtualizerStrength = spec.virtualizerStrength.coerceIn(0, MAX_BASS_VIRTUALIZER),
            loudnessGainMb = spec.loudnessGainMb.coerceIn(0, MAX_LOUDNESS_MB),
            reverbPreset = spec.reverbPreset.coerceIn(0, MAX_REVERB_PRESET)
        )
        pushConfigToHardware()
    }

    fun applyConfig(config: AudioFxConfig) {
        val normalizedId = config.presetId.trim().lowercase(Locale.ROOT).let {
            if (it == "custom" || PRESETS.containsKey(it)) it else "flat"
        }
        val bandCount = getEffectiveBandCount()
        val (minMb, maxMb) = getBandLevelRange()
        val clampedBands = resampleBands(config.bandLevelsMb, bandCount)
            .map { it.coerceIn(minMb, maxMb) }
        this.config = config.copy(
            presetId = normalizedId,
            bandLevelsMb = clampedBands,
            bandFreqLabels = getBandFreqLabels(),
            bassStrength = config.bassStrength.coerceIn(0, MAX_BASS_VIRTUALIZER),
            virtualizerStrength = config.virtualizerStrength.coerceIn(0, MAX_BASS_VIRTUALIZER),
            loudnessGainMb = config.loudnessGainMb.coerceIn(0, MAX_LOUDNESS_MB),
            reverbPreset = config.reverbPreset.coerceIn(0, MAX_REVERB_PRESET)
        )
        pushConfigToHardware()
    }

    fun setCustomBandLevel(bandIndex: Int, levelMb: Int) {
        val bandCount = getEffectiveBandCount()
        if (bandIndex < 0 || bandIndex >= bandCount) return
        val (minMb, maxMb) = getBandLevelRange()
        val clamped = levelMb.coerceIn(minMb, maxMb)

        val wasFlat = config.presetId == "flat"
        val updated = resampleBands(config.bandLevelsMb, bandCount).toMutableList()
        updated[bandIndex] = clamped
        config = config.copy(
            presetId = "custom",
            bandLevelsMb = updated,
            bandFreqLabels = getBandFreqLabels()
        )
        runCatching {
            equalizer?.let { eq ->
                eq.enabled = true
                if (wasFlat) {
                    val numBands = eq.numberOfBands.toInt()
                    for (i in 0 until numBands) {
                        val v = updated.getOrElse(i) { 0 }.coerceIn(minMb, maxMb)
                        eq.setBandLevel(i.toShort(), v.toShort())
                    }
                } else {
                    eq.setBandLevel(bandIndex.toShort(), clamped.toShort())
                }
            }
        }
    }

    fun setBassStrength(strength: Int) {
        val clamped = strength.coerceIn(0, MAX_BASS_VIRTUALIZER)
        config = config.copy(presetId = "custom", bassStrength = clamped)
        applyBassBoost(clamped)
    }

    fun setVirtualizerStrength(strength: Int) {
        val clamped = strength.coerceIn(0, MAX_BASS_VIRTUALIZER)
        config = config.copy(presetId = "custom", virtualizerStrength = clamped)
        applyVirtualizer(clamped)
    }

    fun setLoudnessGain(gainMb: Int) {
        val clamped = gainMb.coerceIn(0, MAX_LOUDNESS_MB)
        config = config.copy(presetId = "custom", loudnessGainMb = clamped)
        applyLoudness(clamped)
    }

    fun setReverbPreset(preset: Int) {
        val clamped = preset.coerceIn(0, MAX_REVERB_PRESET)
        config = config.copy(presetId = "custom", reverbPreset = clamped)
        applyReverb(clamped)
    }

    fun getBandFreqLabels(): List<String> = readBandFreqLabels()

    fun getConfig(): AudioFxConfig = config

    fun getCurrentPreset(): String = config.presetId

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        runCatching { presetReverb?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
        presetReverb = null
        currentSessionId = 0
    }

    private fun hasAnyEffect(): Boolean =
        equalizer != null || bassBoost != null || virtualizer != null ||
            loudnessEnhancer != null || presetReverb != null

    private fun getEffectiveBandCount(): Int {
        val hw = runCatching { equalizer?.numberOfBands?.toInt() ?: 0 }.getOrDefault(0)
        return if (hw > 0) hw else DEFAULT_LABELS.size
    }

    private fun getBandLevelRange(): Pair<Int, Int> {
        return runCatching {
            val eq = equalizer ?: return@runCatching FALLBACK_MIN_MB to FALLBACK_MAX_MB
            val range = eq.bandLevelRange
            range[0].toInt() to range[1].toInt()
        }.getOrDefault(FALLBACK_MIN_MB to FALLBACK_MAX_MB)
    }

    private fun readBandFreqLabels(): List<String> {
        val eq = equalizer ?: return DEFAULT_LABELS
        return runCatching {
            val count = eq.numberOfBands.toInt()
            if (count <= 0) return@runCatching DEFAULT_LABELS
            List(count) { i ->
                val centerFreqMhz = eq.getCenterFreq(i.toShort())
                formatFreqLabel(centerFreqMhz / 1000.0)
            }
        }.getOrDefault(DEFAULT_LABELS)
    }

    private fun formatFreqLabel(hz: Double): String {
        if (hz >= 1000.0) {
            val khz = hz / 1000.0
            val roundedTenths = (khz * 10.0).roundToInt() / 10.0
            return if (roundedTenths % 1.0 == 0.0) {
                "${roundedTenths.toInt()}kHz"
            } else {
                String.format(Locale.US, "%.1fkHz", roundedTenths)
            }
        }
        return "${hz.roundToInt()}Hz"
    }

    private fun resampleBands(source: List<Int>, targetCount: Int): List<Int> {
        if (targetCount <= 0) return emptyList()
        if (source.isEmpty()) return List(targetCount) { 0 }
        if (source.size == targetCount) return source
        return List(targetCount) { i ->
            val ratio = if (targetCount <= 1) 0.0 else i.toDouble() / (targetCount - 1)
            val srcPos = ratio * (source.size - 1)
            val lo = srcPos.toInt().coerceIn(0, source.lastIndex)
            val hi = (lo + 1).coerceIn(0, source.lastIndex)
            val frac = srcPos - lo
            (source[lo] + (source[hi] - source[lo]) * frac).roundToInt()
        }
    }

    private fun pushConfigToHardware() {
        val isFlat = config.presetId == "flat"
        applyEqualizer(config.bandLevelsMb, enabled = !isFlat)
        applyBassBoost(if (isFlat) 0 else config.bassStrength)
        applyVirtualizer(if (isFlat) 0 else config.virtualizerStrength)
        applyLoudness(if (isFlat) 0 else config.loudnessGainMb)
        applyReverb(if (isFlat) PresetReverb.PRESET_NONE.toInt() else config.reverbPreset)
    }

    private fun applyEqualizer(bandsMb: List<Int>, enabled: Boolean) {
        val eq = equalizer ?: return
        runCatching {
            if (!enabled && bandsMb.all { it == 0 }) {
                val numBands = eq.numberOfBands.toInt()
                for (i in 0 until numBands) {
                    eq.setBandLevel(i.toShort(), 0)
                }
                eq.enabled = false
                return@runCatching
            }
            val (minMb, maxMb) = getBandLevelRange()
            val numBands = eq.numberOfBands.toInt()
            val mapped = resampleBands(bandsMb, numBands)
            eq.enabled = true
            for (i in 0 until numBands) {
                eq.setBandLevel(i.toShort(), mapped[i].coerceIn(minMb, maxMb).toShort())
            }
        }
    }

    private fun applyBassBoost(strength: Int) {
        val bb = bassBoost ?: return
        runCatching {
            if (strength <= 0) {
                bb.enabled = false
                if (bb.strengthSupported) bb.setStrength(0)
            } else {
                bb.enabled = true
                if (bb.strengthSupported) {
                    bb.setStrength(strength.coerceIn(0, MAX_BASS_VIRTUALIZER).toShort())
                }
            }
        }
    }

    private fun applyVirtualizer(strength: Int) {
        val virt = virtualizer ?: return
        runCatching {
            if (strength <= 0) {
                virt.enabled = false
                if (virt.strengthSupported) virt.setStrength(0)
            } else {
                virt.enabled = true
                if (virt.strengthSupported) {
                    virt.setStrength(strength.coerceIn(0, MAX_BASS_VIRTUALIZER).toShort())
                }
            }
        }
    }

    private fun applyLoudness(gainMb: Int) {
        val le = loudnessEnhancer ?: return
        runCatching {
            if (gainMb <= 0) {
                le.setTargetGain(0)
                le.enabled = false
            } else {
                le.setTargetGain(gainMb.coerceIn(0, MAX_LOUDNESS_MB))
                le.enabled = true
            }
        }
    }

    private fun applyReverb(preset: Int) {
        val rv = presetReverb ?: return
        runCatching {
            val clamped = preset.coerceIn(0, MAX_REVERB_PRESET)
            if (clamped <= PresetReverb.PRESET_NONE) {
                rv.enabled = false
                rv.preset = PresetReverb.PRESET_NONE
            } else {
                rv.preset = clamped.toShort()
                rv.enabled = true
            }
        }
    }
}
