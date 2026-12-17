package com.ytm.mobile.data

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.ytmDataStore: DataStore<Preferences> by preferencesDataStore(name = "ytm_mobile_prefs")

@Immutable
data class PlayHistoryEntry(
    val track: FfiTrack,
    val playCount: Int,
    val lastPlayedAtMs: Long,
)

@Immutable
data class LocalPlaylist(
    val id: String,
    val name: String,
    val tracks: List<FfiTrack>,
    val createdAtMs: Long,
)

@Immutable
data class SavedCollection(
    val browseId: String,
    val isAlbum: Boolean,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val savedAtMs: Long,
)

enum class AudioQualityPref {
    LOW,
    NORMAL,
    HIGH,
}

@Immutable
data class AppSettings(
    val audioQuality: AudioQualityPref = AudioQualityPref.NORMAL,
    val volumeNormalizationEnabled: Boolean = false,
    val streamCacheLimitMb: Int = 512,
    val bluetoothAutoResumeEnabled: Boolean = false,
    val equalizerEnabled: Boolean = false,
    val equalizerBandLevelsMb: List<Int> = emptyList(),
    val bassBoostStrength: Int = 0,
    /** `"system"` follows the device locale, or an explicit `/locales` folder code such as `"en-US"`, `"id-ID"`, `"ja-JP"`. */
    val appLanguage: String = LocalStorage.SYSTEM_LANGUAGE_CODE,
    /** Temporary display name shown to peers in Listen Together rooms (local-only, editable/clearable). */
    val syncDisplayName: String = "",
    /** Custom Sync Play relay server URL (`ws://` or `wss://`). Blank uses the default ytm-rs relay. */
    val customSyncServerUrl: String = "",
)

@Immutable
data class DownloadedTrack(
    val track: FfiTrack,
    val filePath: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val downloadedAtMs: Long,
)

/**
 * Persistent local storage backed by Jetpack DataStore Preferences.
 * Stores search history, rich play history (`playCount`, `lastPlayedAtMs`), Liked Songs,
 * user-created custom playlists, and saved YouTube Music albums/playlists.
 */
class LocalStorage(context: Context) {
    private val dataStore = context.applicationContext.ytmDataStore

    val searchHistory: Flow<List<String>> = dataStore.data.map { prefs ->
        decodeStringList(prefs[KEY_SEARCH_HISTORY])
    }

    val playHistory: Flow<List<PlayHistoryEntry>> = dataStore.data.map { prefs ->
        decodeEffectivePlayHistory(prefs)
    }

    val recentTracks: Flow<List<FfiTrack>> = playHistory.map { entries ->
        entries.take(MAX_RECENT_TRACKS).map { it.track }
    }

    val likedTracks: Flow<List<FfiTrack>> = dataStore.data.map { prefs ->
        decodeTrackList(prefs[KEY_LIKED_TRACKS])
    }

    val customPlaylists: Flow<List<LocalPlaylist>> = dataStore.data.map { prefs ->
        decodePlaylists(prefs[KEY_CUSTOM_PLAYLISTS])
    }

    val savedCollections: Flow<List<SavedCollection>> = dataStore.data.map { prefs ->
        decodeSavedCollections(prefs[KEY_SAVED_COLLECTIONS])
    }

    val downloadedTracks: Flow<List<DownloadedTrack>> = dataStore.data.map { prefs ->
        decodeDownloadedTracks(prefs[KEY_DOWNLOADED_TRACKS])
    }

    val appSettings: Flow<AppSettings> = dataStore.data.map { prefs ->
        val quality = runCatching {
            AudioQualityPref.valueOf(prefs[KEY_AUDIO_QUALITY] ?: AudioQualityPref.NORMAL.name)
        }.getOrDefault(AudioQualityPref.NORMAL)
        AppSettings(
            audioQuality = quality,
            volumeNormalizationEnabled = prefs[KEY_VOLUME_NORMALIZATION] ?: false,
            streamCacheLimitMb = (prefs[KEY_STREAM_CACHE_LIMIT_MB] ?: 512).coerceIn(256, 2048),
            bluetoothAutoResumeEnabled = prefs[KEY_BLUETOOTH_AUTO_RESUME] ?: false,
            equalizerEnabled = prefs[KEY_EQ_ENABLED] ?: false,
            equalizerBandLevelsMb = decodeIntList(prefs[KEY_EQ_BAND_LEVELS]),
            bassBoostStrength = (prefs[KEY_BASS_BOOST_STRENGTH] ?: 0).coerceIn(0, 1000),
            appLanguage = prefs[KEY_APP_LANGUAGE]?.takeIf { it.isNotBlank() } ?: SYSTEM_LANGUAGE_CODE,
            syncDisplayName = prefs[KEY_SYNC_DISPLAY_NAME].orEmpty(),
            customSyncServerUrl = prefs[KEY_SYNC_SERVER_URL].orEmpty(),
        )
    }

