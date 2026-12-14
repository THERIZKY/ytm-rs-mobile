package com.ytm.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ytm.mobile.R
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.QueueState
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.YtmColors

/**
 * Full-screen Now Playing screen matching RefrensiDesign/PLAYER.jpg and QUEUE(WaitingList.jpg,
 * featuring dynamic Palette ambient gradients, slim seekbar, white transport controls, and
 * integrated Up Next queue sheet.
 */
@Composable
fun NowPlayingScreen(
    track: FfiTrack,
    queue: QueueState,
    albumColors: AlbumColors,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    repeatOneEnabled: Boolean,
    isLiked: Boolean,
    hasLyrics: Boolean,
    showQueueOverlay: Boolean,
    onDismiss: () -> Unit,
    onOpenQueue: () -> Unit,
    onCloseQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onToggleLike: () -> Unit,
    onSaveToPlaylist: () -> Unit,
    onOpenTrackMenu: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onShuffleQueue: () -> Unit,
    onToggleRepeatOne: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
) {
    BackHandler {
        if (showQueueOverlay) {
            onCloseQueue()
        } else {
            onDismiss()
        }
    }

    val bgTop by animateColorAsState(
        targetValue = albumColors.backgroundTop,
        animationSpec = tween(durationMillis = 550),
        label = "npBgTop",
    )
    val bgMiddle by animateColorAsState(
        targetValue = albumColors.backgroundMiddle,
        animationSpec = tween(durationMillis = 550),
        label = "npBgMid",
    )
    val bgBottom by animateColorAsState(
        targetValue = albumColors.backgroundBottom,
        animationSpec = tween(durationMillis = 550),
        label = "npBgBot",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to bgTop,
                    0.52f to bgMiddle,
                    1f to bgBottom,
                ),
            ),
    ) {
        if (showQueueOverlay) {
            ExpandedQueueView(
                track = track,
                queue = queue,
                albumColors = albumColors,
                isPlaying = isPlaying,
                isLoading = isLoading,
                onBackToPlayer = onCloseQueue,
                onOpenLyrics = onOpenLyrics,
                onTogglePlayPause = onTogglePlayPause,
                onShuffleQueue = onShuffleQueue,
                onSelectQueueIndex = onSelectQueueIndex,
            )
        } else {
            PlayerMainContent(
                track = track,
                hasPrevious = queue.hasPrevious,
                hasNext = queue.hasNext,
                isPlaying = isPlaying,
                isLoading = isLoading,
                positionMs = positionMs,
                durationMs = durationMs,
                repeatOneEnabled = repeatOneEnabled,
                isLiked = isLiked,
                hasLyrics = hasLyrics,
                onDismiss = onDismiss,
                onOpenQueue = onOpenQueue,
                onOpenLyrics = onOpenLyrics,
                onToggleLike = onToggleLike,
                onSaveToPlaylist = onSaveToPlaylist,
                onOpenTrackMenu = onOpenTrackMenu,
                onTogglePlayPause = onTogglePlayPause,
                onSeekTo = onSeekTo,
                onSkipPrevious = onSkipPrevious,
                onSkipNext = onSkipNext,
                onShuffleQueue = onShuffleQueue,
                onToggleRepeatOne = onToggleRepeatOne,
            )
        }
    }
}

