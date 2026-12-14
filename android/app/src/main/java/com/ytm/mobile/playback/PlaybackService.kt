package com.ytm.mobile.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.ytm.mobile.MainActivity
import com.ytm.mobile.data.YtmRepository
import com.ytm.mobile.ffi.FfiStreamKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicReference

/**
 * Background audio playback service built on Media3 [MediaSessionService] and [ExoPlayer].
 *
 * Responsibilities:
 * - Keeps playback running in a foreground service with lockscreen notification & Bluetooth AVRCP controls.
 * - Attaches the exact `User-Agent` returned by Rust's `getStreamUrl()` to every progressive/HLS HTTP request.
 * - Handles Next/Previous commands and automatic queue advancement even when the UI is in the background.
 * - Automatically falls back from progressive to HLS (itag 234) if googlevideo rejects a progressive stream.
 * - Continues queues with Auto-Mix Radio when nearing the last 2 tracks of an album/playlist/radio queue.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val activeUserAgent = AtomicReference(DEFAULT_USER_AGENT)

    private lateinit var exoPlayer: ExoPlayer
    private lateinit var forwardingPlayer: YtmForwardingPlayer
    private var mediaSession: MediaSession? = null

    private var resolveJob: Job? = null
    private var radioTailJob: Job? = null
    private var autoMixSeededKey: Pair<Long, String>? = null
    private var hlsFallbackAttemptedForTrackId: String? = null

    override fun onCreate() {
        super.onCreate()

        val httpDataSourceFactory = DataSource.Factory {
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(30_000)
                .setUserAgent(activeUserAgent.get())
                .createDataSource()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this).setDataSourceFactory(httpDataSourceFactory)
            )
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exoPlayer.addListener(playerListener)

        forwardingPlayer = YtmForwardingPlayer(
            player = exoPlayer,
            hasNext = { PlaybackQueueStore.state.value.hasNext },
            hasPrevious = {
                PlaybackQueueStore.state.value.hasPrevious || exoPlayer.currentPosition > RESTART_THRESHOLD_MS
            },
            onSkipNext = { skipToNext() },
            onSkipPrevious = { skipToPrevious() },
        )

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaSession = MediaSession.Builder(this, forwardingPlayer)
            .setSessionActivity(openAppIntent)
            .setCallback(sessionCallback)
            .build()

        serviceScope.launch {
            PlaybackQueueStore.state
                .map { it.hasNext to it.hasPrevious }
                .distinctUntilChanged()
                .collect {
                    forwardingPlayer.notifyQueueCommandsChanged()
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        resolveJob?.cancel()
        radioTailJob?.cancel()
        serviceScope.cancel()
        mediaSession?.run {
            exoPlayer.removeListener(playerListener)
            exoPlayer.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(PlaybackCommands.ACTION_PLAY_INDEX, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == PlaybackCommands.ACTION_PLAY_INDEX) {
                val index = args.getInt(
                    PlaybackCommands.EXTRA_INDEX,
                    PlaybackQueueStore.state.value.currentIndex,
                )
                playQueueIndex(index)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && PlaybackQueueStore.state.value.hasNext) {
                skipToNext()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val queueState = PlaybackQueueStore.state.value
            val track = queueState.currentTrack ?: return
            val stream = queueState.currentStream
            val resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)

            // If googlevideo rejects a progressive stream (e.g. HTTP 403 / 1 MiB cutoff),
            // retry once using HLS (itag 234) and resume from the last position.
            if (stream?.kind == FfiStreamKind.PROGRESSIVE && hlsFallbackAttemptedForTrackId != track.id) {
                Log.w(TAG, "Progressive stream failed for ${track.id}; retrying with HLS", error)
                hlsFallbackAttemptedForTrackId = track.id
                playQueueIndex(
                    index = queueState.currentIndex,
                    preferHls = true,
                    startPositionMs = resumePositionMs,
                )
                return
            }

            Log.e(TAG, "Playback error for ${track.id}", error)
            PlaybackQueueStore.setError(error.localizedMessage ?: "Playback failed")
        }
    }

    private fun skipToNext() {
        val state = PlaybackQueueStore.state.value
        if (state.hasNext) {
            playQueueIndex(state.currentIndex + 1)
        }
    }

    private fun skipToPrevious() {
        val state = PlaybackQueueStore.state.value
        if (exoPlayer.currentPosition > RESTART_THRESHOLD_MS) {
            exoPlayer.seekTo(0L)
            return
        }
        if (state.hasPrevious) {
            playQueueIndex(state.currentIndex - 1)
        } else {
            exoPlayer.seekTo(0L)
        }
    }

    private fun playQueueIndex(
        index: Int,
        preferHls: Boolean = false,
        startPositionMs: Long = 0L,
    ) {
        val track = PlaybackQueueStore.selectIndex(index) ?: return
        if (!preferHls) {
            hlsFallbackAttemptedForTrackId = null
        }
        forwardingPlayer.notifyQueueCommandsChanged()
        maybeExtendQueueWithRadio(index)

        resolveJob?.cancel()
        resolveJob = serviceScope.launch {
            try {
                val streamInfo = YtmRepository.resolveStream(track.id, preferHls = preferHls)
                withContext(Dispatchers.Main.immediate) {
                    activeUserAgent.set(streamInfo.userAgent.ifBlank { DEFAULT_USER_AGENT })
                    PlaybackQueueStore.setResolvedStream(streamInfo)
                    val mediaItem = TrackMediaMapper.toMediaItem(track, streamInfo)
                    exoPlayer.setMediaItem(mediaItem, startPositionMs)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                    forwardingPlayer.notifyQueueCommandsChanged()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to resolve stream for ${track.id}", e)
                PlaybackQueueStore.setError(YtmRepository.formatError(e))
            }
        }
    }

    private fun maybeExtendQueueWithRadio(currentIndex: Int) {
        val state = PlaybackQueueStore.state.value
        if (!state.autoMixEnabled || state.tracks.size <= 1) return
        if (state.tracks.lastIndex - currentIndex > 2) return
        val lastTrack = state.tracks.lastOrNull() ?: return
        val seedKey = state.queueGeneration to lastTrack.id
        if (autoMixSeededKey == seedKey) return

        autoMixSeededKey = seedKey
        radioTailJob?.cancel()
        val targetGeneration = state.queueGeneration
        radioTailJob = serviceScope.launch {
            try {
                PlaybackQueueStore.setLoadingRadio(targetGeneration, true)
                val nextTracks = YtmRepository.fetchRadioQueue(lastTrack.id)
                PlaybackQueueStore.appendTracks(targetGeneration, nextTracks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Optional radio continuation failed for ${lastTrack.id}", e)
                PlaybackQueueStore.setLoadingRadio(targetGeneration, false)
            }
        }
    }

    /**
     * Wraps [ExoPlayer] so [MediaSession] advertises Next/Previous actions to the lockscreen
     * notification and Bluetooth headsets even though ExoPlayer only holds the currently
     * resolved stream item.
     */
    private class YtmForwardingPlayer(
        player: Player,
        private val hasNext: () -> Boolean,
        private val hasPrevious: () -> Boolean,
        private val onSkipNext: () -> Unit,
        private val onSkipPrevious: () -> Unit,
    ) : ForwardingPlayer(player) {

        private val trackedListeners = CopyOnWriteArraySet<Player.Listener>()

        override fun addListener(listener: Player.Listener) {
            trackedListeners.add(listener)
            super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            trackedListeners.remove(listener)
            super.removeListener(listener)
        }

        fun notifyQueueCommandsChanged() {
            val commands = availableCommands
            trackedListeners.forEach { it.onAvailableCommandsChanged(commands) }
        }

        override fun getAvailableCommands(): Player.Commands {
            val builder = super.getAvailableCommands().buildUpon()
            if (hasNext()) {
                builder.add(Player.COMMAND_SEEK_TO_NEXT)
                builder.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            } else {
                builder.remove(Player.COMMAND_SEEK_TO_NEXT)
                builder.remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            }
            if (hasPrevious()) {
                builder.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                builder.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            } else {
                builder.remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                builder.remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            }
            return builder.build()
        }

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> hasNext()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> hasPrevious()
            else -> super.isCommandAvailable(command)
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun hasNext(): Boolean = hasNext.invoke()

        override fun hasNextMediaItem(): Boolean = hasNext()

        override fun hasPreviousMediaItem(): Boolean = hasPrevious()

        override fun seekToNext() = onSkipNext()

        override fun seekToNextMediaItem() = onSkipNext()

        override fun seekToPrevious() = onSkipPrevious()

        override fun seekToPreviousMediaItem() = onSkipPrevious()
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val RESTART_THRESHOLD_MS = 3_000L
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    }
}
