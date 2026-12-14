package com.ytm.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ytm.mobile.R
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

@Composable
fun YtmApp(viewModel: PlayerViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var menuTrack by remember { mutableStateOf<FfiTrack?>(null) }
    var menuPlaylistIdForRemoval by remember { mutableStateOf<String?>(null) }
    var playlistPickerTrack by remember { mutableStateOf<FfiTrack?>(null) }
    var pendingTrackForNewPlaylist by remember { mutableStateOf<FfiTrack?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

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

    val activeDetail = state.navigation.activeDetail
    BackHandler(enabled = activeDetail != null && state.navigation.nowPlayingOverlay == NowPlayingOverlay.CLOSED) {
        viewModel.popDetail()
    }

    val hasMiniPlayer = state.currentTrack != null
    // Generous bottom clearance so list items never get hidden behind floating Mini-Player + Bottom Nav
    val contentBottomPadding = if (hasMiniPlayer) 168.dp else 96.dp
    val libraryFabBottomPadding = if (hasMiniPlayer) 164.dp else 88.dp

    val openTrackMenu: (FfiTrack, String?) -> Unit = { track, removablePlaylistId ->
        menuTrack = track
        menuPlaylistIdForRemoval = removablePlaylistId
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        // Primary tab content
        when (state.navigation.activeTab) {
            AppTab.HOME -> {
                HomeScreen(
                    homeState = state.home,
                    recentTracks = state.library.recentTracks,
                    currentTrackId = state.currentTrack?.id,
                    albumColors = state.albumColors,
                    bottomContentPadding = contentBottomPadding,
                    onSelectMood = viewModel::selectMood,
                    onOpenReplayMix = { tracks ->
                        viewModel.openLocalMix(
                            id = "replay_mix",
                            title = "Replay Mix",
                            subtitle = "Made for you • ${tracks.size} songs",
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
                    onTrackMoreClick = { track -> openTrackMenu(track, null) },
                    onRefresh = viewModel::refreshHomeFeed,
                    onOpenSearch = { viewModel.selectTab(AppTab.SEARCH) },
                )
            }

            AppTab.SEARCH -> {
                SearchScreen(
                    searchState = state.search,
                    recentTracks = state.library.recentTracks,
                    currentTrackId = state.currentTrack?.id,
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
                    onTrackMoreClick = { track -> openTrackMenu(track, null) },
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
                    quickPicks = state.home.quickPicks,
                    currentTrackId = state.currentTrack?.id,
                    bottomContentPadding = contentBottomPadding,
                    fabBottomPadding = libraryFabBottomPadding,
                    onSelectFilter = viewModel::selectLibraryFilter,
                    onToggleGridView = viewModel::toggleLibraryGridView,
                    onOpenSearch = { viewModel.selectTab(AppTab.SEARCH) },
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
                    onPlayCollection = { tracks, index, label ->
                        viewModel.playCollection(tracks, index, label, openPlayer = false)
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null) },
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
                        liveTitle = activeDetail.title
                        liveSubtitle = if (liveTracks.size == 1) "Auto playlist • 1 song" else "Auto playlist • ${liveTracks.size} songs"
                        liveCoverUrl = liveTracks.firstOrNull()?.thumbnailUrl ?: activeDetail.coverUrl
                        removablePlaylistId = null
                    }

                    activeDetail.id == "recently_played" -> {
                        liveTracks = state.library.recentTracks
                        liveTitle = activeDetail.title
                        liveSubtitle = if (liveTracks.size == 1) "Played on this device • 1 song" else "Played on this device • ${liveTracks.size} songs"
                        liveCoverUrl = liveTracks.firstOrNull()?.thumbnailUrl ?: activeDetail.coverUrl
                        removablePlaylistId = null
                    }

                    activeDetail.isCustomPlaylist -> {
                        val livePlaylist = state.library.customPlaylists.firstOrNull { it.id == activeDetail.id }
                        liveTracks = livePlaylist?.tracks ?: activeDetail.tracks
                        liveTitle = livePlaylist?.name ?: activeDetail.title
                        liveSubtitle = if (liveTracks.size == 1) "Playlist • 1 song" else "Playlist • ${liveTracks.size} songs"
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
                    currentTrackId = state.currentTrack?.id,
                    bottomContentPadding = contentBottomPadding,
                    onBack = viewModel::popDetail,
                    onDeletePlaylist = if (activeDetail.isCustomPlaylist) {
                        { viewModel.deleteLocalPlaylist(activeDetail.id) }
                    } else {
                        null
                    },
                    onPlayTracks = { tracks, index ->
                        val sourceLabel = when (activeDetail.id) {
                            "liked_songs" -> "Playing from Liked Songs"
                            else -> "Playing from $liveTitle"
                        }
                        viewModel.playCollection(tracks, index, sourceLabel = sourceLabel, openPlayer = false)
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, removablePlaylistId) },
                )
            }

            is DetailPage.Artist -> {
                val artistDisplayName = activeDetail.details?.name ?: activeDetail.previewName
                ArtistDetailScreen(
                    page = activeDetail,
                    currentTrackId = state.currentTrack?.id,
                    bottomContentPadding = contentBottomPadding,
                    onBack = viewModel::popDetail,
                    onRetry = viewModel::retryActiveDetail,
                    onPlayTracks = { tracks, index ->
                        viewModel.playCollection(
                            tracks = tracks,
                            startIndex = index,
                            sourceLabel = "Playing from $artistDisplayName",
                            openPlayer = false,
                        )
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null) },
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
                    currentTrackId = state.currentTrack?.id,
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
                    onPlayTracks = { tracks, index ->
                        val sourceLabel = if (colIsAlbum) {
                            "Playing from Album"
                        } else {
                            "Playing from Playlist"
                        }
                        viewModel.playCollection(tracks, index, sourceLabel = sourceLabel, openPlayer = false)
                    },
                    onTrackMoreClick = { track -> openTrackMenu(track, null) },
                )
            }

            null -> Unit
        }

        // Floating Mini-Player + Pure AMOLED Bottom Navigation Bar pinned at bottom
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter),
        ) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )

            val track = state.currentTrack
            if (track != null) {
                MiniPlayerBar(
                    track = track,
                    albumColors = state.albumColors,
                    isPlaying = state.playback.isPlaying,
                    isLoading = state.queue.isResolving || state.playback.isBuffering,
                    positionMs = state.playback.positionMs,
                    durationMs = state.playback.durationMs,
                    onExpand = viewModel::openNowPlaying,
                    onTogglePlayPause = viewModel::togglePlayPause,
                )
            }

            YtmBottomNavigationBar(
                activeTab = state.navigation.activeTab,
                onSelectTab = viewModel::selectTab,
            )
        }

        // Full-Screen Now Playing & Queue overlay
        val currentTrack = state.currentTrack
        val overlay = state.navigation.nowPlayingOverlay
        AnimatedVisibility(
            visible = currentTrack != null &&
                (overlay == NowPlayingOverlay.PLAYER || overlay == NowPlayingOverlay.QUEUE),
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut(),
        ) {
            if (currentTrack != null) {
                NowPlayingScreen(
                    track = currentTrack,
                    queue = state.queue,
                    albumColors = state.albumColors,
                    isPlaying = state.playback.isPlaying,
                    isLoading = state.queue.isResolving || state.playback.isBuffering,
                    positionMs = state.playback.positionMs,
                    durationMs = state.playback.durationMs,
                    repeatOneEnabled = state.playback.repeatOneEnabled,
                    isLiked = state.isCurrentTrackLiked,
                    hasLyrics = state.lyrics.activeSource?.lines?.isNotEmpty() == true,
                    showQueueOverlay = overlay == NowPlayingOverlay.QUEUE,
                    onDismiss = viewModel::closeNowPlaying,
                    onOpenQueue = viewModel::openQueueOverlay,
                    onCloseQueue = viewModel::returnToPlayerFromSubOverlay,
                    onOpenLyrics = viewModel::openKaraokeLyrics,
                    onToggleLike = viewModel::toggleLikeCurrentTrack,
                    onSaveToPlaylist = { playlistPickerTrack = currentTrack },
                    onOpenTrackMenu = { openTrackMenu(currentTrack, null) },
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onSeekTo = viewModel::seekTo,
                    onSkipPrevious = viewModel::skipToPrevious,
                    onSkipNext = viewModel::skipToNext,
                    onShuffleQueue = viewModel::shuffleQueue,
                    onToggleRepeatOne = viewModel::toggleRepeatOne,
                    onSelectQueueIndex = viewModel::playQueueIndex,
                )
            }
        }

        // Full-Screen Apple Music / Better Lyrics Karaoke Lyrics overlay
        AnimatedVisibility(
            visible = currentTrack != null && overlay == NowPlayingOverlay.LYRICS,
            enter = slideInVertically(initialOffsetY = { it / 4 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 4 }) + fadeOut(),
        ) {
            if (currentTrack != null) {
                KaraokeLyricsScreen(
                    track = currentTrack,
                    albumColors = state.albumColors,
                    lyricsState = state.lyrics,
                    isPlaying = state.playback.isPlaying,
                    isLoadingPlayback = state.queue.isResolving || state.playback.isBuffering,
                    positionMs = state.playback.positionMs,
                    durationMs = state.playback.durationMs,
                    hasPrevious = state.queue.hasPrevious,
                    hasNext = state.queue.hasNext,
                    onBackToPlayer = viewModel::returnToPlayerFromSubOverlay,
                    onSelectProvider = viewModel::selectLyricsProvider,
                    onSeekTo = viewModel::seekTo,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onSkipPrevious = viewModel::skipToPrevious,
                    onSkipNext = viewModel::skipToNext,
                )
            }
        }
    }

    // Track Action Bottom Sheet (`⋮` menu)
    val selectedMenuTrack = menuTrack
    if (selectedMenuTrack != null) {
        val targetPlaylistId = menuPlaylistIdForRemoval
        TrackActionBottomSheet(
            track = selectedMenuTrack,
            isLiked = state.isTrackLiked(selectedMenuTrack.id),
            canRemoveFromPlaylist = targetPlaylistId != null,
            onDismiss = {
                menuTrack = null
                menuPlaylistIdForRemoval = null
            },
            onPlayNext = { viewModel.playNext(selectedMenuTrack) },
            onAddToQueue = { viewModel.addToQueue(selectedMenuTrack) },
            onToggleLike = { viewModel.toggleLikeTrack(selectedMenuTrack) },
            onSaveToPlaylist = { playlistPickerTrack = selectedMenuTrack },
            onGoToArtist = { viewModel.goToArtistForTrack(selectedMenuTrack) },
            onRemoveFromPlaylist = if (targetPlaylistId != null) {
                { viewModel.removeTrackFromPlaylist(targetPlaylistId, selectedMenuTrack.id) }
            } else {
                null
            },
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
                label = stringResource(R.string.nav_home),
                icon = if (activeTab == AppTab.HOME) Icons.Rounded.Home else Icons.Outlined.Home,
                selected = activeTab == AppTab.HOME,
                onClick = { onSelectTab(AppTab.HOME) },
                modifier = Modifier.weight(1f),
            )
            YtmBottomNavItem(
                label = stringResource(R.string.nav_search),
                icon = Icons.Rounded.Search,
                selected = activeTab == AppTab.SEARCH,
                onClick = { onSelectTab(AppTab.SEARCH) },
                modifier = Modifier.weight(1f),
            )
            YtmBottomNavItem(
                label = stringResource(R.string.nav_library),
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
