package com.ytm.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytm.mobile.R
import com.ytm.mobile.data.SavedCollection
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

private val LibraryFilterChips = listOf(
    "Playlists",
    "Downloads",
    "Songs",
    "Albums",
    "Artists",
)

private data class LibraryItemModel(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val imageUrl: String? = null,
    val isPinnedLiked: Boolean = false,
    val isDownloadsCollection: Boolean = false,
    val isArtist: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Pixel-accurate YouTube Music Library screen matching RefrensiDesign/COLECTION.jpg:
 * - Pinned Liked Songs always at top
 * - Persistent user-created custom playlists
 * - Saved remote Albums & Playlists from YouTube Music
 * - Recently Played & Artists extracted from local playback/likes
 * - Floating white `+ New` pill FAB to create local playlists cleanly.
 */
@Composable
fun LibraryScreen(
    libraryState: LibraryUiState,
    downloadsState: DownloadsUiState,
    quickPicks: List<FfiTrack>,
    currentTrackId: String?,
    bottomContentPadding: Dp,
    fabBottomPadding: Dp,
    onSelectFilter: (String) -> Unit,
    onToggleGridView: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onSearchQuery: (String) -> Unit,
    onOpenArtist: (browseId: String, name: String, thumbnailUrl: String?) -> Unit,
    onOpenRemoteCollection: (SavedCollection) -> Unit,
    onOpenMix: (id: String, title: String, subtitle: String, coverUrl: String?, tracks: List<FfiTrack>, isCustomPlaylist: Boolean) -> Unit,
    onPlayCollection: (List<FfiTrack>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (FfiTrack) -> Unit,
    onNewPlaylistClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val replayPool = remember(libraryState.recentTracks, quickPicks) {
        if (libraryState.recentTracks.isNotEmpty()) libraryState.recentTracks else quickPicks
    }

    val libraryItems = remember(
        libraryState.likedTracks,
        libraryState.customPlaylists,
        libraryState.savedCollections,
        libraryState.recentTracks,
        downloadsState.tracks,
        replayPool,
    ) {
        buildList {
            val likedCount = libraryState.likedTracks.size
            add(
                LibraryItemModel(
                    id = "liked_songs",
                    title = "Liked Songs",
                    subtitle = if (likedCount == 1) "Auto playlist • 1 song" else "Auto playlist • $likedCount songs",
                    category = "Playlists",
                    isPinnedLiked = true,
                    onClick = {
                        onOpenMix(
                            "liked_songs",
                            "Liked Songs",
                            if (likedCount == 1) "Auto playlist • 1 song" else "Auto playlist • $likedCount songs",
                            libraryState.likedTracks.firstOrNull()?.thumbnailUrl,
                            libraryState.likedTracks,
                            false,
                        )
                    },
                ),
            )

            // Offline Downloads collection card with live song count & storage size
            val dlTracks = downloadsState.tracks.map { it.track }
            val dlCount = dlTracks.size
            val dlSizeLabel = formatByteSize(downloadsState.totalSizeBytes)
            val dlSubtitle = when (dlCount) {
                0 -> "Offline songs • 0.0 MB"
                1 -> "1 song • $dlSizeLabel"
                else -> "$dlCount songs • $dlSizeLabel"
            }
            add(
                LibraryItemModel(
                    id = "downloads",
                    title = "Downloads",
                    subtitle = dlSubtitle,
                    category = "Playlists",
                    imageUrl = dlTracks.firstOrNull()?.thumbnailUrl,
                    isDownloadsCollection = true,
                    onClick = {
                        onOpenMix(
                            "downloads",
                            "Downloads",
                            dlSubtitle,
                            dlTracks.firstOrNull()?.thumbnailUrl,
                            dlTracks,
                            false,
                        )
                    },
                ),
            )

            // User-created custom local playlists
            libraryState.customPlaylists.forEach { playlist ->
                val count = playlist.tracks.size
                val sub = if (count == 1) "Playlist • 1 song" else "Playlist • $count songs"
                add(
                    LibraryItemModel(
                        id = playlist.id,
                        title = playlist.name,
                        subtitle = sub,
                        category = "Playlists",
                        imageUrl = playlist.tracks.firstOrNull()?.thumbnailUrl,
                        onClick = {
                            onOpenMix(
                                playlist.id,
                                playlist.name,
                                sub,
                                playlist.tracks.firstOrNull()?.thumbnailUrl,
                                playlist.tracks,
                                true,
                            )
                        },
                    ),
                )
            }

            // Saved YouTube Music Albums & Playlists
            libraryState.savedCollections.forEach { saved ->
                add(
                    LibraryItemModel(
                        id = "saved_${saved.browseId}",
                        title = saved.title,
                        subtitle = saved.subtitle.ifBlank { if (saved.isAlbum) "Album" else "Playlist" },
                        category = if (saved.isAlbum) "Albums" else "Playlists",
                        imageUrl = saved.thumbnailUrl,
                        onClick = { onOpenRemoteCollection(saved) },
                    ),
                )
            }

            // Recently Played auto-collection
            if (libraryState.recentTracks.isNotEmpty()) {
                val recentCount = libraryState.recentTracks.size
                val sub = if (recentCount == 1) "Auto playlist • 1 song" else "Auto playlist • $recentCount songs"
                add(
                    LibraryItemModel(
                        id = "recently_played",
                        title = "Recently Played",
                        subtitle = sub,
                        category = "Playlists",
                        imageUrl = libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                        onClick = {
                            onOpenMix(
                                "recently_played",
                                "Recently Played",
                                "Played on this device • $recentCount songs",
                                libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                                libraryState.recentTracks,
                                false,
                            )
                        },
                    ),
                )
            }

            // Dynamically extracted artists from liked & recent tracks (circular avatars)
            val artistEntries = (libraryState.likedTracks + libraryState.recentTracks)
                .mapNotNull { track ->
                    val artist = track.artists.firstOrNull()
                        ?: track.artistLine.split(",", "•", "&").firstOrNull()?.trim()
                    if (artist.isNullOrBlank()) null else Triple(artist, track.artistBrowseId, track.thumbnailUrl)
                }
                .distinctBy { it.first.lowercase() }
                .take(8)

            artistEntries.forEach { (artist, browseId, thumb) ->
                add(
                    LibraryItemModel(
                        id = "artist_$artist",
                        title = artist,
                        subtitle = "Artist",
                        category = "Artists",
                        imageUrl = thumb,
                        isArtist = true,
                        onClick = {
                            if (!browseId.isNullOrBlank()) {
                                onOpenArtist(browseId, artist, thumb)
                            } else {
                                onSearchQuery(artist)
                            }
                        },
                    ),
                )
            }
        }
    }

    val isSongsFilter = libraryState.selectedFilter.equals("Songs", ignoreCase = true)
    val isDownloadsFilter = libraryState.selectedFilter.equals("Downloads", ignoreCase = true)

    val filteredItems = remember(libraryItems, libraryState.selectedFilter) {
        val filter = libraryState.selectedFilter
        if (filter == null || filter.equals("Songs", ignoreCase = true) || filter.equals("Downloads", ignoreCase = true)) {
            libraryItems
        } else {
            libraryItems.filter { item ->
                item.category.equals(filter, ignoreCase = true)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black)
            .statusBarsPadding(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding),
        ) {
            // Top bar matching COLECTION.jpg
            item(key = "library_top_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(start = 16.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.library_title),
                        color = YtmColors.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val recentCount = libraryState.recentTracks.size
                            onOpenMix(
                                "recently_played",
                                "Recently Played",
                                "Played on this device • $recentCount songs",
                                libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                                libraryState.recentTracks,
                                false,
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = stringResource(R.string.recently_played),
                            tint = YtmColors.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.nav_search),
                            tint = YtmColors.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.settings_title),
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    YtmProfileAvatar(modifier = Modifier.clickable(onClick = onOpenSettings))
                }
            }

            // Filter chips row: Playlists, Songs, Albums, Artists
            item(key = "library_chips") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(LibraryFilterChips) { chip ->
                        YtmFilterChip(
                            label = chip,
                            selected = libraryState.selectedFilter == chip,
                            onClick = { onSelectFilter(chip) },
                        )
                    }
                }
            }

            // Sort row + List/Grid toggle
            item(key = "sort_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = when {
                                isDownloadsFilter -> {
                                    val count = downloadsState.tracks.size
                                    val countText = if (count == 1) "1 song" else "$count songs"
                                    "$countText • ${formatByteSize(downloadsState.totalSizeBytes)}"
                                }
                                isSongsFilter -> stringResource(R.string.liked_songs)
                                else -> stringResource(R.string.recent_activity)
                            },
                            color = YtmColors.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (!isDownloadsFilter) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (isDownloadsFilter && downloadsState.tracks.isNotEmpty()) {
                        Surface(
                            onClick = {
                                val tracks = downloadsState.tracks.map { it.track }
                                onPlayCollection(tracks, 0, "Playing from Downloads", false)
                            },
                            shape = RoundedCornerShape(50),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, YtmColors.BorderSubtle),
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.play_all),
                                color = YtmColors.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    } else if (!isSongsFilter && !isDownloadsFilter) {
                        IconButton(onClick = onToggleGridView) {
                            Icon(
                                imageVector = if (libraryState.isGridView) {
                                    Icons.AutoMirrored.Rounded.ViewList
                                } else {
                                    Icons.Rounded.GridView
                                },
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
            }

            if (isDownloadsFilter) {
                val downloadedTracks = downloadsState.tracks.map { it.track }
                if (downloadedTracks.isEmpty()) {
                    item(key = "empty_downloads") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DownloadDone,
                                contentDescription = null,
                                tint = YtmColors.TextMuted,
                                modifier = Modifier.size(44.dp),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No downloaded songs yet",
                                color = YtmColors.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Download songs from Now Playing or any track menu to play offline.",
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = downloadedTracks,
                        key = { idx, track -> "lib_dl_${idx}_${track.id}" },
                    ) { index, track ->
                        YtmTrackRow(
                            track = track,
                            isPlayingTrack = track.id == currentTrackId,
                            isDownloaded = true,
                            onClick = { onPlayCollection(downloadedTracks, index, "Playing from Downloads", false) },
                            onMoreClick = { onTrackMoreClick(track) },
                        )
                    }
                }
            } else if (isSongsFilter) {
                val songPool = if (libraryState.likedTracks.isNotEmpty()) {
                    libraryState.likedTracks
                } else {
                    libraryState.recentTracks
                }
                if (songPool.isEmpty()) {
                    item(key = "empty_songs") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "No liked songs yet",
                                color = YtmColors.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Tap Like on any song to save it here.",
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                } else {
                    val label = if (libraryState.likedTracks.isNotEmpty()) {
                        "Playing from Liked Songs"
                    } else {
                        "Playing from Recently Played"
                    }
                    itemsIndexed(
                        items = songPool,
                        key = { idx, track -> "lib_song_${idx}_${track.id}" },
                    ) { index, track ->
                        YtmTrackRow(
                            track = track,
                            isPlayingTrack = track.id == currentTrackId,
                            isDownloaded = downloadsState.isDownloaded(track.id),
                            downloadProgress = downloadsState.progressFor(track.id),
                            onClick = { onPlayCollection(songPool, index, label, true) },
                            onMoreClick = { onTrackMoreClick(track) },
                        )
                    }
                }
            } else if (filteredItems.isEmpty()) {
                item(key = "empty_filter") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "No ${libraryState.selectedFilter?.lowercase() ?: "items"} saved yet",
                            color = YtmColors.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Saved albums, playlists, and artists appear here.",
                            color = YtmColors.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else if (libraryState.isGridView) {
                val chunked = filteredItems.chunked(2)
                items(chunked.size, key = { rowIdx -> "grid_row_$rowIdx" }) { rowIdx ->
                    val rowItems = chunked[rowIdx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        rowItems.forEach { item ->
                            LibraryGridCard(
                                item = item,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                items(filteredItems, key = { it.id }) { item ->
                    LibraryListRow(item = item)
                }
            }
        }

        // Pure white "+ New" pill FAB floating cleanly above the Mini-Player (matching COLECTION.jpg)
        Surface(
            onClick = onNewPlaylistClick,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = fabBottomPadding)
                .height(48.dp),
            shape = RoundedCornerShape(24.dp),
            color = YtmColors.White,
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = YtmColors.Black,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.new_playlist),
                    color = YtmColors.Black,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun LibraryListRow(item: LibraryItemModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = item.onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.isPinnedLiked) {
            LikedMusicThumbnail(size = 56.dp, cornerRadius = 6.dp)
        } else if (item.isDownloadsCollection) {
            DownloadsCollectionThumbnail(size = 56.dp, cornerRadius = 6.dp)
        } else {
            YtmArtworkBox(
                imageUrl = item.imageUrl,
                contentDescription = item.title,
                size = 56.dp,
                cornerRadius = 6.dp,
                circular = item.isArtist,
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = YtmColors.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isPinnedLiked) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = YtmColors.TextSecondary,
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(13.dp),
                    )
                }
                Text(
                    text = item.subtitle,
                    color = YtmColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = stringResource(R.string.more_options),
            tint = YtmColors.TextSecondary,
            modifier = Modifier
                .padding(start = 8.dp)
                .size(20.dp),
        )
    }
}

@Composable
private fun LibraryGridCard(
    item: LibraryItemModel,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.clickable(onClick = item.onClick),
    ) {
        if (item.isPinnedLiked) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF5328E0), Color(0xFFA734E6), Color(0xFFEA457B)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ThumbUp,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(48.dp),
                )
            }
        } else if (item.isDownloadsCollection) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF14533C), Color(0xFF1E7E5B), Color(0xFF289F74)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DownloadDone,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(48.dp),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(if (item.isArtist) CircleShape else RoundedCornerShape(8.dp))
                    .background(YtmColors.SurfaceChip),
                contentAlignment = Alignment.Center,
            ) {
                YtmArtworkBox(
                    imageUrl = item.imageUrl,
                    contentDescription = item.title,
                    size = 180.dp,
                    cornerRadius = 8.dp,
                    circular = item.isArtist,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = item.title,
            color = YtmColors.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.subtitle,
            color = YtmColors.TextSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LikedMusicThumbnail(
    size: Dp,
    cornerRadius: Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF4F28E8),
                        Color(0xFFA135E8),
                        Color(0xFFEB4680),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.ThumbUp,
            contentDescription = null,
            tint = YtmColors.White,
            modifier = Modifier.size(size * 0.44f),
        )
    }
}

@Composable
private fun DownloadsCollectionThumbnail(
    size: Dp,
    cornerRadius: Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF14533C),
                        Color(0xFF1E7E5B),
                        Color(0xFF289F74),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.DownloadDone,
            contentDescription = null,
            tint = YtmColors.White,
            modifier = Modifier.size(size * 0.46f),
        )
    }
}
