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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytm.mobile.ffi.FfiAlbumItem
import com.ytm.mobile.ffi.FfiArtistItem
import com.ytm.mobile.ffi.FfiPlaylistItem
import com.ytm.mobile.ffi.FfiSearchResults
import com.ytm.mobile.ffi.FfiTopResult
import com.ytm.mobile.ffi.FfiTopResultKind
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

/**
 * Pixel-accurate YouTube Music Search screen matching RefrensiDesign/SEARCH.jpg and GROUPSEARCH.jpg:
 * - Idle state: Recent searches carousel + persistent DataStore Search History
 * - Results state: Filter chips (All, Songs, Videos, Albums, Artists, Playlists) + Top Result Card +
 *   categorized Songs, Videos, Artists, Albums, and Playlists shelves.
 * - Tapping any individual song or video triggers Single Track Play + Radio Auto-Mix.
 */
@Composable
fun SearchScreen(
    searchState: SearchUiState,
    recentTracks: List<FfiTrack>,
    currentTrackId: String?,
    downloadedIds: Set<String> = emptySet(),
    downloadProgressById: Map<String, Float> = emptyMap(),
    bottomContentPadding: Dp,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onClearSearch: () -> Unit,
    onBackClick: () -> Unit,
    onSelectFilter: (SearchCategoryFilter?) -> Unit,
    onHistoryItemClick: (String) -> Unit,
    onHistoryPopulateClick: (String) -> Unit,
    onHistoryDeleteClick: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSingleTrackClick: (FfiTrack) -> Unit,
    onTrackMoreClick: (FfiTrack) -> Unit,
    onTopResultClick: (FfiTopResult) -> Unit,
    onTopResultQuickPlay: (FfiTopResult, Boolean) -> Unit,
    onArtistClick: (FfiArtistItem) -> Unit,
    onAlbumClick: (FfiAlbumItem) -> Unit,
    onPlaylistClick: (FfiPlaylistItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black)
            .statusBarsPadding(),
    ) {
        // Exact SEARCH.jpg / GROUPSEARCH.jpg top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(50),
                color = YtmColors.SurfaceElevated,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            if (searchState.query.isNotEmpty()) {
                                onClearSearch()
                            } else {
                                keyboardController?.hide()
                                onBackClick()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = tr("nav-back"),
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (searchState.query.isEmpty()) {
                            Text(
                                text = tr("nav-search-music"),
                                color = Color(0xFF9E9E9E),
                                fontSize = 16.sp,
                                maxLines = 1,
                            )
                        }
                        BasicTextField(
                            value = searchState.query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = YtmColors.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Normal,
                            ),
                            cursorBrush = SolidColor(YtmColors.White),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    onSubmitSearch()
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (searchState.query.isNotEmpty()) {
                        IconButton(onClick = onClearSearch) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = tr("nav-clear-search"),
                                tint = YtmColors.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        IconButton(onClick = {}) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = tr("settings-search"),
                                tint = YtmColors.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                onClick = {},
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = YtmColors.SurfaceElevated,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = tr("settings-search"),
                        tint = YtmColors.White,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            when {
                searchState.isSearching -> {
                    CircularProgressIndicator(
                        color = YtmColors.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(30.dp),
                    )
                }

                searchState.errorMessage != null -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = searchState.errorMessage,
                            color = YtmColors.Error,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            onClick = onSubmitSearch,
                            shape = RoundedCornerShape(50),
                            color = YtmColors.White,
                        ) {
                            Text(
                                text = tr("ui-try-again"),
                                color = YtmColors.Black,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                searchState.hasSearched && searchState.isEmptyResults -> {
                    Text(
                        text = tr("nav-no-results"),
                        color = YtmColors.TextSecondary,
                        fontSize = 15.sp,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                searchState.hasSearched && searchState.results != null -> {
                    CategorizedSearchResultsContent(
                        results = searchState.results,
                        selectedFilter = searchState.selectedFilter,
                        currentTrackId = currentTrackId,
                        downloadedIds = downloadedIds,
                        downloadProgressById = downloadProgressById,
                        bottomContentPadding = bottomContentPadding,
                        onSelectFilter = onSelectFilter,
                        onTopResultClick = {
                            keyboardController?.hide()
                            onTopResultClick(it)
                        },
                        onTopResultQuickPlay = { top, shuffle ->
                            keyboardController?.hide()
                            onTopResultQuickPlay(top, shuffle)
                        },
                        onSingleTrackClick = { track ->
                            keyboardController?.hide()
                            onSingleTrackClick(track)
                        },
                        onTrackMoreClick = { track ->
                            keyboardController?.hide()
                            onTrackMoreClick(track)
                        },
                        onArtistClick = {
                            keyboardController?.hide()
                            onArtistClick(it)
                        },
                        onAlbumClick = {
                            keyboardController?.hide()
                            onAlbumClick(it)
                        },
                        onPlaylistClick = {
                            keyboardController?.hide()
                            onPlaylistClick(it)
                        },
                    )
                }

                else -> {
                    IdleSearchHistoryContent(
                        recentTracks = recentTracks,
                        history = searchState.history,
                        currentTrackId = currentTrackId,
                        bottomContentPadding = bottomContentPadding,
                        onRecentTrackClick = { track ->
                            keyboardController?.hide()
                            onSingleTrackClick(track)
                        },
                        onHistoryItemClick = {
                            keyboardController?.hide()
                            onHistoryItemClick(it)
                        },
                        onHistoryPopulateClick = onHistoryPopulateClick,
                        onHistoryDeleteClick = onHistoryDeleteClick,
                        onClearHistory = onClearHistory,
                    )
                }
            }
        }
    }
}

@Composable
private fun CategorizedSearchResultsContent(
    results: FfiSearchResults,
    selectedFilter: SearchCategoryFilter?,
    currentTrackId: String?,
    downloadedIds: Set<String>,
    downloadProgressById: Map<String, Float>,
    bottomContentPadding: Dp,
    onSelectFilter: (SearchCategoryFilter?) -> Unit,
    onTopResultClick: (FfiTopResult) -> Unit,
    onTopResultQuickPlay: (FfiTopResult, Boolean) -> Unit,
    onSingleTrackClick: (FfiTrack) -> Unit,
    onTrackMoreClick: (FfiTrack) -> Unit,
    onArtistClick: (FfiArtistItem) -> Unit,
    onAlbumClick: (FfiAlbumItem) -> Unit,
    onPlaylistClick: (FfiPlaylistItem) -> Unit,
) {
    val moreLabel = tr("player-more")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding),
    ) {
        // Horizontal category filter chips: All, Songs, Videos, Albums, Artists, Playlists
        item(key = "category_chips", contentType = "filter_chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "chip_all", contentType = "filter_chip") {
                    YtmFilterChip(
                        label = tr("mobile-search-all"),
                        selected = selectedFilter == null,
                        onClick = { onSelectFilter(null) },
                    )
                }
                if (results.songs.isNotEmpty()) {
                    item(key = "chip_songs", contentType = "filter_chip") {
                        YtmFilterChip(
                            label = tr("nav-songs"),
                            selected = selectedFilter == SearchCategoryFilter.SONGS,
                            onClick = { onSelectFilter(SearchCategoryFilter.SONGS) },
                        )
                    }
                }
                if (results.videos.isNotEmpty()) {
                    item(key = "chip_videos", contentType = "filter_chip") {
                        YtmFilterChip(
                            label = tr("nav-videos"),
                            selected = selectedFilter == SearchCategoryFilter.VIDEOS,
                            onClick = { onSelectFilter(SearchCategoryFilter.VIDEOS) },
                        )
                    }
                }
                if (results.albums.isNotEmpty()) {
                    item(key = "chip_albums", contentType = "filter_chip") {
                        YtmFilterChip(
                            label = tr("nav-albums"),
                            selected = selectedFilter == SearchCategoryFilter.ALBUMS,
                            onClick = { onSelectFilter(SearchCategoryFilter.ALBUMS) },
                        )
                    }
                }
                if (results.artists.isNotEmpty()) {
                    item(key = "chip_artists", contentType = "filter_chip") {
                        YtmFilterChip(
                            label = tr("nav-artists"),
                            selected = selectedFilter == SearchCategoryFilter.ARTISTS,
                            onClick = { onSelectFilter(SearchCategoryFilter.ARTISTS) },
                        )
                    }
                }
                if (results.playlists.isNotEmpty()) {
                    item(key = "chip_playlists", contentType = "filter_chip") {
                        YtmFilterChip(
                            label = tr("nav-playlists"),
                            selected = selectedFilter == SearchCategoryFilter.PLAYLISTS,
                            onClick = { onSelectFilter(SearchCategoryFilter.PLAYLISTS) },
                        )
                    }
                }
            }
        }

        // Filtered single-category view or full "All" overview
        when (selectedFilter) {
            SearchCategoryFilter.ARTISTS -> {
                items(
                    items = results.artists,
                    key = { "filter_artist_${it.browseId}" },
                    contentType = { "artist_row" },
                ) { artist ->
                    SearchArtistListRow(
                        artist = artist,
                        onClick = { onArtistClick(artist) },
                    )
                }
            }

            SearchCategoryFilter.SONGS -> {
                itemsIndexed(
                    items = results.songs,
                    key = { index, track -> "filter_song_${index}_${track.id}" },
                    contentType = { _, _ -> "track_row" },
                ) { _, track ->
                    YtmTrackRow(
                        track = track,
                        isPlayingTrack = track.id == currentTrackId,
                        isDownloaded = track.id in downloadedIds,
                        downloadProgress = downloadProgressById[track.id],
                        onClick = { onSingleTrackClick(track) },
                        onMoreClick = { onTrackMoreClick(track) },
                    )
                }
            }

            SearchCategoryFilter.VIDEOS -> {
                itemsIndexed(
                    items = results.videos,
                    key = { index, video -> "filter_video_${index}_${video.id}" },
                    contentType = { _, _ -> "track_row" },
                ) { _, video ->
                    YtmTrackRow(
                        track = video,
                        isPlayingTrack = video.id == currentTrackId,
                        isDownloaded = video.id in downloadedIds,
                        downloadProgress = downloadProgressById[video.id],
                        onClick = { onSingleTrackClick(video) },
                        onMoreClick = { onTrackMoreClick(video) },
                    )
                }
            }

            SearchCategoryFilter.ALBUMS -> {
                items(
                    items = results.albums,
                    key = { "filter_album_${it.browseId}" },
                    contentType = { "collection_row" },
                ) { album ->
                    SearchCollectionListRow(
                        title = album.title,
                        subtitle = album.subtitle,
                        thumbnailUrl = album.thumbnailUrl,
                        onClick = { onAlbumClick(album) },
                    )
                }
            }

            SearchCategoryFilter.PLAYLISTS -> {
                items(
                    items = results.playlists,
                    key = { "filter_playlist_${it.browseId}" },
                    contentType = { "collection_row" },
                ) { playlist ->
                    SearchCollectionListRow(
                        title = playlist.title,
                        subtitle = playlist.subtitle,
                        thumbnailUrl = playlist.thumbnailUrl,
                        onClick = { onPlaylistClick(playlist) },
                    )
                }
            }

            null -> {
                // 1. Top Result Card (matching RefrensiDesign/GROUPSEARCH.jpg)
                results.topResult?.let { top ->
                    item(key = "top_result_card", contentType = "top_result") {
                        Spacer(modifier = Modifier.height(6.dp))
                        TopResultCard(
                            top = top,
                            currentTrackId = currentTrackId,
                            onCardHeaderClick = { onTopResultClick(top) },
                            onPrimaryActionClick = {
                                val shuffle = top.kind != FfiTopResultKind.SONG
                                onTopResultQuickPlay(top, shuffle)
                            },
                            onSecondaryActionClick = {
                                if (top.kind == FfiTopResultKind.SONG) {
                                    onTopResultQuickPlay(top, true)
                                } else {
                                    onTopResultQuickPlay(top, false)
                                }
                            },
                            onFeaturedTrackClick = { track -> onSingleTrackClick(track) },
                            onFeaturedTrackMoreClick = { track -> onTrackMoreClick(track) },
                        )
                    }
                }

                // 2. Top Songs section
                if (results.songs.isNotEmpty()) {
                    item(key = "songs_header", contentType = "section_header") {
                        SearchSectionHeader(
                            title = tr("nav-songs"),
                            actionLabel = if (results.songs.size > 5) moreLabel else null,
                            onActionClick = { onSelectFilter(SearchCategoryFilter.SONGS) },
                        )
                    }
                    val visibleSongs = results.songs.take(5)
                    itemsIndexed(
                        items = visibleSongs,
                        key = { index, track -> "top_song_${index}_${track.id}" },
                        contentType = { _, _ -> "track_row" },
                    ) { _, track ->
                        YtmTrackRow(
                            track = track,
                            isPlayingTrack = track.id == currentTrackId,
                            isDownloaded = track.id in downloadedIds,
                            downloadProgress = downloadProgressById[track.id],
                            onClick = { onSingleTrackClick(track) },
                            onMoreClick = { onTrackMoreClick(track) },
                        )
                    }
                }

                // 3. Videos section
                if (results.videos.isNotEmpty()) {
                    item(key = "videos_header", contentType = "section_header") {
                        SearchSectionHeader(
                            title = tr("nav-videos"),
                            actionLabel = if (results.videos.size > 3) moreLabel else null,
                            onActionClick = { onSelectFilter(SearchCategoryFilter.VIDEOS) },
                        )
                    }
                    itemsIndexed(
                        items = results.videos.take(3),
                        key = { index, video -> "top_video_${index}_${video.id}" },
                        contentType = { _, _ -> "track_row" },
                    ) { _, video ->
                        YtmTrackRow(
                            track = video,
                            isPlayingTrack = video.id == currentTrackId,
                            isDownloaded = video.id in downloadedIds,
                            downloadProgress = downloadProgressById[video.id],
                            onClick = { onSingleTrackClick(video) },
                            onMoreClick = { onTrackMoreClick(video) },
                        )
                    }
                }

                // 4. Artists horizontal LazyRow (circular photos)
                if (results.artists.isNotEmpty()) {
                    item(key = "artists_header", contentType = "section_header") {
                        SearchSectionHeader(
                            title = tr("nav-artists"),
                            actionLabel = if (results.artists.size > 6) moreLabel else null,
                            onActionClick = { onSelectFilter(SearchCategoryFilter.ARTISTS) },
                        )
                    }
                    item(key = "artists_shelf", contentType = "carousel_shelf") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(
                                items = results.artists.take(12),
                                key = { "shelf_artist_${it.browseId}" },
                                contentType = { "artist_card" },
                            ) { artist ->
                                ArtistCarouselCard(
                                    artist = artist,
                                    onClick = { onArtistClick(artist) },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                // 5. Albums horizontal LazyRow (square covers)
                if (results.albums.isNotEmpty()) {
                    item(key = "albums_header", contentType = "section_header") {
                        SearchSectionHeader(
                            title = tr("nav-albums"),
                            actionLabel = if (results.albums.size > 6) moreLabel else null,
                            onActionClick = { onSelectFilter(SearchCategoryFilter.ALBUMS) },
                        )
                    }
                    item(key = "albums_shelf", contentType = "carousel_shelf") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(
                                items = results.albums.take(12),
                                key = { "shelf_album_${it.browseId}" },
                                contentType = { "album_card" },
                            ) { album ->
                                MediaSquareCarouselCard(
                                    title = album.title,
                                    subtitle = album.subtitle,
                                    thumbnailUrl = album.thumbnailUrl,
                                    onClick = { onAlbumClick(album) },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                // 6. Playlists horizontal LazyRow (square covers)
                if (results.playlists.isNotEmpty()) {
                    item(key = "playlists_header", contentType = "section_header") {
                        SearchSectionHeader(
                            title = tr("nav-playlists"),
                            actionLabel = if (results.playlists.size > 6) moreLabel else null,
                            onActionClick = { onSelectFilter(SearchCategoryFilter.PLAYLISTS) },
                        )
                    }
                    item(key = "playlists_shelf", contentType = "carousel_shelf") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(
                                items = results.playlists.take(12),
                                key = { "shelf_playlist_${it.browseId}" },
                                contentType = { "playlist_card" },
                            ) { playlist ->
                                MediaSquareCarouselCard(
                                    title = playlist.title,
                                    subtitle = playlist.subtitle,
                                    thumbnailUrl = playlist.thumbnailUrl,
                                    onClick = { onPlaylistClick(playlist) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Top Result Card matching RefrensiDesign/GROUPSEARCH.jpg:
 * - Elevated #1A1A1A rounded card
 * - Clickable header (circular avatar for Artist, square art for Album/Playlist/Song) + `>`
 * - Two full-width pill action buttons (white primary Play/Shuffle + outlined Play/Radio)
 * - Up to 3 embedded featured tracks directly inside the card
 */
@Composable
private fun TopResultCard(
    top: FfiTopResult,
    currentTrackId: String?,
    onCardHeaderClick: () -> Unit,
    onPrimaryActionClick: () -> Unit,
    onSecondaryActionClick: () -> Unit,
    onFeaturedTrackClick: (FfiTrack) -> Unit,
    onFeaturedTrackMoreClick: (FfiTrack) -> Unit,
) {
    val isArtist = top.kind == FfiTopResultKind.ARTIST
    val isSong = top.kind == FfiTopResultKind.SONG

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF1A1A1A),
        border = BorderStroke(0.5.dp, Color(0x18FFFFFF)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
        ) {
            // Card header -> opens Artist / Album / Playlist detail or plays Song
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onCardHeaderClick)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                YtmArtworkBox(
                    imageUrl = top.thumbnailUrl,
                    contentDescription = top.title,
                    size = 56.dp,
                    cornerRadius = 6.dp,
                    circular = isArtist,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = top.title,
                        color = YtmColors.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (top.subtitle.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = top.subtitle,
                            color = YtmColors.TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(24.dp),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Primary white pill + Secondary outlined pill matching GROUPSEARCH.jpg
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    onClick = onPrimaryActionClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp),
                    shape = RoundedCornerShape(50),
                    color = YtmColors.White,
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSong) Icons.Rounded.PlayArrow else Icons.Rounded.Shuffle,
                            contentDescription = null,
                            tint = YtmColors.Black,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr(if (isSong) "ui-play" else "ui-shuffle"),
                            color = YtmColors.Black,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Surface(
                    onClick = onSecondaryActionClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp),
                    shape = RoundedCornerShape(50),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, YtmColors.BorderSubtle),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSong) Icons.Rounded.Radio else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr(if (isSong) "ui-radio" else "ui-play"),
                            color = YtmColors.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Embedded featured top songs inside the Top Result card (up to 3, matching GROUPSEARCH.jpg)
            if (top.featuredTracks.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                top.featuredTracks.take(3).forEach { track ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onFeaturedTrackClick(track) }
                            .padding(start = 14.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        YtmArtworkBox(
                            imageUrl = track.thumbnailUrl,
                            contentDescription = track.title,
                            size = 46.dp,
                            cornerRadius = 4.dp,
                            isActive = track.id == currentTrackId,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = YtmColors.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = buildString {
                                if (track.artistLine.isNotBlank()) {
                                    append(track.artistLine)
                                } else {
                                    append(top.title)
                                }
                                formatDurationSecs(track.durationSecs)?.let { dur ->
                                    append(" • ")
                                    append(dur)
                                }
                            }
                            Text(
                                text = sub,
                                color = YtmColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { onFeaturedTrackMoreClick(track) },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = tr("ui-more-options"),
                                tint = YtmColors.TextSecondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SearchSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = YtmColors.White,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onActionClick != null) {
            Surface(
                onClick = onActionClick,
                shape = RoundedCornerShape(50),
                color = Color.Transparent,
                border = BorderStroke(1.dp, YtmColors.BorderSubtle),
            ) {
                Text(
                    text = actionLabel,
                    color = YtmColors.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
fun ArtistCarouselCard(
    artist: FfiArtistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(116.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        YtmArtworkBox(
            imageUrl = artist.thumbnailUrl,
            contentDescription = artist.name,
            size = 112.dp,
            circular = true,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = artist.name,
            color = YtmColors.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        if (artist.subtitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = artist.subtitle,
                color = YtmColors.TextSecondary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun MediaSquareCarouselCard(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(142.dp)
            .clickable(onClick = onClick),
    ) {
        YtmArtworkBox(
            imageUrl = thumbnailUrl,
            contentDescription = title,
            size = 142.dp,
            cornerRadius = 8.dp,
        )
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = title,
            color = YtmColors.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = YtmColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchArtistListRow(
    artist: FfiArtistItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YtmArtworkBox(
            imageUrl = artist.thumbnailUrl,
            contentDescription = artist.name,
            size = 54.dp,
            circular = true,
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                color = YtmColors.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artist.subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = artist.subtitle,
                    color = YtmColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = YtmColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchCollectionListRow(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YtmArtworkBox(
            imageUrl = thumbnailUrl,
            contentDescription = title,
            size = 54.dp,
            cornerRadius = 6.dp,
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = YtmColors.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = YtmColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = YtmColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun IdleSearchHistoryContent(
    recentTracks: List<FfiTrack>,
    history: List<String>,
    currentTrackId: String?,
    bottomContentPadding: Dp,
    onRecentTrackClick: (FfiTrack) -> Unit,
    onHistoryItemClick: (String) -> Unit,
    onHistoryPopulateClick: (String) -> Unit,
    onHistoryDeleteClick: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    if (recentTracks.isEmpty() && history.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = YtmColors.TextMuted,
                    modifier = Modifier.size(56.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = tr("mobile-search-empty-title"),
                    color = YtmColors.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = tr("mobile-search-empty-subtitle"),
                    color = YtmColors.TextSecondary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding),
    ) {
        if (recentTracks.isNotEmpty()) {
            item(key = "recent_header", contentType = "section_header") {
                Text(
                    text = tr("mobile-recent-searches"),
                    color = YtmColors.TextSecondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 10.dp,
                        bottom = 10.dp,
                    ),
                )
            }
            item(key = "recent_carousel", contentType = "recent_carousel") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        items = recentTracks.take(10),
                        key = { idx, track -> "recent_${idx}_${track.id}" },
                        contentType = { _, _ -> "recent_track_card" },
                    ) { _, track ->
                        Column(
                            modifier = Modifier
                                .width(96.dp)
                                .clickable { onRecentTrackClick(track) },
                        ) {
                            YtmArtworkBox(
                                imageUrl = track.thumbnailUrl,
                                contentDescription = track.title,
                                size = 96.dp,
                                cornerRadius = 8.dp,
                                isActive = track.id == currentTrackId,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = track.title,
                                color = YtmColors.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        if (history.isNotEmpty()) {
            item(key = "history_controls", contentType = "history_controls") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("mobile-search-history"),
                        color = YtmColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = tr("settings-clear"),
                        color = YtmColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onClearHistory)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            items(
                items = history,
                key = { query -> "hist_$query" },
                contentType = { "history_row" },
            ) { query ->
                SearchHistoryRow(
                    query = query,
                    onClick = { onHistoryItemClick(query) },
                    onPopulate = { onHistoryPopulateClick(query) },
                    onDelete = { onHistoryDeleteClick(query) },
                )
            }
        }
    }
}

@Composable
private fun SearchHistoryRow(
    query: String,
    onClick: () -> Unit,
    onPopulate: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.History,
            contentDescription = null,
            tint = YtmColors.TextSecondary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = query,
            color = YtmColors.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = tr("nav-remove-recent-search"),
                tint = YtmColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(
            onClick = onPopulate,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.NorthWest,
                contentDescription = tr("settings-search"),
                tint = YtmColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
