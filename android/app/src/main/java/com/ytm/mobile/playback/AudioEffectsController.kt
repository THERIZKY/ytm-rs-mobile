package com.ytm.mobile.playback

import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Log

/**
 * Manages Android native [AudioEffect] pipelines attached to ExoPlayer's `audioSessionId`:
 * - **Volume Normalization:** Uses API 28+ [DynamicsProcessing] (Limiter + gentle loudness-aware
 *   input gain) with automatic fallback to [LoudnessEnhancer] on API 26–27 or OEM quirks.
 * - **Internal 5-band Equalizer + Bass Boost:** Powers the fallback in-app equalizer sheet when a
 *   device does not ship a system audio effects control panel.
 *
 * All native audio effects are safely released on session change and service destruction to prevent
 * native memory leaks.
 */
class AudioEffectsController {
    private var attachedSessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null

    private var normalizationEnabled: Boolean = false
    private var currentLoudnessDb: Float? = null

    private var eqEnabled: Boolean = false
    private var eqSavedBandLevelsMb: List<Int> = emptyList()
    private var eqSavedBassStrength: Int = 0

    fun attachToSession(sessionId: Int) {
        if (sessionId == AudioManager.AUDIO_SESSION_ID_GENERATE || sessionId == 0) return
        if (attachedSessionId == sessionId) {
            publishEqualizerState()
            return
        }
        releaseAllEffects()
        attachedSessionId = sessionId
        PlaybackRuntimeState.setAudioSessionId(sessionId)

        applyNormalization()
        if (eqEnabled || eqSavedBandLevelsMb.isNotEmpty() || eqSavedBassStrength > 0) {
            ensureEqualizerAttached()
            applyEqualizerSettings()
        } else {
            // Probe bands on demand when user opens EQ, or if already initialized
            publishEqualizerState()
        }
    }

    fun setNormalization(enabled: Boolean, trackLoudnessDb: Float? = currentLoudnessDb) {
        normalizationEnabled = enabled
        currentLoudnessDb = trackLoudnessDb
        applyNormalization()
    }

    fun updateTrackLoudness(loudnessDb: Float?) {
        currentLoudnessDb = loudnessDb
        if (normalizationEnabled) {
            applyNormalization()
        }
    }

    fun applyEqualizerConfig(
        enabled: Boolean,
        bandLevelsMb: List<Int>,
        bassBoostStrength: Int,
    ) {
        eqEnabled = enabled
        eqSavedBandLevelsMb = bandLevelsMb
        eqSavedBassStrength = bassBoostStrength.coerceIn(0, 1000)

        if (attachedSessionId != AudioManager.AUDIO_SESSION_ID_GENERATE && (enabled || equalizer != null || bassBoost != null)) {
            ensureEqualizerAttached()
            applyEqualizerSettings()
        } else {
            publishEqualizerState()
        }
    }

    fun ensureEqualizerReady() {
        if (attachedSessionId != AudioManager.AUDIO_SESSION_ID_GENERATE) {
            ensureEqualizerAttached()
            applyEqualizerSettings()
        } else {
            publishEqualizerState()
        }
    }

    fun release() {
        releaseAllEffects()
        attachedSessionId = AudioManager.AUDIO_SESSION_ID_GENERATE
        PlaybackRuntimeState.setAudioSessionId(AudioManager.AUDIO_SESSION_ID_GENERATE)
    }

    private fun applyNormalization() {
        val sessionId = attachedSessionId
        if (sessionId == AudioManager.AUDIO_SESSION_ID_GENERATE || sessionId == 0) return

        if (!normalizationEnabled) {
            runCatching { dynamicsProcessing?.enabled = false }
            runCatching { loudnessEnhancer?.enabled = false }
            return
        }

        // Compute gentle loudness compensation (YouTube loudnessDb is relative to -14 LUFS;
        // positive = louder track, negative = quieter track). Clamp to prevent distortion.
        val loudnessCompensationDb = currentLoudnessDb?.let { db ->
            (-db * 0.65f).coerceIn(-6.0f, 6.0f)
        } ?: 2.5f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attached = ensureDynamicsProcessing(sessionId)
            if (attached != null) {
                val applied = runCatching {
                    attached.setInputGainAllChannelsTo(loudnessCompensationDb)
                    val limiter = DynamicsProcessing.Limiter(
                        /* inUse = */ true,
                        /* enabled = */ true,
                        /* linkGroup = */ 0,
                        /* attackTime = */ 5f,
                        /* releaseTime = */ 80f,
                        /* ratio = */ 4f,
                        /* threshold = */ -2.5f,
                        /* postGain = */ 2.0f,
                    )
                    attached.setLimiterAllChannelsTo(limiter)
                    attached.enabled = true
                }.isSuccess
                if (applied) {
                    runCatching { loudnessEnhancer?.enabled = false }
                    return
                }
            }
        }

