package com.ytm.mobile.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackSnapshot(
    val isConnected: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatOneEnabled: Boolean = false,
)

/**
 * Manages the [MediaController] connection to [PlaybackService] and exposes reactive
 * playback state plus adaptive position polling (33 ms during Karaoke Lyrics, 150 ms otherwise).
 */
class PlayerConnection(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controller: MediaController? = null
    private var positionPollJob: Job? = null
    private var pendingPlayIndex: Int? = null
    private var pendingSleepCommand: Pair<String, Int>? = null
    private var highFrequencyPolling: Boolean = false

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncFromController()
            updatePolling(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncFromController()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            syncFromController()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            syncFromController()
        }
    }

    init {
        connect()
    }

    private fun connect() {
        scope.launch {
            val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
            val mediaController = MediaController.Builder(appContext, token).buildAsync().await()
            controller = mediaController
            mediaController.addListener(listener)
            syncFromController()
            updatePolling(mediaController.isPlaying)

            pendingPlayIndex?.let { index ->
                pendingPlayIndex = null
                sendPlayIndex(index)
            }
            pendingSleepCommand?.let { (mode, mins) ->
                pendingSleepCommand = null
                sendSleepTimerCommand(mode, mins)
            }
        }
    }

    fun playQueue(
        tracks: List<FfiTrack>,
        startIndex: Int,
        sourceLabel: String = "Playing from Radio",
        autoMixEnabled: Boolean = true,
    ): Long {
        val generation = PlaybackQueueStore.setQueue(
            tracks = tracks,
            startIndex = startIndex,
            sourceLabel = sourceLabel,
            autoMixEnabled = autoMixEnabled,
        )
        if (controller != null) {
            sendPlayIndex(startIndex)
        } else {
            pendingPlayIndex = startIndex
        }
        return generation
    }

    fun playQueueIndex(index: Int) {
        val tracks = PlaybackQueueStore.state.value.tracks
        if (index !in tracks.indices) return
        if (controller != null) {
            sendPlayIndex(index)
        } else {
            pendingPlayIndex = index
        }
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_ENDED) {
                c.seekTo(0L)
            }
            c.play()
        }
    }

    fun toggleRepeatOne() {
        val c = controller ?: return
        c.repeatMode = if (c.repeatMode == Player.REPEAT_MODE_ONE) {
            Player.REPEAT_MODE_OFF
        } else {
            Player.REPEAT_MODE_ONE
        }
        syncFromController()
    }

    fun setHighFrequencyPolling(enabled: Boolean) {
        if (highFrequencyPolling == enabled) return
        highFrequencyPolling = enabled
        val playing = controller?.isPlaying == true
        if (playing) {
            positionPollJob?.cancel()
            positionPollJob = null
            updatePolling(true)
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _snapshot.update { it.copy(positionMs = clamped) }
    }

    fun skipToNext() {
        controller?.seekToNext()
    }

    fun skipToPrevious() {
        controller?.seekToPrevious()
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sendSleepTimerCommand("minutes", minutes.coerceIn(1, 480))
    }

    fun setSleepTimerEndOfTrack() {
        sendSleepTimerCommand("end_of_track", 0)
    }

    fun cancelSleepTimer() {
        sendSleepTimerCommand("off", 0)
    }

    fun syncEqualizer() {
        controller?.sendCustomCommand(
            SessionCommand(PlaybackCommands.ACTION_SYNC_EQUALIZER, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    fun release() {
        positionPollJob?.cancel()
        controller?.let {
            it.removeListener(listener)
            it.release()
        }
        controller = null
        scope.cancel()
    }

    private fun sendPlayIndex(index: Int) {
        val c = controller ?: return
        val args = Bundle().apply { putInt(PlaybackCommands.EXTRA_INDEX, index) }
        c.sendCustomCommand(SessionCommand(PlaybackCommands.ACTION_PLAY_INDEX, Bundle.EMPTY), args)
    }

    private fun sendSleepTimerCommand(mode: String, minutes: Int) {
        val c = controller
        if (c == null) {
            pendingSleepCommand = mode to minutes
            return
        }
        val args = Bundle().apply {
            putString(PlaybackCommands.EXTRA_SLEEP_MODE, mode)
            putInt(PlaybackCommands.EXTRA_SLEEP_MINUTES, minutes)
        }
        c.sendCustomCommand(SessionCommand(PlaybackCommands.ACTION_SET_SLEEP_TIMER, Bundle.EMPTY), args)
    }

    private fun syncFromController() {
        val c = controller ?: return
        val rawDuration = c.duration
        val durationMs = if (rawDuration == C.TIME_UNSET || rawDuration < 0L) {
            PlaybackQueueStore.state.value.currentStream?.durationMs?.toLong()?.takeIf { it > 0L }
                ?: PlaybackQueueStore.state.value.currentTrack?.durationSecs?.toLong()?.times(1_000L)
                ?: 0L
        } else {
            rawDuration
        }
        _snapshot.value = PlaybackSnapshot(
            isConnected = true,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0L),
            durationMs = durationMs,
            repeatOneEnabled = c.repeatMode == Player.REPEAT_MODE_ONE,
        )
    }

    private fun updatePolling(isPlaying: Boolean) {
        if (isPlaying) {
            if (positionPollJob?.isActive == true) return
            val intervalMs = if (highFrequencyPolling) 33L else 150L
            positionPollJob = scope.launch {
                while (isActive) {
                    syncFromController()
                    delay(intervalMs)
                }
            }
        } else {
            positionPollJob?.cancel()
            positionPollJob = null
        }
    }
}
