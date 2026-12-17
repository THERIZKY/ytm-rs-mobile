package com.ytm.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.SyncPlayUiState
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.YtmColors
import kotlinx.coroutines.flow.StateFlow

private val MiniPlayerBorder = BorderStroke(0.5.dp, Color(0x1EFFFFFF))
private val MiniPlayerShape = RoundedCornerShape(14.dp)

/**
 * Floating rounded mini-player tinted with dynamic album artwork color.
 * High-frequency [positionMsFlow] is collected ONLY inside [MiniPlayerProgressLine] so
 * scrolling screens and even the MiniPlayer metadata row never recompose during playback.
 */
@Composable
fun MiniPlayerBar(
    track: FfiTrack,
    albumColors: AlbumColors,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    syncPlayStateFlow: StateFlow<SyncPlayUiState>,
    onExpand: () -> Unit,
    onOpenSyncPlay: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor by animateColorAsState(
        targetValue = albumColors.miniPlayerSurface,
        animationSpec = tween(durationMillis = 450),
        label = "miniPlayerBg",
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        shape = MiniPlayerShape,
        color = containerColor,
        border = MiniPlayerBorder,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(start = 10.dp, end = 6.dp),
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
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = track.artistLine.ifBlank { tr("mobile-unknown-artist") },
                        color = Color(0xFFD0D0D0),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                MiniPlayerSyncSlot(
                    syncPlayStateFlow = syncPlayStateFlow,
                    onOpenSyncPlay = onOpenSyncPlay,
                )

                IconButton(
                    onClick = onTogglePlayPause,
                    enabled = !isLoading,
                ) {
                    if (isLoading) {
                        Box(
                            modifier = Modifier.size(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = YtmColors.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = tr(if (isPlaying) "ui-pause" else "ui-play"),
                            tint = YtmColors.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
            }

            MiniPlayerProgressLine(
                positionMsFlow = positionMsFlow,
                durationMs = durationMs,
                isLoading = isLoading,
            )
        }
    }
}

@Composable
private fun MiniPlayerProgressLine(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    isLoading: Boolean,
) {
    if (isLoading) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
            color = YtmColors.White,
            trackColor = Color(0x22FFFFFF),
        )
    } else {
        val positionMs by positionMsFlow.collectAsStateWithLifecycle()
        val progress = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    }
}

@Composable
private fun MiniPlayerSyncSlot(
    syncPlayStateFlow: StateFlow<SyncPlayUiState>,
    onOpenSyncPlay: () -> Unit,
) {
    val syncState by syncPlayStateFlow.collectAsStateWithLifecycle()
    if (syncState.isActive) {
        SyncPlayStatusPill(
            syncStateFlow = syncPlayStateFlow,
            onClick = onOpenSyncPlay,
            compact = true,
            modifier = Modifier.padding(end = 2.dp),
        )
    } else {
        IconButton(onClick = onOpenSyncPlay) {
            Icon(
                imageVector = Icons.Rounded.Cast,
                contentDescription = tr("nav-listen-together"),
                tint = Color(0xCCFFFFFF),
                modifier = Modifier.size(21.dp),
            )
        }
    }
}
