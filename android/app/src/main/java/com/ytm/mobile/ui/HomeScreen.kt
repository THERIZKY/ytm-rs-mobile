package com.ytm.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ytm.mobile.ffi.FfiAlbumItem
import com.ytm.mobile.ffi.FfiArtistItem
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.SyncPlayUiState
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.YtmColors
import kotlinx.coroutines.flow.StateFlow

private data class HomeMoodChip(
    val queryKey: String,
    val localeKey: String,
)

private val HomeMoodChips = listOf(
    HomeMoodChip("Relax", "mood-relax"),
    HomeMoodChip("Commute", "mood-commute"),
    HomeMoodChip("Sad", "mood-sad"),
    HomeMoodChip("Energize", "mood-energize"),
    HomeMoodChip("Workout", "mood-workout"),
    HomeMoodChip("Focus", "mood-focus"),
)

private val SpeedDialTileShape = RoundedCornerShape(8.dp)
private val SpeedDialScrimBrush = Brush.verticalGradient(
    colors = listOf(Color.Transparent, Color(0xD9000000)),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    homeState: HomeUiState,
    recentTracks: List<FfiTrack>,
    currentTrackId: String?,
    albumColors: AlbumColors,
    bottomContentPadding: Dp,
    onSelectMood: (String) -> Unit,
    onOpenReplayMix: (List<FfiTrack>) -> Unit,
    onSingleTrackClick: (FfiTrack) -> Unit,
    onPlayCollection: (List<FfiTrack>, Int, String) -> Unit,
    onTrackMoreClick: (FfiTrack) -> Unit,
    onAlbumClick: (FfiAlbumItem) -> Unit,
    onArtistClick: (FfiArtistItem) -> Unit,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSyncPlay: () -> Unit,
    onOpenSettings: () -> Unit,
    syncPlayStateFlow: StateFlow<SyncPlayUiState>,
    downloadedIds: Set<String> = emptySet(),
    downloadProgressById: Map<String, Float> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    val targetTopTint = if (currentTrackId != null) {
        albumColors.backgroundTop
    } else {
        Color(0xFF3E1820)
    }
    val ambientTop by animateColorAsState(
        targetValue = targetTopTint,
        animationSpec = tween(durationMillis = 550),
        label = "homeAmbientTop",
    )
    val topGradientBrush = remember(ambientTop) {
        Brush.verticalGradient(
            0f to ambientTop.copy(alpha = 0.85f),
            0.55f to ambientTop.copy(alpha = 0.22f),
            1f to YtmColors.Black,
        )
    }

    val speedDialPool = remember(homeState.speedDialTracks, recentTracks, homeState.quickPicks) {
        val seen = HashSet<String>()
        buildList {
            homeState.speedDialTracks.forEach { if (seen.add(it.id)) add(it) }
            recentTracks.forEach { if (seen.add(it.id)) add(it) }
            homeState.quickPicks.forEach { if (seen.add(it.id)) add(it) }
        }
    }

    val replayMixTracks = remember(homeState.speedDialTracks, recentTracks, speedDialPool) {
        when {
            homeState.speedDialTracks.size >= 4 -> homeState.speedDialTracks
            recentTracks.size >= 4 -> recentTracks
            else -> speedDialPool
        }
    }

    val selectedMoodLocalized = homeState.selectedMood?.let { moodKey ->
        val chip = HomeMoodChips.firstOrNull { it.queryKey == moodKey }
        if (chip != null) tr(chip.localeKey) else moodKey
    }
    val sectionTitle = selectedMoodLocalized?.let { tr("mobile-mood-mix", "mood" to it) }
        ?: tr("nav-quick-picks")
    val fallbackPersonalizedTitle = tr("mobile-mixed-for-you")
    val playAllLabel = tr("mobile-play-all")
    val playingFromQuickPicks = tr("mobile-playing-from", "source" to sectionTitle)

    val hasSimilarSection = homeState.similarTracks.isNotEmpty() ||
        homeState.similarAlbums.isNotEmpty() ||
        homeState.similarArtists.isNotEmpty()
    val visibleQuickPicks = remember(homeState.quickPicks, hasSimilarSection) {
        if (hasSimilarSection) homeState.quickPicks.take(10) else homeState.quickPicks
    }

    val showInitialSkeleton = (homeState.isLoading || homeState.isRefreshing) && homeState.quickPicks.isEmpty()
    val pullRefreshState = rememberPullToRefreshState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(topGradientBrush),
        )

        PullToRefreshBox(
            isRefreshing = homeState.isRefreshing,
            onRefresh = onRefresh,
            state = pullRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullRefreshState,
                    isRefreshing = homeState.isRefreshing,
                    containerColor = YtmColors.SurfaceElevated,
                    color = YtmColors.White,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding(),
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentPadding = PaddingValues(bottom = bottomContentPadding),
            ) {
                item(key = "top_bar", contentType = "home_top_bar") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        YtmMusicLogo()
                        Spacer(modifier = Modifier.weight(1f))
                        SyncPlayTopBarIcon(
                            syncStateFlow = syncPlayStateFlow,
                            onClick = onOpenSyncPlay,
                        )
                        IconButton(onClick = onRefresh) {
                            Icon(
                                imageVector = Icons.Outlined.Notifications,
                                contentDescription = tr("nav-refresh"),
                                tint = YtmColors.White,
                                modifier = Modifier.size(23.dp),
                            )
                        }
                        IconButton(onClick = onOpenSearch) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = tr("settings-search"),
                                tint = YtmColors.White,
                                modifier = Modifier.size(22.dp),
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
                        YtmProfileAvatar(
                            modifier = Modifier.clickable(onClick = onOpenSettings),
                        )
                    }
                }

                item(key = "mood_chips", contentType = "mood_chips_row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = HomeMoodChips,
                            key = { chip -> "mood_${chip.queryKey}" },
                            contentType = { "mood_chip" },
                        ) { mood ->
                            YtmFilterChip(
                                label = tr(mood.localeKey),
                                selected = homeState.selectedMood == mood.queryKey,
                                translucent = true,
                                onClick = { onSelectMood(mood.queryKey) },
                            )
                        }
                    }
                }

                if (showInitialSkeleton) {
                    item(key = "home_skeleton", contentType = "home_skeleton") {
                        HomeLoadingSkeleton(showSpeedDialSkeleton = speedDialPool.isEmpty())
                    }
                }

                if (speedDialPool.isNotEmpty()) {
                    item(key = "speed_dial_grid", contentType = "speed_dial_grid") {
                        Spacer(modifier = Modifier.height(8.dp))
                        SpeedDialGrid(
                            tracks = speedDialPool,
                            replayMixTracks = replayMixTracks,
                            onOpenReplayMix = { onOpenReplayMix(replayMixTracks) },
                            onTrackClick = onSingleTrackClick,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(YtmColors.White),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF555555)),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF555555)),
                            )
                        }
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                }

                if (!showInitialSkeleton) {
                    item(key = "quick_picks_header", contentType = "section_header") {
                        HomeSectionHeader(
                            title = sectionTitle,
                            actionLabel = if (homeState.quickPicks.isNotEmpty()) playAllLabel else null,
                            onActionClick = {
                                onPlayCollection(homeState.quickPicks, 0, playingFromQuickPicks)
                            },
                        )
                    }
                }

                when {
                    showInitialSkeleton -> Unit

                    homeState.errorMessage != null && homeState.quickPicks.isEmpty() -> {
                        item(key = "error", contentType = "error_state") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = homeState.errorMessage,
                                    color = YtmColors.TextSecondary,
                                    fontSize = 14.sp,
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Surface(
                                    onClick = onRefresh,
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
                    }

                    else -> {
                        itemsIndexed(
                            items = visibleQuickPicks,
                            key = { index, track -> "pick_${index}_${track.id}" },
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
                }

                if (!showInitialSkeleton && hasSimilarSection) {
                    val personalizedTitle = homeState.similarSectionTitle
                        ?.takeIf { it.isNotBlank() }
                        ?: fallbackPersonalizedTitle

                    item(key = "similar_section_header", contentType = "section_header") {
                        val playingFromPersonalized = tr("mobile-playing-from", "source" to personalizedTitle)
                        Spacer(modifier = Modifier.height(22.dp))
                        HomeSectionHeader(
                            title = personalizedTitle,
                            actionLabel = if (homeState.similarTracks.isNotEmpty()) playAllLabel else null,
                            onActionClick = {
                                onPlayCollection(homeState.similarTracks, 0, playingFromPersonalized)
                            },
                        )
                    }

                    if (homeState.similarAlbums.isNotEmpty()) {
                        item(key = "similar_albums_row", contentType = "album_carousel") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = homeState.similarAlbums,
                                    key = { idx, album -> "home_album_${idx}_${album.browseId}" },
                                    contentType = { _, _ -> "album_card" },
                                ) { _, album ->
                                    MediaSquareCarouselCard(
                                        title = album.title,
                                        subtitle = album.subtitle,
                                        thumbnailUrl = album.thumbnailUrl,
                                        onClick = { onAlbumClick(album) },
                                    )
                                }
                            }
                        }
                    }

                    if (homeState.similarTracks.isNotEmpty()) {
                        itemsIndexed(
                            items = homeState.similarTracks,
                            key = { idx, track -> "sim_${idx}_${track.id}" },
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

                    if (homeState.similarArtists.isNotEmpty()) {
                        item(key = "similar_artists_header", contentType = "section_header") {
                            Spacer(modifier = Modifier.height(18.dp))
                            HomeSectionHeader(
                                title = tr("mobile-artists-for-you"),
                                actionLabel = null,
                                onActionClick = {},
                            )
                        }
                        item(key = "similar_artists_row", contentType = "artist_carousel") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                itemsIndexed(
                                    items = homeState.similarArtists,
                                    key = { idx, artist -> "home_artist_${idx}_${artist.browseId}" },
                                    contentType = { _, _ -> "artist_card" },
                                ) { _, artist ->
                                    ArtistCarouselCard(
                                        artist = artist,
                                        onClick = { onArtistClick(artist) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(
    title: String,
    actionLabel: String?,
    onActionClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = YtmColors.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!actionLabel.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(12.dp))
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
private fun HomeLoadingSkeleton(showSpeedDialSkeleton: Boolean) {
    val transition = rememberInfiniteTransition(label = "homeShimmer")
    val shimmerOffset by transition.animateFloat(
        initialValue = -350f,
        targetValue = 1100f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "homeShimmerOffset",
    )
    val brush = Brush.linearGradient(
        colors = listOf(Color(0xFF141414), Color(0xFF262626), Color(0xFF141414)),
        start = Offset(shimmerOffset, 0f),
        end = Offset(shimmerOffset + 320f, 120f),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (showSpeedDialSkeleton) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        repeat(3) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(SpeedDialTileShape)
                                    .background(brush),
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(26.dp))
        }

        Box(
            modifier = Modifier
                .width(148.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(brush),
        )
        Spacer(modifier = Modifier.height(14.dp))

        repeat(6) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(brush),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(15.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(brush),
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.46f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(brush),
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedDialGrid(
    tracks: List<FfiTrack>,
    replayMixTracks: List<FfiTrack>,
    onOpenReplayMix: () -> Unit,
    onTrackClick: (FfiTrack) -> Unit,
) {
    val totalSlots = (tracks.size + 1).coerceAtMost(9)
    val rows = (totalSlots + 2) / 3
    val replayMixLabel = tr("mobile-replay-mix")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in 0 until rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (col in 0 until 3) {
                    val slot = row * 3 + col
                    if (slot == 0) {
                        SpeedDialTile(
                            title = replayMixLabel,
                            imageUrl = replayMixTracks.firstOrNull()?.thumbnailUrl,
                            isHighlightedMix = true,
                            onClick = onOpenReplayMix,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        val trackIndex = slot - 1
                        val track = tracks.getOrNull(trackIndex)
                        if (track != null) {
                            SpeedDialTile(
                                title = track.title,
                                imageUrl = track.thumbnailUrl,
                                isHighlightedMix = false,
                                onClick = { onTrackClick(track) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeedDialTile(
    title: String,
    imageUrl: String?,
    isHighlightedMix: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val imageRequest = rememberSizedImageRequest(
        imageUrl = imageUrl,
        targetSizePx = 384,
        crossfadeMs = 0,
    )
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(SpeedDialTileShape)
            .background(YtmColors.SurfaceChip)
            .then(
                if (isHighlightedMix) {
                    Modifier.border(2.dp, YtmColors.White, SpeedDialTileShape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = YtmColors.TextMuted,
            modifier = Modifier
                .size(34.dp)
                .align(Alignment.Center),
        )
        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.BottomCenter)
                .background(SpeedDialScrimBrush),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(horizontal = 7.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = YtmColors.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isHighlightedMix) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
