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

private val Context.ytmDataStore: DataStore<Preferences> by preferencesDataStore(name = "ytm_mobile_prefs")

/**
 * Persistent local storage backed by Jetpack DataStore Preferences.
 * Stores search history, recently played tracks, and locally liked songs.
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

    companion object {
        private val KEY_SEARCH_HISTORY = stringPreferencesKey("search_history")
        private val KEY_RECENT_TRACKS = stringPreferencesKey("recent_tracks")
        private val KEY_LIKED_TRACKS = stringPreferencesKey("liked_tracks")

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

        private fun encodeTrackList(tracks: List<FfiTrack>): String {
            val array = JSONArray()
            tracks.forEach { track ->
                val obj = JSONObject().apply {
                    put("id", track.id)
                    put("title", track.title)
                    put("artists", JSONArray(track.artists))
                    put("artistLine", track.artistLine)
                    if (track.album != null) put("album", track.album)
                    if (track.durationSecs != null) put("durationSecs", track.durationSecs!!.toLong())
                    if (track.thumbnailUrl != null) put("thumbnailUrl", track.thumbnailUrl)
                    put("explicit", track.explicit)
                }
                array.put(obj)
            }
            return array.toString()
        }

        private fun decodeTrackList(raw: String?): List<FfiTrack> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList {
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
                                album = obj.optString("album").takeIf { it.isNotBlank() },
                                durationSecs = durationSecs,
                                thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                                explicit = obj.optBoolean("explicit", false),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
