package com.ytm.mobile.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import com.ytm.mobile.data.AudioQualityPref
import com.ytm.mobile.data.DownloadedTrack
import com.ytm.mobile.data.LocalStorage
import com.ytm.mobile.data.LocalizationManager
import com.ytm.mobile.data.OfflineDownloadManager
import com.ytm.mobile.data.YtmRepository
import com.ytm.mobile.ffi.FfiException
import com.ytm.mobile.ffi.FfiStreamInfo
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
import java.io.File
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
    private lateinit var powerManager: PowerManager
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var forwardingPlayer: YtmForwardingPlayer
    private var mediaSession: MediaSession? = null

    @Volatile
    private var currentSettings: AppSettings = AppSettings()

    private var serviceCreatedAtElapsedMs: Long = 0L
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null
    private var preResolveMonitorJob: Job? = null
    private var endOfTrackAdvanceJob: Job? = null
    private var radioTailJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var bluetoothResumeJob: Job? = null
    private var autoMixSeededKey: Pair<Long, String>? = null
    private var radioFetchInFlightKey: Pair<Long, String>? = null

    // Anti-double-skip, per-track error recovery, and consecutive auto-skip protection
    private var activePlaybackToken: Long = 0L
    private var lastHandledEndedToken: Long = -1L
    private var perTrackErrorRetryCount: Int = 0
    private var consecutiveAutoSkipCount: Int = 0

    // Short-lived pre-resolved stream cache for instantaneous Up Next transitions
    @Volatile
    private var preResolvedNext: PreResolvedTrack? = null

    @Volatile
    private var preResolveInFlightVideoId: String? = null

    // Network-change tracking (flushes stale Rust HTTP sockets & IP-bound pre-resolved URLs)
    private var connectivityManager: ConnectivityManager? = null
    private var serviceNetworkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var currentNetworkHandle: Long? = null

    private data class PreResolvedTrack(
        val videoId: String,
        val quality: AudioQualityPref,
        val preferHls: Boolean,
        val offlineEntry: DownloadedTrack?,
        val streamInfo: FfiStreamInfo?,
        val cachedAtElapsedMs: Long,
        val networkHandle: Long?,
    ) {
        fun isValidFor(
            targetVideoId: String,
            targetQuality: AudioQualityPref,
            targetPreferHls: Boolean,
            activeNetworkHandle: Long?,
        ): Boolean {
            if (videoId != targetVideoId) return false
            if (offlineEntry != null) {
                return File(offlineEntry.filePath).let { it.exists() && it.length() > 0L }
            }
            val info = streamInfo ?: return false
            if (quality != targetQuality || preferHls != targetPreferHls) return false
            // YouTube googlevideo URLs can be IP-bound; drop cache if mobile switched Wi-Fi <-> 4G/5G.
            if (networkHandle != null && activeNetworkHandle != null && networkHandle != activeNetworkHandle) {
                return false
            }
            if (SystemClock.elapsedRealtime() - cachedAtElapsedMs > PRE_RESOLVE_TTL_MS) return false
            val expiresAtSec = info.expiresAtUnix?.toLong()
            if (expiresAtSec != null) {
                val nowSec = System.currentTimeMillis() / 1000L
                if (nowSec >= expiresAtSec - STREAM_EXPIRY_SAFETY_MARGIN_SECS) return false
            }
            return true
        }
    }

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
        powerManager = getSystemService(PowerManager::class.java)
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
            .setWakeMode(C.WAKE_MODE_NETWORK)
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
        registerServiceNetworkMonitor()

        observeQueueCommands()
        observeHostQueueListChanges()
        observeNextTrackChanges()
        observeSettings()
    }

    private fun registerServiceNetworkMonitor() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        currentNetworkHandle = cm.activeNetwork?.networkHandle
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val newHandle = network.networkHandle
                val prevHandle = currentNetworkHandle
                currentNetworkHandle = newHandle
                if (prevHandle != null && prevHandle != newHandle) {
                    val caps = cm.getNetworkCapabilities(network)
                    if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) {
                        Log.i(TAG, "Network changed ($prevHandle -> $newHandle); resetting Rust HTTP pool and pre-resolve cache")
                        YtmRepository.notifyNetworkChanged()
                        preResolvedNext = null
                        preResolveInFlightVideoId = null
                    }
                }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            serviceNetworkCallback = callback
        }.onFailure { Log.w(TAG, "Could not register service network callback", it) }
    }

    private fun unregisterServiceNetworkMonitor() {
        val cb = serviceNetworkCallback ?: return
        serviceNetworkCallback = null
        runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
        connectivityManager = null
    }

    private fun observeNextTrackChanges() {
        serviceScope.launch {
            PlaybackQueueStore.state
                .map { state ->
                    val nextId = state.tracks.getOrNull(state.currentIndex + 1)?.id
                    Triple(state.queueGeneration, state.currentIndex, nextId)
                }
                .distinctUntilChanged()
                .collect { (_, index, nextId) ->
                    if (index >= 0 && !SyncPlayManager.isGuestActive) {
                        maybeExtendQueueWithRadio(index)
                        if (nextId != null && exoPlayer.playbackState == Player.STATE_READY && exoPlayer.playWhenReady) {
                            maybePreResolveNextTrack()
                        }
                    }
                }
        }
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
        unregisterServiceNetworkMonitor()
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        resolveJob?.cancel()
        preResolveJob?.cancel()
        preResolveMonitorJob?.cancel()
        endOfTrackAdvanceJob?.cancel()
        radioTailJob?.cancel()
        sleepTimerJob?.cancel()
        bluetoothResumeJob?.cancel()
        preResolvedNext = null
        preResolveInFlightVideoId = null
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
                consecutiveAutoSkipCount = 0
                perTrackErrorRetryCount = 0
                SyncPlayManager.onPlayerStateReady()
                if (!SyncPlayManager.isGuestActive) {
                    val idx = PlaybackQueueStore.state.value.currentIndex
                    if (idx >= 0) {
                        maybeExtendQueueWithRadio(idx)
                    }
                    startPreResolveMonitor()
                }
                return
            }
            if (playbackState == Player.STATE_ENDED) {
                if (exoPlayer.repeatMode == Player.REPEAT_MODE_ONE) {
                    exoPlayer.seekTo(0L)
                    exoPlayer.play()
                    return
                }
                if (PlaybackRuntimeState.sleepTimer.value == SleepTimerState.EndOfTrack) {
                    exoPlayer.pause()
                    exoPlayer.volume = 1.0f
                    PlaybackRuntimeState.setSleepTimer(SleepTimerState.Off)
                    PlaybackRuntimeState.emitSleepTimerPaused()
                    return
                }
                // Guest in Sync Play follows Host's transitions; otherwise (inactive or Host)
                // ALWAYS auto-advance directly in PlaybackService even when screen is off.
                if (SyncPlayManager.isGuestActive) {
                    return
                }
                val token = activePlaybackToken
                if (token == lastHandledEndedToken || resolveJob?.isActive == true) {
                    return
                }
                lastHandledEndedToken = token
                handleTrackEndedAutoAdvance(token)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val queueState = PlaybackQueueStore.state.value
            val track = queueState.currentTrack ?: return
            val stream = queueState.currentStream
            val resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val failedToken = activePlaybackToken

            // Up to 2 automatic recovery retries for online streams (handles HTTP 403 / 1 MiB
            // progressive cutoffs, expired stream URLs, or mid-playback Wi-Fi <-> 4G drops).
            if (!queueState.isPlayingOffline && perTrackErrorRetryCount < MAX_PLAYER_ERROR_RETRIES) {
                perTrackErrorRetryCount++
                val retryAttempt = perTrackErrorRetryCount
                invalidatePreResolvedIfMatches(track.id)

                val nextPreferHls = when {
                    retryAttempt == 1 && stream?.kind == FfiStreamKind.PROGRESSIVE -> true
                    retryAttempt == 1 -> false
                    else -> stream?.kind != FfiStreamKind.HLS
                }
                Log.w(
                    TAG,
                    "Playback error for ${track.id} (retry $retryAttempt/$MAX_PLAYER_ERROR_RETRIES, preferHls=$nextPreferHls)",
                    error,
                )
                if (retryAttempt >= 2) {
                    YtmRepository.notifyNetworkChanged()
                }
                serviceScope.launch {
                    if (retryAttempt >= 2) {
                        delay(450L)
                    }
                    if (activePlaybackToken != failedToken) return@launch
                    playQueueIndex(
                        index = queueState.currentIndex,
                        preferHls = nextPreferHls,
                        startPositionMs = resumePositionMs,
                        playWhenReady = true,
                        isRemoteGuestSync = SyncPlayManager.isGuestActive,
                        isErrorRetry = true,
                        forceFreshResolve = true,
                    )
                }
                return
            }

            Log.e(TAG, "Playback permanently failed for ${track.id} after retries", error)
            val reason = error.localizedMessage ?: "Playback failed"
            handleUnplayableTrackFailure(
                track = track,
                failedIndex = queueState.currentIndex,
                failedToken = failedToken,
                reason = reason,
                allowAutoSkip = !SyncPlayManager.isGuestActive,
            )
        }
    }

    private fun handleTrackEndedAutoAdvance(endedToken: Long) {
        val state = PlaybackQueueStore.state.value
        if (state.hasNext) {
            playQueueIndex(
                index = state.currentIndex + 1,
                isAutoAdvance = true,
            )
            return
        }
        if (!state.autoMixEnabled || state.currentTrack == null) {
            return
        }
        // End of radio queue reached while Auto-Mix is enabled: wait for any in-flight radio
        // refill (or fetch a fresh batch immediately) and continue playback seamlessly.
        endOfTrackAdvanceJob?.cancel()
        val targetGeneration = state.queueGeneration
        val seedTrackId = state.tracks.lastOrNull()?.id ?: state.currentTrack?.id ?: return
        endOfTrackAdvanceJob = serviceScope.launch {
            withTransientWakeLock("ytm:auto_advance_radio", 15_000L) {
                try {
                    if (radioTailJob?.isActive == true) {
                        radioTailJob?.join()
                    }
                    var latest = PlaybackQueueStore.state.value
                    if (latest.queueGeneration != targetGeneration || activePlaybackToken != endedToken || SyncPlayManager.isGuestActive) {
                        return@withTransientWakeLock
                    }
                    if (!latest.hasNext) {
                        fetchAndAppendRadioBatch(targetGeneration, seedTrackId, maxAttempts = 2)
                        latest = PlaybackQueueStore.state.value
                    }
                    if (latest.queueGeneration == targetGeneration &&
                        activePlaybackToken == endedToken &&
                        !SyncPlayManager.isGuestActive &&
                        latest.hasNext
                    ) {
                        playQueueIndex(
                            index = latest.currentIndex + 1,
                            isAutoAdvance = true,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Radio refill on STATE_ENDED failed for $seedTrackId", e)
                }
            }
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
        isAutoAdvance: Boolean = false,
        isErrorRetry: Boolean = false,
        forceFreshResolve: Boolean = false,
    ) {
        val track = PlaybackQueueStore.selectIndex(index) ?: return
        val myToken = ++activePlaybackToken
        if (!isAutoAdvance && !isErrorRetry) {
            consecutiveAutoSkipCount = 0
        }
        if (!isErrorRetry) {
            perTrackErrorRetryCount = 0
        }
        endOfTrackAdvanceJob?.cancel()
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
            withTransientWakeLock("ytm:resolve_track", 25_000L) {
                try {
                    val quality = currentSettings.audioQuality
                    val cached = if (!forceFreshResolve) {
                        takePreResolvedIfValid(
                            videoId = track.id,
                            quality = quality,
                            preferHls = preferHls,
                        )
                    } else {
                        invalidatePreResolvedIfMatches(track.id)
                        null
                    }

                    // 1. Offline-first check (either via pre-resolve cache or direct disk lookup)
                    val offlineEntry = cached?.offlineEntry ?: OfflineDownloadManager.getValidOfflineTrackSuspend(
                        context = this@PlaybackService,
                        videoId = track.id,
                    )
                    if (offlineEntry != null) {
                        withContext(Dispatchers.Main.immediate) {
                            if (activePlaybackToken != myToken) return@withContext
                            PlaybackQueueStore.setPlayingOffline()
                            audioEffects.updateTrackLoudness(null)
                            val mediaItem = TrackMediaMapper.toOfflineMediaItem(track, offlineEntry)
                            applyMediaItemToExoPlayer(
                                trackId = track.id,
                                mediaItem = mediaItem,
                                startPositionMs = startPositionMs,
                                playWhenReady = playWhenReady,
                                isRemoteGuestSync = isRemoteGuestSync,
                            )
                        }
                        return@withTransientWakeLock
                    }

                    // 2. Online stream resolution: instant hit from pre-resolved cache or resilient resolve with retries
                    val streamInfo = cached?.streamInfo ?: resolveOnlineStreamWithRetries(
                        videoId = track.id,
                        initialPreferHls = preferHls,
                        quality = quality,
                    )
                    withContext(Dispatchers.Main.immediate) {
                        if (activePlaybackToken != myToken) return@withContext
                        activeUserAgent.set(streamInfo.userAgent.ifBlank { DEFAULT_USER_AGENT })
                        PlaybackQueueStore.setResolvedStream(streamInfo)
                        audioEffects.updateTrackLoudness(streamInfo.loudnessDb)
                        val mediaItem = TrackMediaMapper.toMediaItem(track, streamInfo, quality)
                        applyMediaItemToExoPlayer(
                            trackId = track.id,
                            mediaItem = mediaItem,
                            startPositionMs = startPositionMs,
                            playWhenReady = playWhenReady,
                            isRemoteGuestSync = isRemoteGuestSync,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (activePlaybackToken != myToken) return@withTransientWakeLock
                    Log.e(TAG, "Failed to resolve stream for ${track.id}", e)
                    val isRateLimited = e is FfiException.RateLimited
                    handleUnplayableTrackFailure(
                        track = track,
                        failedIndex = index,
                        failedToken = myToken,
                        reason = YtmRepository.formatError(e),
                        allowAutoSkip = !isRemoteGuestSync && !isRateLimited,
                    )
                }
            }
        }
    }

    private fun applyMediaItemToExoPlayer(
        trackId: String,
        mediaItem: androidx.media3.common.MediaItem,
        startPositionMs: Long,
        playWhenReady: Boolean,
        isRemoteGuestSync: Boolean,
    ) {
        val (effectivePosMs, effectivePlay) = if (isRemoteGuestSync) {
            SyncPlayManager.computeFreshStartPositionForGuest(trackId, startPositionMs)
        } else {
            startPositionMs to playWhenReady
        }
        val applyPlayback = {
            exoPlayer.volume = 1.0f
            exoPlayer.setMediaItem(mediaItem, effectivePosMs)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = effectivePlay
            if (effectivePlay) {
                exoPlayer.play()
            }
        }
        if (isRemoteGuestSync) {
            SyncPlayManager.runWithRemoteSyncGuard(applyPlayback)
        } else {
            applyPlayback()
        }
        forwardingPlayer.notifyQueueCommandsChanged()
    }

    /**
     * Resolves an online audio stream with up to 2 automatic retries (3 attempts total):
     * - Permanent [FfiException.Unplayable] fails fast so auto-skip moves immediately to Up Next.
     * - [FfiException.RateLimited] retries once after a short wait then surfaces the exact message.
     * - Transient network/API errors flush stale HTTP pools and retry, finally trying HLS fallback.
     */
    private suspend fun resolveOnlineStreamWithRetries(
        videoId: String,
        initialPreferHls: Boolean,
        quality: AudioQualityPref,
    ): FfiStreamInfo {
        var lastError: Exception? = null
        var preferHls = initialPreferHls

        for (attempt in 0..MAX_RESOLVE_RETRIES) {
            try {
                return YtmRepository.resolveStream(
                    videoId = videoId,
                    preferHls = preferHls,
                    quality = quality,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: FfiException.Unplayable) {
                // Permanently unplayable (deleted/private/region-locked): do not stall retrying.
                throw e
            } catch (e: FfiException.RateLimited) {
                lastError = e
                if (attempt >= 1) throw e
                delay(800L)
            } catch (e: Exception) {
                lastError = e
                if (attempt >= MAX_RESOLVE_RETRIES) throw e
                Log.w(TAG, "Stream resolve attempt ${attempt + 1} failed for $videoId (${e.message}); retrying")
                if (e is FfiException.Network) {
                    YtmRepository.notifyNetworkChanged()
                }
                if (attempt == MAX_RESOLVE_RETRIES - 1) {
                    preferHls = !preferHls
                }
                delay(if (attempt == 0) 450L else 850L)
            }
        }
        throw lastError ?: IllegalStateException("Failed to resolve stream for $videoId")
    }

    private fun handleUnplayableTrackFailure(
        track: FfiTrack,
        failedIndex: Int,
        failedToken: Long,
        reason: String,
        allowAutoSkip: Boolean,
    ) {
        val state = PlaybackQueueStore.state.value
        val nextIndex = failedIndex + 1
        val canAutoSkip = allowAutoSkip &&
            nextIndex in state.tracks.indices &&
            consecutiveAutoSkipCount < MAX_CONSECUTIVE_AUTO_SKIPS

        if (canAutoSkip) {
            consecutiveAutoSkipCount++
            val message = formatSkippedTrackMessage(track.title, reason)
            PlaybackRuntimeState.emitPlaybackNotice(message)
            PlaybackQueueStore.markResolving(false)
            Log.w(TAG, "Auto-skipping unplayable track ${track.id} ($consecutiveAutoSkipCount/$MAX_CONSECUTIVE_AUTO_SKIPS): $reason")
            serviceScope.launch {
                delay(250L)
                if (activePlaybackToken != failedToken) return@launch
                if (SyncPlayManager.isGuestActive) return@launch
                val latest = PlaybackQueueStore.state.value
                if (nextIndex in latest.tracks.indices) {
                    playQueueIndex(
                        index = nextIndex,
                        isAutoAdvance = true,
                    )
                }
            }
        } else {
            // Stop stale playback cleanly so UI and ExoPlayer never stay desynchronized on old audio.
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            PlaybackQueueStore.setError(reason)
            forwardingPlayer.notifyQueueCommandsChanged()
        }
    }

    private fun formatSkippedTrackMessage(title: String, reason: String): String {
        val strings = runCatching {
            LocalizationManager.loadInitialSync(this, currentSettings.appLanguage)
        }.getOrNull()
        val shortReason = reason.trim().take(80)
        return if (strings != null) {
            if (shortReason.isNotEmpty()) {
                strings.get("mobile-playback-skipped-track-reason", "title" to title, "reason" to shortReason)
            } else {
                strings.get("mobile-playback-skipped-track", "title" to title)
            }
        } else {
            "Couldn't play \"$title\", skipping to next track"
        }
    }

    private fun startPreResolveMonitor() {
        if (preResolveMonitorJob?.isActive == true) return
        preResolveMonitorJob = serviceScope.launch {
            while (isActive) {
                delay(PRE_RESOLVE_POLL_INTERVAL_MS)
                if (SyncPlayManager.isGuestActive) continue
                if (exoPlayer.playbackState != Player.STATE_READY || !exoPlayer.playWhenReady) continue
                maybePreResolveNextTrack()
            }
        }
    }

    private fun maybePreResolveNextTrack() {
        val state = PlaybackQueueStore.state.value
        val currentIdx = state.currentIndex
        if (currentIdx < 0) return

        // Continuously keep Radio Auto-Mix topped up when <= 2 songs remain.
        maybeExtendQueueWithRadio(currentIdx)

        val nextTrack = state.tracks.getOrNull(currentIdx + 1) ?: return
        val quality = currentSettings.audioQuality
        val existing = preResolvedNext
        if (existing != null && existing.isValidFor(nextTrack.id, quality, false, currentNetworkHandle)) {
            return
        }
        if (preResolveInFlightVideoId == nextTrack.id && preResolveJob?.isActive == true) {
            return
        }

        val durationMs = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: state.currentStream?.durationMs?.toLong()?.takeIf { it > 0L }
            ?: state.currentTrack?.durationSecs?.toLong()?.times(1_000L)
            ?: 0L
        val positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val remainingMs = if (durationMs > 0L) (durationMs - positionMs).coerceAtLeast(0L) else Long.MAX_VALUE

        val shouldPreResolve = remainingMs <= PRE_RESOLVE_REMAINING_MS || positionMs >= PRE_RESOLVE_STABLE_PLAY_MS
        if (!shouldPreResolve) return

        preResolveInFlightVideoId = nextTrack.id
        val capturedNetworkHandle = currentNetworkHandle
        preResolveJob?.cancel()
        preResolveJob = serviceScope.launch(Dispatchers.IO) {
            try {
                // Check Offline Download locally first before hitting Rust / internet.
                val offlineEntry = OfflineDownloadManager.getValidOfflineTrackSuspend(
                    context = this@PlaybackService,
                    videoId = nextTrack.id,
                )
                if (offlineEntry != null) {
                    preResolvedNext = PreResolvedTrack(
                        videoId = nextTrack.id,
                        quality = quality,
                        preferHls = false,
                        offlineEntry = offlineEntry,
                        streamInfo = null,
                        cachedAtElapsedMs = SystemClock.elapsedRealtime(),
                        networkHandle = capturedNetworkHandle,
                    )
                    return@launch
                }

                val streamInfo = YtmRepository.resolveStream(
                    videoId = nextTrack.id,
                    preferHls = false,
                    quality = quality,
                )
                preResolvedNext = PreResolvedTrack(
                    videoId = nextTrack.id,
                    quality = quality,
                    preferHls = false,
                    offlineEntry = null,
                    streamInfo = streamInfo,
                    cachedAtElapsedMs = SystemClock.elapsedRealtime(),
                    networkHandle = capturedNetworkHandle,
                )
                Log.d(TAG, "Pre-resolved Up Next stream for ${nextTrack.id}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Optional pre-resolve skipped for ${nextTrack.id}: ${e.message}")
            } finally {
                if (preResolveInFlightVideoId == nextTrack.id) {
                    preResolveInFlightVideoId = null
                }
            }
        }
    }

    private fun takePreResolvedIfValid(
        videoId: String,
        quality: AudioQualityPref,
        preferHls: Boolean,
    ): PreResolvedTrack? {
        val candidate = preResolvedNext ?: return null
        if (!candidate.isValidFor(videoId, quality, preferHls, currentNetworkHandle)) {
            if (candidate.videoId == videoId) {
                preResolvedNext = null
            }
            return null
        }
        preResolvedNext = null
        return candidate
    }

    private fun invalidatePreResolvedIfMatches(videoId: String) {
        if (preResolvedNext?.videoId == videoId) {
            preResolvedNext = null
        }
    }

    private fun maybeExtendQueueWithRadio(currentIndex: Int) {
        val state = PlaybackQueueStore.state.value
        if (!state.autoMixEnabled || state.tracks.isEmpty() || SyncPlayManager.isGuestActive) return
        if (state.isLoadingRadio) return
        if (state.tracks.lastIndex - currentIndex > RADIO_REFILL_THRESHOLD) return
        val lastTrack = state.tracks.lastOrNull() ?: return
        val seedKey = state.queueGeneration to lastTrack.id
        if (autoMixSeededKey == seedKey || radioFetchInFlightKey == seedKey) return

        radioFetchInFlightKey = seedKey
        radioTailJob?.cancel()
        val targetGeneration = state.queueGeneration
        radioTailJob = serviceScope.launch {
            try {
                val added = fetchAndAppendRadioBatch(targetGeneration, lastTrack.id, maxAttempts = 2)
                if (added > 0) {
                    autoMixSeededKey = seedKey
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (radioFetchInFlightKey == seedKey) {
                    radioFetchInFlightKey = null
                }
            }
        }
    }

    private suspend fun fetchAndAppendRadioBatch(
        targetGeneration: Long,
        seedVideoId: String,
        maxAttempts: Int,
    ): Int {
        PlaybackQueueStore.setLoadingRadio(targetGeneration, true)
        var addedCount = 0
        try {
            val beforeCount = PlaybackQueueStore.state.value.tracks.size
            for (attempt in 0 until maxAttempts) {
                try {
                    val nextTracks = YtmRepository.fetchRadioQueue(seedVideoId)
                    PlaybackQueueStore.appendTracks(targetGeneration, nextTracks)
                    val afterState = PlaybackQueueStore.state.value
                    if (afterState.queueGeneration == targetGeneration) {
                        addedCount = (afterState.tracks.size - beforeCount).coerceAtLeast(0)
                    }
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Radio continuation attempt ${attempt + 1} failed for $seedVideoId", e)
                    if (attempt + 1 < maxAttempts) {
                        delay(600L)
                    }
                }
            }
        } finally {
            PlaybackQueueStore.setLoadingRadio(targetGeneration, false)
        }
        return addedCount
    }

    private suspend inline fun <T> withTransientWakeLock(
        tag: String,
        timeoutMs: Long,
        crossinline block: suspend () -> T,
    ): T {
        val wakeLock = runCatching {
            powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply {
                setReferenceCounted(false)
                acquire(timeoutMs)
            }
        }.getOrNull()
        return try {
            block()
        } finally {
            runCatching {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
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
        private const val PRE_RESOLVE_POLL_INTERVAL_MS = 2_000L
        private const val PRE_RESOLVE_REMAINING_MS = 20_000L
        private const val PRE_RESOLVE_STABLE_PLAY_MS = 8_000L
        private const val PRE_RESOLVE_TTL_MS = 4 * 60_000L
        private const val STREAM_EXPIRY_SAFETY_MARGIN_SECS = 120L
        private const val RADIO_REFILL_THRESHOLD = 2
        private const val MAX_RESOLVE_RETRIES = 2
        private const val MAX_PLAYER_ERROR_RETRIES = 2
        private const val MAX_CONSECUTIVE_AUTO_SKIPS = 5
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    }
}
