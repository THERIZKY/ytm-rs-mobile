package com.ytm.mobile.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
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
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

private val LibraryFilterChips = listOf(
    "Downloads",
    "Playlists",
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
    val isArtist: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Pixel-accurate YouTube Music Library screen matching RefrensiDesign/COLECTION.jpg.
 */
@Composable
fun LibraryScreen(
    libraryState: LibraryUiState,
    quickPicks: List<FfiTrack>,
    bottomContentPadding: Dp,
    fabBottomPadding: Dp,
    onSelectFilter: (String) -> Unit,
    onToggleGridView: () -> Unit,
    onOpenSearch: () -> Unit,
    onSearchQuery: (String) -> Unit,
    onOpenMix: (title: String, subtitle: String, coverUrl: String?, tracks: List<FfiTrack>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val replayPool = remember(libraryState.recentTracks, quickPicks) {
        if (libraryState.recentTracks.isNotEmpty()) libraryState.recentTracks else quickPicks
    }

    val libraryItems = remember(libraryState.likedTracks, libraryState.recentTracks, replayPool) {
        buildList {
            add(
                LibraryItemModel(
                    id = "liked_music",
                    title = "Liked Music",
                    subtitle = "Auto playlist • ${libraryState.likedTracks.size} songs",
                    category = "Playlists",
                    isPinnedLiked = true,
                    onClick = {
                        onOpenMix(
                            "Liked Music",
                            "Auto playlist • ${libraryState.likedTracks.size} songs",
                            libraryState.likedTracks.firstOrNull()?.thumbnailUrl,
                            libraryState.likedTracks,
                        )
                    },
                ),
            )
            add(
                LibraryItemModel(
                    id = "recently_played",
                    title = "Recently Played",
                    subtitle = "Auto playlist • ${libraryState.recentTracks.size} songs",
                    category = "Playlists",
                    imageUrl = libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                    onClick = {
                        onOpenMix(
                            "Recently Played",
                            "Played on this device • ${libraryState.recentTracks.size} songs",
                            libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                            libraryState.recentTracks,
                        )
                    },
                ),
            )
            add(
                LibraryItemModel(
                    id = "replay_mix",
                    title = "Replay Mix",
                    subtitle = "Auto mix • ${replayPool.size} songs",
                    category = "Playlists",
                    imageUrl = replayPool.firstOrNull()?.thumbnailUrl,
                    onClick = {
                        onOpenMix(
                            "Replay Mix",
                            "Made for you • ${replayPool.size} songs",
                            replayPool.firstOrNull()?.thumbnailUrl,
                            replayPool,
                        )
                    },
                ),
            )

            // Dynamically extract artists from recently played & liked songs (circular avatars like COLECTION.jpg)
            val artistTracks = (libraryState.likedTracks + libraryState.recentTracks + quickPicks)
                .mapNotNull { track ->
                    val artist = track.artists.firstOrNull()
                        ?: track.artistLine.split(",", "•").firstOrNull()?.trim()
                    if (artist.isNullOrBlank()) null else artist to track.thumbnailUrl
                }
                .distinctBy { it.first.lowercase() }
                .take(4)

            artistTracks.forEach { (artist, thumb) ->
                add(
                    LibraryItemModel(
                        id = "artist_$artist",
                        title = artist,
                        subtitle = "Artist",
                        category = "Artists",
                        imageUrl = thumb,
                        isArtist = true,
                        onClick = { onSearchQuery(artist) },
                    ),
                )
            }

            // Clean curated discovery shortcuts matching YouTube Music playlists
            add(
                LibraryItemModel(
                    id = "curated_focus",
                    title = "Focus & Instrumental",
                    subtitle = "Curated mix • Tap to browse",
                    category = "Playlists",
                    imageUrl = quickPicks.getOrNull(1)?.thumbnailUrl,
                    onClick = { onSearchQuery("lofi focus instrumental") },
                ),
            )
            add(
                LibraryItemModel(
                    id = "curated_night",
                    title = "Late Night Chill",
                    subtitle = "Curated mix • Tap to browse",
                    category = "Albums",
                    imageUrl = quickPicks.getOrNull(2)?.thumbnailUrl,
                    onClick = { onSearchQuery("late night chill music") },
                ),
            )
        }
    }

    val filteredItems = remember(libraryItems, libraryState.selectedFilter) {
        val filter = libraryState.selectedFilter
        if (filter == null) {
            libraryItems
        } else {
            libraryItems.filter { item ->
                item.category.equals(filter, ignoreCase = true) ||
                    (filter == "Songs" && (item.id == "liked_music" || item.id == "recently_played"))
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
                            onOpenMix(
                                "Recently Played",
                                "Played on this device • ${libraryState.recentTracks.size} songs",
                                libraryState.recentTracks.firstOrNull()?.thumbnailUrl,
                                libraryState.recentTracks,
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
                    IconButton(onClick = {}) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    YtmProfileAvatar()
                }
            }

            // Filter chips row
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
                            text = stringResource(R.string.recent_activity),
                            color = YtmColors.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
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

            if (filteredItems.isEmpty()) {
                item(key = "empty_filter") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "No ${libraryState.selectedFilter?.lowercase() ?: "items"} yet",
                            color = YtmColors.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Songs you play or like will appear here.",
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
            onClick = onOpenSearch,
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