@Composable
private fun PlayerMainContent(
    track: FfiTrack,
    hasPrevious: Boolean,
    hasNext: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    repeatOneEnabled: Boolean,
    isLiked: Boolean,
    hasLyrics: Boolean,
    onDismiss: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onToggleLike: () -> Unit,
    onSaveToPlaylist: () -> Unit,
    onOpenTrackMenu: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onShuffleQueue: () -> Unit,
    onToggleRepeatOne: () -> Unit,
) {
    var songModeSelected by remember { mutableStateOf(true) }
    val artworkScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.94f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "artworkScale",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top bar matching PLAYER.jpg: down chevron | Song/Video pill | Cast, Sparkle, More
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.close),
                    tint = YtmColors.White,
                    modifier = Modifier.size(30.dp),
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Song | Video pill toggle
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0x36000000),
            ) {
                Row(
                    modifier = Modifier.padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (songModeSelected) Color(0x3DFFFFFF) else Color.Transparent)
                            .clickable { songModeSelected = true }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = stringResource(R.string.tab_song),
                                tint = if (songModeSelected) YtmColors.White else Color(0xAAFFFFFF),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.tab_song),
                                color = if (songModeSelected) YtmColors.White else Color(0xAAFFFFFF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (!songModeSelected) Color(0x3DFFFFFF) else Color.Transparent)
                            .clickable { songModeSelected = false }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircleOutline,
                            contentDescription = stringResource(R.string.tab_video),
                            tint = if (!songModeSelected) YtmColors.White else Color(0xAAFFFFFF),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            IconButton(onClick = {}) {
                Icon(
                    imageVector = Icons.Rounded.Cast,
                    contentDescription = stringResource(R.string.cast),
                    tint = YtmColors.White,
                    modifier = Modifier.size(21.dp),
                )
            }
            IconButton(onClick = onOpenLyrics) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = stringResource(R.string.lyrics),
                    tint = YtmColors.White,
                    modifier = Modifier.size(21.dp),
                )
            }
            IconButton(onClick = onOpenTrackMenu) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.more_options),
                    tint = YtmColors.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // Large centered square album artwork
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .scale(artworkScale)
                    .shadow(20.dp, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1F1F1F)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = YtmColors.TextMuted,
                    modifier = Modifier.size(72.dp),
                )
                if (!track.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = track.thumbnailUrl,
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // Title + artist (left-aligned, bold, marquee)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = track.title,
                    color = YtmColors.White,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .basicMarquee(iterations = Int.MAX_VALUE),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = Color(0xCCFFFFFF),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = track.artistLine.ifBlank { "Unknown artist" },
                color = Color(0xB8FFFFFF),
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Action pills row matching PLAYER.jpg: [Like | Dislike], [Lyrics], [Save]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Combined Like | Dislike pill
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0x1EFFFFFF),
                modifier = Modifier.height(38.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .clickable(onClick = onToggleLike)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isLiked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
                            contentDescription = stringResource(R.string.like),
                            tint = YtmColors.White,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(Color(0x2BFFFFFF)),
                    )
                    Row(
                        modifier = Modifier
                            .clickable {}
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ThumbDown,
                            contentDescription = stringResource(R.string.dislike),
                            tint = YtmColors.White,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }

            // Karaoke Lyrics pill
            Surface(
                onClick = onOpenLyrics,
                shape = RoundedCornerShape(50),
                color = if (hasLyrics) Color(0x2EFFFFFF) else Color(0x1EFFFFFF),
                modifier = Modifier.height(38.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = YtmColors.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = stringResource(R.string.lyrics),
                        color = YtmColors.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Save to playlist pill
            Surface(
                onClick = onSaveToPlaylist,
                shape = RoundedCornerShape(50),
                color = Color(0x1EFFFFFF),
                modifier = Modifier.height(38.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LibraryAdd,
                        contentDescription = null,
                        tint = YtmColors.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = stringResource(R.string.save),
                        color = YtmColors.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Slim pure white seekbar matching PLAYER.jpg
        YtmSeekBar(
            positionMs = positionMs,
            durationMs = durationMs,
            onSeekTo = onSeekTo,
            modifier = Modifier.padding(horizontal = 24.dp),
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 5-button transport row: Shuffle, Prev, 72dp White Play/Pause circle, Next, Repeat
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onShuffleQueue) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = stringResource(R.string.shuffle),
                    tint = Color(0xCCFFFFFF),
                    modifier = Modifier.size(23.dp),
                )
            }

            IconButton(
                onClick = onSkipPrevious,
                enabled = hasPrevious || positionMs > 3_000L,
                modifier = Modifier.size(52.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = stringResource(R.string.previous_track),
                    tint = if (hasPrevious || positionMs > 3_000L) YtmColors.White else Color(0x55FFFFFF),
                    modifier = Modifier.size(36.dp),
                )
            }

            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(YtmColors.White)
                    .clickable(enabled = !isLoading, onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = YtmColors.Black,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(28.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                        tint = YtmColors.Black,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }

            IconButton(
                onClick = onSkipNext,
                enabled = hasNext,
                modifier = Modifier.size(52.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = stringResource(R.string.next_track),
                    tint = if (hasNext) YtmColors.White else Color(0x55FFFFFF),
                    modifier = Modifier.size(36.dp),
                )
            }

            IconButton(onClick = onToggleRepeatOne) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = if (repeatOneEnabled) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = stringResource(R.string.repeat),
                        tint = if (repeatOneEnabled) YtmColors.White else Color(0x99FFFFFF),
                        modifier = Modifier.size(23.dp),
                    )
                    if (repeatOneEnabled) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(YtmColors.White),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Bottom Queue / Lyrics handle bar matching PLAYER.jpg & SCROLLPLAYER.jpg
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = Color(0x18FFFFFF),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenQueue)
                    .padding(top = 10.dp, bottom = 14.dp, start = 24.dp, end = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0x55FFFFFF)),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Text(
                        text = stringResource(R.string.up_next).uppercase(),
                        color = YtmColors.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenQueue)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.lyrics).uppercase(),
                        color = Color(0xAAFFFFFF),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenLyrics)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Expanded Up Next Queue view matching RefrensiDesign/QUEUE(WaitingList.jpg.
 */
@Composable
private fun ExpandedQueueView(
    track: FfiTrack,
    queue: QueueState,
    albumColors: AlbumColors,
    isPlaying: Boolean,
    isLoading: Boolean,
    onBackToPlayer: () -> Unit,
    onOpenLyrics: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onShuffleQueue: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
) {
    val sheetBg by animateColorAsState(
        targetValue = albumColors.sheetSurface,
        animationSpec = tween(durationMillis = 450),
        label = "queueSheetBg",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Compact top mini-player strip matching QUEUE(WaitingList.jpg
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clickable(onClick = onBackToPlayer)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            YtmArtworkBox(
                imageUrl = track.thumbnailUrl,
                contentDescription = track.title,
                size = 44.dp,
                cornerRadius = 6.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = YtmColors.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistLine.ifBlank { "Unknown artist" },
                    color = Color(0xB8FFFFFF),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onTogglePlayPause, enabled = !isLoading) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = YtmColors.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                        tint = YtmColors.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }

        // Rounded Up Next sheet surface
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            color = sheetBg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
            ) {
                // Drag handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onBackToPlayer)
                        .padding(top = 12.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0x55FFFFFF)),
                    )
                }

                // Header tabs: UP NEXT | LYRICS
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.up_next).uppercase(),
                            color = YtmColors.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.6f)
                                .height(2.dp)
                                .background(YtmColors.White),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onOpenLyrics),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.lyrics).uppercase(),
                            color = Color(0x99FFFFFF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                // Queue controls row
                val songCountLabel = if (queue.tracks.size == 1) "1 song" else "${queue.tracks.size} songs"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = queue.sourceLabel,
                            color = Color(0x99FFFFFF),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = songCountLabel,
                            color = YtmColors.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Surface(
                        onClick = onShuffleQueue,
                        shape = RoundedCornerShape(50),
                        color = Color(0x1EFFFFFF),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.shuffle),
                                color = YtmColors.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    itemsIndexed(
                        items = queue.tracks,
                        key = { index, item -> "q_${index}_${item.id}" },
                    ) { index, item ->
                        val isCurrent = index == queue.currentIndex
                        YtmTrackRow(
                            track = item,
                            isPlayingTrack = isCurrent,
                            highlightBackground = if (isCurrent) Color(0x1AFFFFFF) else Color.Transparent,
                            onClick = { onSelectQueueIndex(index) },
                            trailing = {
                                Icon(
                                    imageVector = Icons.Rounded.DragHandle,
                                    contentDescription = null,
                                    tint = Color(0x88FFFFFF),
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(22.dp),
                                )
                            },
                        )
                    }

                    if (queue.isLoadingRadio) {
                        item(key = "loading_radio_footer") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    color = Color(0xAAFFFFFF),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.loading_radio_mix),
                                    color = Color(0x99FFFFFF),
                                    fontSize = 13.sp,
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
 * Slim crisp YouTube Music seekbar (3dp pure white active track, translucent inactive track,
 * crisp circular white thumb that expands subtly on drag).
 */
@Composable
fun YtmSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val safeDuration = durationMs.coerceAtLeast(1L)
    val fraction = if (isDragging) {
        dragFraction
    } else {
        (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    }
    val displayedPositionMs = if (isDragging) {
        (dragFraction * safeDuration).toLong()
    } else {
        positionMs
    }

    val thumbRadiusDp by animateFloatAsState(
        targetValue = if (isDragging) 8.5f else 6f,
        animationSpec = tween(durationMillis = 120),
        label = "seekThumbRadius",
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectTapGestures { offset ->
                        val next = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeekTo((next * safeDuration).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            isDragging = false
                            onSeekTo((dragFraction * safeDuration).toLong())
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp),
            ) {
                val centerY = size.height / 2f
                val trackStroke = 3.dp.toPx()
                val thumbPx = thumbRadiusDp.dp.toPx()
                val activeX = (size.width * fraction).coerceIn(0f, size.width)

                // Inactive track
                drawLine(
                    color = Color(0x38FFFFFF),
                    start = Offset(0f, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = trackStroke,
                    cap = StrokeCap.Round,
                )
                // Active white track
                if (activeX > 0f) {
                    drawLine(
                        color = YtmColors.White,
                        start = Offset(0f, centerY),
                        end = Offset(activeX, centerY),
                        strokeWidth = trackStroke,
                        cap = StrokeCap.Round,
                    )
                }
                // Crisp white thumb
                drawCircle(
                    color = YtmColors.White,
                    radius = thumbPx,
                    center = Offset(activeX.coerceIn(thumbPx, (size.width - thumbPx).coerceAtLeast(thumbPx)), centerY),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDurationMs(displayedPositionMs),
                color = Color(0xB3FFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = formatDurationMs(durationMs),
                color = Color(0xB3FFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
