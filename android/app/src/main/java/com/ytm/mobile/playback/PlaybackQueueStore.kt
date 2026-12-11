package com.ytm.mobile.playback

import com.ytm.mobile.ffi.FfiStreamInfo
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object PlaybackCommands {
    const val ACTION_PLAY_INDEX = "com.ytm.mobile.action.PLAY_INDEX"
    const val EXTRA_INDEX = "index"
}

data class QueueState(
    val tracks: List<FfiTrack> = emptyList(),
    val currentIndex: Int = -1,
    val currentStream: FfiStreamInfo? = null,
    val isResolving: Boolean = false,
    val errorMessage: String? = null,
) {
    val currentTrack: FfiTrack?
        get() = tracks.getOrNull(currentIndex)

    val hasNext: Boolean
        get() = tracks.isNotEmpty() && currentIndex in 0 until tracks.lastIndex

    val hasPrevious: Boolean
        get() = tracks.isNotEmpty() && currentIndex > 0
}

/**
 * In-process queue state shared between the UI and [PlaybackService].
 * Keeps track metadata and stream resolution state synchronized even when
 * next/previous or auto-advance happens from the lockscreen or Bluetooth controls.
 */
object PlaybackQueueStore {
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    fun setQueue(tracks: List<FfiTrack>, startIndex: Int) {
        val clamped = if (tracks.isEmpty()) -1 else startIndex.coerceIn(0, tracks.lastIndex)
        _state.value = QueueState(
            tracks = tracks,
            currentIndex = clamped,
            currentStream = null,
            isResolving = clamped >= 0,
            errorMessage = null,
        )
    }

    fun selectIndex(index: Int): FfiTrack? {
        val current = _state.value
        val track = current.tracks.getOrNull(index) ?: return null
        _state.update {
            it.copy(
                currentIndex = index,
                currentStream = null,
                isResolving = true,
                errorMessage = null,
            )
        }
        return track
    }

    fun markResolving(resolving: Boolean) {
        _state.update { it.copy(isResolving = resolving) }
    }

    fun setResolvedStream(stream: FfiStreamInfo) {
        _state.update {
            it.copy(
                currentStream = stream,
                isResolving = false,
                errorMessage = null,
            )
        }
    }

    fun setError(message: String?) {
        _state.update {
            it.copy(
                isResolving = false,
                errorMessage = message,
            )
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    /**
     * Shuffles all upcoming tracks after [QueueState.currentIndex] while keeping the active
     * track untouched so playback continues uninterrupted.
     */
    fun shuffleUpcoming() {
        _state.update { current ->
            if (current.tracks.size <= 2 || current.currentIndex !in current.tracks.indices) {
                return@update current
            }
            val splitAt = current.currentIndex + 1
            if (splitAt >= current.tracks.size - 1) return@update current
            val prefix = current.tracks.subList(0, splitAt)
            val upcoming = current.tracks.subList(splitAt, current.tracks.size).shuffled()
            current.copy(tracks = prefix + upcoming)
        }
    }
}
