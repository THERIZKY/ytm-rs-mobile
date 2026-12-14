package com.ytm.mobile.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.ytmDataStore: DataStore<Preferences> by preferencesDataStore(name = "ytm_mobile_prefs")

data class LocalPlaylist(
    val id: String,
    val name: String,
    val tracks: List<FfiTrack>,
    val createdAtMs: Long,
)

data class SavedCollection(
    val browseId: String,
    val isAlbum: Boolean,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val savedAtMs: Long,
)

/**
 * Persistent local storage backed by Jetpack DataStore Preferences.
 * Stores search history, recently played tracks, Liked Songs, user-created custom playlists,
 * and saved YouTube Music albums/playlists.
 */
class LocalStorage(context: Context) {
    private val dataStore = context.applicationContext.ytmDataStore

    val searchHistory: Flow<List<String>> = dataStore.data.map { prefs ->
        decodeStringList(prefs[KEY_SEARCH_HISTORY])
    }

    val recentTracks: Flow<List<FfiTrack>> = dataStore.data.map { prefs ->
        decodeTrackList(prefs[KEY_RECENT_TRACKS])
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

    suspend fun recordPlayedTrack(track: FfiTrack) {
        dataStore.edit { prefs ->
            val existing = decodeTrackList(prefs[KEY_RECENT_TRACKS])
            val updated = buildList {
                add(track)
                existing.forEach { item ->
                    if (item.id != track.id) {
                        add(item)
                    }
                }
            }.take(MAX_RECENT_TRACKS)
            prefs[KEY_RECENT_TRACKS] = encodeTrackList(updated)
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

    companion object {
        private val KEY_SEARCH_HISTORY = stringPreferencesKey("search_history")
        private val KEY_RECENT_TRACKS = stringPreferencesKey("recent_tracks")
        private val KEY_LIKED_TRACKS = stringPreferencesKey("liked_tracks")
        private val KEY_CUSTOM_PLAYLISTS = stringPreferencesKey("custom_playlists")
        private val KEY_SAVED_COLLECTIONS = stringPreferencesKey("saved_collections")

        private const val MAX_SEARCH_HISTORY = 20
        private const val MAX_RECENT_TRACKS = 24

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

        private fun trackArrayToJson(tracks: List<FfiTrack>): JSONArray = JSONArray().apply {
            tracks.forEach { put(trackToJson(it)) }
        }

        private fun encodeTrackList(tracks: List<FfiTrack>): String =
            trackArrayToJson(tracks).toString()

        private fun decodeTrackArray(array: JSONArray?): List<FfiTrack> {
            if (array == null) return emptyList()
            return buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val title = obj.optString("title")
                    if (id.isBlank() || title.isBlank()) continue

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

                    add(
                        FfiTrack(
                            id = id,
                            title = title,
                            artists = artists,
                            artistLine = obj.optString("artistLine"),
                            artistBrowseId = obj.optString("artistBrowseId").takeIf { it.isNotBlank() },
                            album = obj.optString("album").takeIf { it.isNotBlank() },
                            durationSecs = durationSecs,
                            thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                            explicit = obj.optBoolean("explicit", false),
                        ),
                    )
                }
            }
        }

        private fun decodeTrackList(raw: String?): List<FfiTrack> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                decodeTrackArray(JSONArray(raw))
            }.getOrDefault(emptyList())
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
    }
}
