package com.ytm.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.ytm.mobile.data.AppStrings
import com.ytm.mobile.data.LocalAppStrings
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ui.theme.YtmColors

private val AvatarGradientBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFE05A3A), Color(0xFF9C27B0)),
)

/**
 * Current localized string catalog for non-composable lambdas (e.g. building list models).
 */
@Composable
@ReadOnlyComposable
fun appStrings(): AppStrings = LocalAppStrings.current

/**
 * Resolves a localized string from root `/locales` Fluent catalogs via [LocalAppStrings].
 */
@Composable
fun tr(key: String, vararg args: Pair<String, Any?>): String =
    LocalAppStrings.current.get(key, *args)

/**
 * Resolves a pluralized localized string (`{ $count -> [one] ... *[other] ... }`).
 */
@Composable
fun trPlural(key: String, count: Int, vararg extraArgs: Pair<String, Any?>): String =
    LocalAppStrings.current.plural(key, count, *extraArgs)

/**
 * Builds a remembered Coil [ImageRequest] downsampled to [targetSizePx] with hardware bitmaps
 * enabled so fast 120Hz scrolling never decodes oversized bitmaps in RAM.
 */
@Composable
fun rememberSizedImageRequest(
    imageUrl: String?,
    targetSizePx: Int,
    crossfadeMs: Int = 0,
): ImageRequest? {
    if (imageUrl.isNullOrBlank()) return null
    val context = LocalContext.current
    return remember(imageUrl, targetSizePx, crossfadeMs) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(targetSizePx)
            .precision(Precision.INEXACT)
            .allowHardware(true)
            .apply {
                if (crossfadeMs > 0) crossfade(crossfadeMs) else crossfade(false)
            }
            .build()
    }
}

@Composable
fun YtmMusicLogo(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(YtmColors.BrandRed),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .border(1.3.dp, YtmColors.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "Music",
            color = YtmColors.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp,
        )
    }
}

@Composable
fun YtmProfileAvatar(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(AvatarGradientBrush),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Y",
            color = YtmColors.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun YtmFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    translucent: Boolean = false,
) {
    val backgroundColor = when {
        selected -> YtmColors.White
        translucent -> Color(0x22FFFFFF)
        else -> YtmColors.SurfaceChip
    }
    val textColor = if (selected) YtmColors.Black else YtmColors.White
    val border = remember(selected) {
        if (selected) null else BorderStroke(0.75.dp, Color(0x1FFFFFFF))
    }

    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = RoundedCornerShape(8.dp),
        color = backgroundColor,
        border = border,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            Text(
                text = label,
                color = textColor,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun YtmArtworkBox(
    imageUrl: String?,
    contentDescription: String?,
    size: Dp,
    cornerRadius: Dp = 4.dp,
    isActive: Boolean = false,
    circular: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = remember(circular, cornerRadius) {
        if (circular) CircleShape else RoundedCornerShape(cornerRadius)
    }
    val targetPx = remember(size) {
        when {
            size <= 64.dp -> 192
            size <= 120.dp -> 320
            size <= 200.dp -> 420
            else -> 640
        }
    }
    val imageRequest = rememberSizedImageRequest(
        imageUrl = imageUrl,
        targetSizePx = targetPx,
        crossfadeMs = 0,
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(YtmColors.SurfaceChip),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = YtmColors.TextMuted,
            modifier = Modifier.size(size * 0.45f),
        )
        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88000000)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = YtmColors.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
fun YtmTrackRow(
    track: FfiTrack,
    isPlayingTrack: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isDownloaded: Boolean = false,
    downloadProgress: Float? = null,
    highlightBackground: Color = Color.Transparent,
    onMoreClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val unknownArtist = tr("mobile-unknown-artist")
    val subtitle = remember(track.artistLine, track.durationSecs, unknownArtist) {
        buildString {
            append(track.artistLine.ifBlank { unknownArtist })
            formatDurationSecs(track.durationSecs)?.let { duration ->
                append(" • ")
                append(duration)
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(highlightBackground)
            .clickable(onClick = onClick)
            .padding(
                start = 16.dp,
                end = if (onMoreClick != null && trailing == null) 4.dp else 16.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YtmArtworkBox(
            imageUrl = track.thumbnailUrl,
            contentDescription = track.title,
            size = 52.dp,
            cornerRadius = 4.dp,
            isActive = isPlayingTrack,
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = track.title,
                color = YtmColors.White,
                fontSize = 15.sp,
                fontWeight = if (isPlayingTrack) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (downloadProgress != null) {
                    CircularProgressIndicator(
                        progress = { downloadProgress.coerceIn(0.05f, 1f) },
                        color = YtmColors.White,
                        trackColor = Color(0x33FFFFFF),
                        strokeWidth = 1.6.dp,
                        modifier = Modifier
                            .padding(end = 5.dp)
                            .size(12.dp),
                    )
                } else if (isDownloaded) {
                    Icon(
                        imageVector = Icons.Rounded.DownloadDone,
                        contentDescription = tr("ui-downloaded"),
                        tint = YtmColors.TextSecondary,
                        modifier = Modifier
                            .padding(end = 5.dp)
                            .size(14.dp),
                    )
                }
                if (track.explicit) {
                    Box(
                        modifier = Modifier
                            .padding(end = 5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF3A3A3A))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "E",
                            color = Color(0xFFD0D0D0),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Text(
                    text = subtitle,
                    color = YtmColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (trailing != null) {
            trailing()
        } else if (onMoreClick != null) {
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = tr("ui-more-options"),
                    tint = YtmColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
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
}
