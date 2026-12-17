package com.ytm.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ytm.mobile.data.LocalAppStrings
import com.ytm.mobile.data.LocalizationManager
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun YtmApp(viewModel: PlayerViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val selectedLanguageCode = state.settings.settings.appLanguage
    var appStrings by remember {
        mutableStateOf(LocalizationManager.loadInitialSync(context, selectedLanguageCode))
    }
    LaunchedEffect(selectedLanguageCode) {
        if (appStrings.selectedSettingCode != selectedLanguageCode) {
            appStrings = LocalizationManager.loadStrings(context, selectedLanguageCode)
        }
    }

    CompositionLocalProvider(LocalAppStrings provides appStrings) {
        YtmAppContent(
            viewModel = viewModel,
            state = state,
        )
    }
}

@Composable
private fun YtmAppContent(
    viewModel: PlayerViewModel,
    state: MainUiState,
) {
    val strings = appStrings()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    var menuTrack by remember { mutableStateOf<FfiTrack?>(null) }
    var menuPlaylistIdForRemoval by remember { mutableStateOf<String?>(null) }
    var menuOpenedFromPlayer by remember { mutableStateOf(false) }
    var playlistPickerTrack by remember { mutableStateOf<FfiTrack?>(null) }
    var pendingTrackForNewPlaylist by remember { mutableStateOf<FfiTrack?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showSyncPlaySheet by remember { mutableStateOf(false) }

    // Continuous 0f..1f gesture progress states for smooth swipe transitions
    val playerExpandProgress = remember { Animatable(0f) }
    val drawerExpandProgress = remember { Animatable(0f) }

    val playbackError = state.queue.errorMessage
    LaunchedEffect(playbackError) {
        if (playbackError != null) {
            snackbarHostState.showSnackbar(playbackError)
            viewModel.dismissPlaybackError()
        }
    }

    val toastMessage = state.toastMessage
    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            snackbarHostState.showSnackbar(toastMessage)
            viewModel.dismissToast()
        }
    }

    SyncPlayToastObserver(
        viewModel = viewModel,
        snackbarHostState = snackbarHostState,
    )

    val currentTrack = state.currentTrack
    LaunchedEffect(currentTrack == null) {
        if (currentTrack == null) {
            drawerExpandProgress.snapTo(0f)
            playerExpandProgress.snapTo(0f)
        }
    }

    // Sync programmatic expand/collapse into Animatables without interrupting active velocity flings
    LaunchedEffect(state.navigation.isPlayerExpanded) {
        val target = if (state.navigation.isPlayerExpanded && state.currentTrack != null) 1f else 0f
        if (abs(playerExpandProgress.targetValue - target) > 0.005f) {
            playerExpandProgress.animateTo(
                targetValue = target,
                animationSpec = PlayerSheetSpring,
            )
        }
    }

    LaunchedEffect(state.navigation.isDrawerExpanded) {
        val target = if (state.navigation.isDrawerExpanded && state.currentTrack != null) 1f else 0f
        if (abs(drawerExpandProgress.targetValue - target) > 0.005f) {
            drawerExpandProgress.animateTo(
                targetValue = target,
                animationSpec = PlayerSheetSpring,
            )
        }
    }

    val activeDetail = state.navigation.activeDetail
    val isSettingsOpen = state.navigation.isSettingsOpen
    val isPlayerOverlayVisible by remember {
        derivedStateOf { playerExpandProgress.value > 0.001f }
    }
    val canHandleBack by remember(activeDetail, isSettingsOpen, currentTrack) {
        derivedStateOf {
            (currentTrack != null && (drawerExpandProgress.value > 0.2f || playerExpandProgress.value > 0.2f)) ||
                isSettingsOpen ||
                activeDetail != null
        }
    }

    BackHandler(enabled = canHandleBack) {
        when {
            currentTrack != null && drawerExpandProgress.value > 0.2f -> {
                viewModel.setDrawerExpanded(false)
            }

            currentTrack != null && playerExpandProgress.value > 0.2f -> {
                viewModel.setPlayerExpanded(false)
            }

            isSettingsOpen -> {
                viewModel.closeSettings()
            }

            activeDetail != null -> {
                viewModel.popDetail()
            }
        }
    }

    val hasMiniPlayer = currentTrack != null
    // Generous bottom clearance so list items never get hidden behind floating Mini-Player + Bottom Nav
    val contentBottomPadding = if (hasMiniPlayer) 168.dp else 96.dp
    val libraryFabBottomPadding = if (hasMiniPlayer) 164.dp else 88.dp

    val openTrackMenu: (FfiTrack, String?, Boolean) -> Unit = { track, removablePlaylistId, fromPlayer ->
        menuTrack = track
        menuPlaylistIdForRemoval = removablePlaylistId
        menuOpenedFromPlayer = fromPlayer
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        val screenHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        val miniPlayerDragState = rememberDraggableState { delta ->
            val next = (playerExpandProgress.value - delta / screenHeightPx).coerceIn(0f, 1f)
            coroutineScope.launch { playerExpandProgress.snapTo(next) }
        }

        // Primary tab content
        when (state.navigation.activeTab) {
            AppTab.HOME -> {
                HomeScreen(
                    homeState = state.home,
                    recentTracks = state.library.recentTracks,
                    currentTrackId = currentTrack?.id,
                    albumColors = state.albumColors,
                    bottomContentPadding = contentBottomPadding,
                    onSelectMood = viewModel::selectMood,
                    onOpenReplayMix = { tracks ->
                        viewModel.openLocalMix(
                            id = "replay_mix",
                            title = strings.get("mobile-replay-mix"),
                            subtitle = "${strings.get("mobile-made-for-you")} • ${strings.plural("status-songs", tracks.size)}",
                            coverUrl = tracks.firstOrNull()?.thumbnailUrl,
                            tracks = tracks,
                        )
                    },
                    onSingleTrackClick = { track ->
                        viewModel.playSingleTrackWithRadio(track, openPlayer = false)
                    },
                    onPlayCollection = { tracks, index, label ->
                        viewModel.playCollection(tracks, index, label, openPlayer = false)
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null, false) },
                    onAlbumClick = { album ->
                        viewModel.openCollection(
                            browseId = album.browseId,
                            isAlbumHint = true,
                            title = album.title,
                            subtitle = album.subtitle,
                            thumbnailUrl = album.thumbnailUrl,
                        )
                    },
                    onArtistClick = { artist ->
                        viewModel.openArtist(
                            browseId = artist.browseId,
                            name = artist.name,
                            subtitle = artist.subtitle,
                            thumbnailUrl = artist.thumbnailUrl,
                        )
                    },
                    onRefresh = viewModel::refreshHomeFeed,
                    onOpenSearch = { viewModel.selectTab(AppTab.SEARCH) },
                    onOpenSettings = viewModel::openSettings,
                    syncPlayStateFlow = viewModel.syncPlayState,
                    onOpenSyncPlay = { showSyncPlaySheet = true },
                    downloadedIds = state.downloads.downloadedIds,
                    downloadProgressById = state.downloads.progressById,
                )
            }

            AppTab.SEARCH -> {
                SearchScreen(
                    searchState = state.search,
                    recentTracks = state.library.recentTracks,
                    currentTrackId = currentTrack?.id,
                    downloadedIds = state.downloads.downloadedIds,
                    downloadProgressById = state.downloads.progressById,
                    bottomContentPadding = contentBottomPadding,
                    onQueryChange = viewModel::onQueryChange,
                    onSubmitSearch = viewModel::submitSearch,
                    onClearSearch = viewModel::clearSearch,
                    onBackClick = { viewModel.selectTab(AppTab.HOME) },
                    onSelectFilter = viewModel::selectSearchFilter,
                    onHistoryItemClick = viewModel::onHistoryItemClicked,
                    onHistoryPopulateClick = viewModel::onHistoryPopulateClicked,
                    onHistoryDeleteClick = viewModel::onHistoryDeleteClicked,
                    onClearHistory = viewModel::clearSearchHistory,
                    onSingleTrackClick = { track ->
                        viewModel.playSingleTrackWithRadio(track, openPlayer = true)
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null, false) },
                    onTopResultClick = viewModel::onTopResultCardClicked,
                    onTopResultQuickPlay = viewModel::onTopResultQuickPlay,
                    onArtistClick = { artist ->
                        viewModel.openArtist(
                            browseId = artist.browseId,
                            name = artist.name,
                            subtitle = artist.subtitle,
                            thumbnailUrl = artist.thumbnailUrl,
                        )
                    },
                    onAlbumClick = { album ->
                        viewModel.openCollection(
                            browseId = album.browseId,
                            isAlbumHint = true,
                            title = album.title,
                            subtitle = album.subtitle,
                            thumbnailUrl = album.thumbnailUrl,
                        )
                    },
                    onPlaylistClick = { playlist ->
                        viewModel.openCollection(
                            browseId = playlist.browseId,
                            isAlbumHint = false,
                            title = playlist.title,
                            subtitle = playlist.subtitle,
                            thumbnailUrl = playlist.thumbnailUrl,
                        )
                    },
                )
            }

            AppTab.LIBRARY -> {
                LibraryScreen(
                    libraryState = state.library,
                    downloadsState = state.downloads,
                    quickPicks = state.home.quickPicks,
                    currentTrackId = currentTrack?.id,
                    bottomContentPadding = contentBottomPadding,
                    fabBottomPadding = libraryFabBottomPadding,
                    onSelectFilter = viewModel::selectLibraryFilter,
                    onToggleGridView = viewModel::toggleLibraryGridView,
                    onOpenSearch = { viewModel.selectTab(AppTab.SEARCH) },
                    onOpenSettings = viewModel::openSettings,
                    onSearchQuery = { query ->
                        viewModel.selectTab(AppTab.SEARCH)
                        viewModel.onHistoryItemClicked(query)
                    },
                    onOpenArtist = { browseId, name, thumb ->
                        viewModel.openArtist(browseId = browseId, name = name, thumbnailUrl = thumb)
                    },
                    onOpenRemoteCollection = { saved ->
                        viewModel.openCollection(
                            browseId = saved.browseId,
                            isAlbumHint = saved.isAlbum,
                            title = saved.title,
                            subtitle = saved.subtitle,
                            thumbnailUrl = saved.thumbnailUrl,
                        )
                    },
                    onOpenMix = viewModel::openLocalMix,
                    onPlayCollection = { tracks, index, label, autoMix ->
                        viewModel.playCollection(
                            tracks = tracks,
                            startIndex = index,
                            sourceLabel = label,
                            openPlayer = false,
                            autoMixEnabled = autoMix,
                        )
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null, false) },
                    onNewPlaylistClick = {
                        pendingTrackForNewPlaylist = null
                        showCreatePlaylistDialog = true
                    },
                )
            }
        }

        // Stacked detail screens: Local Mix / Playlist, Artist Profile, or Remote Album / Playlist
        when (activeDetail) {
            is DetailPage.LocalMix -> {
                val liveTracks: List<FfiTrack>
                val liveTitle: String
                val liveSubtitle: String
                val liveCoverUrl: String?
                val removablePlaylistId: String?

                when {
                    activeDetail.id == "liked_songs" -> {
                        liveTracks = state.library.likedTracks
                        liveTitle = strings.get("nav-liked-songs")
                        liveSubtitle = "${strings.get("mobile-auto-playlist")} • ${strings.plural("status-songs", liveTracks.size)}"
                        liveCoverUrl = liveTracks.firstOrNull()?.thumbnailUrl ?: activeDetail.coverUrl
                        removablePlaylistId = null
                    }

                    activeDetail.id == "downloads" -> {
                        liveTracks = state.downloads.tracks.map { it.track }
                        liveTitle = strings.get("settings-downloads")
                        liveSubtitle = "${strings.plural("status-songs", liveTracks.size)} • ${formatByteSize(state.downloads.totalSizeBytes)}"
                        liveCoverUrl = liveTracks.firstOrNull()?.thumbnailUrl ?: activeDetail.coverUrl
                        removablePlaylistId = null
                    }

                    activeDetail.id == "recently_played" -> {
                        liveTracks = state.library.recentTracks
                        liveTitle = strings.get("ui-recently-played")
                        liveSubtitle = "${strings.get("mobile-played-on-device")} • ${strings.plural("status-songs", liveTracks.size)}"
                        liveCoverUrl = liveTracks.firstOrNull()?.thumbnailUrl ?: activeDetail.coverUrl
                        removablePlaylistId = null
                    }

                    activeDetail.isCustomPlaylist -> {
                        val livePlaylist = state.library.customPlaylists.firstOrNull { it.id == activeDetail.id }
                        liveTracks = livePlaylist?.tracks ?: activeDetail.tracks
                        liveTitle = livePlaylist?.name ?: activeDetail.title
                        liveSubtitle = "${strings.get("mobile-playlist")} • ${strings.plural("status-songs", liveTracks.size)}"
                        liveCoverUrl = liveTracks.firstOrNull()?.thumbnailUrl ?: activeDetail.coverUrl
                        removablePlaylistId = activeDetail.id
                    }

                    else -> {
                        liveTracks = activeDetail.tracks
                        liveTitle = activeDetail.title
                        liveSubtitle = activeDetail.subtitle
                        liveCoverUrl = activeDetail.coverUrl
                        removablePlaylistId = null
                    }
                }

                CollectionDetailScreen(
                    title = liveTitle,
                    subtitle = liveSubtitle,
                    coverUrl = liveCoverUrl,
                    tracks = liveTracks,
                    downloadedIds = state.downloads.downloadedIds,
                    downloadProgressById = state.downloads.progressById,
                    currentTrackId = currentTrack?.id,
                    bottomContentPadding = contentBottomPadding,
                    onBack = viewModel::popDetail,
                    onDownloadAll = if (activeDetail.id != "downloads") {
                        { viewModel.downloadTracksBatch(liveTracks) }
                    } else {
                        null
                    },
                    onDeletePlaylist = if (activeDetail.isCustomPlaylist) {
                        { viewModel.deleteLocalPlaylist(activeDetail.id) }
                    } else {
                        null
                    },
                    onPlayTracks = { tracks, index ->
                        val sourceLabel = when (activeDetail.id) {
                            "liked_songs" -> strings.get("mobile-playing-from", "source" to strings.get("nav-liked-songs"))
                            "downloads" -> strings.get("mobile-playing-from", "source" to strings.get("settings-downloads"))
                            else -> strings.get("mobile-playing-from", "source" to liveTitle)
                        }
                        viewModel.playCollection(
                            tracks = tracks,
                            startIndex = index,
                            sourceLabel = sourceLabel,
                            openPlayer = false,
                            autoMixEnabled = activeDetail.id != "downloads",
                        )
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, removablePlaylistId, false) },
                )
            }

            is DetailPage.Artist -> {
                val artistDisplayName = activeDetail.details?.name ?: activeDetail.previewName
                ArtistDetailScreen(
                    page = activeDetail,
                    currentTrackId = currentTrack?.id,
                    downloadedIds = state.downloads.downloadedIds,
                    downloadProgressById = state.downloads.progressById,
                    bottomContentPadding = contentBottomPadding,
                    onBack = viewModel::popDetail,
                    onRetry = viewModel::retryActiveDetail,
                    onPlayTracks = { tracks, index ->
                        viewModel.playCollection(
                            tracks = tracks,
                            startIndex = index,
                            sourceLabel = strings.get("mobile-playing-from", "source" to artistDisplayName),
                            openPlayer = false,
                        )
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null, false) },
                    onStartRadio = viewModel::playArtistRadio,
                    onAlbumClick = { album ->
                        viewModel.openCollection(
                            browseId = album.browseId,
                            isAlbumHint = true,
                            title = album.title,
                            subtitle = album.subtitle,
                            thumbnailUrl = album.thumbnailUrl,
                        )
                    },
                    onPlaylistClick = { playlist ->
                        viewModel.openCollection(
                            browseId = playlist.browseId,
                            isAlbumHint = false,
                            title = playlist.title,
                            subtitle = playlist.subtitle,
                            thumbnailUrl = playlist.thumbnailUrl,
                        )
                    },
                    onSimilarArtistClick = { similar ->
                        viewModel.openArtist(
                            browseId = similar.browseId,
                            name = similar.name,
                            subtitle = similar.subtitle,
                            thumbnailUrl = similar.thumbnailUrl,
                        )
                    },
                )
            }

            is DetailPage.Collection -> {
                val details = activeDetail.details
                val colTitle = details?.title ?: activeDetail.previewTitle
                val colSubtitle = details?.subtitle ?: activeDetail.previewSubtitle.orEmpty()
                val colThumb = details?.thumbnailUrl ?: activeDetail.previewThumbnailUrl
                val colIsAlbum = details?.isAlbum ?: activeDetail.isAlbumHint
                val isSaved = state.isCollectionSaved(activeDetail.browseId)

                CollectionDetailScreen(
                    title = colTitle,
                    subtitle = colSubtitle,
                    coverUrl = colThumb,
                    tracks = details?.tracks.orEmpty(),
                    description = details?.description,
                    isLoading = activeDetail.isLoading,
                    errorMessage = activeDetail.errorMessage,
                    isSaved = isSaved,
                    downloadedIds = state.downloads.downloadedIds,
                    downloadProgressById = state.downloads.progressById,
                    currentTrackId = currentTrack?.id,
                    bottomContentPadding = contentBottomPadding,
                    onBack = viewModel::popDetail,
                    onRetry = viewModel::retryActiveDetail,
                    onToggleSave = {
                        viewModel.toggleSaveCollection(
                            browseId = activeDetail.browseId,
                            isAlbum = colIsAlbum,
                            title = colTitle,
                            subtitle = colSubtitle,
                            thumbnailUrl = colThumb,
                        )
                    },
                    onDownloadAll = {
                        viewModel.downloadTracksBatch(details?.tracks.orEmpty())
                    },
                    onPlayTracks = { tracks, index ->
                        val sourceLabel = if (colIsAlbum) {
                            strings.get("player-playing-album")
                        } else {
                            strings.get("player-playing-playlist")
                        }
                        viewModel.playCollection(tracks, index, sourceLabel = sourceLabel, openPlayer = false)
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null, false) },
                )
            }

            null -> Unit
        }

        // Settings Screen overlay (opened from Home / Library gear icon)
        if (isSettingsOpen) {
            SettingsScreen(
                settingsState = state.settings,
                downloadedCount = state.downloads.tracks.size,
                bottomContentPadding = contentBottomPadding,
                onBack = viewModel::closeSettings,
                onSelectAppLanguage = viewModel::setAppLanguage,
                onSelectAudioQuality = viewModel::setAudioQuality,
                onToggleVolumeNormalization = viewModel::setVolumeNormalizationEnabled,
                onSelectCacheLimitMb = viewModel::setStreamCacheLimitMb,
                onClearStreamCache = viewModel::clearStreamCache,
                onDeleteAllDownloads = viewModel::deleteAllDownloads,
                onToggleBluetoothAutoResume = viewModel::setBluetoothAutoResumeEnabled,
                onSyncEqualizer = viewModel::syncEqualizer,
                onUpdateEqualizer = viewModel::updateEqualizerConfig,
                onUpdateCustomSyncServerUrl = viewModel::setCustomSyncServerUrl,
                onShowToast = viewModel::showToast,
            )
        }

        // Floating Mini-Player (swipe UP expands smoothly to Full Now Playing) + Bottom Navigation Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    alpha = (1f - playerExpandProgress.value * 1.4f).coerceIn(0f, 1f)
                },
        ) {
            if (currentTrack != null) {
                MiniPlayerBar(
                    track = currentTrack,
                    albumColors = state.albumColors,
                    isPlaying = state.playback.isPlaying,
                    isLoading = state.queue.isResolving || state.playback.isBuffering,
                    positionMsFlow = viewModel.playbackPositionMs,
                    durationMs = state.playback.durationMs,
                    syncPlayStateFlow = viewModel.syncPlayState,
                    onOpenSyncPlay = { showSyncPlaySheet = true },
                    onExpand = { viewModel.setPlayerExpanded(true) },
                    onTogglePlayPause = viewModel::togglePlayPause,
                    modifier = Modifier.draggable(
                        state = miniPlayerDragState,
                        orientation = Orientation.Vertical,
                        onDragStopped = { velocity ->
                            val shouldExpand = velocity < -550f ||
                                (velocity <= 300f && playerExpandProgress.value > 0.16f)
                            val target = if (shouldExpand) 1f else 0f
                            val normVelocity = (-velocity / screenHeightPx).coerceIn(-6f, 6f)
                            viewModel.setPlayerExpanded(shouldExpand)
                            coroutineScope.launch {
                                playerExpandProgress.animateTo(
                                    targetValue = target,
                                    initialVelocity = normVelocity,
                                    animationSpec = PlayerSheetSpring,
                                )
                            }
                        },
                    ),
                )
            }

            YtmBottomNavigationBar(
                activeTab = state.navigation.activeTab,
                onSelectTab = viewModel::selectTab,
            )
        }

        // Unified Gesture-Driven Full-Screen Now Playing + Up Next / 3-Layer Karaoke Lyrics Sheet
        if (currentTrack != null && (isPlayerOverlayVisible || state.navigation.isPlayerExpanded)) {
            NowPlayingScreen(
                track = currentTrack,
                queue = state.queue,
                albumColors = state.albumColors,
                lyricsState = state.lyrics,
                isPlaying = state.playback.isPlaying,
                isLoading = state.queue.isResolving || state.playback.isBuffering,
                positionMsFlow = viewModel.playbackPositionMs,
                durationMs = state.playback.durationMs,
                repeatOneEnabled = state.playback.repeatOneEnabled,
                isLiked = state.isCurrentTrackLiked,
                isDownloaded = state.isTrackDownloaded(currentTrack.id),
                downloadProgress = state.downloadProgress(currentTrack.id),
                sleepTimerFlow = viewModel.sleepTimerState,
                syncPlayStateFlow = viewModel.syncPlayState,
                hasLyrics = state.lyrics.activeSource?.lines?.isNotEmpty() == true,
                isDrawerExpandedState = state.navigation.isDrawerExpanded,
                drawerTab = state.navigation.drawerTab,
                playerExpandProgress = playerExpandProgress,
                drawerExpandProgress = drawerExpandProgress,
                onPlayerSettled = viewModel::setPlayerExpanded,
                onDrawerSettled = { expanded -> viewModel.setDrawerExpanded(expanded) },
                onDrawerTabChanged = viewModel::setDrawerTab,
                onOpenDrawerTab = { tab -> viewModel.setDrawerExpanded(true, tab = tab) },
                onKaraokeVisibleChanged = viewModel::setKaraokePollingActive,
                onSelectLyricsProvider = viewModel::selectLyricsProvider,
                onDismiss = { viewModel.setPlayerExpanded(false) },
                onToggleLike = viewModel::toggleLikeCurrentTrack,
                onDownloadClick = { viewModel.downloadTrack(currentTrack) },
                onCancelDownloadClick = { viewModel.cancelDownload(currentTrack.id) },
                onRemoveDownloadClick = { viewModel.removeDownload(currentTrack) },
                onOpenSleepTimer = { showSleepTimerSheet = true },
                onOpenSyncPlay = { showSyncPlaySheet = true },
                onSaveToPlaylist = { playlistPickerTrack = currentTrack },
                onOpenTrackMenu = { openTrackMenu(currentTrack, null, true) },
                onTogglePlayPause = viewModel::togglePlayPause,
                onSeekTo = viewModel::seekTo,
                onSeekByDelta = viewModel::seekByDelta,
                onSkipPrevious = viewModel::skipToPrevious,
                onSkipNext = viewModel::skipToNext,
                onShuffleQueue = viewModel::shuffleQueue,
                onToggleRepeatOne = viewModel::toggleRepeatOne,
                onSelectQueueIndex = viewModel::playQueueIndex,
            )
        }

        // Top-level SnackbarHost so feedback toasts remain visible even above Now Playing
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = when {
                        state.navigation.isPlayerExpanded -> 88.dp
                        hasMiniPlayer -> 140.dp
                        else -> 68.dp
                    },
                ),
        )
    }

    // Track Action Bottom Sheet (`⋮` menu)
    val selectedMenuTrack = menuTrack
    if (selectedMenuTrack != null) {
        val targetPlaylistId = menuPlaylistIdForRemoval
        val showSleepTimerInMenu = menuOpenedFromPlayer
        TrackActionBottomSheet(
            track = selectedMenuTrack,
            isLiked = state.isTrackLiked(selectedMenuTrack.id),
            isDownloaded = state.isTrackDownloaded(selectedMenuTrack.id),
            downloadProgress = state.downloadProgress(selectedMenuTrack.id),
            canRemoveFromPlaylist = targetPlaylistId != null,
            onDismiss = {
                menuTrack = null
                menuPlaylistIdForRemoval = null
                menuOpenedFromPlayer = false
            },
            onPlayNext = { viewModel.playNext(selectedMenuTrack) },
            onAddToQueue = { viewModel.addToQueue(selectedMenuTrack) },
            onToggleLike = { viewModel.toggleLikeTrack(selectedMenuTrack) },
            onDownloadClick = { viewModel.downloadTrack(selectedMenuTrack) },
            onCancelDownloadClick = { viewModel.cancelDownload(selectedMenuTrack.id) },
            onRemoveDownloadClick = { viewModel.removeDownload(selectedMenuTrack) },
            onSaveToPlaylist = { playlistPickerTrack = selectedMenuTrack },
            onGoToArtist = { viewModel.goToArtistForTrack(selectedMenuTrack) },
            onOpenSleepTimer = if (showSleepTimerInMenu) {
                { showSleepTimerSheet = true }
            } else {
                null
            },
            onRemoveFromPlaylist = if (targetPlaylistId != null) {
                { viewModel.removeTrackFromPlaylist(targetPlaylistId, selectedMenuTrack.id) }
            } else {
                null
            },
        )
    }

    // Sleep Timer Bottom Sheet
    if (showSleepTimerSheet) {
        SleepTimerBottomSheet(
            sleepTimerFlow = viewModel.sleepTimerState,
            onDismiss = { showSleepTimerSheet = false },
            onSelectMinutes = viewModel::setSleepTimerMinutes,
            onSelectEndOfTrack = viewModel::setSleepTimerEndOfTrack,
            onTurnOff = viewModel::cancelSleepTimer,
        )
    }

    // Sync Play (Listen Together) Bottom Sheet
    if (showSyncPlaySheet) {
        SyncPlayBottomSheet(
            syncStateFlow = viewModel.syncPlayState,
            metricsFlow = viewModel.syncPlayMetrics,
            savedDisplayName = state.settings.settings.syncDisplayName,
            configuredServerUrl = state.settings.settings.customSyncServerUrl,
            onDismiss = { showSyncPlaySheet = false },
            onCreateRoom = viewModel::createSyncRoom,
            onJoinRoom = viewModel::joinSyncRoom,
            onLeaveRoom = viewModel::leaveSyncRoom,
            onUpdatePermissions = viewModel::updateSyncPermissions,
            onForceResync = viewModel::forceSyncResync,
            onClearError = viewModel::clearSyncErrorFeedback,
            onOpenSettings = {
                showSyncPlaySheet = false
                viewModel.openSettings()
            },
            onShowToast = viewModel::showToast,
        )
    }

    // Save-to-Playlist Picker Bottom Sheet
    val targetPickerTrack = playlistPickerTrack
    if (targetPickerTrack != null) {
        SaveToPlaylistBottomSheet(
            track = targetPickerTrack,
            playlists = state.library.customPlaylists,
            onDismiss = { playlistPickerTrack = null },
            onCreateNewPlaylistClick = {
                pendingTrackForNewPlaylist = targetPickerTrack
                showCreatePlaylistDialog = true
            },
            onSelectPlaylist = { playlist ->
                viewModel.addTrackToPlaylist(playlist.id, playlist.name, targetPickerTrack)
            },
        )
    }

    // New Local Playlist Dialog
    if (showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = {
                showCreatePlaylistDialog = false
                pendingTrackForNewPlaylist = null
            },
            onCreate = { name ->
                viewModel.createLocalPlaylist(name, initialTrack = pendingTrackForNewPlaylist)
            },
        )
    }
}

