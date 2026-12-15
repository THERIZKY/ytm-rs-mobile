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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytm.mobile.data.SavedCollection
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

private data class LibraryChipOption(
    val id: String,
    val localeKey: String,
)

private val LibraryFilterChips = listOf(
    LibraryChipOption("Playlists", "nav-playlists"),
    LibraryChipOption("Downloads", "settings-downloads"),
    LibraryChipOption("Songs", "nav-songs"),
    LibraryChipOption("Albums", "nav-albums"),
    LibraryChipOption("Artists", "nav-artists"),
)

private val LikedGradientBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF4F28E8), Color(0xFFA135E8), Color(0xFFEB4680)),
)

private val DownloadsGradientBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF14533C), Color(0xFF1E7E5B), Color(0xFF289F74)),
)

@Immutable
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
    val strings = appStrings()
    val replayPool = remember(libraryState.recentTracks, quickPicks) {
        if (libraryState.recentTracks.isNotEmpty()) libraryState.recentTracks else quickPicks
    }

    val libraryItems = remember(
        strings,
        libraryState.likedTracks,
        libraryState.customPlaylists,
        libraryState.savedCollections,
        libraryState.recentTracks,
        downloadsState.tracks,
        replayPool,
    ) {
        buildList {
            val likedTitle = strings.get("nav-liked-songs")
            val likedCount = libraryState.likedTracks.size
            val likedSub = "${strings.get("mobile-auto-playlist")} • ${strings.plural("status-songs", likedCount)}"
            add(
                LibraryItemModel(
                    id = "liked_songs",
                    title = likedTitle,
                    subtitle = likedSub,
                    category = "Playlists",
                    isPinnedLiked = true,
                    onClick = {
                        onOpenMix(
                            "liked_songs",
                            likedTitle,
                            likedSub,
                            libraryState.likedTracks.firstOrNull()?.thumbnailUrl,
                            libraryState.likedTracks,
                            false,
                        )
                    },
                ),
            )

            // Offline Downloads collection card with live song count & storage size
            val dlTitle = strings.get("settings-downloads")
            val dlTracks = downloadsState.tracks.map { it.track }
            val dlCount = dlTracks.size
            val dlSizeLabel = formatByteSize(downloadsState.totalSizeBytes)
            val dlSubtitle = if (dlCount == 0) {
                "${strings.get("mobile-offline-songs")} • 0.0 MB"
            } else {
                "${strings.plural("status-songs", dlCount)} • $dlSizeLabel"
            }
            add(
                LibraryItemModel(
                    id = "downloads",
                    title = dlTitle,
                    subtitle = dlSubtitle,
                    category = "Playlists",
                    imageUrl = dlTracks.firstOrNull()?.thumbnailUrl,
                    isDownloadsCollection = true,
                    onClick = {
                        onOpenMix(
                            "downloads",
                            dlTitle,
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
                val sub = "${strings.get("mobile-playlist")} • ${strings.plural("status-songs", playlist.tracks.size)}"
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
                        subtitle = saved.subtitle.ifBlank {
                            strings.get(if (saved.isAlbum) "ui-album" else "mobile-playlist")
                        },
                        category = if (saved.isAlbum) "Albums" else "Playlists",
                        imageUrl = saved.thumbnailUrl,
                        onClick = { onOpenRemoteCollection(saved) },
                    ),
                )
            }

            // Recently Played auto-collection
            if (libraryState.recentTracks.isNotEmpty()) {
                val recentTitle = strings.get("ui-recently-played")
                val recentCount = libraryState.recentTracks.size
                val sub = "${strings.get("mobile-auto-playlist")} • ${strings.plural("status-songs", recentCount)}"
                val detailSub = "${strings.get("mobile-played-on-device")} • ${strings.plural("status-songs", recentCount)}"
                add(
                    LibraryItemModel(
                        id = "recently_played",
                        title = recentTitle,
                        subtitle = sub,
                        category = "Playlists",
                        imageUrl = libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                        onClick = {
                            onOpenMix(
                                "recently_played",
                                recentTitle,
                                detailSub,
                                libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                                libraryState.recentTracks,
                                false,
                            )
                        },
                    ),
                )
            }

            // Dynamically extracted artists from liked & recent tracks
            val artistLabel = strings.get("ui-artist")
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
                        subtitle = artistLabel,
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
            libraryItems.filter { item -> item.category.equals(filter, ignoreCase = true) }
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
            item(key = "library_top_bar", contentType = "library_top_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(start = 16.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("nav-library"),
                        color = YtmColors.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val recentCount = libraryState.recentTracks.size
                            val recentTitle = strings.get("ui-recently-played")
                            val detailSub = "${strings.get("mobile-played-on-device")} • ${strings.plural("status-songs", recentCount)}"
                            onOpenMix(
                                "recently_played",
                                recentTitle,
                                detailSub,
                                libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                                libraryState.recentTracks,
                                false,
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = tr("ui-recently-played"),
                            tint = YtmColors.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = tr("settings-search"),
                            tint = YtmColors.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = tr("settings-title"),
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    YtmProfileAvatar(modifier = Modifier.clickable(onClick = onOpenSettings))
                }
            }

            item(key = "library_chips", contentType = "library_chips_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = LibraryFilterChips,
                        key = { chip -> "lib_chip_${chip.id}" },
                        contentType = { "filter_chip" },
                    ) { chip ->
                        YtmFilterChip(
                            label = tr(chip.localeKey),
                            selected = libraryState.selectedFilter == chip.id,
                            onClick = { onSelectFilter(chip.id) },
                        )
                    }
                }
            }

            item(key = "sort_bar", contentType = "sort_bar") {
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
                                    "${trPlural("status-songs", downloadsState.tracks.size)} • ${formatByteSize(downloadsState.totalSizeBytes)}"
                                }
                                isSongsFilter -> tr("nav-liked-songs")
                                else -> tr("mobile-recent-activity")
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
                        val dlSourceLabel = tr("mobile-playing-from", "source" to tr("settings-downloads"))
                        Surface(
                            onClick = {
                                val tracks = downloadsState.tracks.map { it.track }
                                onPlayCollection(tracks, 0, dlSourceLabel, false)
                            },
                            shape = RoundedCornerShape(50),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, YtmColors.BorderSubtle),
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text(
                                text = tr("mobile-play-all"),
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
                    item(key = "empty_downloads", contentType = "empty_state") {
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
                                text = tr("mobile-no-downloaded-songs"),
                                color = YtmColors.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = tr("mobile-no-downloaded-songs-hint"),
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                } else {
                    val dlLabel = strings.get("mobile-playing-from", "source" to strings.get("settings-downloads"))
                    itemsIndexed(
                        items = downloadedTracks,
                        key = { idx, track -> "lib_dl_${idx}_${track.id}" },
                        contentType = { _, _ -> "track_row" },
                    ) { index, track ->
                        YtmTrackRow(
                            track = track,
                            isPlayingTrack = track.id == currentTrackId,
                            isDownloaded = true,
                            onClick = { onPlayCollection(downloadedTracks, index, dlLabel, false) },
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
                    item(key = "empty_songs", contentType = "empty_state") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = tr("mobile-no-liked-songs"),
                                color = YtmColors.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = tr("mobile-no-liked-songs-hint"),
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                } else {
                    val sourceName = if (libraryState.likedTracks.isNotEmpty()) {
                        strings.get("nav-liked-songs")
                    } else {
                        strings.get("ui-recently-played")
                    }
                    val label = strings.get("mobile-playing-from", "source" to sourceName)
                    itemsIndexed(
                        items = songPool,
                        key = { idx, track -> "lib_song_${idx}_${track.id}" },
                        contentType = { _, _ -> "track_row" },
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
                item(key = "empty_filter", contentType = "empty_state") {
                    val localizedCategory = LibraryFilterChips
                        .firstOrNull { it.id == libraryState.selectedFilter }
                        ?.let { tr(it.localeKey).lowercase() }
                        ?: tr("nav-library").lowercase()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = tr("mobile-no-saved-items", "category" to localizedCategory),
                            color = YtmColors.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = tr("mobile-no-saved-items-hint"),
                            color = YtmColors.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else if (libraryState.isGridView) {
                val chunked = filteredItems.chunked(2)
                items(
                    count = chunked.size,
                    key = { rowIdx -> "grid_row_${chunked[rowIdx].joinToString("_") { it.id }}" },
                    contentType = { "library_grid_row" },
                ) { rowIdx ->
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
                items(
                    items = filteredItems,
                    key = { it.id },
                    contentType = { "library_list_row" },
                ) { item ->
                    LibraryListRow(item = item)
                }
            }
        }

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
                    text = tr("mobile-new-short"),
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
            contentDescription = tr("ui-more-options"),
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
                    .background(LikedGradientBrush),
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
                    .background(DownloadsGradientBrush),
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
            .background(LikedGradientBrush),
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
            .background(DownloadsGradientBrush),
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
