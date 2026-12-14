package com.ytm.mobile.data

import android.content.Context
import androidx.compose.runtime.Immutable
import com.ytm.mobile.ffi.FfiLyricsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Cached transliteration (Romaji/Latin) and Indonesian translation enrichment for a lyrics source.
 *
 * Display rules:
 * - Indonesian songs (`detectedLanguage == "id"` or `"in"`): 1 layer (original only).
 * - Non-Latin songs (Japanese, Korean, Chinese, Thai, Russian, etc.): 3 layers
 *   (Original + Romaji/Latin + Indonesian).
 * - Foreign Latin songs (English, Spanish, etc.): 2 layers (Original + Indonesian; no duplicate Romaji).
 */
@Immutable
data class LyricsEnrichment(
    val detectedLanguage: String,
    val romajiByIndex: Map<Int, String>,
    val indonesianByIndex: Map<Int, String>,
)

object LyricsTranslator {
    private const val CACHE_DIR_NAME = "lyrics_translations"
    private const val OFFLINE_DIR_NAME = "offline_lyrics_translations"
    private const val MAX_LINES_PER_BATCH = 14
    private const val MAX_CHARS_PER_BATCH = 1_100

    private val memoryCache = ConcurrentHashMap<String, LyricsEnrichment>()

    fun containsNonLatinScript(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            val script = Character.UnicodeScript.of(cp)
            if (script != Character.UnicodeScript.LATIN &&
                script != Character.UnicodeScript.COMMON &&
                script != Character.UnicodeScript.INHERITED
            ) {
                return true
            }
        }
        return false
    }

    fun isIndonesianCode(lang: String?): Boolean {
        val code = lang?.trim()?.lowercase(Locale.US) ?: return false
        return code == "id" || code == "in" || code.startsWith("id-") || code.startsWith("in-")
    }

    /**
     * Fetches (or reads from local cache) batched Romaji/Latin transliteration and Indonesian
     * translations for [source]. Never throws — returns `null` cleanly if offline or failed.
     */
    suspend fun enrich(
        context: Context,
        videoId: String,
        source: FfiLyricsSource,
        persistOffline: Boolean = false,
    ): LyricsEnrichment? = withContext(Dispatchers.IO) {
        if (source.lines.isEmpty()) return@withContext null

        val cacheKey = buildCacheKey(videoId, source.providerKey, source.lines.size)
        val cacheFile = cacheFileFor(context, cacheKey)
        val offlineFile = offlineFileFor(context, cacheKey)

        memoryCache[cacheKey]?.let { cached ->
            if (persistOffline && !offlineFile.exists()) {
                writeDiskCache(offlineFile, cached)
            }
            return@withContext cached
        }

        (readDiskCache(offlineFile) ?: readDiskCache(cacheFile))?.let { cached ->
            memoryCache[cacheKey] = cached
            if (persistOffline && !offlineFile.exists()) {
                writeDiskCache(offlineFile, cached)
            }
            return@withContext cached
        }

        // Fast-path: provider explicitly tagged Indonesian and there are no non-Latin characters.
        val hasAnyNonLatin = source.lines.any { !it.instrumental && containsNonLatinScript(it.text) }
        if (isIndonesianCode(source.language) && !hasAnyNonLatin) {
            val idResult = LyricsEnrichment(
                detectedLanguage = "id",
                romajiByIndex = emptyMap(),
                indonesianByIndex = emptyMap(),
            )
            memoryCache[cacheKey] = idResult
            writeDiskCache(cacheFile, idResult)
            return@withContext idResult
        }

        val indexedLines = buildList {
            source.lines.forEachIndexed { index, line ->
                val text = line.text.trim()
                if (!line.instrumental && text.isNotEmpty()) {
                    add(index to text)
                }
            }
        }
        if (indexedLines.isEmpty()) return@withContext null

        val batches = chunkLines(indexedLines)
        val batchResults = coroutineScope {
            batches.map { batch ->
                async(Dispatchers.IO) {
                    runCatching { fetchBatch(batch) }.getOrNull()
                }
            }.awaitAll()
        }

        val validBatches = batchResults.filterNotNull()
        if (validBatches.isEmpty()) return@withContext null

        val detectedLang = validBatches
            .mapNotNull { it.detectedLanguage.takeIf { code -> code.isNotBlank() } }
            .groupingBy { it.lowercase(Locale.US) }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?: source.language?.lowercase(Locale.US)
            ?: ""

        if (isIndonesianCode(detectedLang) && !hasAnyNonLatin) {
            val idResult = LyricsEnrichment(
                detectedLanguage = "id",
                romajiByIndex = emptyMap(),
                indonesianByIndex = emptyMap(),
            )
            memoryCache[cacheKey] = idResult
            writeDiskCache(cacheFile, idResult)
            return@withContext idResult
        }

        val romajiMap = LinkedHashMap<Int, String>()
        val indonesianMap = LinkedHashMap<Int, String>()

        validBatches.forEach { batch ->
            batch.items.forEach { item ->
                val orig = item.originalText
                val idText = item.indonesian?.trim().orEmpty()
                if (idText.isNotEmpty() && !idText.equals(orig, ignoreCase = true)) {
                    indonesianMap[item.lineIndex] = idText
                }
                if (containsNonLatinScript(orig)) {
                    val roman = item.romaji?.trim().orEmpty()
                    if (roman.isNotEmpty() && !roman.equals(orig, ignoreCase = true)) {
                        romajiMap[item.lineIndex] = roman
                    }
                }
            }
        }

        val enrichment = LyricsEnrichment(
            detectedLanguage = detectedLang,
            romajiByIndex = romajiMap,
            indonesianByIndex = indonesianMap,
        )
        memoryCache[cacheKey] = enrichment
        writeDiskCache(cacheFile, enrichment)
        if (persistOffline) {
            writeDiskCache(offlineFile, enrichment)
        }
        enrichment
    }

    private fun chunkLines(lines: List<Pair<Int, String>>): List<List<Pair<Int, String>>> {
        val result = ArrayList<List<Pair<Int, String>>>()
        var current = ArrayList<Pair<Int, String>>()
        var charCount = 0

        for (pair in lines) {
            val lineLen = pair.second.length + 1
            if (current.isNotEmpty() && (current.size >= MAX_LINES_PER_BATCH || charCount + lineLen > MAX_CHARS_PER_BATCH)) {
                result.add(current)
                current = ArrayList()
                charCount = 0
            }
            current.add(pair)
            charCount += lineLen
        }
        if (current.isNotEmpty()) {
            result.add(current)
        }
        return result
    }

    private data class BatchLineOutput(
        val lineIndex: Int,
        val originalText: String,
        val romaji: String?,
        val indonesian: String?,
    )

    private data class BatchResponse(
        val detectedLanguage: String,
        val items: List<BatchLineOutput>,
    )

    private fun fetchBatch(batch: List<Pair<Int, String>>): BatchResponse {
        val joined = batch.joinToString(separator = "\n") { it.second }
        val encoded = URLEncoder.encode(joined, "UTF-8")
        val endpoint = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=id&dt=t&dt=rm&q=$encoded"

        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            setRequestProperty("Accept", "application/json")
        }

        val responseText = try {
            val code = connection.responseCode
            if (code !in 200..299) {
                error("Translate HTTP $code")
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }

        val root = JSONArray(responseText)
        val detectedLang = root.optString(2).orEmpty()
        val segments = root.optJSONArray(0) ?: JSONArray()

        val translationPairs = ArrayList<Pair<String, String>>()
        var romanBlock: String? = null

        for (i in 0 until segments.length()) {
            val seg = segments.optJSONArray(i) ?: continue
            val firstNull = seg.isNull(0)
            val secondNull = seg.isNull(1)
            if (firstNull && secondNull) {
                val srcRoman = if (!seg.isNull(3)) seg.optString(3) else ""
                val fallbackRoman = if (!seg.isNull(2)) seg.optString(2) else ""
                val candidate = srcRoman.ifBlank { fallbackRoman }
                if (candidate.isNotBlank()) {
                    romanBlock = if (romanBlock.isNullOrBlank()) candidate else "$romanBlock\n$candidate"
                }
            } else {
                val translated = if (!firstNull) seg.optString(0) else ""
                val original = if (!secondNull) seg.optString(1) else ""
                if (translated.isNotEmpty() || original.isNotEmpty()) {
                    translationPairs.add(translated to original)
                }
            }
        }

        val alignedTranslations = alignTranslations(batch.size, translationPairs)
        val alignedRomaji = alignRomaji(batch.size, romanBlock)

        val outputs = batch.mapIndexed { idx, (lineIdx, origText) ->
            BatchLineOutput(
                lineIndex = lineIdx,
                originalText = origText,
                romaji = alignedRomaji.getOrNull(idx),
                indonesian = alignedTranslations.getOrNull(idx),
            )
        }
        return BatchResponse(detectedLanguage = detectedLang, items = outputs)
    }

    private fun alignTranslations(
        expectedCount: Int,
        pairs: List<Pair<String, String>>,
    ): List<String?> {
        if (expectedCount <= 0) return emptyList()
        val joinedTrans = pairs.joinToString(separator = "") { it.first }
        val directSplit = joinedTrans.split('\n')
        if (directSplit.size == expectedCount) {
            return directSplit.map { it.trim().ifEmpty { null } }
        }

        // Fallback alignment tracking newline boundaries on the original text runs.
        val buckets = Array(expectedCount) { StringBuilder() }
        var currentLine = 0
        for ((trans, orig) in pairs) {
            val origParts = orig.split('\n')
            val transParts = trans.split('\n')
            if (origParts.size == transParts.size) {
                for (k in origParts.indices) {
                    if (currentLine < expectedCount) {
                        buckets[currentLine].append(transParts[k])
                    }
                    if (k < origParts.lastIndex && currentLine < expectedCount - 1) {
                        currentLine++
                    }
                }
            } else {
                if (currentLine < expectedCount) {
                    buckets[currentLine].append(trans.replace('\n', ' '))
                }
                val newlines = orig.count { it == '\n' }
                currentLine = (currentLine + newlines).coerceAtMost(expectedCount - 1)
            }
        }
        return buckets.map { it.toString().trim().ifEmpty { null } }
    }

    private fun alignRomaji(expectedCount: Int, romanBlock: String?): List<String?> {
        if (expectedCount <= 0 || romanBlock.isNullOrBlank()) return List(expectedCount) { null }
        val split = romanBlock.split('\n')
        if (split.size == expectedCount) {
            return split.map { it.trim().ifEmpty { null } }
        }
        return List(expectedCount) { idx ->
            split.getOrNull(idx)?.trim()?.ifEmpty { null }
        }
    }

    private fun buildCacheKey(videoId: String, providerKey: String, lineCount: Int): String {
        val safeVideo = videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val safeProvider = providerKey.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return "${safeVideo}_${safeProvider}_$lineCount"
    }

    private fun cacheFileFor(context: Context, key: String): File {
        val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, "$key.json")
    }

    private fun offlineFileFor(context: Context, key: String): File {
        val dir = File(context.applicationContext.filesDir, OFFLINE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, "$key.json")
    }

    private fun readDiskCache(file: File): LyricsEnrichment? {
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val detected = obj.optString("detectedLanguage").orEmpty()
            val romajiObj = obj.optJSONObject("romaji")
            val idObj = obj.optJSONObject("indonesian")

            val romaji = LinkedHashMap<Int, String>()
            if (romajiObj != null) {
                val keys = romajiObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val idx = k.toIntOrNull() ?: continue
                    val value = romajiObj.optString(k)
                    if (value.isNotBlank()) romaji[idx] = value
                }
            }

            val indonesian = LinkedHashMap<Int, String>()
            if (idObj != null) {
                val keys = idObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val idx = k.toIntOrNull() ?: continue
                    val value = idObj.optString(k)
                    if (value.isNotBlank()) indonesian[idx] = value
                }
            }

            LyricsEnrichment(
                detectedLanguage = detected,
                romajiByIndex = romaji,
                indonesianByIndex = indonesian,
            )
        }.getOrNull()
    }

    private fun writeDiskCache(file: File, enrichment: LyricsEnrichment) {
        runCatching {
            val romajiObj = JSONObject()
            enrichment.romajiByIndex.forEach { (idx, value) -> romajiObj.put(idx.toString(), value) }
            val idObj = JSONObject()
            enrichment.indonesianByIndex.forEach { (idx, value) -> idObj.put(idx.toString(), value) }

            val root = JSONObject().apply {
                put("detectedLanguage", enrichment.detectedLanguage)
                put("romaji", romajiObj)
                put("indonesian", idObj)
            }
            file.writeText(root.toString(), Charsets.UTF_8)
        }
    }
}
