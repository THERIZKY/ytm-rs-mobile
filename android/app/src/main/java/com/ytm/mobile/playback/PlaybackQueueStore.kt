package com.ytm.mobile.playback

import androidx.compose.runtime.Immutable
import com.ytm.mobile.ffi.FfiStreamInfo
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object PlaybackCommands {
    const val ACTION_PLAY_INDEX = "com.ytm.mobile.action.PLAY_INDEX"
    const val EXTRA_INDEX = "index"

    const val ACTION_SET_SLEEP_TIMER = "com.ytm.mobile.action.SET_SLEEP_TIMER"
    const val EXTRA_SLEEP_MODE = "mode" // "off", "minutes", "end_of_track"
    const val EXTRA_SLEEP_MINUTES = "minutes"

    const val ACTION_SYNC_EQUALIZER = "com.ytm.mobile.action.SYNC_EQUALIZER"
    const val ACTION_SEEK_BY_DELTA = "com.ytm.mobile.action.SEEK_BY_DELTA"
    const val EXTRA_DELTA_MS = "delta_ms"
}

@Immutable
data class QueueState(
    val queueGeneration: Long = 0L,
    val tracks: List<FfiTrack> = emptyList(),
    val currentIndex: Int = -1,
    val sourceLabel: String = "Playing from Radio",
    val autoMixEnabled: Boolean = true,
    val isLoadingRadio: Boolean = false,
    val currentStream: FfiStreamInfo? = null,
    val isPlayingOffline: Boolean = false,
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
 * Keeps track metadata, queue generation, Up Next source label, and stream resolution state
 * synchronized even when next/previous or auto-advance happens from the lockscreen or Bluetooth.
 */
object PlaybackQueueStore {
    private val generationCounter = AtomicLong(0L)
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    fun setQueue(
        tracks: List<FfiTrack>,
        startIndex: Int,
        sourceLabel: String = "Playing from Radio",
        autoMixEnabled: Boolean = true,
    ): Long {
        val generation = generationCounter.incrementAndGet()
        val clamped = if (tracks.isEmpty()) -1 else startIndex.coerceIn(0, tracks.lastIndex)
        _state.value = QueueState(
            queueGeneration = generation,
            tracks = tracks,
            currentIndex = clamped,
            sourceLabel = sourceLabel,
            autoMixEnabled = autoMixEnabled,
            isLoadingRadio = false,
            currentStream = null,
            isResolving = clamped >= 0,
            errorMessage = null,
        )
        return generation
    }

    fun setLoadingRadio(generation: Long, loading: Boolean) {
        _state.update { current ->
            if (current.queueGeneration != generation) current
            else current.copy(isLoadingRadio = loading)
        }
    }

    fun appendTracks(generation: Long, newTracks: List<FfiTrack>) {
        _state.update { current ->
            if (current.queueGeneration != generation) {
                return@update current
            }
            if (newTracks.isEmpty()) {
                return@update current.copy(isLoadingRadio = false)
            }
            val existingIds = current.tracks.mapTo(HashSet(current.tracks.size + newTracks.size)) { it.id }
            val unique = newTracks.filter { it.id.isNotBlank() && existingIds.add(it.id) }
            if (unique.isEmpty()) {
                return@update current.copy(isLoadingRadio = false)
            }
            current.copy(
                tracks = current.tracks + unique,
                isLoadingRadio = false,
            )
        }
    }

    fun insertAfterCurrent(track: FfiTrack): Boolean {
        var startedEmpty = false
        _state.update { current ->
            if (current.tracks.isEmpty() || current.currentIndex !in current.tracks.indices) {
                startedEmpty = true
                val generation = generationCounter.incrementAndGet()
                return@update QueueState(
                    queueGeneration = generation,
                    tracks = listOf(track),
                    currentIndex = 0,
                    sourceLabel = "Playing from Radio",
                    autoMixEnabled = true,
                    isResolving = true,
                )
            }
            val splitAt = current.currentIndex + 1
            val playedAndCurrent = current.tracks.subList(0, splitAt)
            val upcoming = current.tracks.subList(splitAt, current.tracks.size)
            current.copy(tracks = playedAndCurrent + track + upcoming)
        }
        return startedEmpty
    }

    fun setRemoteSyncQueue(
        tracks: List<FfiTrack>,
        currentIndex: Int,
        sourceLabel: String,
    ): Long {
        val generation = generationCounter.incrementAndGet()
        val clamped = if (tracks.isEmpty()) -1 else currentIndex.coerceIn(0, tracks.lastIndex)
        val existing = _state.value
        val sameCurrent = clamped >= 0 && existing.currentTrack?.id == tracks.getOrNull(clamped)?.id
        _state.value = QueueState(
            queueGeneration = generation,
            tracks = tracks,
            currentIndex = clamped,
            sourceLabel = sourceLabel,
            autoMixEnabled = false,
            isLoadingRadio = false,
            currentStream = if (sameCurrent) existing.currentStream else null,
            isPlayingOffline = if (sameCurrent) existing.isPlayingOffline else false,
            isResolving = if (sameCurrent) existing.isResolving else clamped >= 0,
            errorMessage = null,
        )
        return generation
    }

    fun insertNext(track: FfiTrack) {
        _state.update { current ->
            if (current.tracks.isEmpty() || current.currentIndex !in current.tracks.indices) {
                val generation = generationCounter.incrementAndGet()
                return@update QueueState(
                    queueGeneration = generation,
                    tracks = listOf(track),
                    currentIndex = 0,
                    sourceLabel = "Playing from Radio",
                    autoMixEnabled = true,
                    isResolving = true,
                )
            }
            val splitAt = current.currentIndex + 1
            val playedAndCurrent = current.tracks.subList(0, splitAt)
            val upcoming = current.tracks.subList(splitAt, current.tracks.size)
                .filterNot { it.id == track.id }
            current.copy(tracks = playedAndCurrent + track + upcoming)
        }
    }

    fun addToQueue(track: FfiTrack) {
        _state.update { current ->
            if (current.tracks.isEmpty() || current.currentIndex !in current.tracks.indices) {
                val generation = generationCounter.incrementAndGet()
                return@update QueueState(
                    queueGeneration = generation,
                    tracks = listOf(track),
                    currentIndex = 0,
                    sourceLabel = "Playing from Radio",
                    autoMixEnabled = true,
                    isResolving = true,
                )
            }
            if (current.tracks.lastOrNull()?.id == track.id) {
                return@update current
            }
            current.copy(tracks = current.tracks + track)
        }
    }

    fun selectIndex(index: Int): FfiTrack? {
        val current = _state.value
        val track = current.tracks.getOrNull(index) ?: return null
        _state.update {
            it.copy(
                currentIndex = index,
                currentStream = null,
                isPlayingOffline = false,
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
                isPlayingOffline = false,
                isResolving = false,
                errorMessage = null,
            )
        }
    }

    fun setPlayingOffline() {
        _state.update {
            it.copy(
                currentStream = null,
                isPlayingOffline = true,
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
