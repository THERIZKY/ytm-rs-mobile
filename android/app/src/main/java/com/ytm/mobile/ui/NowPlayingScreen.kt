package com.ytm.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ytm.mobile.R
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.QueueState
import com.ytm.mobile.playback.SleepTimerState
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.YtmColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val PlayerSheetSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/**
 * Unified gesture-driven Full Now Playing screen + morphing Up Next / Lyrics HorizontalPager sheet
 * matching YouTube Music Mobile:
 * - Swipe DOWN on Full Now Playing -> collapses smoothly back into Mini-Player
 * - Swipe UP from bottom handle/tab area -> expands Up Next / Lyrics sheet
 * - Swipe DOWN on sheet header/handle or when inner list is scrolled to top -> collapses sheet
 * - HorizontalPager (0 = UP NEXT, 1 = LYRICS) synced with sliding indicator TabRow
 */
@Composable
fun NowPlayingScreen(
    track: FfiTrack,
    queue: QueueState,
    albumColors: AlbumColors,
    lyricsState: LyricsUiState,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    repeatOneEnabled: Boolean,
    isLiked: Boolean,
    isDownloaded: Boolean,
    downloadProgress: Float?,
    sleepTimerState: SleepTimerState,
    hasLyrics: Boolean,
    isDrawerExpandedState: Boolean,
    drawerTab: Int,
    playerExpandProgress: Animatable<Float, AnimationVector1D>,
    drawerExpandProgress: Animatable<Float, AnimationVector1D>,
    onPlayerSettled: (Boolean) -> Unit,
    onDrawerSettled: (Boolean) -> Unit,
    onDrawerTabChanged: (Int) -> Unit,
    onOpenDrawerTab: (Int) -> Unit,
    onKaraokeVisibleChanged: (Boolean) -> Unit,
    onSelectLyricsProvider: (Int) -> Unit,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: () -> Unit,
    onRemoveDownloadClick: () -> Unit,
    onOpenSleepTimer: () -> Unit,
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
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestDrawerExpanded by rememberUpdatedState(isDrawerExpandedState)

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
    val sheetBg by animateColorAsState(
        targetValue = albumColors.sheetSurface,
        animationSpec = tween(durationMillis = 450),
        label = "drawerSheetBg",
    )

    val pagerState = rememberPagerState(
        initialPage = drawerTab.coerceIn(0, 1),
        pageCount = { 2 },
    )

    LaunchedEffect(drawerTab) {
        val targetPage = drawerTab.coerceIn(0, 1)
        if (pagerState.currentPage != targetPage) {
            if (drawerExpandProgress.value > 0.25f) {
                pagerState.animateScrollToPage(targetPage)
            } else {
                pagerState.scrollToPage(targetPage)
            }
        }
    }

    LaunchedEffect(pagerState.settledPage) {
        onDrawerTabChanged(pagerState.settledPage)
    }

    val isKaraokeVisible by remember {
        derivedStateOf {
            playerExpandProgress.value > 0.5f &&
                drawerExpandProgress.value > 0.5f &&
                pagerState.currentPage == 1
        }
    }
    LaunchedEffect(isKaraokeVisible) {
        onKaraokeVisibleChanged(isKaraokeVisible)
    }
    DisposableEffect(Unit) {
        onDispose {
            onKaraokeVisibleChanged(false)
        }
    }

    val canDragCollapsePlayer by remember {
        derivedStateOf { drawerExpandProgress.value < 0.05f }
    }
    val showCompactTopBar by remember {
        derivedStateOf { drawerExpandProgress.value > 0.15f }
    }
    val showPagerBody by remember {
        derivedStateOf { drawerExpandProgress.value > 0.02f }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val screenHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()

        val collapsedHandleHeightPx = with(density) { 78.dp.toPx() } + navBarBottomPx
        val expandedDrawerTopPx = statusBarTopPx + with(density) { 64.dp.toPx() }
        val collapsedDrawerTopPx = (screenHeightPx - collapsedHandleHeightPx)
            .coerceAtLeast(expandedDrawerTopPx + 1f)
        val drawerTravelPx = (collapsedDrawerTopPx - expandedDrawerTopPx).coerceAtLeast(1f)
        val drawerExpandedHeightDp = with(density) {
            (screenHeightPx - expandedDrawerTopPx).coerceAtLeast(1f).toDp()
        }

        suspend fun settlePlayerSuspend(velocityY: Float) {
            val shouldStayExpanded = velocityY < -550f ||
                (velocityY <= 550f && playerExpandProgress.value >= 0.80f)
            val target = if (shouldStayExpanded) 1f else 0f
            val normVelocity = (-velocityY / screenHeightPx).coerceIn(-6f, 6f)
            onPlayerSettled(shouldStayExpanded)
            playerExpandProgress.animateTo(
                targetValue = target,
                initialVelocity = normVelocity,
                animationSpec = PlayerSheetSpring,
            )
        }

        suspend fun settleDrawerSuspend(velocityY: Float) {
            val wasExpanded = latestDrawerExpanded
            val progress = drawerExpandProgress.value
            val shouldExpand = if (wasExpanded) {
                velocityY < -500f || (velocityY <= 550f && progress >= 0.78f)
            } else {
                velocityY < -500f || (velocityY <= 350f && progress >= 0.18f)
            }
            val target = if (shouldExpand) 1f else 0f
            val normVelocity = (-velocityY / drawerTravelPx).coerceIn(-6f, 6f)
            onDrawerSettled(shouldExpand)
            drawerExpandProgress.animateTo(
                targetValue = target,
                initialVelocity = normVelocity,
                animationSpec = PlayerSheetSpring,
            )
        }

        val playerCollapseDragState = rememberDraggableState { delta ->
            val next = (playerExpandProgress.value - delta / screenHeightPx).coerceIn(0f, 1f)
            coroutineScope.launch { playerExpandProgress.snapTo(next) }
        }

        val drawerVerticalDragState = rememberDraggableState { delta ->
            val next = (drawerExpandProgress.value - delta / drawerTravelPx).coerceIn(0f, 1f)
            coroutineScope.launch { drawerExpandProgress.snapTo(next) }
        }

        val drawerNestedScrollConnection = remember(drawerTravelPx) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    val dy = available.y
                    val current = drawerExpandProgress.value
                    if (current < 0.999f && dy != 0f) {
                        val next = (current - dy / drawerTravelPx).coerceIn(0f, 1f)
                        val consumedY = (current - next) * drawerTravelPx
                        coroutineScope.launch { drawerExpandProgress.snapTo(next) }
                        return Offset(0f, consumedY)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    val dy = available.y
                    if (dy > 0f && drawerExpandProgress.value > 0.001f) {
                        val current = drawerExpandProgress.value
                        val next = (current - dy / drawerTravelPx).coerceIn(0f, 1f)
                        val consumedY = (current - next) * drawerTravelPx
                        coroutineScope.launch { drawerExpandProgress.snapTo(next) }
                        return Offset(0f, consumedY)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    val current = drawerExpandProgress.value
                    if (current in 0.001f..0.999f) {
                        settleDrawerSuspend(available.y)
                        return Velocity(0f, available.y)
                    }
                    return Velocity.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    val current = drawerExpandProgress.value
                    if (current in 0.001f..0.999f) {
                        settleDrawerSuspend(available.y)
                        return Velocity(0f, available.y)
                    }
                    return Velocity.Zero
                }
            }
        }

        val bgInteractionSource = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset {
                    val y = ((1f - playerExpandProgress.value) * screenHeightPx).roundToInt()
                    IntOffset(0, y)
                }
                .background(
                    Brush.verticalGradient(
                        0f to bgTop,
                        0.52f to bgMiddle,
                        1f to bgBottom,
                    ),
                )
                .clickable(
                    interactionSource = bgInteractionSource,
                    indication = null,
                    onClick = {},
                ),
        ) {
            // Layer 1: Full-screen Player artwork & transport controls (vertical drag collapses to Mini-Player)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = drawerExpandProgress.value.coerceIn(0f, 1f)
                        alpha = (1f - p * 1.35f).coerceIn(0f, 1f)
                        val s = 1f - p * 0.045f
                        scaleX = s
                        scaleY = s
                    }
                    .draggable(
                        state = playerCollapseDragState,
                        orientation = Orientation.Vertical,
                        enabled = canDragCollapsePlayer,
                        onDragStopped = { velocity ->
                            coroutineScope.launch { settlePlayerSuspend(velocity) }
                        },
                    ),
            ) {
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
                    isDownloaded = isDownloaded,
                    downloadProgress = downloadProgress,
                    sleepTimerState = sleepTimerState,
                    hasLyrics = hasLyrics,
                    onDismiss = onDismiss,
                    onOpenLyrics = { onOpenDrawerTab(1) },
                    onToggleLike = onToggleLike,
                    onDownloadClick = onDownloadClick,
                    onCancelDownloadClick = onCancelDownloadClick,
                    onRemoveDownloadClick = onRemoveDownloadClick,
                    onOpenSleepTimer = onOpenSleepTimer,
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

            // Layer 2: Compact Top Mini-Player Strip (fades in when drawer expands; tap or drag down collapses drawer)
            if (showCompactTopBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(64.dp)
                        .graphicsLayer {
                            val p = drawerExpandProgress.value.coerceIn(0f, 1f)
                            alpha = ((p - 0.45f) / 0.55f).coerceIn(0f, 1f)
                        }
                        .draggable(
                            state = drawerVerticalDragState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { velocity ->
                                coroutineScope.launch { settleDrawerSuspend(velocity) }
                            },
                        )
                        .clickable { onDrawerSettled(false) }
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
            }

            // Layer 3: Morphing Up Next / Lyrics Sheet with synced HorizontalPager
            val drawerSurfaceColor = lerp(
                Color(0x1EFFFFFF),
                sheetBg,
                (drawerExpandProgress.value * 1.55f).coerceIn(0f, 1f),
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(drawerExpandedHeightDp)
                    .offset {
                        val p = drawerExpandProgress.value.coerceIn(0f, 1f)
                        val y = collapsedDrawerTopPx + (expandedDrawerTopPx - collapsedDrawerTopPx) * p
                        IntOffset(0, y.roundToInt())
                    },
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                color = drawerSurfaceColor,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                ) {
                    // Draggable handle + synced UP NEXT | LYRICS tab header
                    DrawerHeaderTabBar(
                        pagerPosition = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                            .coerceIn(0f, 1f),
                        drawerProgress = drawerExpandProgress.value.coerceIn(0f, 1f),
                        onTabClick = { targetTab ->
                            if (drawerExpandProgress.value < 0.5f) {
                                onOpenDrawerTab(targetTab)
                            } else {
                                onDrawerTabChanged(targetTab)
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(targetTab)
                                }
                            }
                        },
                        onHandleClick = {
                            onDrawerSettled(drawerExpandProgress.value < 0.5f)
                        },
                        modifier = Modifier.draggable(
                            state = drawerVerticalDragState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { velocity ->
                                coroutineScope.launch { settleDrawerSuspend(velocity) }
                            },
                        ),
                    )

                    // HorizontalPager body (Page 0 = UP NEXT, Page 1 = 3-Layer Karaoke LYRICS)
                    if (showPagerBody) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .graphicsLayer {
                                    alpha = ((drawerExpandProgress.value - 0.05f) / 0.35f).coerceIn(0f, 1f)
                                }
                                .nestedScroll(drawerNestedScrollConnection),
                        ) {
                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier.fillMaxSize(),
                                beyondViewportPageCount = 1,
                            ) { page ->
                                when (page) {
                                    0 -> UpNextQueuePage(
                                        queue = queue,
                                        onShuffleQueue = onShuffleQueue,
                                        onSelectQueueIndex = onSelectQueueIndex,
                                    )

                                    else -> KaraokeLyricsContent(
                                        albumColors = albumColors,
                                        lyricsState = lyricsState,
                                        isVisible = isKaraokeVisible,
                                        isPlaying = isPlaying,
                                        isLoadingPlayback = isLoading,
                                        positionMs = positionMs,
                                        durationMs = durationMs,
                                        hasPrevious = queue.hasPrevious,
                                        hasNext = queue.hasNext,
                                        onSelectProvider = onSelectLyricsProvider,
                                        onSeekTo = onSeekTo,
                                        onTogglePlayPause = onTogglePlayPause,
                                        onSkipPrevious = onSkipPrevious,
                                        onSkipNext = onSkipNext,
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
private fun DrawerHeaderTabBar(
    pagerPosition: Float,
    drawerProgress: Float,
    onTabClick: (Int) -> Unit,
    onHandleClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val upNextActiveWeight = (1f - pagerPosition).coerceIn(0f, 1f)
    val lyricsActiveWeight = pagerPosition.coerceIn(0f, 1f)

    val upNextColor = if (drawerProgress > 0.15f) {
        lerp(Color(0x88FFFFFF), YtmColors.White, upNextActiveWeight)
    } else {
        Color(0xDDFFFFFF)
    }
    val lyricsColor = if (drawerProgress > 0.15f) {
        lerp(Color(0x88FFFFFF), YtmColors.White, lyricsActiveWeight)
    } else {
        Color(0xB8FFFFFF)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Drag handle pill
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onHandleClick,
                )
                .padding(bottom = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x66FFFFFF)),
            )
        }

        // UP NEXT | LYRICS synchronized tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onTabClick(0) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.up_next).uppercase(),
                    color = upNextColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onTabClick(1) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.lyrics).uppercase(),
                    color = lyricsColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )
            }
        }

        // Smooth sliding underline indicator tracking HorizontalPager offset directly
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(2.dp)
                .graphicsLayer { alpha = drawerProgress },
        ) {
            val halfWidth = maxWidth / 2f
            val indicatorWidth = halfWidth * 0.62f
            val centerMargin = (halfWidth - indicatorWidth) / 2f
            val offsetX = centerMargin + halfWidth * pagerPosition

            Box(
                modifier = Modifier
                    .offset(x = offsetX)
                    .width(indicatorWidth)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(YtmColors.White),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun UpNextQueuePage(
    queue: QueueState,
    onShuffleQueue: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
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
    isDownloaded: Boolean,
    downloadProgress: Float?,
    sleepTimerState: SleepTimerState,
    hasLyrics: Boolean,
    onDismiss: () -> Unit,
    onOpenLyrics: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: () -> Unit,
    onRemoveDownloadClick: () -> Unit,
    onOpenSleepTimer: () -> Unit,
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

        // Live Sleep Timer countdown banner when active
        if (sleepTimerState != SleepTimerState.Off) {
            val timerLabel = when (sleepTimerState) {
                is SleepTimerState.Countdown -> "Sleep timer • ${formatDurationMs(sleepTimerState.remainingMs)}"
                SleepTimerState.EndOfTrack -> "Sleep timer • End of track"
                SleepTimerState.Off -> ""
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    onClick = onOpenSleepTimer,
                    shape = RoundedCornerShape(50),
                    color = Color(0x36000000),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = YtmColors.White,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = timerLabel,
                            color = YtmColors.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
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

            // Download / Progress / Downloaded pill
            Surface(
                onClick = {
                    when {
                        downloadProgress != null -> onCancelDownloadClick()
                        isDownloaded -> onRemoveDownloadClick()
                        else -> onDownloadClick()
                    }
                },
                shape = RoundedCornerShape(50),
                color = if (isDownloaded) Color(0x33FFFFFF) else Color(0x1EFFFFFF),
                modifier = Modifier.height(38.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        downloadProgress != null -> {
                            CircularProgressIndicator(
                                progress = { downloadProgress.coerceIn(0.05f, 1f) },
                                color = YtmColors.White,
                                trackColor = Color(0x38FFFFFF),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = "${(downloadProgress * 100).toInt()}%",
                                color = YtmColors.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        isDownloaded -> {
                            Icon(
                                imageVector = Icons.Rounded.DownloadDone,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = stringResource(R.string.downloaded),
                                color = YtmColors.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = stringResource(R.string.download),
                                color = YtmColors.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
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

            // Sleep Timer pill
            val timerActive = sleepTimerState != SleepTimerState.Off
            val timerPillLabel = when (sleepTimerState) {
                is SleepTimerState.Countdown -> formatDurationMs(sleepTimerState.remainingMs)
                SleepTimerState.EndOfTrack -> stringResource(R.string.sleep_timer_end_of_track)
                SleepTimerState.Off -> stringResource(R.string.sleep_timer)
            }
            Surface(
                onClick = onOpenSleepTimer,
                shape = RoundedCornerShape(50),
                color = if (timerActive) Color(0x36FFFFFF) else Color(0x1EFFFFFF),
                modifier = Modifier.height(38.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = null,
                        tint = YtmColors.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = timerPillLabel,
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

        // Dedicated bottom space where the morphing collapsed UP NEXT | LYRICS handle docks cleanly
        Spacer(modifier = Modifier.height(92.dp))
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
