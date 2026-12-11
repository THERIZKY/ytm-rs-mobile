package com.ytm.mobile.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import com.ytm.mobile.ffi.FfiStreamInfo
import com.ytm.mobile.ffi.FfiStreamKind
import com.ytm.mobile.ffi.FfiTrack

object TrackMediaMapper {
    const val EXTRA_USER_AGENT = "com.ytm.mobile.extra.USER_AGENT"
    const val EXTRA_STREAM_KIND = "com.ytm.mobile.extra.STREAM_KIND"

    fun toMediaItem(track: FfiTrack, stream: FfiStreamInfo): MediaItem {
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

        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(stream.url)
            .setMimeType(mimeType)
            .setMediaMetadata(metadata)
            .build()
    }
}
