package com.ytm.mobile.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ytm.mobile.R
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.YtmColors

private val HomeMoodChips = listOf(
    "Relax",
    "Commute",
    "Sad",
    "Energize",
    "Workout",
    "Focus",
)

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
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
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

    val speedDialPool = remember(recentTracks, homeState.quickPicks) {
        val seen = HashSet<String>()
        buildList {
            recentTracks.forEach { if (seen.add(it.id)) add(it) }
            homeState.quickPicks.forEach { if (seen.add(it.id)) add(it) }
        }
    }

    val replayMixTracks = remember(recentTracks, homeState.quickPicks) {
        if (recentTracks.size >= 4) recentTracks else speedDialPool
    }

    val sectionTitle = homeState.selectedMood?.let { "$it Mix" }
        ?: stringResource(R.string.quick_picks)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        // Top ambient gradient matching YouTube Music Home
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(
                    Brush.verticalGradient(
                        0f to ambientTop.copy(alpha = 0.85f),
                        0.55f to ambientTop.copy(alpha = 0.22f),
                        1f to YtmColors.Black,
                    ),
                ),
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(bottom = bottomContentPadding),
        ) {
            // Top bar: YTM Music logo + bell, sparkle, avatar
            item(key = "top_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    YtmMusicLogo()
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Outlined.Notifications,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    YtmProfileAvatar()
                }
            }

            // Mood filter chips strip
            item(key = "mood_chips") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(HomeMoodChips) { mood ->
                        YtmFilterChip(
                            label = mood,
                            selected = homeState.selectedMood == mood,
                            translucent = true,
                            onClick = { onSelectMood(mood) },
                        )
                    }
                }
            }

            // 3x3 Speed Dial Grid (Card 0 = Replay Mix with crisp white border; song tiles start Radio Auto-Mix)
            if (speedDialPool.isNotEmpty()) {
                item(key = "speed_dial_grid") {
                    Spacer(modifier = Modifier.height(8.dp))
                    SpeedDialGrid(
                        tracks = speedDialPool,
                        replayMixTracks = replayMixTracks,
                        onOpenReplayMix = { onOpenReplayMix(replayMixTracks) },
                        onTrackClick = { track -> onSingleTrackClick(track) },
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    // Subtle pagination dots matching MAINPAGE.jpg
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

            // Quick Picks / Mood Mix header + "Play all" pill
            item(key = "quick_picks_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = sectionTitle,
                        color = YtmColors.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (homeState.quickPicks.isNotEmpty()) {
                        Surface(
                            onClick = {
                                onPlayCollection(
                                    homeState.quickPicks,
                                    0,
                                    "Playing from $sectionTitle",
                                )
                            },
                            shape = RoundedCornerShape(50),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, YtmColors.BorderSubtle),
                        ) {
                            Text(
                                text = stringResource(R.string.play_all),
                                color = YtmColors.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            when {
                homeState.isLoading && homeState.quickPicks.isEmpty() -> {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = YtmColors.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }

                homeState.errorMessage != null && homeState.quickPicks.isEmpty() -> {
                    item(key = "error") {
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
                                    text = stringResource(R.string.retry),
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
                        items = homeState.quickPicks,
                        key = { index, track -> "pick_${index}_${track.id}" },
                    ) { _, track ->
                        YtmTrackRow(
                            track = track,
                            isPlayingTrack = track.id == currentTrackId,
                            onClick = { onSingleTrackClick(track) },
                            onMoreClick = { onTrackMoreClick(track) },
                        )
                    }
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
    // 3 rows x 3 columns = up to 9 cards. Slot 0 is always the highlighted Replay Mix card.
    val totalSlots = (tracks.size + 1).coerceAtMost(9)
    val rows = (totalSlots + 2) / 3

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
                            title = stringResource(R.string.replay_mix),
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
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(YtmColors.SurfaceChip)
            .then(
                if (isHighlightedMix) {
                    Modifier.border(2.dp, YtmColors.White, shape)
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
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Bottom gradient scrim for crisp white label legibility
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xD9000000)),
                    ),
                ),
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
