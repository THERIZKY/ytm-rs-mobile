package com.ytm.mobile.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.ytm.mobile.MainActivity
import com.ytm.mobile.data.AppSettings
import com.ytm.mobile.data.LocalStorage
import com.ytm.mobile.data.OfflineDownloadManager
import com.ytm.mobile.data.YtmRepository
import com.ytm.mobile.ffi.FfiStreamKind
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicReference

/**
 * Background audio playback service built on Media3 [MediaSessionService] and [ExoPlayer].
 *
 * Responsibilities:
 * - Smart LRU audio stream caching via [AudioCacheManager] (`SimpleCache` + `CacheDataSource.Factory`).
 * - Offline-first playback: plays downloaded `filesDir/downloads/<videoId>.audio` directly via
 *   `Uri.fromFile` with zero network or Rust calls.
 * - Real-time Volume Normalization (`DynamicsProcessing` / `LoudnessEnhancer`) & fallback 5-band
 *   Equalizer + Bass Boost via [AudioEffectsController], cleanly released in [onDestroy].
 * - Background Sleep Timer with 3-second smooth volume fade-out and automatic volume reset to 1.0f.
 * - Permission-free Bluetooth / Wired Headset Auto-Resume via [AudioManager.registerAudioDeviceCallback].
 * - Automatic HLS fallback and Radio Auto-Mix queue continuation.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val activeUserAgent = AtomicReference(DEFAULT_USER_AGENT)
    private val audioEffects = AudioEffectsController()

    private lateinit var localStorage: LocalStorage
    private lateinit var audioManager: AudioManager
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var forwardingPlayer: YtmForwardingPlayer
    private var mediaSession: MediaSession? = null

    @Volatile
    private var currentSettings: AppSettings = AppSettings()

    private var serviceCreatedAtElapsedMs: Long = 0L
    private var resolveJob: Job? = null
    private var radioTailJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var bluetoothResumeJob: Job? = null
    private var autoMixSeededKey: Pair<Long, String>? = null
    private var hlsFallbackAttemptedForTrackId: String? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            // Ignore the initial synthetic callback triggered immediately upon registration
            if (SystemClock.elapsedRealtime() - serviceCreatedAtElapsedMs < INITIAL_DEVICE_CALLBACK_IGNORE_MS) {
                return
            }
            if (!currentSettings.bluetoothAutoResumeEnabled) return
            if (SyncPlayManager.isGuestActive) return
            val hasExternalAudioSink = addedDevices.any(::isAutoResumeOutputDevice)
            if (!hasExternalAudioSink) return

            val queueState = PlaybackQueueStore.state.value
            if (queueState.currentTrack == null) return
            if (exoPlayer.isPlaying || exoPlayer.playWhenReady) return

            bluetoothResumeJob?.cancel()
            bluetoothResumeJob = serviceScope.launch {
                // Allow Bluetooth A2DP / BLE audio routing to stabilize before resuming
                delay(BLUETOOTH_RESUME_DELAY_MS)
                if (!currentSettings.bluetoothAutoResumeEnabled) return@launch
                if (exoPlayer.isPlaying || exoPlayer.playWhenReady) return@launch
                val latestQueue = PlaybackQueueStore.state.value
                if (latestQueue.currentTrack == null) return@launch

                if (exoPlayer.mediaItemCount > 0 && exoPlayer.playbackState != Player.STATE_IDLE) {
                    if (exoPlayer.playbackState == Player.STATE_ENDED) {
                        exoPlayer.seekTo(0L)
                    }
                    exoPlayer.volume = 1.0f
                    exoPlayer.play()
                } else if (latestQueue.currentIndex >= 0) {
                    playQueueIndex(latestQueue.currentIndex)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        serviceCreatedAtElapsedMs = SystemClock.elapsedRealtime()
        localStorage = LocalStorage(this)
        audioManager = getSystemService(AudioManager::class.java)
        OfflineDownloadManager.initialize(this)

        val cache = AudioCacheManager.getOrCreateCache(this, currentSettings.streamCacheLimitMb)

        val httpDataSourceFactory = DataSource.Factory {
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(30_000)
                .setUserAgent(activeUserAgent.get())
                .createDataSource()
        }

        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(httpDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        // DefaultDataSource routes `file://` directly to FileDataSource (bypassing HTTP & SimpleCache)
        // while routing `http://` & `https://` through CacheDataSource -> SimpleCache -> DefaultHttpDataSource.
        val unifiedDataSourceFactory = DefaultDataSource.Factory(this, cacheDataSourceFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this).setDataSourceFactory(unifiedDataSourceFactory),
            )
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exoPlayer.addListener(playerListener)
        if (exoPlayer.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            audioEffects.attachToSession(exoPlayer.audioSessionId)
        }

        forwardingPlayer = YtmForwardingPlayer(
            player = exoPlayer,
            hasNext = { PlaybackQueueStore.state.value.hasNext },
            hasPrevious = {
                PlaybackQueueStore.state.value.hasPrevious || exoPlayer.currentPosition > RESTART_THRESHOLD_MS
            },
            onSkipNext = {
                if (SyncPlayManager.isGuestActive) {
                    SyncPlayManager.requestGuestSkipNext()
                } else {
                    skipToNext()
                }
            },
            onSkipPrevious = {
                if (SyncPlayManager.isGuestActive) {
                    SyncPlayManager.requestGuestSkipPrevious()
                } else {
                    skipToPrevious()
                }
            },
        )

        SyncPlayManager.attachService(
            context = this,
            playbackBridge = object : SyncPlaybackBridge {
                override val exoPlayer: ExoPlayer
                    get() = this@PlaybackService.exoPlayer

                override val serviceScope: CoroutineScope
                    get() = this@PlaybackService.serviceScope

                override fun loadTrackForSync(
                    tracks: List<FfiTrack>,
                    index: Int,
                    initialPositionMs: Long,
                    playWhenReady: Boolean,
                    isRemoteGuestSync: Boolean,
                ) {
                    val roomCode = SyncPlayManager.state.value.roomCode
                    PlaybackQueueStore.setRemoteSyncQueue(
                        tracks = tracks,
                        currentIndex = index,
                        sourceLabel = if (roomCode.isNotBlank()) "Sync Play • $roomCode" else "Sync Play",
                    )
                    playQueueIndex(
                        index = index,
                        preferHls = false,
                        startPositionMs = initialPositionMs,
                        playWhenReady = playWhenReady,
                        isRemoteGuestSync = isRemoteGuestSync,
                    )
                }

                override fun playHostQueueIndex(index: Int, startPositionMs: Long) {
                    playQueueIndex(
                        index = index,
                        preferHls = false,
                        startPositionMs = startPositionMs,
                        playWhenReady = true,
                        isRemoteGuestSync = false,
                    )
                }

                override fun skipHostNext() {
                    skipToNext()
                }

                override fun skipHostPrevious() {
                    skipToPrevious()
                }
            },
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

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))

        observeQueueCommands()
        observeHostQueueListChanges()
        observeSettings()
    }

    private fun observeQueueCommands() {
        serviceScope.launch {
            PlaybackQueueStore.state
                .map { it.hasNext to it.hasPrevious }
                .distinctUntilChanged()
                .collect {
                    forwardingPlayer.notifyQueueCommandsChanged()
                }
        }
    }

    private fun observeHostQueueListChanges() {
        serviceScope.launch {
            var lastIds: List<String> = emptyList()
            var lastIndex: Int = -1
            PlaybackQueueStore.state
                .map { it.tracks.map(FfiTrack::id) to it.currentIndex }
                .distinctUntilChanged()
                .collect { (ids, index) ->
                    val listModifiedOnSameTrack = ids != lastIds && index == lastIndex && index >= 0
                    lastIds = ids
                    lastIndex = index
                    if (listModifiedOnSameTrack && SyncPlayManager.isHostActive && !SyncPlayManager.isApplyingRemoteSync()) {
                        SyncPlayManager.onHostQueueChanged()
                    }
                }
        }
    }

    private fun observeSettings() {
        serviceScope.launch {
            var lastCacheLimitMb = -1
            localStorage.appSettings.collect { settings ->
                currentSettings = settings
                audioEffects.setNormalization(settings.volumeNormalizationEnabled)
                audioEffects.applyEqualizerConfig(
                    enabled = settings.equalizerEnabled,
                    bandLevelsMb = settings.equalizerBandLevelsMb,
                    bassBoostStrength = settings.bassBoostStrength,
                )
                if (lastCacheLimitMb != settings.streamCacheLimitMb) {
                    lastCacheLimitMb = settings.streamCacheLimitMb
                    launch(Dispatchers.IO) {
                        AudioCacheManager.updateLimitMb(this@PlaybackService, settings.streamCacheLimitMb)
                    }
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (!SyncPlayManager.isActive && (player == null || !player.playWhenReady || player.mediaItemCount == 0)) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        SyncPlayManager.detachService()
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        resolveJob?.cancel()
        radioTailJob?.cancel()
        sleepTimerJob?.cancel()
        bluetoothResumeJob?.cancel()
        PlaybackRuntimeState.setSleepTimer(SleepTimerState.Off)
        audioEffects.release()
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
                .add(SessionCommand(PlaybackCommands.ACTION_SET_SLEEP_TIMER, Bundle.EMPTY))
                .add(SessionCommand(PlaybackCommands.ACTION_SYNC_EQUALIZER, Bundle.EMPTY))
                .add(SessionCommand(PlaybackCommands.ACTION_SEEK_BY_DELTA, Bundle.EMPTY))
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
            when (customCommand.customAction) {
                PlaybackCommands.ACTION_PLAY_INDEX -> {
                    val index = args.getInt(
                        PlaybackCommands.EXTRA_INDEX,
                        PlaybackQueueStore.state.value.currentIndex,
                    )
                    if (SyncPlayManager.isGuestActive) {
                        SyncPlayManager.requestGuestJumpToIndex(index)
                    } else {
                        playQueueIndex(index)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                PlaybackCommands.ACTION_SET_SLEEP_TIMER -> {
                    val mode = args.getString(PlaybackCommands.EXTRA_SLEEP_MODE, "off")
                    val minutes = args.getInt(PlaybackCommands.EXTRA_SLEEP_MINUTES, 0)
                    applySleepTimerCommand(mode, minutes)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                PlaybackCommands.ACTION_SYNC_EQUALIZER -> {
                    if (exoPlayer.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                        audioEffects.attachToSession(exoPlayer.audioSessionId)
                    }
                    audioEffects.ensureEqualizerReady()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                PlaybackCommands.ACTION_SEEK_BY_DELTA -> {
                    val deltaMs = args.getLong(PlaybackCommands.EXTRA_DELTA_MS, 0L)
                    if (SyncPlayManager.isGuestActive) {
                        SyncPlayManager.requestGuestSeekByDelta(deltaMs)
                    } else {
                        val rawDuration = exoPlayer.duration
                        val nextRaw = (exoPlayer.currentPosition + deltaMs).coerceAtLeast(0L)
                        val clamped = if (rawDuration != C.TIME_UNSET && rawDuration > 0L) {
                            nextRaw.coerceAtMost((rawDuration - 200L).coerceAtLeast(0L))
                        } else {
                            nextRaw
                        }
                        exoPlayer.seekTo(clamped)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    private fun applySleepTimerCommand(mode: String, minutes: Int) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        exoPlayer.volume = 1.0f

        when (mode) {
            "end_of_track" -> {
                PlaybackRuntimeState.setSleepTimer(SleepTimerState.EndOfTrack)
            }

            "minutes" -> {
                val safeMinutes = minutes.coerceIn(1, 480)
                val totalMs = safeMinutes * 60_000L
                val endElapsedMs = SystemClock.elapsedRealtime() + totalMs
                PlaybackRuntimeState.setSleepTimer(SleepTimerState.Countdown(totalMs, totalMs))

                sleepTimerJob = serviceScope.launch {
                    while (isActive) {
                        val remainingMs = (endElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                        if (remainingMs <= 0L) {
                            exoPlayer.pause()
                            exoPlayer.volume = 1.0f
                            PlaybackRuntimeState.setSleepTimer(SleepTimerState.Off)
                            PlaybackRuntimeState.emitSleepTimerPaused()
                            break
                        }
                        PlaybackRuntimeState.setSleepTimer(SleepTimerState.Countdown(remainingMs, totalMs))
                        if (remainingMs <= SLEEP_FADE_OUT_MS) {
                            val fadeVol = (remainingMs.toFloat() / SLEEP_FADE_OUT_MS.toFloat())
                                .coerceIn(0.02f, 1.0f)
                            exoPlayer.volume = fadeVol
                            delay(100L)
                        } else {
                            if (exoPlayer.volume != 1.0f) {
                                exoPlayer.volume = 1.0f
                            }
                            delay(minOf(500L, remainingMs - SLEEP_FADE_OUT_MS).coerceAtLeast(100L))
                        }
                    }
                }
            }

            else -> {
                PlaybackRuntimeState.setSleepTimer(SleepTimerState.Off)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            audioEffects.attachToSession(audioSessionId)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (SyncPlayManager.isHostActive && !SyncPlayManager.isApplyingRemoteSync()) {
                SyncPlayManager.onHostPlayPauseChanged(
                    playWhenReady = playWhenReady,
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                )
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                SyncPlayManager.isHostActive &&
                !SyncPlayManager.isApplyingRemoteSync()
            ) {
                SyncPlayManager.onHostSeeked(newPosition.positionMs.coerceAtLeast(0L))
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                SyncPlayManager.onPlayerStateReady()
                return
            }
            if (playbackState == Player.STATE_ENDED) {
                if (PlaybackRuntimeState.sleepTimer.value == SleepTimerState.EndOfTrack) {
                    exoPlayer.pause()
                    exoPlayer.volume = 1.0f
                    PlaybackRuntimeState.setSleepTimer(SleepTimerState.Off)
                    PlaybackRuntimeState.emitSleepTimerPaused()
                    return
                }
                if (!SyncPlayManager.isGuestActive && PlaybackQueueStore.state.value.hasNext) {
                    skipToNext()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val queueState = PlaybackQueueStore.state.value
            val track = queueState.currentTrack ?: return
            val stream = queueState.currentStream
            val resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)

            // If googlevideo rejects a progressive stream (e.g. HTTP 403 / 1 MiB cutoff),
            // retry once using HLS (itag 234) and resume from the last position.
            if (!queueState.isPlayingOffline &&
                stream?.kind == FfiStreamKind.PROGRESSIVE &&
                hlsFallbackAttemptedForTrackId != track.id
            ) {
                Log.w(TAG, "Progressive stream failed for ${track.id}; retrying with HLS", error)
                hlsFallbackAttemptedForTrackId = track.id
                playQueueIndex(
                    index = queueState.currentIndex,
                    preferHls = true,
                    startPositionMs = resumePositionMs,
                    playWhenReady = exoPlayer.playWhenReady,
                    isRemoteGuestSync = SyncPlayManager.isGuestActive,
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
        playWhenReady: Boolean = true,
        isRemoteGuestSync: Boolean = false,
    ) {
        val track = PlaybackQueueStore.selectIndex(index) ?: return
        if (!preferHls) {
            hlsFallbackAttemptedForTrackId = null
        }
        forwardingPlayer.notifyQueueCommandsChanged()
        if (!isRemoteGuestSync) {
            maybeExtendQueueWithRadio(index)
            if (SyncPlayManager.isHostActive && !SyncPlayManager.isApplyingRemoteSync()) {
                SyncPlayManager.onHostQueueChanged(
                    explicitPositionMs = startPositionMs,
                    explicitPlaying = playWhenReady,
                )
            }
        }

        resolveJob?.cancel()
        resolveJob = serviceScope.launch {
            try {
                // 1. Offline-first check: play downloaded local file directly without touching Rust / internet!
                val offlineEntry = OfflineDownloadManager.getValidOfflineTrackSuspend(
                    context = this@PlaybackService,
                    videoId = track.id,
                )
                if (offlineEntry != null) {
                    withContext(Dispatchers.Main.immediate) {
                        PlaybackQueueStore.setPlayingOffline()
                        audioEffects.updateTrackLoudness(null)
                        val mediaItem = TrackMediaMapper.toOfflineMediaItem(track, offlineEntry)
                        val (effectivePosMs, effectivePlay) = if (isRemoteGuestSync) {
                            SyncPlayManager.computeFreshStartPositionForGuest(track.id, startPositionMs)
                        } else {
                            startPositionMs to playWhenReady
                        }
                        val applyPlayback = {
                            exoPlayer.volume = 1.0f
                            exoPlayer.setMediaItem(mediaItem, effectivePosMs)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = effectivePlay
                        }
                        if (isRemoteGuestSync) {
                            SyncPlayManager.runWithRemoteSyncGuard(applyPlayback)
                        } else {
                            applyPlayback()
                        }
                        forwardingPlayer.notifyQueueCommandsChanged()
                    }
                    return@launch
                }

                // 2. Online stream resolution honoring user's Audio Quality preference
                val quality = currentSettings.audioQuality
                val streamInfo = YtmRepository.resolveStream(
                    videoId = track.id,
                    preferHls = preferHls,
                    quality = quality,
                )
                withContext(Dispatchers.Main.immediate) {
                    activeUserAgent.set(streamInfo.userAgent.ifBlank { DEFAULT_USER_AGENT })
                    PlaybackQueueStore.setResolvedStream(streamInfo)
                    audioEffects.updateTrackLoudness(streamInfo.loudnessDb)
                    val mediaItem = TrackMediaMapper.toMediaItem(track, streamInfo, quality)
                    val (effectivePosMs, effectivePlay) = if (isRemoteGuestSync) {
                        SyncPlayManager.computeFreshStartPositionForGuest(track.id, startPositionMs)
                    } else {
                        startPositionMs to playWhenReady
                    }
                    val applyPlayback = {
                        exoPlayer.volume = 1.0f
                        exoPlayer.setMediaItem(mediaItem, effectivePosMs)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = effectivePlay
                    }
                    if (isRemoteGuestSync) {
                        SyncPlayManager.runWithRemoteSyncGuard(applyPlayback)
                    } else {
                        applyPlayback()
                    }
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

    private fun isAutoResumeOutputDevice(device: AudioDeviceInfo): Boolean {
        if (!device.isSink) return false
        return when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            -> true

            else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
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

        override fun play() {
            if (SyncPlayManager.isGuestActive) {
                if (!wrappedPlayer.playWhenReady) {
                    SyncPlayManager.requestGuestTogglePlayPause()
                }
                return
            }
            super.play()
        }

        override fun pause() {
            if (SyncPlayManager.isGuestActive) {
                if (wrappedPlayer.playWhenReady) {
                    SyncPlayManager.requestGuestTogglePlayPause()
                }
                return
            }
            super.pause()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (SyncPlayManager.isGuestActive) {
                if (wrappedPlayer.playWhenReady != playWhenReady) {
                    SyncPlayManager.requestGuestTogglePlayPause()
                }
                return
            }
            super.setPlayWhenReady(playWhenReady)
        }

        override fun seekTo(positionMs: Long) {
            if (SyncPlayManager.isGuestActive) {
                SyncPlayManager.requestGuestSeekTo(positionMs)
                return
            }
            super.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (SyncPlayManager.isGuestActive) {
                SyncPlayManager.requestGuestSeekTo(positionMs)
                return
            }
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val RESTART_THRESHOLD_MS = 3_000L
        private const val SLEEP_FADE_OUT_MS = 3_000L
        private const val INITIAL_DEVICE_CALLBACK_IGNORE_MS = 1_500L
        private const val BLUETOOTH_RESUME_DELAY_MS = 650L
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    }
}
