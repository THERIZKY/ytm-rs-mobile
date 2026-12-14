package com.ytm.mobile.ui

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ytm.mobile.R
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

/**
 * Full-bleed Album, Playlist, or Local Mix detail screen matching RefrensiDesign/MIX.jpg.
 * Supports saving remote Albums/Playlists to the persistent local Library and managing
 * tracks via the per-song `⋮` bottom sheet.
 */
@Composable
fun CollectionDetailScreen(
    title: String,
    subtitle: String,
    coverUrl: String?,
    tracks: List<FfiTrack>,
    description: String? = null,
    isLoading: Boolean = false,
    errorMessage: String? = null,
    isSaved: Boolean = false,
    downloadedIds: Set<String> = emptySet(),
    downloadProgressById: Map<String, Float> = emptyMap(),
    currentTrackId: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onRetry: (() -> Unit)? = null,
    onToggleSave: (() -> Unit)? = null,
    onDownloadAll: (() -> Unit)? = null,
    onDeletePlaylist: (() -> Unit)? = null,
    onPlayTracks: (List<FfiTrack>, Int) -> Unit,
    onTrackMoreClick: (FfiTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding),
        ) {
            item(key = "hero_header") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(370.dp),
                ) {
                    // Full-bleed hero artwork
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(YtmColors.SurfaceChip),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = YtmColors.TextMuted,
                            modifier = Modifier.size(72.dp),
                        )
                        if (!coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    // Top subtle scrim for icons + smooth bottom fade into AMOLED #030303
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color(0x88000000),
                                    0.28f to Color(0x18000000),
                                    0.62f to Color(0xB8030303),
                                    1f to YtmColors.Black,
                                ),
                            ),
                    )

                    // Top navigation bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .height(56.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                                tint = YtmColors.White,
                            )
                        }
                        if (onDownloadAll != null && tracks.isNotEmpty()) {
                        val allDownloaded = tracks.all { it.id in downloadedIds }
                        val anyDownloading = tracks.any { it.id in downloadProgressById }
                        Spacer(modifier = Modifier.width(12.dp))
                        Surface(
                            onClick = onDownloadAll,
                            shape = CircleShape,
                            color = if (allDownloaded) YtmColors.White else YtmColors.SurfaceChip,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                when {
                                    anyDownloading -> {
                                        CircularProgressIndicator(
                                            color = YtmColors.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }

                                    allDownloaded -> {
                                        Icon(
                                            imageVector = Icons.Rounded.DownloadDone,
                                            contentDescription = stringResource(R.string.downloaded),
                                            tint = YtmColors.Black,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }

                                    else -> {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = stringResource(R.string.download_all),
                                            tint = YtmColors.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))
                        if (onDeletePlaylist != null) {
                            IconButton(onClick = onDeletePlaylist) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.delete_playlist),
                                    tint = YtmColors.White,
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                if (tracks.isNotEmpty()) {
                                    onPlayTracks(tracks.shuffled(), 0)
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = stringResource(R.string.shuffle),
                                tint = YtmColors.White,
                            )
                        }
                        IconButton(onClick = {}) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = YtmColors.White,
                            )
                        }
                        IconButton(onClick = {}) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.more_options),
                                tint = YtmColors.White,
                            )
                        }
                    }

                    // Centered title & subtitle anchored at bottom of hero
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = title,
                            color = YtmColors.White,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = subtitle,
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Action bar matching MIX.jpg: Shuffle + Save-to-Library bookmark circular buttons on left + 56dp white Play All button on right
            item(key = "action_row") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = {
                            if (tracks.isNotEmpty()) {
                                onPlayTracks(tracks.shuffled(), 0)
                            }
                        },
                        shape = CircleShape,
                        color = YtmColors.SurfaceChip,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = stringResource(R.string.shuffle),
                                tint = YtmColors.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    if (onToggleSave != null) {
                        Spacer(modifier = Modifier.width(12.dp))
                        Surface(
                            onClick = onToggleSave,
                            shape = CircleShape,
                            color = if (isSaved) YtmColors.White else YtmColors.SurfaceChip,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isSaved) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = stringResource(
                                        if (isSaved) R.string.saved_in_library else R.string.save_to_library,
                                    ),
                                    tint = if (isSaved) YtmColors.Black else YtmColors.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    if (onDownloadAll != null && tracks.isNotEmpty()) {
                        val allDownloaded = tracks.all { it.id in downloadedIds }
                        val anyDownloading = tracks.any { it.id in downloadProgressById }
                        Spacer(modifier = Modifier.width(12.dp))
                        Surface(
                            onClick = onDownloadAll,
                            shape = CircleShape,
                            color = if (allDownloaded) YtmColors.White else YtmColors.SurfaceChip,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                when {
                                    anyDownloading -> {
                                        CircularProgressIndicator(
                                            color = YtmColors.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }

                                    allDownloaded -> {
                                        Icon(
                                            imageVector = Icons.Rounded.DownloadDone,
                                            contentDescription = stringResource(R.string.downloaded),
                                            tint = YtmColors.Black,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }

                                    else -> {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = stringResource(R.string.download_all),
                                            tint = YtmColors.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    // Play All prominent pure white circular button
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(YtmColors.White)
                            .clickable(enabled = tracks.isNotEmpty()) {
                                onPlayTracks(tracks, 0)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.play_all),
                            tint = YtmColors.Black,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }

                if (!description.isNullOrBlank()) {
                    Text(
                        text = description.trim(),
                        color = YtmColors.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            when {
                isLoading && tracks.isEmpty() -> {
                    item(key = "collection_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 56.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = YtmColors.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }

                errorMessage != null && tracks.isEmpty() -> {
                    item(key = "collection_error") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = errorMessage,
                                color = YtmColors.Error,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                            )
                            if (onRetry != null) {
                                Spacer(modifier = Modifier.height(14.dp))
                                Surface(
                                    onClick = onRetry,
                                    shape = RoundedCornerShape(50),
                                    color = YtmColors.White,
                                ) {
                                    Text(
                                        text = stringResource(R.string.retry),
                                        color = YtmColors.Black,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                tracks.isEmpty() -> {
                    item(key = "empty_collection") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 32.dp, vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = "No songs here yet",
                                color = YtmColors.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Play or save songs to fill this collection.",
                                color = YtmColors.TextSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                else -> {
                    itemsIndexed(
                        items = tracks,
                        key = { index, track -> "col_${index}_${track.id}" },
                    ) { index, track ->
                        YtmTrackRow(
                            track = track,
                            isPlayingTrack = track.id == currentTrackId,
                            isDownloaded = track.id in downloadedIds,
                            downloadProgress = downloadProgressById[track.id],
                            onClick = { onPlayTracks(tracks, index) },
                            onMoreClick = { onTrackMoreClick(track) },
                        )
                    }
                }
            }
        }
    }
}