        // Fallback to LoudnessEnhancer (API 26–27 or devices where DynamicsProcessing isn't supported)
        val enhancer = ensureLoudnessEnhancer(sessionId) ?: return
        runCatching {
            val gainMb = ((loudnessCompensationDb + 1.5f) * 100f).toInt().coerceIn(0, 600)
            enhancer.setTargetGain(gainMb)
            enhancer.enabled = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to enable LoudnessEnhancer", err)
        }
    }

    private fun ensureDynamicsProcessing(sessionId: Int): DynamicsProcessing? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        dynamicsProcessing?.let { return it }
        return runCatching {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                /* channelCount = */ 1,
                /* preEqInUse = */ false,
                /* preEqBandCount = */ 0,
                /* mbcInUse = */ false,
                /* mbcBandCount = */ 0,
                /* postEqInUse = */ false,
                /* postEqBandCount = */ 0,
                /* limiterInUse = */ true,
            ).build()
            DynamicsProcessing(0, sessionId, config).also {
                dynamicsProcessing = it
            }
        }.onFailure { err ->
            Log.w(TAG, "DynamicsProcessing unavailable on this device; falling back to LoudnessEnhancer", err)
        }.getOrNull()
    }

    private fun ensureLoudnessEnhancer(sessionId: Int): LoudnessEnhancer? {
        loudnessEnhancer?.let { return it }
        return runCatching {
            LoudnessEnhancer(sessionId).also { loudnessEnhancer = it }
        }.onFailure { err ->
            Log.w(TAG, "LoudnessEnhancer unavailable on this device", err)
        }.getOrNull()
    }

    private fun ensureEqualizerAttached() {
        val sessionId = attachedSessionId
        if (sessionId == AudioManager.AUDIO_SESSION_ID_GENERATE || sessionId == 0) return

        if (equalizer == null) {
            equalizer = runCatching { Equalizer(0, sessionId) }
                .onFailure { Log.w(TAG, "Hardware Equalizer unavailable", it) }
                .getOrNull()
        }
        if (bassBoost == null) {
            bassBoost = runCatching { BassBoost(0, sessionId) }
                .onFailure { Log.w(TAG, "Hardware BassBoost unavailable", it) }
                .getOrNull()
        }
    }

    private fun applyEqualizerSettings() {
        val eq = equalizer
        if (eq != null) {
            runCatching {
                val bandCount = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val minLevel = range.getOrNull(0)?.toInt() ?: -1500
                val maxLevel = range.getOrNull(1)?.toInt() ?: 1500
                for (band in 0 until bandCount) {
                    val target = eqSavedBandLevelsMb.getOrNull(band)?.coerceIn(minLevel, maxLevel) ?: 0
                    eq.setBandLevel(band.toShort(), target.toShort())
                }
                eq.enabled = eqEnabled
            }.onFailure { err ->
                Log.w(TAG, "Failed to apply Equalizer levels", err)
            }
        }

        val bass = bassBoost
        if (bass != null) {
            runCatching {
                if (bass.strengthSupported) {
                    bass.setStrength(eqSavedBassStrength.coerceIn(0, 1000).toShort())
                }
                bass.enabled = eqEnabled && eqSavedBassStrength > 0
            }.onFailure { err ->
                Log.w(TAG, "Failed to apply BassBoost", err)
            }
        }

        publishEqualizerState()
    }

    private fun publishEqualizerState() {
        val eq = equalizer
        if (eq == null) {
            // Provide standard 5-band defaults even before first playback session attaches
            val defaultBands = listOf(60, 230, 910, 3600, 14000)
            val levels = List(defaultBands.size) { idx ->
                eqSavedBandLevelsMb.getOrNull(idx)?.coerceIn(-1500, 1500) ?: 0
            }
            PlaybackRuntimeState.setEqualizer(
                EqualizerState(
                    available = attachedSessionId != AudioManager.AUDIO_SESSION_ID_GENERATE,
                    enabled = eqEnabled,
                    minBandLevelMb = -1500,
                    maxBandLevelMb = 1500,
                    bandCenterFreqHz = defaultBands,
                    bandLevelsMb = levels,
                    bassBoostSupported = true,
                    bassBoostStrength = eqSavedBassStrength,
                ),
            )
            return
        }

        runCatching {
            val count = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minMb = range.getOrNull(0)?.toInt() ?: -1500
            val maxMb = range.getOrNull(1)?.toInt() ?: 1500
            val freqs = List(count) { band -> eq.getCenterFreq(band.toShort()) / 1000 }
            val levels = List(count) { band ->
                eqSavedBandLevelsMb.getOrNull(band)?.coerceIn(minMb, maxMb)
                    ?: eq.getBandLevel(band.toShort()).toInt()
            }
            PlaybackRuntimeState.setEqualizer(
                EqualizerState(
                    available = true,
                    enabled = eqEnabled,
                    minBandLevelMb = minMb,
                    maxBandLevelMb = maxMb,
                    bandCenterFreqHz = freqs,
                    bandLevelsMb = levels,
                    bassBoostSupported = bassBoost?.strengthSupported ?: false,
                    bassBoostStrength = eqSavedBassStrength,
                ),
            )
        }
    }

    private fun releaseAllEffects() {
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { equalizer?.release() }
        equalizer = null
        runCatching { bassBoost?.release() }
        bassBoost = null
    }

    companion object {
        private const val TAG = "AudioEffectsController"
    }
}
