package com.ytm.mobile.playback

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.ytm.mobile.ffi.FfiException
import com.ytm.mobile.data.YtmRepository
import com.ytm.mobile.ffi.FfiSyncCloseReason
import com.ytm.mobile.ffi.FfiSyncCommand
import com.ytm.mobile.ffi.FfiSyncEvent
import com.ytm.mobile.ffi.FfiSyncMember
import com.ytm.mobile.ffi.FfiSyncNoticeKind
import com.ytm.mobile.ffi.FfiSyncState
import com.ytm.mobile.ffi.FfiSyncTick
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ffi.SyncPlayListener
import com.ytm.mobile.ffi.SyncPlaySession
import com.ytm.mobile.ffi.defaultSyncServerUrl
import com.ytm.mobile.ffi.normalizeSyncRoomCode
import com.ytm.mobile.ffi.validateSyncServerUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class SyncConnectionStatus {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

@Immutable
data class SyncMemberUi(
    val id: String,
    val name: String,
    val isHost: Boolean,
    val isYou: Boolean,
)

@Immutable
data class SyncFeedbackMessage(
    val id: Long,
    val localeKey: String,
    val args: Map<String, String> = emptyMap(),
    val rawFallback: String? = null,
)

/**
 * Low-frequency Sync Play session state isolated from [com.ytm.mobile.ui.MainUiState]
 * so periodic RTT/drift ticks never recompose unrelated Compose screens.
 */
@Immutable
data class SyncPlayUiState(
    val status: SyncConnectionStatus = SyncConnectionStatus.IDLE,
    val roomCode: String = "",
    val shareUrl: String = "",
    val serverUrl: String = "",
    val myClientId: String = "",
    val hostId: String = "",
    val isHost: Boolean = false,
    val allowGuestControl: Boolean = true,
    val allowGuestQueue: Boolean = true,
    val members: List<SyncMemberUi> = emptyList(),
    val reconnectAttempt: Int = 0,
    val errorFeedback: SyncFeedbackMessage? = null,
) {
    val isActive: Boolean
        get() = status == SyncConnectionStatus.CONNECTING ||
            status == SyncConnectionStatus.CONNECTED ||
            status == SyncConnectionStatus.RECONNECTING
}

/**
 * High-frequency / periodic telemetry isolated into its own [StateFlow] so only the live
 * accuracy badge inside the Sync Play sheet recomposes on ping/drift updates.
 */
@Immutable
data class SyncPlayMetrics(
    val rttMs: Long? = null,
    val clockOffsetMs: Long = 0L,
    val lastDriftMs: Long? = null,
    val isSoftAdjusting: Boolean = false,
)

/**
 * Hooks exposed by [PlaybackService] so [SyncPlayManager] drives ExoPlayer directly on the
 * foreground service's Main Looper without circular dependencies.
 */
interface SyncPlaybackBridge {
    val exoPlayer: ExoPlayer
    val serviceScope: CoroutineScope

    fun loadTrackForSync(
        tracks: List<FfiTrack>,
        index: Int,
        initialPositionMs: Long,
        playWhenReady: Boolean,
        isRemoteGuestSync: Boolean,
    )

    fun playHostQueueIndex(index: Int, startPositionMs: Long = 0L)
    fun skipHostNext()
    fun skipHostPrevious()
}

private data class RemotePlaybackTarget(
    val vid: String,
    val positionMs: Long,
    val isPlaying: Boolean,
    val serverTsMs: Long,
    val seq: Long,
)

/**
 * Sub-second bidirectional Listen Together ("Sync Play") engine integrated with [PlaybackService].
 *
 * Key guarantees:
 * - Uses the exact `ytm-rs` Jam v1 protocol (`crates/ytm-core/src/jam.rs` + `crates/ytm-ffi`)
 *   for cross-platform compatibility with `ytm-rs` desktop and `server/`.
 * - RTT & monotonic server clock offset estimation (`elapsedRealtime + serverMinusElapsedMs`).
 * - Buffering / stream-resolution compensation: recomputes `targetPositionMs` right before
 *   loading ExoPlayer AND again the instant ExoPlayer reaches `Player.STATE_READY`.
 * - Hybrid drift correction (`<= 150ms` normal 1.0x, `150..650ms` smooth 0.95x/1.05x until
 *   `< 100ms`, `> 650ms` hard seek + speed 1.0x).
 * - Strict anti-echo guards (`myClientId`, monotonic `seq`/`ts`, `isApplyingRemoteSync` + 350ms
 *   cooldown window).
 * - Automatic immediate reconnect on Wi-Fi <-> cellular handoff via [ConnectivityManager].
 */
object SyncPlayManager {
    private const val TAG = "SyncPlayManager"

    private const val DRIFT_DEADBAND_MS = 150L
    private const val DRIFT_RELEASE_MS = 100L
    private const val DRIFT_HARD_SEEK_MS = 650L
    private const val READY_ALIGN_THRESHOLD_MS = 120L
    private const val SOFT_SPEED_SLOW = 0.95f
    private const val SOFT_SPEED_FAST = 1.05f

    private const val HOST_HEARTBEAT_INTERVAL_MS = 4_000L
    private const val GUEST_DRIFT_CHECK_INTERVAL_MS = 1_000L
    private const val REMOTE_SYNC_COOLDOWN_MS = 350L
    private const val MAX_ELAPSED_EXTRAPOLATION_MS = 300_000L

    private val feedbackIdGen = AtomicLong(1L)
    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(SyncPlayUiState())
    val state: StateFlow<SyncPlayUiState> = _state.asStateFlow()

    private val _metrics = MutableStateFlow(SyncPlayMetrics())
    val metrics: StateFlow<SyncPlayMetrics> = _metrics.asStateFlow()

    private val _toastFeedback = MutableStateFlow<SyncFeedbackMessage?>(null)
    val toastFeedback: StateFlow<SyncFeedbackMessage?> = _toastFeedback.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var bridge: SyncPlaybackBridge? = null

    private var activeSession: SyncPlaySession? = null
    private var sessionToken: Long = 0L

    private var hostHeartbeatJob: Job? = null
    private var guestDriftJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkHandle: Long? = null

    // Monotonic server clock estimator: `serverUtcNowMs ≈ elapsedRealtime() + serverMinusElapsedMs`
    @Volatile
    private var serverMinusElapsedMs: Long = 0L

    @Volatile
    private var hasServerClockAnchor: Boolean = false

    // Host state tracking
    private var hostSentFromOffset: Int = 0
    private var lastHostTickSentAtElapsedMs: Long = 0L
    private var lastHostTickKey: Triple<String, Boolean, Long>? = null

    // Guest sync & buffering-compensation tracking
    @Volatile
    private var latestRemoteTarget: RemotePlaybackTarget? = null

    @Volatile
    private var pendingTrackAlignmentVid: String? = null

    private var lastAppliedSeq: Long = 0L
    private var isSoftCorrecting: Boolean = false
    private var wasWelcomedOnce: Boolean = false
    private var lastKnownMemberCount: Int = 0

    // Anti infinite echo loop guard (Main thread only)
    private var remoteSyncDepth: Int = 0
    private var remoteSyncCooldownUntilElapsedMs: Long = 0L

    val isActive: Boolean
        get() = _state.value.isActive

    val isHostActive: Boolean
        get() = _state.value.let { it.isActive && it.isHost }

    val isGuestActive: Boolean
        get() = _state.value.let { it.isActive && !it.isHost }

    fun isApplyingRemoteSync(): Boolean =
        remoteSyncDepth > 0 || SystemClock.elapsedRealtime() < remoteSyncCooldownUntilElapsedMs

    fun runWithRemoteSyncGuard(block: () -> Unit) {
        withRemoteSyncGuard(block)
    }

    fun defaultRelayServerUrl(): String = runCatching { defaultSyncServerUrl() }
        .getOrDefault("wss://ytm-rs-jam.grapedjuice.workers.dev")

    fun normalizeRoomCodeInput(raw: String): String? = runCatching { normalizeSyncRoomCode(raw) }.getOrNull()

    fun validateCustomServerUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.success("")
        return runCatching { validateSyncServerUrl(trimmed) }
    }

    fun attachService(context: Context, playbackBridge: SyncPlaybackBridge) {
        appContext = context.applicationContext
        bridge = playbackBridge
        val current = _state.value
        if (current.status == SyncConnectionStatus.CONNECTED) {
            if (current.isHost) {
                startHostHeartbeatLoop()
            } else {
                startGuestDriftLoop()
            }
        }
    }

    fun detachService() {
        leaveRoom(endRoom = _state.value.isHost)
        bridge = null
    }

    fun dismissToastFeedback() {
        _toastFeedback.value = null
    }

    fun clearErrorFeedback() {
        _state.update { it.copy(errorFeedback = null) }
    }

    /**
     * Start a new Listen Together room as Host.
     * Defaults: `allowGuestControl = true` and `allowGuestQueue = true` for effortless
     * two-way sync right out of the box (both toggles remain live-editable by Host).
     */
    fun createRoom(
        context: Context,
        displayName: String,
        allowGuestControl: Boolean = true,
        allowGuestQueue: Boolean = true,
        customServerUrl: String? = null,
    ) {
        val ctx = context.applicationContext
        appContext = ctx
        ensureServiceAlive(ctx)

        val scope = activeScope()
        scope.launch {
            teardownSession(sendLeave = true, endRoom = false, resetUiToIdle = false)

            val cleanName = displayName.filterNot { it.isISOControl() }.trim().take(32)
            val customUrl = customServerUrl?.trim()?.takeIf { it.isNotEmpty() }
            val myToken = ++sessionToken
            resetRuntimeTracking()

            _state.value = SyncPlayUiState(
                status = SyncConnectionStatus.CONNECTING,
                serverUrl = customUrl ?: defaultRelayServerUrl(),
                isHost = true,
                allowGuestControl = allowGuestControl,
                allowGuestQueue = allowGuestQueue,
            )
            _metrics.value = SyncPlayMetrics()

            try {
                val listener = createListener(myToken)
                val session = SyncPlaySession.createRoom(
                    displayName = cleanName,
                    allowGuestControl = allowGuestControl,
                    allowGuestQueue = allowGuestQueue,
                    customServerUrl = customUrl,
                    listener = listener,
                )
                if (myToken != sessionToken) {
                    runCatching { session.leave(false) }
                    return@launch
                }
                activeSession = session
                _state.update {
                    it.copy(
                        roomCode = session.roomCode(),
                        shareUrl = session.shareUrl(),
                        serverUrl = session.serverUrl(),
                    )
                }
                registerNetworkMonitor(ctx)
            } catch (e: Exception) {
                Log.w(TAG, "createRoom failed", e)
                val feedback = mapStartupError(e)
                _state.value = SyncPlayUiState(
                    status = SyncConnectionStatus.ERROR,
                    errorFeedback = feedback,
                )
            }
        }
    }

    /**
     * Join an existing Listen Together room using a 6-character code or share URL.
     */
    fun joinRoom(
        context: Context,
        rawCodeOrLink: String,
        displayName: String,
        customServerUrl: String? = null,
    ) {
        val ctx = context.applicationContext
        appContext = ctx
        val normalizedCode = normalizeRoomCodeInput(rawCodeOrLink)
        if (normalizedCode == null) {
            _state.update {
                it.copy(
                    errorFeedback = SyncFeedbackMessage(
                        id = feedbackIdGen.incrementAndGet(),
                        localeKey = "jam-code-length",
                    ),
                )
            }
            return
        }

        ensureServiceAlive(ctx)
        val scope = activeScope()
        scope.launch {
            teardownSession(sendLeave = true, endRoom = false, resetUiToIdle = false)

            val cleanName = displayName.filterNot { it.isISOControl() }.trim().take(32)
            val customUrl = customServerUrl?.trim()?.takeIf { it.isNotEmpty() }
            val myToken = ++sessionToken
            resetRuntimeTracking()

            _state.value = SyncPlayUiState(
                status = SyncConnectionStatus.CONNECTING,
                roomCode = normalizedCode,
                serverUrl = customUrl ?: defaultRelayServerUrl(),
                isHost = false,
            )
            _metrics.value = SyncPlayMetrics()

            try {
                val listener = createListener(myToken)
                val session = SyncPlaySession.joinRoom(
                    roomCode = normalizedCode,
                    displayName = cleanName,
                    customServerUrl = customUrl,
                    listener = listener,
                )
                if (myToken != sessionToken) {
                    runCatching { session.leave(false) }
                    return@launch
                }
                activeSession = session
                _state.update {
                    it.copy(
                        roomCode = session.roomCode(),
                        shareUrl = session.shareUrl(),
                        serverUrl = session.serverUrl(),
                    )
                }
                registerNetworkMonitor(ctx)
            } catch (e: Exception) {
                Log.w(TAG, "joinRoom failed", e)
                val feedback = mapStartupError(e)
                _state.value = SyncPlayUiState(
                    status = SyncConnectionStatus.ERROR,
                    errorFeedback = feedback,
                )
            }
        }
    }

    /**
     * Leave the active room cleanly (`endRoom = true` ends the room for everyone when Host;
     * `endRoom = false` transfers host to the earliest guest). Local music continues playing.
     */
    fun leaveRoom(endRoom: Boolean = false) {
        activeScope().launch {
            val shouldEnd = endRoom && _state.value.isHost
            teardownSession(sendLeave = true, endRoom = shouldEnd, resetUiToIdle = true)
        }
    }

    /**
     * Host: live toggle guest playback control & guest queue permissions.
     */
    fun updateHostPermissions(allowGuestControl: Boolean, allowGuestQueue: Boolean) {
        activeScope().launch {
            val st = _state.value
            if (!st.isActive || !st.isHost) return@launch
            _state.update {
                it.copy(
                    allowGuestControl = allowGuestControl,
                    allowGuestQueue = allowGuestQueue,
                )
            }
            runCatching {
                activeSession?.setPermissions(allowGuestControl, allowGuestQueue)
            }.onFailure { Log.w(TAG, "setPermissions failed", it) }
        }
    }

    /**
     * Trigger an immediate RTT/clock resync and align playback right away.
     * - Guest: pings relay + hard-seeks to recomputed live target position.
     * - Host: pings relay + broadcasts fresh authoritative state & tick to all guests.
     */
    fun forceResync() {
        activeScope().launch {
            val st = _state.value
            val session = activeSession ?: return@launch
            if (!st.isActive) return@launch

            runCatching { session.requestResyncPing() }
            if (st.isHost) {
                broadcastHostFullState(force = true)
                broadcastHostTick(force = true)
            } else {
                val target = latestRemoteTarget
                if (target != null) {
                    applyRemoteTarget(target, forceHardSeek = true)
                }
            }
            emitToast("mobile-sync-resynced")
        }
    }

    // -------------------------------------------------------------------------
    // Local Host Playback Callbacks (called by PlaybackService)
    // -------------------------------------------------------------------------

    fun onHostQueueChanged(explicitPositionMs: Long? = null, explicitPlaying: Boolean? = null) {
        if (!isHostActive || isApplyingRemoteSync()) return
        broadcastHostFullState(
            force = true,
            explicitPositionMs = explicitPositionMs,
            explicitPlaying = explicitPlaying,
        )
    }

    fun onHostPlayPauseChanged(playWhenReady: Boolean, positionMs: Long) {
        if (!isHostActive || isApplyingRemoteSync()) return
        broadcastHostTick(
            force = true,
            explicitPositionMs = positionMs,
            explicitPlaying = playWhenReady,
        )
    }

    fun onHostSeeked(newPositionMs: Long) {
        if (!isHostActive || isApplyingRemoteSync()) return
        val player = bridge?.exoPlayer ?: return
        broadcastHostTick(
            force = true,
            explicitPositionMs = newPositionMs,
            explicitPlaying = player.playWhenReady,
        )
    }

    /**
     * Called by [PlaybackService] the moment ExoPlayer enters `Player.STATE_READY`.
     * - Host: immediately broadcasts a fresh tick anchored to actual audio start.
     * - Guest: immediately recomputes `targetPositionMs` (compensating for stream URL
     *   resolution & buffering time) and seeks/aligns playback so audio locks < 1s.
     */
    fun onPlayerStateReady() {
        val st = _state.value
        if (!st.isActive || st.status != SyncConnectionStatus.CONNECTED) return

        val playbackBridge = bridge ?: return
        val player = playbackBridge.exoPlayer
        val currentVid = PlaybackQueueStore.state.value.currentTrack?.id

        if (st.isHost) {
            if (!currentVid.isNullOrBlank()) {
                broadcastHostTick(
                    force = true,
                    explicitPositionMs = player.currentPosition.coerceAtLeast(0L),
                    explicitPlaying = player.playWhenReady,
                )
            }
            return
        }

        // Guest buffering compensation: realign to live server time right when audio becomes ready.
        val target = latestRemoteTarget ?: return
        if (currentVid != null && currentVid == target.vid) {
            val needsInitialAlign = pendingTrackAlignmentVid == currentVid
            pendingTrackAlignmentVid = null
            val exactTargetMs = clampToDuration(computeTargetPositionMs(target), player.duration)
            val currentPosMs = player.currentPosition.coerceAtLeast(0L)
            val driftMs = currentPosMs - exactTargetMs

            withRemoteSyncGuard {
                if (needsInitialAlign && abs(driftMs) > READY_ALIGN_THRESHOLD_MS) {
                    player.seekTo(exactTargetMs)
                } else if (abs(driftMs) > DRIFT_HARD_SEEK_MS) {
                    player.seekTo(exactTargetMs)
                }
                if (player.playbackParameters.speed != 1.0f) {
                    player.setPlaybackSpeed(1.0f)
                }
                isSoftCorrecting = false
                if (player.playWhenReady != target.isPlaying) {
                    player.playWhenReady = target.isPlaying
                }
            }

            _metrics.update {
                it.copy(
                    lastDriftMs = if (needsInitialAlign) 0L else driftMs,
                    isSoftAdjusting = false,
                )
            }
        }
    }

    /**
     * Computes live target playback position right before ExoPlayer loads a remote-synced track
     * (after stream resolution finishes, immediately prior to `exoPlayer.setMediaItem`).
     */
    fun computeFreshStartPositionForGuest(videoId: String, fallbackPositionMs: Long): Pair<Long, Boolean> {
        val target = latestRemoteTarget
        if (target != null && target.vid == videoId) {
            return computeTargetPositionMs(target) to target.isPlaying
        }
        return fallbackPositionMs.coerceAtLeast(0L) to true
    }

    // -------------------------------------------------------------------------
    // Guest Outbound Bidirectional Commands (HP B -> Relay -> HP A)
    // -------------------------------------------------------------------------

    /**
     * Guest tapped a track from Search / Home / Library / Detail.
     * - If guest has playback control + queue permission: plays immediately via `Jump`
     *   (if already in room queue) or `Next` + `Skip` (100% compatible with `server/src/lib.rs`
     *   and desktop `ytm-rs` hosts).
     * - If guest only has queue permission: queues the song via `Add`.
     */
    fun requestGuestPlayTrack(track: FfiTrack) {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        val queueState = PlaybackQueueStore.state.value
        val currentTrack = queueState.currentTrack

        if (currentTrack?.id == track.id) {
            requestGuestTogglePlayPause()
            return
        }

        val existingIdx = queueState.tracks.indexOfFirst { it.id == track.id }
        if (existingIdx >= 0 && st.allowGuestControl) {
            sendGuestCommandSafe(session, FfiSyncCommand.Jump(existingIdx.toUInt()))
            return
        }

        if (st.allowGuestControl && st.allowGuestQueue) {
            sendGuestCommandSafe(session, FfiSyncCommand.Next(track))
            if (currentTrack != null) {
                sendGuestCommandSafe(session, FfiSyncCommand.Skip)
            }
            return
        }

        if (st.allowGuestQueue) {
            sendGuestCommandSafe(session, FfiSyncCommand.Add(track))
            emitToast("jam-added")
            return
        }

        emitToast(if (!st.allowGuestControl) "jam-host-only-playback" else "jam-adding-off")
    }

    fun requestGuestPlayNext(track: FfiTrack) {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestQueue) {
            emitToast("jam-adding-off")
            return
        }
        sendGuestCommandSafe(session, FfiSyncCommand.Next(track))
        emitToast("jam-next")
    }

    fun requestGuestAddToQueue(track: FfiTrack) {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestQueue) {
            emitToast("jam-adding-off")
            return
        }
        sendGuestCommandSafe(session, FfiSyncCommand.Add(track))
        emitToast("jam-added")
    }

    fun requestGuestTogglePlayPause() {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestControl) {
            emitToast("jam-host-only-playback")
            return
        }
        sendGuestCommandSafe(session, FfiSyncCommand.Toggle)
    }

    fun requestGuestSkipNext() {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestControl) {
            emitToast("jam-host-only-playback")
            return
        }
        sendGuestCommandSafe(session, FfiSyncCommand.Skip)
    }

    fun requestGuestSkipPrevious() {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestControl) {
            emitToast("jam-host-only-playback")
            return
        }
        sendGuestCommandSafe(session, FfiSyncCommand.Prev)
    }

    fun requestGuestSeekTo(positionMs: Long) {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestControl) {
            emitToast("jam-host-only-playback")
            return
        }
        val clamped = positionMs.coerceAtLeast(0L)
        sendGuestCommandSafe(session, FfiSyncCommand.Seek(clamped.toULong()))
    }

    fun requestGuestSeekByDelta(deltaMs: Long) {
        if (!isGuestActive) return
        val player = bridge?.exoPlayer
        val basePos = latestRemoteTarget?.let { computeTargetPositionMs(it) }
            ?: player?.currentPosition?.coerceAtLeast(0L)
            ?: 0L
        val rawDuration = player?.duration ?: C.TIME_UNSET
        val target = clampToDuration((basePos + deltaMs).coerceAtLeast(0L), rawDuration)
        requestGuestSeekTo(target)
    }

    fun requestGuestJumpToIndex(index: Int) {
        if (!isGuestActive) return
        val st = _state.value
        val session = activeSession ?: return
        if (!st.allowGuestControl) {
            emitToast("jam-host-only-playback")
            return
        }
        if (index < 0) return
        sendGuestCommandSafe(session, FfiSyncCommand.Jump(index.toUInt()))
    }

    fun notifyGuestShuffleBlocked() {
        if (isGuestActive) {
            emitToast("jam-host-only-shuffle")
        }
    }

    // -------------------------------------------------------------------------
    // Internal Event Handling (Rust -> UniFFI Listener -> Main Thread)
    // -------------------------------------------------------------------------

    private fun createListener(token: Long): SyncPlayListener = object : SyncPlayListener {
        override fun onEvent(event: FfiSyncEvent) {
            activeScope().launch {
                if (token != sessionToken) return@launch
                handleEventOnMain(event)
            }
        }
    }

    private fun handleEventOnMain(event: FfiSyncEvent) {
        when (event) {
            is FfiSyncEvent.Connecting -> {
                _state.update {
                    it.copy(
                        status = SyncConnectionStatus.CONNECTING,
                        roomCode = event.code,
                        serverUrl = event.serverUrl,
                        errorFeedback = null,
                    )
                }
            }

            is FfiSyncEvent.Welcome -> {
                val isRejoin = wasWelcomedOnce
                wasWelcomedOnce = true
                lastAppliedSeq = 0L
                val isHost = event.youId == event.hostId
                updateClockAnchor(event.clockOffsetMs, event.rttMs)
                val uiMembers = mapMembers(event.members, event.hostId, event.youId)
                lastKnownMemberCount = uiMembers.size

                _state.update {
                    it.copy(
                        status = SyncConnectionStatus.CONNECTED,
                        roomCode = event.code,
                        myClientId = event.youId,
                        hostId = event.hostId,
                        isHost = isHost,
                        allowGuestControl = event.allowGuestControl,
                        allowGuestQueue = event.allowGuestQueue,
                        members = uiMembers,
                        reconnectAttempt = 0,
                        errorFeedback = null,
                    )
                }

                if (isHost) {
                    stopGuestDriftLoopAndResetSpeed()
                    startHostHeartbeatLoop()
                    // Push current local playback immediately so late joiners see it right away.
                    broadcastHostFullState(force = true)
                    if (!isRejoin) emitToast("jam-started")
                } else {
                    stopHostHeartbeatLoop()
                    startGuestDriftLoop()
                    if (!isRejoin) emitToast("jam-joined")
                }
            }

            is FfiSyncEvent.Members -> {
                val prev = _state.value
                val promoted = !prev.isHost && prev.myClientId.isNotEmpty() && event.hostId == prev.myClientId
                val nowHost = prev.myClientId.isNotEmpty() && event.hostId == prev.myClientId
                val uiMembers = mapMembers(event.members, event.hostId, prev.myClientId)
                val memberJoined = uiMembers.size > lastKnownMemberCount
                lastKnownMemberCount = uiMembers.size

                _state.update {
                    it.copy(
                        hostId = event.hostId,
                        isHost = nowHost,
                        members = uiMembers,
                    )
                }

                if (promoted) {
                    stopGuestDriftLoopAndResetSpeed()
                    startHostHeartbeatLoop()
                    broadcastHostFullState(force = true)
                    emitToast("jam-became-host")
                } else if (nowHost && memberJoined) {
                    // Refresh room playhead when a new listener joins so their catch-up is tight.
                    broadcastHostFullState(force = true)
                    broadcastHostTick(force = true)
                }
            }

            is FfiSyncEvent.Control -> {
                _state.update {
                    it.copy(
                        allowGuestControl = event.allowGuestControl,
                        allowGuestQueue = event.allowGuestQueue,
                    )
                }
            }

            is FfiSyncEvent.State -> {
                if (_state.value.isHost) return
                updateClockAnchor(event.clockOffsetMs, event.rttMs)
                handleRemoteState(event.state, event.seq.toLong())
            }

            is FfiSyncEvent.Tick -> {
                if (_state.value.isHost) return
                updateClockAnchor(event.clockOffsetMs, event.rttMs)
                handleRemoteTick(event.tick, event.seq.toLong())
            }

            is FfiSyncEvent.GuestRequest -> {
                val st = _state.value
                if (!st.isHost) return
                // Strict self-echo guard
                if (event.fromId == st.myClientId) return
                handleGuestRequestAsHost(event.fromName, event.command)
            }

            is FfiSyncEvent.ClockSync -> {
                updateClockAnchor(event.clockOffsetMs, event.rttMs)
                // If Guest is already playing, immediately re-check alignment with refined clock offset.
                if (isGuestActive && pendingTrackAlignmentVid == null) {
                    latestRemoteTarget?.let { evaluateGuestDrift(it) }
                }
            }

            is FfiSyncEvent.Notice -> {
                val feedback = mapNotice(event.kind)
                _toastFeedback.value = feedback
            }

            is FfiSyncEvent.Reconnecting -> {
                _state.update {
                    it.copy(
                        status = SyncConnectionStatus.RECONNECTING,
                        reconnectAttempt = event.attempt.toInt(),
                    )
                }
            }

            is FfiSyncEvent.Closed -> {
                val wasConnectedBefore = wasWelcomedOnce
                val feedback = mapCloseReason(event.reason)
                teardownSession(sendLeave = false, endRoom = false, resetUiToIdle = true)
                if (wasConnectedBefore) {
                    _toastFeedback.value = feedback
                } else {
                    _state.update {
                        it.copy(
                            status = SyncConnectionStatus.ERROR,
                            errorFeedback = feedback,
                        )
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Host Authoritative Broadcast & Incoming Guest Command Execution
    // -------------------------------------------------------------------------

    private fun handleGuestRequestAsHost(fromName: String, cmd: FfiSyncCommand) {
        val playbackBridge = bridge ?: return
        val player = playbackBridge.exoPlayer
        val queueState = PlaybackQueueStore.state.value

        when (cmd) {
            is FfiSyncCommand.Add -> {
                val startedEmpty = PlaybackQueueStore.insertAfterCurrent(cmd.track)
                emitToast(
                    key = "jam-guest-added",
                    args = mapOf("name" to fromName, "title" to cmd.track.title),
                )
                if (startedEmpty) {
                    playbackBridge.playHostQueueIndex(0)
                } else {
                    broadcastHostFullState(force = true)
                }
            }

            is FfiSyncCommand.Next -> {
                val wasEmpty = queueState.currentTrack == null
                PlaybackQueueStore.insertNext(cmd.track)
                emitToast(
                    key = "jam-guest-queued-next",
                    args = mapOf("name" to fromName, "title" to cmd.track.title),
                )
                if (wasEmpty) {
                    playbackBridge.playHostQueueIndex(0)
                } else {
                    broadcastHostFullState(force = true)
                }
            }

            FfiSyncCommand.Toggle -> {
                if (player.playWhenReady) {
                    player.pause()
                } else {
                    if (player.playbackState == Player.STATE_ENDED) {
                        player.seekTo(0L)
                    }
                    player.play()
                }
                broadcastHostTick(
                    force = true,
                    explicitPositionMs = player.currentPosition.coerceAtLeast(0L),
                    explicitPlaying = player.playWhenReady,
                )
            }

            FfiSyncCommand.Skip -> {
                playbackBridge.skipHostNext()
            }

            FfiSyncCommand.Prev -> {
                playbackBridge.skipHostPrevious()
            }

            is FfiSyncCommand.Seek -> {
                val targetMs = clampToDuration(cmd.posMs.toLong().coerceAtLeast(0L), player.duration)
                player.seekTo(targetMs)
                broadcastHostTick(
                    force = true,
                    explicitPositionMs = targetMs,
                    explicitPlaying = player.playWhenReady,
                )
            }

            is FfiSyncCommand.Jump -> {
                val targetIdx = hostSentFromOffset + cmd.index.toInt()
                val tracks = PlaybackQueueStore.state.value.tracks
                if (targetIdx in tracks.indices) {
                    playbackBridge.playHostQueueIndex(targetIdx)
                }
            }
        }
    }

    private fun broadcastHostFullState(
        force: Boolean,
        explicitPositionMs: Long? = null,
        explicitPlaying: Boolean? = null,
    ) {
        val st = _state.value
        if (!st.isHost || st.status != SyncConnectionStatus.CONNECTED) return
        val session = activeSession ?: return
        val queueState = PlaybackQueueStore.state.value
        val player = bridge?.exoPlayer

        val currentTrack = queueState.currentTrack
        val vid = currentTrack?.id.orEmpty()
        val index = queueState.currentIndex.coerceAtLeast(0)
        val playing = explicitPlaying ?: (player?.playWhenReady == true && !queueState.isResolving)
        val rawPos = explicitPositionMs ?: player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val compensatedPos = compensateHostOutboundPosition(rawPos, playing)

        if (!force && vid.isEmpty() && queueState.tracks.isEmpty()) return

        runCatching {
            val sentFrom = session.sendState(
                queue = queueState.tracks,
                index = index.toUInt(),
                vid = vid,
                posMs = compensatedPos.toULong(),
                playing = playing,
            )
            hostSentFromOffset = sentFrom.toInt()
            lastHostTickSentAtElapsedMs = SystemClock.elapsedRealtime()
            lastHostTickKey = Triple(vid, playing, compensatedPos)
        }.onFailure { err ->
            Log.w(TAG, "sendState failed", err)
        }
    }

    private fun broadcastHostTick(
        force: Boolean,
        explicitPositionMs: Long? = null,
        explicitPlaying: Boolean? = null,
    ) {
        val st = _state.value
        if (!st.isHost || st.status != SyncConnectionStatus.CONNECTED) return
        val session = activeSession ?: return
        val queueState = PlaybackQueueStore.state.value
        val currentTrack = queueState.currentTrack ?: return
        if (queueState.isResolving && explicitPositionMs == null) return

        val player = bridge?.exoPlayer ?: return
        val playing = explicitPlaying ?: player.playWhenReady
        val rawPos = explicitPositionMs ?: player.currentPosition.coerceAtLeast(0L)
        val compensatedPos = compensateHostOutboundPosition(rawPos, playing)

        val nowElapsed = SystemClock.elapsedRealtime()
        val prevKey = lastHostTickKey
        if (!force &&
            prevKey != null &&
            prevKey.first == currentTrack.id &&
            prevKey.second == playing &&
            nowElapsed - lastHostTickSentAtElapsedMs < 1_000L &&
            abs(prevKey.third - compensatedPos) < 200L
        ) {
            return
        }

        runCatching {
            session.sendTick(
                vid = currentTrack.id,
                posMs = compensatedPos.toULong(),
                playing = playing,
            )
            lastHostTickSentAtElapsedMs = nowElapsed
            lastHostTickKey = Triple(currentTrack.id, playing, compensatedPos)
        }.onFailure { err ->
            Log.w(TAG, "sendTick failed", err)
        }
    }

    /**
     * Pre-compensates half of the Host -> Relay upload RTT when playing so the `(pos, ts)` pair
     * stamped by the relay server matches the Host's exact live audio output within milliseconds.
     */
    private fun compensateHostOutboundPosition(posMs: Long, playing: Boolean): Long {
        if (!playing) return posMs.coerceAtLeast(0L)
        val rtt = _metrics.value.rttMs
        val halfRtt = if (rtt != null && rtt in 0L..1_000L) rtt / 2L else 0L
        return (posMs + halfRtt).coerceAtLeast(0L)
    }

    // -------------------------------------------------------------------------
    // Guest Sub-Second Sync & Hybrid Drift Correction
    // -------------------------------------------------------------------------

    private fun handleRemoteState(remote: FfiSyncState, seq: Long) {
        if (seq > 0L && seq < lastAppliedSeq) return
        lastAppliedSeq = seq

        val playbackBridge = bridge ?: return
        val player = playbackBridge.exoPlayer

        if (remote.queue.isEmpty() || remote.vid.isEmpty()) {
            latestRemoteTarget = null
            pendingTrackAlignmentVid = null
            withRemoteSyncGuard {
                player.pause()
                if (player.playbackParameters.speed != 1.0f) {
                    player.setPlaybackSpeed(1.0f)
                }
            }
            return
        }

        val targetIndex = remote.index.toInt().coerceIn(0, remote.queue.lastIndex)
        val resolvedIndex = if (remote.queue[targetIndex].id == remote.vid) {
            targetIndex
        } else {
            remote.queue.indexOfFirst { it.id == remote.vid }.takeIf { it >= 0 } ?: targetIndex
        }

        val target = RemotePlaybackTarget(
            vid = remote.vid,
            positionMs = remote.posMs.toLong().coerceAtLeast(0L),
            isPlaying = remote.playing,
            serverTsMs = remote.serverTsMs,
            seq = seq,
        )
        latestRemoteTarget = target

        val currentTrackId = PlaybackQueueStore.state.value.currentTrack?.id
        val trackChanged = currentTrackId != remote.vid || player.mediaItemCount == 0

        if (trackChanged) {
            pendingTrackAlignmentVid = remote.vid
            val initialPosMs = computeTargetPositionMs(target)
            withRemoteSyncGuard {
                if (player.playbackParameters.speed != 1.0f) {
                    player.setPlaybackSpeed(1.0f)
                }
                isSoftCorrecting = false
                playbackBridge.loadTrackForSync(
                    tracks = remote.queue,
                    index = resolvedIndex,
                    initialPositionMs = initialPosMs,
                    playWhenReady = remote.playing,
                    isRemoteGuestSync = true,
                )
            }
        } else {
            // Queue updated (e.g. a guest added an upcoming song) while playing the same track.
            PlaybackQueueStore.setRemoteSyncQueue(
                tracks = remote.queue,
                currentIndex = resolvedIndex,
                sourceLabel = "Sync Play • ${_state.value.roomCode}",
            )
            applyRemoteTarget(target, forceHardSeek = false)
        }
    }

    private fun handleRemoteTick(tick: FfiSyncTick, seq: Long) {
        if (seq > 0L && seq < lastAppliedSeq) return
        lastAppliedSeq = seq

        if (tick.vid.isEmpty()) return

        val target = RemotePlaybackTarget(
            vid = tick.vid,
            positionMs = tick.posMs.toLong().coerceAtLeast(0L),
            isPlaying = tick.playing,
            serverTsMs = tick.serverTsMs,
            seq = seq,
        )
        latestRemoteTarget = target

        val queueState = PlaybackQueueStore.state.value
        val currentTrackId = queueState.currentTrack?.id
        if (currentTrackId != tick.vid) {
            // Tick named another song already in our synced queue: jump immediately!
            val idx = queueState.tracks.indexOfFirst { it.id == tick.vid }
            val playbackBridge = bridge
            if (idx >= 0 && playbackBridge != null) {
                pendingTrackAlignmentVid = tick.vid
                val initialPosMs = computeTargetPositionMs(target)
                withRemoteSyncGuard {
                    playbackBridge.loadTrackForSync(
                        tracks = queueState.tracks,
                        index = idx,
                        initialPositionMs = initialPosMs,
                        playWhenReady = tick.playing,
                        isRemoteGuestSync = true,
                    )
                }
            }
            return
        }

        // If the track is still resolving/buffering, `latestRemoteTarget` is updated and
        // `onPlayerStateReady()` will snap to it automatically the instant audio is ready!
        if (queueState.isResolving || pendingTrackAlignmentVid == tick.vid) {
            return
        }

        applyRemoteTarget(target, forceHardSeek = false)
    }

    private fun applyRemoteTarget(target: RemotePlaybackTarget, forceHardSeek: Boolean) {
        val player = bridge?.exoPlayer ?: return
        val currentVid = PlaybackQueueStore.state.value.currentTrack?.id
        if (currentVid != target.vid) return
        if (player.playbackState == Player.STATE_IDLE) return

        val targetPosMs = clampToDuration(computeTargetPositionMs(target), player.duration)
        val actualPosMs = player.currentPosition.coerceAtLeast(0L)
        val driftMs = actualPosMs - targetPosMs
        val absDriftMs = abs(driftMs)

        withRemoteSyncGuard {
            if (player.playWhenReady != target.isPlaying) {
                player.playWhenReady = target.isPlaying
            }

            if (!target.isPlaying) {
                if (player.playbackParameters.speed != 1.0f) {
                    player.setPlaybackSpeed(1.0f)
                }
                isSoftCorrecting = false
                if (forceHardSeek || absDriftMs > DRIFT_DEADBAND_MS) {
                    player.seekTo(targetPosMs)
                }
            } else {
                when {
                    forceHardSeek || absDriftMs > DRIFT_HARD_SEEK_MS -> {
                        player.seekTo(targetPosMs)
                        if (player.playbackParameters.speed != 1.0f) {
                            player.setPlaybackSpeed(1.0f)
                        }
                        isSoftCorrecting = false
                    }

                    absDriftMs > DRIFT_DEADBAND_MS -> {
                        val speed = if (driftMs > 0L) SOFT_SPEED_SLOW else SOFT_SPEED_FAST
                        if (player.playbackParameters.speed != speed) {
                            player.setPlaybackSpeed(speed)
                        }
                        isSoftCorrecting = true
                    }

                    isSoftCorrecting && absDriftMs < DRIFT_RELEASE_MS -> {
                        if (player.playbackParameters.speed != 1.0f) {
                            player.setPlaybackSpeed(1.0f)
                        }
                        isSoftCorrecting = false
                    }

                    !isSoftCorrecting && player.playbackParameters.speed != 1.0f -> {
                        player.setPlaybackSpeed(1.0f)
                    }
                }
            }
        }

        _metrics.update {
            it.copy(
                lastDriftMs = if (forceHardSeek || absDriftMs > DRIFT_HARD_SEEK_MS) 0L else driftMs,
                isSoftAdjusting = isSoftCorrecting,
            )
        }
    }

    private fun evaluateGuestDrift(target: RemotePlaybackTarget) {
        val player = bridge?.exoPlayer ?: return
        if (PlaybackQueueStore.state.value.isResolving) return
        if (pendingTrackAlignmentVid != null) return
        if (player.playbackState != Player.STATE_READY) return
        applyRemoteTarget(target, forceHardSeek = false)
    }

    private fun computeTargetPositionMs(target: RemotePlaybackTarget): Long {
        if (!target.isPlaying) return target.positionMs.coerceAtLeast(0L)
        val serverNowMs = if (hasServerClockAnchor) {
            SystemClock.elapsedRealtime() + serverMinusElapsedMs
        } else {
            System.currentTimeMillis() + _metrics.value.clockOffsetMs
        }
        val elapsedMs = (serverNowMs - target.serverTsMs).coerceIn(0L, MAX_ELAPSED_EXTRAPOLATION_MS)
        return (target.positionMs + elapsedMs).coerceAtLeast(0L)
    }

    private fun updateClockAnchor(clockOffsetMs: Long, rttMs: Long?) {
        val estimatedServerNowMs = System.currentTimeMillis() + clockOffsetMs
        serverMinusElapsedMs = estimatedServerNowMs - SystemClock.elapsedRealtime()
        hasServerClockAnchor = true
        _metrics.update {
            it.copy(
                clockOffsetMs = clockOffsetMs,
                rttMs = rttMs ?: it.rttMs,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Periodic Loops & Network Handoff Monitoring
    // -------------------------------------------------------------------------

    private fun startHostHeartbeatLoop() {
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = activeScope().launch {
            while (isActive) {
                delay(HOST_HEARTBEAT_INTERVAL_MS)
                val player = bridge?.exoPlayer ?: continue
                if (_state.value.isHost &&
                    _state.value.status == SyncConnectionStatus.CONNECTED &&
                    player.isPlaying
                ) {
                    broadcastHostTick(force = false)
                }
            }
        }
    }

    private fun stopHostHeartbeatLoop() {
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = null
    }

    private fun startGuestDriftLoop() {
        guestDriftJob?.cancel()
        guestDriftJob = activeScope().launch {
            while (isActive) {
                delay(GUEST_DRIFT_CHECK_INTERVAL_MS)
                if (isGuestActive && _state.value.status == SyncConnectionStatus.CONNECTED) {
                    latestRemoteTarget?.let { evaluateGuestDrift(it) }
                }
            }
        }
    }

    private fun stopGuestDriftLoopAndResetSpeed() {
        guestDriftJob?.cancel()
        guestDriftJob = null
        isSoftCorrecting = false
        pendingTrackAlignmentVid = null
        latestRemoteTarget = null
        bridge?.exoPlayer?.let { player ->
            if (player.playbackParameters.speed != 1.0f) {
                withRemoteSyncGuard {
                    player.setPlaybackSpeed(1.0f)
                }
            }
        }
    }

    private fun registerNetworkMonitor(context: Context) {
        unregisterNetworkMonitor()
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        lastNetworkHandle = cm.activeNetwork?.networkHandle
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val newHandle = network.networkHandle
                val prevHandle = lastNetworkHandle
                lastNetworkHandle = newHandle
                if (prevHandle != null && prevHandle != newHandle && isActive) {
                    val caps = cm.getNetworkCapabilities(network)
                    if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) {
                        Log.i(TAG, "Network changed ($prevHandle -> $newHandle); flushing HTTP pool and reconnecting Sync Play")
                        YtmRepository.notifyNetworkChanged()
                        runCatching { activeSession?.reconnectNow() }
                    }
                }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }.onFailure { Log.w(TAG, "Could not register network callback", it) }
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        lastNetworkHandle = null
        val cm = appContext?.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun teardownSession(
        sendLeave: Boolean,
        endRoom: Boolean,
        resetUiToIdle: Boolean,
    ) {
        sessionToken++
        stopHostHeartbeatLoop()
        stopGuestDriftLoopAndResetSpeed()
        unregisterNetworkMonitor()

        val old = activeSession
        activeSession = null
        if (old != null) {
            if (sendLeave) {
                runCatching { old.leave(endRoom) }
            }
            runCatching { old.close() }
        }

        resetRuntimeTracking()
        if (resetUiToIdle) {
            _state.value = SyncPlayUiState()
            _metrics.value = SyncPlayMetrics()
        }
    }

    private fun resetRuntimeTracking() {
        wasWelcomedOnce = false
        lastAppliedSeq = 0L
        lastKnownMemberCount = 0
        hostSentFromOffset = 0
        lastHostTickSentAtElapsedMs = 0L
        lastHostTickKey = null
        latestRemoteTarget = null
        pendingTrackAlignmentVid = null
        isSoftCorrecting = false
        hasServerClockAnchor = false
        serverMinusElapsedMs = 0L
    }

    internal fun withRemoteSyncGuard(block: () -> Unit) {
        remoteSyncDepth++
        remoteSyncCooldownUntilElapsedMs = SystemClock.elapsedRealtime() + REMOTE_SYNC_COOLDOWN_MS
        try {
            block()
        } finally {
            remoteSyncDepth = (remoteSyncDepth - 1).coerceAtLeast(0)
            remoteSyncCooldownUntilElapsedMs = SystemClock.elapsedRealtime() + REMOTE_SYNC_COOLDOWN_MS
        }
    }

    private fun sendGuestCommandSafe(session: SyncPlaySession, command: FfiSyncCommand) {
        runCatching { session.sendGuestCommand(command) }
            .onFailure { Log.w(TAG, "sendGuestCommand failed", it) }
    }

    private fun ensureServiceAlive(context: Context) {
        if (bridge != null) return
        runCatching {
            context.startService(Intent(context, PlaybackService::class.java))
        }.onFailure { Log.d(TAG, "PlaybackService deferred start: ${it.message}") }
    }

    private fun activeScope(): CoroutineScope = bridge?.serviceScope ?: fallbackScope

    private fun clampToDuration(positionMs: Long, durationMs: Long): Long {
        val nonNegative = positionMs.coerceAtLeast(0L)
        return if (durationMs != C.TIME_UNSET && durationMs > 0L) {
            nonNegative.coerceAtMost((durationMs - 200L).coerceAtLeast(0L))
        } else {
            nonNegative
        }
    }

    private fun mapMembers(
        raw: List<FfiSyncMember>,
        hostId: String,
        youId: String,
    ): List<SyncMemberUi> = raw.map { m ->
        SyncMemberUi(
            id = m.id,
            name = m.name,
            isHost = m.id == hostId,
            isYou = m.id == youId,
        )
    }

    private fun emitToast(
        key: String,
        args: Map<String, String> = emptyMap(),
        rawFallback: String? = null,
    ) {
        _toastFeedback.value = SyncFeedbackMessage(
            id = feedbackIdGen.incrementAndGet(),
            localeKey = key,
            args = args,
            rawFallback = rawFallback,
        )
    }

    private fun mapNotice(kind: FfiSyncNoticeKind): SyncFeedbackMessage = when (kind) {
        FfiSyncNoticeKind.DeniedPlayback -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-host-only-playback")
        FfiSyncNoticeKind.DeniedQueue -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-adding-off")
        FfiSyncNoticeKind.DeniedHostOnly -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-host-only")
        FfiSyncNoticeKind.RateLimited -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-slow-down")
        is FfiSyncNoticeKind.Custom -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "", rawFallback = kind.msg)
    }

    private fun mapCloseReason(reason: FfiSyncCloseReason): SyncFeedbackMessage = when (reason) {
        FfiSyncCloseReason.NotFound -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-not-found")
        FfiSyncCloseReason.CodeTaken -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-code-taken")
        FfiSyncCloseReason.RoomFull -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-full")
        FfiSyncCloseReason.HostEnded -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-host-ended")
        FfiSyncCloseReason.ConnectionLost -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-connection-lost")
        is FfiSyncCloseReason.BadRequest -> SyncFeedbackMessage(
            id = feedbackIdGen.incrementAndGet(),
            localeKey = "mobile-sync-error-bad-request",
            args = mapOf("msg" to reason.msg),
            rawFallback = reason.msg,
        )
        is FfiSyncCloseReason.Custom -> SyncFeedbackMessage(
            id = feedbackIdGen.incrementAndGet(),
            localeKey = "",
            rawFallback = reason.msg,
        )
    }

    private fun mapStartupError(err: Throwable): SyncFeedbackMessage {
        val msg = when (err) {
            is FfiException.Internal -> err.msg
            is FfiException.Network -> err.msg
            else -> err.localizedMessage ?: "Failed to start Sync Play"
        }
        val lower = msg.lowercase()
        return when {
            lower.contains("room code") -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "jam-code-length")
            lower.contains("relay server url") -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "mobile-sync-server-invalid")
            else -> SyncFeedbackMessage(feedbackIdGen.incrementAndGet(), "", rawFallback = msg)
        }
    }
}