@Composable
private fun SyncPlayToastObserver(
    viewModel: PlayerViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val strings = appStrings()
    val feedback by viewModel.syncPlayToastFeedback.collectAsStateWithLifecycle()
    LaunchedEffect(feedback) {
        val current = feedback ?: return@LaunchedEffect
        val message = resolveSyncFeedback(strings, current)
        if (message.isNotBlank()) {
            snackbarHostState.showSnackbar(message)
        }
        viewModel.dismissSyncToastFeedback()
    }
}

/**
 * Pure YouTube Music Mobile 3-tab Bottom Navigation Bar (#121212 surface, crisp white active,
 * #AAAAAA inactive, no Material 3 purple pill indicator).
 */
@Composable
private fun YtmBottomNavigationBar(
    activeTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(YtmColors.Surface)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = YtmColors.Divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            YtmBottomNavItem(
                label = tr("settings-home"),
                icon = if (activeTab == AppTab.HOME) Icons.Rounded.Home else Icons.Outlined.Home,
                selected = activeTab == AppTab.HOME,
                onClick = { onSelectTab(AppTab.HOME) },
                modifier = Modifier.weight(1f),
            )
            YtmBottomNavItem(
                label = tr("settings-search"),
                icon = Icons.Rounded.Search,
                selected = activeTab == AppTab.SEARCH,
                onClick = { onSelectTab(AppTab.SEARCH) },
                modifier = Modifier.weight(1f),
            )
            YtmBottomNavItem(
                label = tr("nav-library"),
                icon = if (activeTab == AppTab.LIBRARY) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                selected = activeTab == AppTab.LIBRARY,
                onClick = { onSelectTab(AppTab.LIBRARY) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun YtmBottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (selected) YtmColors.White else YtmColors.TextSecondary
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
