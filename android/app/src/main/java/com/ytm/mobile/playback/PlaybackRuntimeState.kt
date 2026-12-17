package com.ytm.mobile.playback

import android.media.AudioManager
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
sealed interface SleepTimerState {
    data object Off : SleepTimerState
    data class Countdown(val remainingMs: Long, val totalMs: Long) : SleepTimerState
    data object EndOfTrack : SleepTimerState
}

@Immutable
data class EqualizerState(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val minBandLevelMb: Int = -1500,
    val maxBandLevelMb: Int = 1500,
    val bandCenterFreqHz: List<Int> = emptyList(),
    val bandLevelsMb: List<Int> = emptyList(),
    val bassBoostSupported: Boolean = false,
    val bassBoostStrength: Int = 0, // 0..1000
)

/**
 * Shared in-process playback runtime state updated by [PlaybackService] and observed by the UI
 * (active ExoPlayer audio session ID for system/in-app Equalizer, live Sleep Timer countdown,
 * and internal 5-band Equalizer hardware capabilities).
 */
object PlaybackRuntimeState {
    private val _audioSessionId = MutableStateFlow(AudioManager.AUDIO_SESSION_ID_GENERATE)
    val audioSessionId: StateFlow<Int> = _audioSessionId.asStateFlow()

    private val _sleepTimer = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
    val sleepTimer: StateFlow<SleepTimerState> = _sleepTimer.asStateFlow()

    private val _equalizer = MutableStateFlow(EqualizerState())
    val equalizer: StateFlow<EqualizerState> = _equalizer.asStateFlow()

    private val _sleepTimerPausedEvent = MutableStateFlow(0L)
    val sleepTimerPausedEvent: StateFlow<Long> = _sleepTimerPausedEvent.asStateFlow()

    private val _playbackNotice = MutableStateFlow<Pair<Long, String>?>(null)
    val playbackNotice: StateFlow<Pair<Long, String>?> = _playbackNotice.asStateFlow()

    fun setAudioSessionId(sessionId: Int) {
        _audioSessionId.value = sessionId
    }

    fun setSleepTimer(state: SleepTimerState) {
        _sleepTimer.value = state
    }

    fun setEqualizer(state: EqualizerState) {
        _equalizer.value = state
    }

    fun emitSleepTimerPaused() {
        _sleepTimerPausedEvent.value = System.currentTimeMillis()
    }

    fun emitPlaybackNotice(message: String) {
        if (message.isBlank()) return
        _playbackNotice.value = System.nanoTime() to message
    }
}
