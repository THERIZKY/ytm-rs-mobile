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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ytm.mobile.ffi.FfiAlbumItem
import com.ytm.mobile.ffi.FfiArtistItem
import com.ytm.mobile.ffi.FfiPlaylistItem
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

/**
 * Pixel-accurate YouTube Music Mobile Artist / Group profile screen matching RefrensiDesign/GROUPS.jpg:
 * - Full-bleed hero banner fading smoothly into AMOLED #030303
 * - Bold left-aligned artist name + monthly audience subtitle
 * - Action bar (Shuffle/Subscribers pill, Radio button, 56dp white Play circle)
 * - Top Songs list + horizontal Albums & Singles, Playlists, and Similar Artists shelves
 */
@Composable
fun ArtistDetailScreen(
    page: DetailPage.Artist,
    currentTrackId: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayTracks: (List<FfiTrack>, Int) -> Unit,
    onTrackMoreClick: (FfiTrack) -> Unit,
    onStartRadio: (FfiTrack) -> Unit,
    onAlbumClick: (FfiAlbumItem) -> Unit,
    onPlaylistClick: (FfiPlaylistItem) -> Unit,
    onSimilarArtistClick: (FfiArtistItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val details = page.details
    val displayName = details?.name ?: page.previewName
    val displaySubtitle = details?.subtitle ?: page.previewSubtitle.orEmpty()
    val heroImageUrl = details?.bannerUrl ?: details?.thumbnailUrl ?: page.previewThumbnailUrl
    val topSongs = details?.topSongs.orEmpty()
    var expandDescription by remember(page.browseId) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Black),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding),
        ) {
            // Hero artist banner matching RefrensiDesign/GROUPS.jpg
            item(key = "artist_hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(345.dp),
                ) {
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
                        if (!heroImageUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = heroImageUrl,
                                contentDescription = displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    // Top icon readability scrim + smooth bottom fade into AMOLED #030303
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color(0x88000000),
                                    0.30f to Color(0x14000000),
                                    0.64f to Color(0xB8030303),
                                    1f to YtmColors.Black,
                                ),
                            ),
                    )

                    // Transparent overlay top bar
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
                        Spacer(modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                if (topSongs.isNotEmpty()) {
                                    onPlayTracks(topSongs.shuffled(), 0)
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

                    // Left-aligned bold artist name + monthly audience subtitle (matching GROUPS.jpg)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomStart)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = displayName,
                            color = YtmColors.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.5).sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (displaySubtitle.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = displaySubtitle,
                                color = Color(0xCCFFFFFF),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Action row matching GROUPS.jpg: Subscribers/Shuffle pill on left + Radio & 56dp white Play circle on right
            item(key = "artist_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val leftLabel = details?.subscribersText?.let { subs ->
                        "${stringResource(R.string.subscribers)} • $subs"
                    } ?: stringResource(R.string.shuffle)

                    Surface(
                        onClick = {
                            if (topSongs.isNotEmpty()) {
                                onPlayTracks(topSongs.shuffled(), 0)
                            }
                        },
                        shape = RoundedCornerShape(50),
                        color = YtmColors.SurfaceChip,
                        modifier = Modifier.height(42.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = null,
                                tint = YtmColors.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = leftLabel,
                                color = YtmColors.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    IconButton(
                        onClick = {
                            topSongs.firstOrNull()?.let(onStartRadio)
                        },
                        enabled = topSongs.isNotEmpty(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Radio,
                            contentDescription = stringResource(R.string.radio),
                            tint = if (topSongs.isNotEmpty()) YtmColors.White else YtmColors.TextMuted,
                            modifier = Modifier.size(25.dp),
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(YtmColors.White)
                            .clickable(enabled = topSongs.isNotEmpty()) {
                                onPlayTracks(topSongs, 0)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.play),
                            tint = YtmColors.Black,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
            }

            when {
                page.isLoading && details == null -> {
                    item(key = "artist_loading") {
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

                page.errorMessage != null && details == null -> {
                    item(key = "artist_error") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = page.errorMessage,
                                color = YtmColors.Error,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                            )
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

                details != null -> {
                    // 1. Top Songs section (matching GROUPS.jpg "Lagu teratas" + "Putar semua" + ">")
                    if (details.topSongs.isNotEmpty()) {
                        item(key = "top_songs_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.artist_top_songs),
                                    color = YtmColors.White,
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    onClick = { onPlayTracks(details.topSongs, 0) },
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
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = YtmColors.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }

                        itemsIndexed(
                            items = details.topSongs,
                            key = { index, track -> "artist_song_${index}_${track.id}" },
                        ) { index, track ->
                            YtmTrackRow(
                                track = track,
                                isPlayingTrack = track.id == currentTrackId,
                                onClick = { onPlayTracks(details.topSongs, index) },
                                onMoreClick = { onTrackMoreClick(track) },
                            )
                        }
                    }

                    // 2. Albums & Singles horizontal carousel
                    if (details.albums.isNotEmpty()) {
                        item(key = "artist_albums_header") {
                            SearchSectionHeader(title = stringResource(R.string.artist_albums))
                        }
                        item(key = "artist_albums_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(
                                    items = details.albums,
                                    key = { "artist_alb_${it.browseId}" },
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

                    // 3. Playlists horizontal carousel
                    if (details.playlists.isNotEmpty()) {
                        item(key = "artist_playlists_header") {
                            SearchSectionHeader(title = stringResource(R.string.artist_playlists))
                        }
                        item(key = "artist_playlists_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(
                                    items = details.playlists,
                                    key = { "artist_pl_${it.browseId}" },
                                ) { playlist ->
                                    MediaSquareCarouselCard(
                                        title = playlist.title,
                                        subtitle = playlist.subtitle,
                                        thumbnailUrl = playlist.thumbnailUrl,
                                        onClick = { onPlaylistClick(playlist) },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    // 4. Similar artists circular carousel
                    if (details.similarArtists.isNotEmpty()) {
                        item(key = "artist_similar_header") {
                            SearchSectionHeader(title = stringResource(R.string.artist_similar))
                        }
                        item(key = "artist_similar_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(
                                    items = details.similarArtists,
                                    key = { "artist_sim_${it.browseId}" },
                                ) { similar ->
                                    ArtistCarouselCard(
                                        artist = similar,
                                        onClick = { onSimilarArtistClick(similar) },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    // 5. About / artist description card
                    val description = details.description?.trim().orEmpty()
                    if (description.isNotEmpty()) {
                        item(key = "artist_about") {
                            SearchSectionHeader(title = stringResource(R.string.artist_about))
                            Surface(
                                onClick = { expandDescription = !expandDescription },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF151515),
                            ) {
                                Text(
                                    text = description,
                                    color = YtmColors.TextSecondary,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                    maxLines = if (expandDescription) Int.MAX_VALUE else 4,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
