package com.ytm.mobile.data

import android.content.Context
import com.ytm.mobile.ffi.FfiLyricLine
import com.ytm.mobile.ffi.FfiLyricPart
import com.ytm.mobile.ffi.FfiLyricTranslation
import com.ytm.mobile.ffi.FfiLyrics
import com.ytm.mobile.ffi.FfiLyricsSource
import com.ytm.mobile.ffi.FfiLyricsSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent local JSON cache for fetched [FfiLyrics] stored under `filesDir/offline_lyrics/`
 * so downloaded and recently played songs keep full synced karaoke lyrics in Airplane Mode.
 */
object OfflineLyricsCache {
    private const val DIR_NAME = "offline_lyrics"

    suspend fun load(context: Context, videoId: String): FfiLyrics? = withContext(Dispatchers.IO) {
        val file = fileFor(context, videoId)
        if (!file.exists()) return@withContext null
        runCatching { decodeLyrics(JSONObject(file.readText(Charsets.UTF_8))) }.getOrNull()
    }

    suspend fun save(context: Context, videoId: String, lyrics: FfiLyrics) = withContext(Dispatchers.IO) {
        if (lyrics.sources.isEmpty() && lyrics.primary == null) return@withContext
        runCatching {
            val file = fileFor(context, videoId)
            file.writeText(encodeLyrics(lyrics).toString(), Charsets.UTF_8)
        }
    }

    suspend fun delete(context: Context, videoId: String) = withContext(Dispatchers.IO) {
        runCatching { fileFor(context, videoId).delete() }
    }

    private fun fileFor(context: Context, videoId: String): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val safe = videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(dir, "$safe.json")
    }

    private fun encodeLyrics(lyrics: FfiLyrics): JSONObject = JSONObject().apply {
        lyrics.primary?.let { put("primary", encodeSource(it)) }
        val sourcesArray = JSONArray()
        lyrics.sources.forEach { sourcesArray.put(encodeSource(it)) }
        put("sources", sourcesArray)
    }

    private fun decodeLyrics(obj: JSONObject): FfiLyrics {
        val sourcesJson = obj.optJSONArray("sources") ?: JSONArray()
        val sources = buildList {
            for (i in 0 until sourcesJson.length()) {
                sourcesJson.optJSONObject(i)?.let { add(decodeSource(it)) }
            }
        }
        val primary = obj.optJSONObject("primary")?.let(::decodeSource) ?: sources.firstOrNull()
        return FfiLyrics(primary = primary, sources = sources)
    }

    private fun encodeSource(src: FfiLyricsSource): JSONObject = JSONObject().apply {
        put("providerKey", src.providerKey)
        put("providerName", src.providerName)
        put("sync", src.sync.name)
        if (src.language != null) put("language", src.language)
        put("songwriters", JSONArray(src.songwriters))
        val linesArr = JSONArray()
        src.lines.forEach { linesArr.put(encodeLine(it)) }
        put("lines", linesArr)
    }

    private fun decodeSource(obj: JSONObject): FfiLyricsSource {
        val sync = runCatching {
            FfiLyricsSync.valueOf(obj.optString("sync", FfiLyricsSync.NONE.name))
        }.getOrDefault(FfiLyricsSync.NONE)
        val writersJson = obj.optJSONArray("songwriters")
        val songwriters = if (writersJson != null) {
            List(writersJson.length()) { idx -> writersJson.optString(idx) }.filter { it.isNotBlank() }
        } else {
            emptyList()
        }
        val linesJson = obj.optJSONArray("lines") ?: JSONArray()
        val lines = buildList {
            for (i in 0 until linesJson.length()) {
                linesJson.optJSONObject(i)?.let { add(decodeLine(it)) }
            }
        }
        return FfiLyricsSource(
            providerKey = obj.optString("providerKey"),
            providerName = obj.optString("providerName"),
            sync = sync,
            lines = lines,
            language = obj.optString("language").takeIf { it.isNotBlank() },
            songwriters = songwriters,
        )
    }

    private fun encodeLine(line: FfiLyricLine): JSONObject = JSONObject().apply {
        put("startMs", line.startMs)
        put("durMs", line.durMs)
        put("text", line.text)
        if (line.agent != null) put("agent", line.agent)
        put("instrumental", line.instrumental)
        if (line.romanization != null) put("romanization", line.romanization)

        val partsArr = JSONArray()
        line.parts.forEach { partsArr.put(encodePart(it)) }
        put("parts", partsArr)

        val romanArr = JSONArray()
        line.timedRoman.forEach { romanArr.put(encodePart(it)) }
        put("timedRoman", romanArr)

        val transArr = JSONArray()
        line.translations.forEach { tr ->
            transArr.put(
                JSONObject().apply {
                    put("language", tr.language)
                    put("text", tr.text)
                },
            )
        }
        put("translations", transArr)
    }

    private fun decodeLine(obj: JSONObject): FfiLyricLine {
        val partsJson = obj.optJSONArray("parts")
        val parts = if (partsJson != null) {
            List(partsJson.length()) { idx -> decodePart(partsJson.getJSONObject(idx)) }
        } else {
            emptyList()
        }
        val romanJson = obj.optJSONArray("timedRoman")
        val timedRoman = if (romanJson != null) {
            List(romanJson.length()) { idx -> decodePart(romanJson.getJSONObject(idx)) }
        } else {
            emptyList()
        }
        val transJson = obj.optJSONArray("translations")
        val translations = if (transJson != null) {
            buildList {
                for (i in 0 until transJson.length()) {
                    val trObj = transJson.optJSONObject(i) ?: continue
                    val lang = trObj.optString("language")
                    val text = trObj.optString("text")
                    if (text.isNotBlank()) add(FfiLyricTranslation(language = lang, text = text))
                }
            }
        } else {
            emptyList()
        }
        return FfiLyricLine(
            startMs = obj.optInt("startMs", 0),
            durMs = obj.optInt("durMs", 0),
            text = obj.optString("text"),
            parts = parts,
            agent = obj.optString("agent").takeIf { it.isNotBlank() },
            instrumental = obj.optBoolean("instrumental", false),
            romanization = obj.optString("romanization").takeIf { it.isNotBlank() },
            timedRoman = timedRoman,
            translations = translations,
        )
    }

    private fun encodePart(part: FfiLyricPart): JSONObject = JSONObject().apply {
        put("startMs", part.startMs)
        put("durMs", part.durMs)
        put("text", part.text)
        put("isBackground", part.isBackground)
    }

    private fun decodePart(obj: JSONObject): FfiLyricPart = FfiLyricPart(
        startMs = obj.optInt("startMs", 0),
        durMs = obj.optInt("durMs", 0),
        text = obj.optString("text"),
        isBackground = obj.optBoolean("isBackground", false),
    )
}
