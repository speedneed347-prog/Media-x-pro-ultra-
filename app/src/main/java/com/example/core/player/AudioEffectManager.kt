package com.example.core.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Attaches real Android AudioEffect instances (Equalizer, BassBoost, Virtualizer,
 * LoudnessEnhancer preamp) directly to ExoPlayer's audioSessionId.
 *
 * Inspects actual device capabilities dynamically and never fabricates support
 * if the hardware/emulator omits an effect or exposes fewer than 10 bands.
 */
@OptIn(UnstableApi::class)
class AudioEffectManager {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var preamp: LoudnessEnhancer? = null
    private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var hardwareCenterFreqHz: IntArray = IntArray(0)

    private val _state = MutableStateFlow(AudioEffectUiState())
    val state: StateFlow<AudioEffectUiState> = _state.asStateFlow()

    fun attach(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        if (attachedSessionId == audioSessionId && (equalizer != null || bassBoost != null || virtualizer != null || preamp != null)) {
            return
        }
        release()
        attachedSessionId = audioSessionId

        var eqOk = false
        var hwBands = 0
        var minMb = -1500
        var maxMb = 1500
        try {
            val eq = Equalizer(0, audioSessionId)
            hwBands = eq.numberOfBands.toInt().coerceAtLeast(0)
            val range = eq.bandLevelRange
            if (range != null && range.size >= 2) {
                minMb = range[0].toInt()
                maxMb = range[1].toInt()
            }
            hardwareCenterFreqHz = IntArray(hwBands) { b ->
                // Equalizer.getCenterFreq returns millihertz.
                (eq.getCenterFreq(b.toShort()) / 1000).coerceAtLeast(1)
            }
            equalizer = eq
            eqOk = hwBands > 0
        } catch (_: Exception) {
            equalizer = null
            hardwareCenterFreqHz = IntArray(0)
        }

        val bbOk = try {
            val bb = BassBoost(0, audioSessionId)
            val supported = bb.strengthSupported
            bassBoost = bb
            supported
        } catch (_: Exception) {
            bassBoost = null
            false
        }

        val virtOk = try {
            val v = Virtualizer(0, audioSessionId)
            val supported = v.strengthSupported
            virtualizer = v
            supported
        } catch (_: Exception) {
            virtualizer = null
            false
        }

        val preampOk = try {
            preamp = LoudnessEnhancer(audioSessionId)
            true
        } catch (_: Exception) {
            preamp = null
            false
        }

        val note = when {
            !eqOk && !bbOk && !virtOk && !preampOk ->
                "Audio effects are unavailable on this audio output."
            eqOk && hwBands in 1..9 ->
                "Device exposes $hwBands hardware EQ bands; 10 UI bands map to nearest hardware centers."
            !eqOk ->
                "Hardware equalizer is unsupported on this device."
            else -> null
        }

        _state.update {
            it.copy(
                eqSupported = eqOk,
                bassBoostSupported = bbOk,
                virtualizerSupported = virtOk,
                preampSupported = preampOk,
                hardwareBandCount = hwBands,
                minBandMb = minMb,
                maxBandMb = maxMb,
                statusNote = note,
            )
        }
        applyAllToHardware()
    }

    fun setEnabled(enabled: Boolean) {
        _state.update { it.copy(enabled = enabled) }
        applyAllToHardware()
    }

    fun setBandLevel(bandIndex: Int, levelMb: Int) {
        if (bandIndex !in 0..9) return
        _state.update { cur ->
            val clamped = levelMb.coerceIn(cur.minBandMb, cur.maxBandMb)
            val updated = cur.bandLevelsMb.toMutableList().apply { this[bandIndex] = clamped }
            cur.copy(
                bandLevelsMb = updated,
                activePresetId = "builtin_custom",
                activePresetName = "Custom",
            )
        }
        applyEqualizerToHardware()
    }

    fun setPreamp(preampMb: Int) {
        val clamped = preampMb.coerceIn(-600, 1200)
        _state.update { it.copy(preampMb = clamped) }
        applyPreampToHardware()
    }

    fun setBassBoost(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        _state.update { it.copy(bassBoostStrength = clamped) }
        applyBassBoostToHardware()
    }

