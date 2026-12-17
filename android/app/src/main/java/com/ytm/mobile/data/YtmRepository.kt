package com.ytm.mobile.data

import com.ytm.mobile.ffi.FfiArtistDetails
import com.ytm.mobile.ffi.FfiAudioQuality
import com.ytm.mobile.ffi.FfiCollectionDetails
import com.ytm.mobile.ffi.FfiException
import com.ytm.mobile.ffi.FfiLyrics
import com.ytm.mobile.ffi.FfiSearchResults
import com.ytm.mobile.ffi.FfiStreamInfo
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.ffi.getArtistDetails
import com.ytm.mobile.ffi.getLyrics
import com.ytm.mobile.ffi.getLyricsDetailed
import com.ytm.mobile.ffi.getPlaylistOrAlbum
import com.ytm.mobile.ffi.getRadio
import com.ytm.mobile.ffi.getRadioQueue
import com.ytm.mobile.ffi.getStreamUrlWithQuality
import com.ytm.mobile.ffi.notifyNetworkChanged
import com.ytm.mobile.ffi.searchAll
import com.ytm.mobile.ffi.searchTracks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Suspends all blocking Rust UniFFI calls on [Dispatchers.IO] so the main UI thread never blocks.
 */
object YtmRepository {
    suspend fun search(query: String): List<FfiTrack> = withContext(Dispatchers.IO) {
        searchTracks(query.trim())
    }

    suspend fun searchAllCategories(query: String): FfiSearchResults = withContext(Dispatchers.IO) {
        searchAll(query.trim())
    }

    suspend fun fetchArtistDetails(browseId: String): FfiArtistDetails = withContext(Dispatchers.IO) {
        getArtistDetails(browseId.trim())
    }

    suspend fun fetchCollection(browseId: String): FfiCollectionDetails = withContext(Dispatchers.IO) {
        getPlaylistOrAlbum(browseId.trim())
    }

    suspend fun resolveStream(
        videoId: String,
        preferHls: Boolean = false,
        quality: AudioQualityPref = AudioQualityPref.NORMAL,
    ): FfiStreamInfo = withContext(Dispatchers.IO) {
        getStreamUrlWithQuality(
            videoId = videoId,
            preferHls = preferHls,
            quality = quality.toFfiQuality(),
        )
    }

    suspend fun fetchLyrics(track: FfiTrack): FfiLyrics = withContext(Dispatchers.IO) {
        if (track.durationSecs != null || track.album != null) {
            getLyricsDetailed(
                videoId = track.id,
                title = track.title,
                artist = track.artistLine,
                album = track.album,
                durationSecs = track.durationSecs,
            )
        } else {
            getLyrics(
                videoId = track.id,
                title = track.title,
                artist = track.artistLine,
            )
        }
    }

    suspend fun fetchRadio(videoId: String, limit: Int = 20): List<FfiTrack> =
        withContext(Dispatchers.IO) {
            getRadio(videoId, limit.coerceAtLeast(1).toUInt())
        }

    suspend fun fetchRadioQueue(videoId: String): List<FfiTrack> =
        withContext(Dispatchers.IO) {
            getRadioQueue(videoId)
        }

    fun notifyNetworkChanged() {
        runCatching { com.ytm.mobile.ffi.notifyNetworkChanged() }
    }

    fun formatError(error: Throwable): String = when (error) {
        is FfiException.Network -> "Network error: ${error.msg}"
        is FfiException.Unplayable -> error.reason.ifBlank { "Track unplayable (${error.status})" }
        is FfiException.RateLimited -> error.msg.ifBlank { "YouTube Music rate-limited the request. Try again shortly." }
        is FfiException.Api -> error.msg.ifBlank { "YouTube Music API error (HTTP ${error.status})" }
        is FfiException.Init -> "Core initialization failed: ${error.msg}"
        is FfiException.Internal -> error.msg
        else -> error.localizedMessage ?: "Unexpected error"
    }

    private fun AudioQualityPref.toFfiQuality(): FfiAudioQuality = when (this) {
        AudioQualityPref.LOW -> FfiAudioQuality.LOW
        AudioQualityPref.NORMAL -> FfiAudioQuality.NORMAL
        AudioQualityPref.HIGH -> FfiAudioQuality.HIGH
    }
}
