package com.ytm.mobile.playback

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.ytm.mobile.data.AudioQualityPref
import com.ytm.mobile.data.DownloadedTrack
import com.ytm.mobile.ffi.FfiStreamInfo
import com.ytm.mobile.ffi.FfiStreamKind
import com.ytm.mobile.ffi.FfiTrack
import java.io.File

object TrackMediaMapper {
    const val EXTRA_USER_AGENT = "com.ytm.mobile.extra.USER_AGENT"
    const val EXTRA_STREAM_KIND = "com.ytm.mobile.extra.STREAM_KIND"

    @OptIn(UnstableApi::class)
    fun toMediaItem(
        track: FfiTrack,
        stream: FfiStreamInfo,
        quality: AudioQualityPref = AudioQualityPref.NORMAL,
    ): MediaItem {
        val extras = Bundle().apply {
            putString(EXTRA_USER_AGENT, stream.userAgent)
            putString(EXTRA_STREAM_KIND, stream.kind.name)
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artistLine)
            .setAlbumTitle(track.album)
            .setArtworkUri(track.thumbnailUrl?.let(Uri::parse))
            .setExtras(extras)
            .build()

        val mimeType = when (stream.kind) {
            FfiStreamKind.HLS -> MimeTypes.APPLICATION_M3U8
            FfiStreamKind.PROGRESSIVE -> stream.mimeType
        }

        val builder = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(stream.url)
            .setMimeType(mimeType)
            .setMediaMetadata(metadata)

        // Pin progressive streams to a stable cache key per (videoId, quality) so SimpleCache
        // hits reliably on replay/previous even when YouTube rotates signed URL parameters.
        if (stream.kind == FfiStreamKind.PROGRESSIVE) {
            builder.setCustomCacheKey("${track.id}_${quality.name}")
        }

        return builder.build()
    }

    fun toOfflineMediaItem(track: FfiTrack, downloaded: DownloadedTrack): MediaItem {
        val fileUri = Uri.fromFile(File(downloaded.filePath))
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title.ifBlank { downloaded.track.title })
            .setArtist(track.artistLine.ifBlank { downloaded.track.artistLine })
            .setAlbumTitle(track.album ?: downloaded.track.album)
            .setArtworkUri((track.thumbnailUrl ?: downloaded.track.thumbnailUrl)?.let(Uri::parse))
            .build()

        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(fileUri)
            .setMimeType(downloaded.mimeType.ifBlank { MimeTypes.AUDIO_MP4 })
            .setMediaMetadata(metadata)
            .build()
    }
}