    suspend fun addSearchQuery(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isEmpty()) return
        dataStore.edit { prefs ->
            val existing = decodeStringList(prefs[KEY_SEARCH_HISTORY])
            val updated = buildList {
                add(query)
                existing.forEach { item ->
                    if (!item.equals(query, ignoreCase = true)) {
                        add(item)
                    }
                }
            }.take(MAX_SEARCH_HISTORY)
            prefs[KEY_SEARCH_HISTORY] = encodeStringList(updated)
        }
    }

    suspend fun removeSearchQuery(query: String) {
        dataStore.edit { prefs ->
            val updated = decodeStringList(prefs[KEY_SEARCH_HISTORY])
                .filterNot { it.equals(query, ignoreCase = true) }
            prefs[KEY_SEARCH_HISTORY] = encodeStringList(updated)
        }
    }

    suspend fun clearSearchHistory() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SEARCH_HISTORY)
        }
    }

    /**
     * Records a played track into persistent local play history.
     * - When called immediately on track selection (`incrementPlayCount = false`), inserts new
     *   tracks with `playCount = 1` or updates `lastPlayedAtMs` for existing tracks.
     * - When called after >10 seconds of active playback (`incrementPlayCount = true`),
     *   increments `playCount` for frequency-based Home personalization.
     */
    suspend fun recordPlayedTrack(track: FfiTrack, incrementPlayCount: Boolean = false) {
        val now = System.currentTimeMillis()
        dataStore.edit { prefs ->
            val existing = decodeEffectivePlayHistory(prefs)
            val previous = existing.firstOrNull { it.track.id == track.id }
            val nextCount = when {
                previous == null -> 1
                incrementPlayCount -> previous.playCount + 1
                else -> previous.playCount.coerceAtLeast(1)
            }
            val updatedEntry = PlayHistoryEntry(
                track = track,
                playCount = nextCount,
                lastPlayedAtMs = now,
            )
            val updated = buildList {
                add(updatedEntry)
                existing.forEach { item ->
                    if (item.track.id != track.id) {
                        add(item)
                    }
                }
            }.sortedByDescending { it.lastPlayedAtMs }.take(MAX_PLAY_HISTORY)

            prefs[KEY_PLAY_HISTORY] = encodePlayHistory(updated)
            prefs[KEY_RECENT_TRACKS] = encodeTrackList(updated.take(MAX_RECENT_TRACKS).map { it.track })
        }
    }

    suspend fun toggleLikedTrack(track: FfiTrack): Boolean {
        var nowLiked = false
        dataStore.edit { prefs ->
            val existing = decodeTrackList(prefs[KEY_LIKED_TRACKS])
            val alreadyLiked = existing.any { it.id == track.id }
            val updated = if (alreadyLiked) {
                nowLiked = false
                existing.filterNot { it.id == track.id }
            } else {
                nowLiked = true
                listOf(track) + existing
            }
            prefs[KEY_LIKED_TRACKS] = encodeTrackList(updated)
        }
        return nowLiked
    }

    suspend fun createPlaylist(rawName: String, initialTrack: FfiTrack? = null): LocalPlaylist {
        val cleanName = rawName.trim().ifEmpty { "My Playlist" }
        val playlist = LocalPlaylist(
            id = "local_pl_${UUID.randomUUID()}",
            name = cleanName,
            tracks = listOfNotNull(initialTrack),
            createdAtMs = System.currentTimeMillis(),
        )
        dataStore.edit { prefs ->
            val existing = decodePlaylists(prefs[KEY_CUSTOM_PLAYLISTS])
            prefs[KEY_CUSTOM_PLAYLISTS] = encodePlaylists(listOf(playlist) + existing)
        }
        return playlist
    }

    suspend fun deletePlaylist(playlistId: String) {
        dataStore.edit { prefs ->
            val updated = decodePlaylists(prefs[KEY_CUSTOM_PLAYLISTS])
                .filterNot { it.id == playlistId }
            prefs[KEY_CUSTOM_PLAYLISTS] = encodePlaylists(updated)
        }
    }

    suspend fun addTrackToPlaylist(playlistId: String, track: FfiTrack): Boolean {
        var added = false
        dataStore.edit { prefs ->
            val existing = decodePlaylists(prefs[KEY_CUSTOM_PLAYLISTS])
            val updated = existing.map { playlist ->
                if (playlist.id != playlistId) {
                    playlist
                } else if (playlist.tracks.any { it.id == track.id }) {
                    playlist
                } else {
                    added = true
                    playlist.copy(tracks = playlist.tracks + track)
                }
            }
            prefs[KEY_CUSTOM_PLAYLISTS] = encodePlaylists(updated)
        }
        return added
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        dataStore.edit { prefs ->
            val updated = decodePlaylists(prefs[KEY_CUSTOM_PLAYLISTS]).map { playlist ->
                if (playlist.id != playlistId) {
                    playlist
                } else {
                    playlist.copy(tracks = playlist.tracks.filterNot { it.id == trackId })
                }
            }
            prefs[KEY_CUSTOM_PLAYLISTS] = encodePlaylists(updated)
        }
    }

    suspend fun toggleSavedCollection(collection: SavedCollection): Boolean {
        var nowSaved = false
        dataStore.edit { prefs ->
            val existing = decodeSavedCollections(prefs[KEY_SAVED_COLLECTIONS])
            val alreadySaved = existing.any { it.browseId == collection.browseId }
            val updated = if (alreadySaved) {
                nowSaved = false
                existing.filterNot { it.browseId == collection.browseId }
            } else {
                nowSaved = true
                listOf(collection) + existing
            }
            prefs[KEY_SAVED_COLLECTIONS] = encodeSavedCollections(updated)
        }
        return nowSaved
    }

    suspend fun saveDownloadedTrack(entry: DownloadedTrack) {
        dataStore.edit { prefs ->
            val existing = decodeDownloadedTracks(prefs[KEY_DOWNLOADED_TRACKS])
            val updated = buildList {
                add(entry)
                existing.forEach { item ->
                    if (item.track.id != entry.track.id) add(item)
                }
            }
            prefs[KEY_DOWNLOADED_TRACKS] = encodeDownloadedTracks(updated)
        }
    }

    suspend fun removeDownloadedTrack(videoId: String) {
        dataStore.edit { prefs ->
            val updated = decodeDownloadedTracks(prefs[KEY_DOWNLOADED_TRACKS])
                .filterNot { it.track.id == videoId }
            prefs[KEY_DOWNLOADED_TRACKS] = encodeDownloadedTracks(updated)
        }
    }

    suspend fun clearDownloadedTracks() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_DOWNLOADED_TRACKS)
        }
    }

    suspend fun setAudioQuality(quality: AudioQualityPref) {
        dataStore.edit { prefs ->
            prefs[KEY_AUDIO_QUALITY] = quality.name
        }
    }

    suspend fun setVolumeNormalizationEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_VOLUME_NORMALIZATION] = enabled
        }
    }

    suspend fun setStreamCacheLimitMb(limitMb: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_STREAM_CACHE_LIMIT_MB] = limitMb.coerceIn(256, 2048)
        }
    }

    suspend fun setBluetoothAutoResumeEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_BLUETOOTH_AUTO_RESUME] = enabled
        }
    }

    suspend fun setEqualizerConfig(
        enabled: Boolean,
        bandLevelsMb: List<Int>,
        bassBoostStrength: Int,
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_EQ_ENABLED] = enabled
            prefs[KEY_EQ_BAND_LEVELS] = encodeIntList(bandLevelsMb)
            prefs[KEY_BASS_BOOST_STRENGTH] = bassBoostStrength.coerceIn(0, 1000)
        }
    }

    suspend fun setAppLanguage(languageCode: String) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_LANGUAGE] = languageCode.trim().ifEmpty { SYSTEM_LANGUAGE_CODE }
        }
    }

    suspend fun setSyncDisplayName(rawName: String) {
        val cleaned = rawName.filterNot { it.isISOControl() }.trim().take(32)
        dataStore.edit { prefs ->
            prefs[KEY_SYNC_DISPLAY_NAME] = cleaned
        }
    }

    suspend fun setCustomSyncServerUrl(rawUrl: String) {
        val cleaned = rawUrl.trim()
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(KEY_SYNC_SERVER_URL)
            } else {
                prefs[KEY_SYNC_SERVER_URL] = cleaned
            }
        }
    }

    companion object {
        const val SYSTEM_LANGUAGE_CODE = "system"

        private val KEY_SEARCH_HISTORY = stringPreferencesKey("search_history")
        private val KEY_PLAY_HISTORY = stringPreferencesKey("play_history_entries")
        private val KEY_RECENT_TRACKS = stringPreferencesKey("recent_tracks")
        private val KEY_LIKED_TRACKS = stringPreferencesKey("liked_tracks")
        private val KEY_CUSTOM_PLAYLISTS = stringPreferencesKey("custom_playlists")
        private val KEY_SAVED_COLLECTIONS = stringPreferencesKey("saved_collections")
        private val KEY_DOWNLOADED_TRACKS = stringPreferencesKey("downloaded_tracks")
        private val KEY_AUDIO_QUALITY = stringPreferencesKey("settings_audio_quality")
        private val KEY_VOLUME_NORMALIZATION = booleanPreferencesKey("settings_volume_normalization")
        private val KEY_STREAM_CACHE_LIMIT_MB = intPreferencesKey("settings_stream_cache_limit_mb")
        private val KEY_BLUETOOTH_AUTO_RESUME = booleanPreferencesKey("settings_bluetooth_auto_resume")
        private val KEY_EQ_ENABLED = booleanPreferencesKey("settings_eq_enabled")
        private val KEY_EQ_BAND_LEVELS = stringPreferencesKey("settings_eq_band_levels")
        private val KEY_BASS_BOOST_STRENGTH = intPreferencesKey("settings_bass_boost_strength")
        private val KEY_APP_LANGUAGE = stringPreferencesKey("settings_app_language")
        private val KEY_SYNC_DISPLAY_NAME = stringPreferencesKey("settings_sync_display_name")
        private val KEY_SYNC_SERVER_URL = stringPreferencesKey("settings_sync_server_url")

        private const val MAX_SEARCH_HISTORY = 20
        private const val MAX_RECENT_TRACKS = 24
        private const val MAX_PLAY_HISTORY = 80

        private fun encodeStringList(items: List<String>): String {
            val array = JSONArray()
            items.forEach { array.put(it) }
            return array.toString()
        }

        private fun decodeStringList(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                List(array.length()) { index -> array.optString(index) }
                    .filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
        }

        private fun trackToJson(track: FfiTrack): JSONObject = JSONObject().apply {
            put("id", track.id)
            put("title", track.title)
            put("artists", JSONArray(track.artists))
            put("artistLine", track.artistLine)
            if (track.artistBrowseId != null) put("artistBrowseId", track.artistBrowseId)
            if (track.album != null) put("album", track.album)
            if (track.durationSecs != null) put("durationSecs", track.durationSecs!!.toLong())
            if (track.thumbnailUrl != null) put("thumbnailUrl", track.thumbnailUrl)
            put("explicit", track.explicit)
        }

        private fun trackFromJson(obj: JSONObject?): FfiTrack? {
            if (obj == null) return null
            val id = obj.optString("id")
            val title = obj.optString("title")
            if (id.isBlank() || title.isBlank()) return null

            val artistsJson = obj.optJSONArray("artists")
            val artists = if (artistsJson != null) {
                List(artistsJson.length()) { idx -> artistsJson.optString(idx) }
                    .filter { it.isNotBlank() }
            } else {
                emptyList()
            }

            val durationSecs = if (obj.has("durationSecs") && !obj.isNull("durationSecs")) {
                obj.optLong("durationSecs").takeIf { it >= 0L }?.toUInt()
            } else {
                null
            }

            return FfiTrack(
                id = id,
                title = title,
                artists = artists,
                artistLine = obj.optString("artistLine"),
                artistBrowseId = obj.optString("artistBrowseId").takeIf { it.isNotBlank() },
                album = obj.optString("album").takeIf { it.isNotBlank() },
                durationSecs = durationSecs,
                thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                explicit = obj.optBoolean("explicit", false),
            )
        }

        private fun trackArrayToJson(tracks: List<FfiTrack>): JSONArray = JSONArray().apply {
            tracks.forEach { put(trackToJson(it)) }
        }

        private fun encodeTrackList(tracks: List<FfiTrack>): String =
            trackArrayToJson(tracks).toString()

        private fun decodeTrackArray(array: JSONArray?): List<FfiTrack> {
            if (array == null) return emptyList()
            return buildList {
                for (i in 0 until array.length()) {
                    trackFromJson(array.optJSONObject(i))?.let(::add)
                }
            }
        }

        private fun decodeTrackList(raw: String?): List<FfiTrack> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                decodeTrackArray(JSONArray(raw))
            }.getOrDefault(emptyList())
        }

        private fun encodePlayHistory(entries: List<PlayHistoryEntry>): String {
            val array = JSONArray()
            entries.forEach { entry ->
                array.put(
                    JSONObject().apply {
                        put("track", trackToJson(entry.track))
                        put("playCount", entry.playCount)
                        put("lastPlayedAtMs", entry.lastPlayedAtMs)
                    },
                )
            }
            return array.toString()
        }

        private fun decodePlayHistory(raw: String?): List<PlayHistoryEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val track = trackFromJson(obj.optJSONObject("track")) ?: continue
                        add(
                            PlayHistoryEntry(
                                track = track,
                                playCount = obj.optInt("playCount", 1).coerceAtLeast(1),
                                lastPlayedAtMs = obj.optLong("lastPlayedAtMs", 0L),
                            ),
                        )
                    }
                }.sortedByDescending { it.lastPlayedAtMs }
            }.getOrDefault(emptyList())
        }

        private fun decodeEffectivePlayHistory(prefs: Preferences): List<PlayHistoryEntry> {
            val rich = decodePlayHistory(prefs[KEY_PLAY_HISTORY])
            if (rich.isNotEmpty()) return rich
            val legacy = decodeTrackList(prefs[KEY_RECENT_TRACKS])
            if (legacy.isEmpty()) return emptyList()
            val now = System.currentTimeMillis()
            return legacy.mapIndexed { idx, track ->
                PlayHistoryEntry(
                    track = track,
                    playCount = 1,
                    lastPlayedAtMs = (now - idx * 1_000L).coerceAtLeast(0L),
                )
            }
        }

        private fun encodePlaylists(playlists: List<LocalPlaylist>): String {
            val array = JSONArray()
            playlists.forEach { playlist ->
                array.put(
                    JSONObject().apply {
                        put("id", playlist.id)
                        put("name", playlist.name)
                        put("tracks", trackArrayToJson(playlist.tracks))
                        put("createdAtMs", playlist.createdAtMs)
                    },
                )
            }
            return array.toString()
        }

        private fun decodePlaylists(raw: String?): List<LocalPlaylist> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val id = obj.optString("id")
                        val name = obj.optString("name")
                        if (id.isBlank() || name.isBlank()) continue
                        add(
                            LocalPlaylist(
                                id = id,
                                name = name,
                                tracks = decodeTrackArray(obj.optJSONArray("tracks")),
                                createdAtMs = obj.optLong("createdAtMs", 0L),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        private fun encodeSavedCollections(collections: List<SavedCollection>): String {
            val array = JSONArray()
            collections.forEach { col ->
                array.put(
                    JSONObject().apply {
                        put("browseId", col.browseId)
                        put("isAlbum", col.isAlbum)
                        put("title", col.title)
                        put("subtitle", col.subtitle)
                        if (col.thumbnailUrl != null) put("thumbnailUrl", col.thumbnailUrl)
                        put("savedAtMs", col.savedAtMs)
                    },
                )
            }
            return array.toString()
        }

        private fun decodeSavedCollections(raw: String?): List<SavedCollection> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val browseId = obj.optString("browseId")
                        val title = obj.optString("title")
                        if (browseId.isBlank() || title.isBlank()) continue
                        add(
                            SavedCollection(
                                browseId = browseId,
                                isAlbum = obj.optBoolean("isAlbum", false),
                                title = title,
                                subtitle = obj.optString("subtitle"),
                                thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                                savedAtMs = obj.optLong("savedAtMs", 0L),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        private fun encodeIntList(values: List<Int>): String {
            val array = JSONArray()
            values.forEach { array.put(it) }
            return array.toString()
        }

        private fun decodeIntList(raw: String?): List<Int> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                List(array.length()) { idx -> array.optInt(idx, 0) }
            }.getOrDefault(emptyList())
        }

        private fun encodeDownloadedTracks(entries: List<DownloadedTrack>): String {
            val array = JSONArray()
            entries.forEach { entry ->
                array.put(
                    JSONObject().apply {
                        put("track", trackToJson(entry.track))
                        put("filePath", entry.filePath)
                        put("mimeType", entry.mimeType)
                        put("fileSizeBytes", entry.fileSizeBytes)
                        put("durationMs", entry.durationMs)
                        put("downloadedAtMs", entry.downloadedAtMs)
                    },
                )
            }
            return array.toString()
        }

        private fun decodeDownloadedTracks(raw: String?): List<DownloadedTrack> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val track = trackFromJson(obj.optJSONObject("track")) ?: continue
                        val filePath = obj.optString("filePath")
                        if (filePath.isBlank()) continue
                        add(
                            DownloadedTrack(
                                track = track,
                                filePath = filePath,
                                mimeType = obj.optString("mimeType", "audio/mp4"),
                                fileSizeBytes = obj.optLong("fileSizeBytes", 0L).coerceAtLeast(0L),
                                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                                downloadedAtMs = obj.optLong("downloadedAtMs", 0L),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