    fun setVirtualizer(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        _state.update { it.copy(virtualizerStrength = clamped) }
        applyVirtualizerToHardware()
    }

    fun applyPreset(preset: EqPresetData, autoEnable: Boolean = true) {
        val normalized = List(10) { idx -> preset.bandLevelsMb.getOrElse(idx) { 0 } }
        _state.update { cur ->
            cur.copy(
                enabled = if (autoEnable && preset.id != "builtin_flat") true else cur.enabled,
                activePresetId = preset.id,
                activePresetName = preset.name,
                bandLevelsMb = normalized.map { it.coerceIn(cur.minBandMb, cur.maxBandMb) },
                preampMb = preset.preampMb.coerceIn(-600, 1200),
                bassBoostStrength = preset.bassBoostStrength.coerceIn(0, 1000),
                virtualizerStrength = preset.virtualizerStrength.coerceIn(0, 1000),
            )
        }
        applyAllToHardware()
    }

    fun resetToFlat() {
        applyPreset(EqPresetData.BUILT_IN.first(), autoEnable = false)
    }

    private fun applyAllToHardware() {
        applyEqualizerToHardware()
        applyPreampToHardware()
        applyBassBoostToHardware()
        applyVirtualizerToHardware()
    }

    private fun applyEqualizerToHardware() {
        val eq = equalizer ?: return
        val s = _state.value
        try {
            eq.enabled = s.enabled
            if (!s.enabled || hardwareCenterFreqHz.isEmpty()) return
            for (hwIdx in hardwareCenterFreqHz.indices) {
                val center = hardwareCenterFreqHz[hwIdx]
                // Average UI bands whose nearest hardware band is hwIdx so all 10 sliders affect output truthfully.
                val matchingUiLevels = EqPresetData.FREQ_HZ.indices
                    .filter { uiIdx -> nearestHardwareBand(EqPresetData.FREQ_HZ[uiIdx]) == hwIdx }
                    .map { s.bandLevelsMb.getOrElse(it) { 0 } }
                val avgMb = if (matchingUiLevels.isNotEmpty()) {
                    matchingUiLevels.average().roundToInt()
                } else {
                    0
                }
                val clamped = avgMb.coerceIn(s.minBandMb, s.maxBandMb).toShort()
                eq.setBandLevel(hwIdx.toShort(), clamped)
            }
        } catch (_: Exception) {
            // Device/Bluetooth sink can reject live EQ updates transiently.
        }
    }

    private fun nearestHardwareBand(targetHz: Int): Int {
        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (i in hardwareCenterFreqHz.indices) {
            val d = abs(hardwareCenterFreqHz[i] - targetHz)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun applyPreampToHardware() {
        val le = preamp ?: return
        val s = _state.value
        try {
            val gainMb = if (s.enabled) s.preampMb else 0
            le.setTargetGain(gainMb)
            le.enabled = s.enabled && gainMb != 0
        } catch (_: Exception) {
            // Ignored gracefully when output route blocks LoudnessEnhancer.
        }
    }

    private fun applyBassBoostToHardware() {
        val bb = bassBoost ?: return
        val s = _state.value
        try {
            if (!bb.strengthSupported) {
                bb.enabled = false
                return
            }
            bb.enabled = s.enabled && s.bassBoostStrength > 0
            if (bb.enabled) {
                bb.setStrength(s.bassBoostStrength.toShort())
            }
        } catch (_: Exception) {
            // Ignored gracefully on unsupported outputs.
        }
    }

    private fun applyVirtualizerToHardware() {
        val v = virtualizer ?: return
        val s = _state.value
        try {
            if (!v.strengthSupported) {
                v.enabled = false
                return
            }
            v.enabled = s.enabled && s.virtualizerStrength > 0
            if (v.enabled) {
                v.setStrength(s.virtualizerStrength.toShort())
            }
        } catch (_: Exception) {
            // Ignored gracefully on unsupported outputs.
        }
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { preamp?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        preamp = null
        hardwareCenterFreqHz = IntArray(0)
        attachedSessionId = C.AUDIO_SESSION_ID_UNSET
    }
}
