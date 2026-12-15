package com.ytm.mobile.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TreeSet

/**
 * Process-wide singleton managing ExoPlayer's [SimpleCache] under `cacheDir/audio_cache`.
 *
 * Uses a thread-safe [DynamicLruCacheEvictor] so users can resize the cache limit (256 MB – 2 GB)
 * or clear cached streams live from Settings without releasing an active ExoPlayer cache instance.
 */
@OptIn(UnstableApi::class)
object AudioCacheManager {
    private const val CACHE_DIR_NAME = "audio_cache"
    private const val DEFAULT_LIMIT_MB = 512

    private val lock = Any()

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Volatile
    private var evictor: DynamicLruCacheEvictor? = null

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

    fun getOrCreateCache(context: Context, limitMb: Int = DEFAULT_LIMIT_MB): SimpleCache {
        simpleCache?.let { existing ->
            evictor?.setMaxBytes(limitMbToBytes(limitMb))
            return existing
        }
        synchronized(lock) {
            simpleCache?.let { existing ->
                evictor?.setMaxBytes(limitMbToBytes(limitMb))
                return existing
            }
            val appContext = context.applicationContext
            val dir = cacheDir(appContext).apply { mkdirs() }
            val dynamicEvictor = DynamicLruCacheEvictor(limitMbToBytes(limitMb))
            val dbProvider = StandaloneDatabaseProvider(appContext)
            val created = SimpleCache(dir, dynamicEvictor, dbProvider)
            evictor = dynamicEvictor
            simpleCache = created
            return created
        }
    }

    suspend fun updateLimitMb(context: Context, limitMb: Int) = withContext(Dispatchers.IO) {
        val targetBytes = limitMbToBytes(limitMb)
        val currentEvictor = evictor
        val currentCache = simpleCache
        if (currentEvictor != null && currentCache != null) {
            currentEvictor.setMaxBytes(targetBytes)
            runCatching { currentEvictor.evictToCurrentLimit(currentCache) }
        }
    }

    suspend fun clearCache(context: Context): Long = withContext(Dispatchers.IO) {
        val activeCache = simpleCache
        if (activeCache != null) {
            val keys = runCatching { activeCache.keys.toList() }.getOrDefault(emptyList())
            keys.forEach { key ->
                runCatching { activeCache.removeResource(key) }
            }
        } else {
            val dir = cacheDir(context)
            if (dir.exists()) {
                dir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            }
        }
        computeCacheSizeBytes(context)
    }

    suspend fun computeCacheSizeBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val activeCache = simpleCache
        if (activeCache != null) {
            return@withContext runCatching { activeCache.cacheSpace }.getOrElse {
                directorySizeBytes(cacheDir(context))
            }
        }
        directorySizeBytes(cacheDir(context))
    }

    private fun limitMbToBytes(limitMb: Int): Long =
        limitMb.coerceIn(256, 2048).toLong() * 1024L * 1024L

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    /**
     * LRU [CacheEvictor] mirroring Media3's `LeastRecentlyUsedCacheEvictor`, with a mutable
     * byte budget so cache cap changes take effect immediately without recreating [SimpleCache].
     */
    private class DynamicLruCacheEvictor(initialMaxBytes: Long) : CacheEvictor {
        @Volatile
        private var maxBytes: Long = initialMaxBytes.coerceAtLeast(16L * 1024L * 1024L)

        private val lruLock = Any()
        private val leastRecentlyUsed = TreeSet<CacheSpan> { lhs, rhs ->
            val diff = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
            if (diff == 0L) lhs.compareTo(rhs) else if (diff < 0L) -1 else 1
        }
        private var currentSize: Long = 0L

        fun setMaxBytes(newMaxBytes: Long) {
            maxBytes = newMaxBytes.coerceAtLeast(16L * 1024L * 1024L)
        }

        fun evictToCurrentLimit(cache: Cache) {
            evictCache(cache, requiredSpace = 0L)
        }

        override fun requiresCacheSpanTouches(): Boolean = true

        override fun onCacheInitialized() = Unit

        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
            if (length > 0L) {
                evictCache(cache, requiredSpace = length)
            }
        }

        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            synchronized(lruLock) {
                leastRecentlyUsed.add(span)
                currentSize += span.length
            }
            evictCache(cache, requiredSpace = 0L)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            synchronized(lruLock) {
                if (leastRecentlyUsed.remove(span)) {
                    currentSize = (currentSize - span.length).coerceAtLeast(0L)
                }
            }
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            onSpanRemoved(cache, oldSpan)
            onSpanAdded(cache, newSpan)
        }

        private fun evictCache(cache: Cache, requiredSpace: Long) {
            val budget = maxBytes
            while (true) {
                val oldest = synchronized(lruLock) {
                    if (currentSize + requiredSpace <= budget || leastRecentlyUsed.isEmpty()) {
                        null
                    } else {
                        leastRecentlyUsed.first()
                    }
                } ?: break
                runCatching { cache.removeSpan(oldest) }.onFailure {
                    // Prevent infinite loop if span removal fails concurrently
                    synchronized(lruLock) { leastRecentlyUsed.remove(oldest) }
                }
            }
        }
    }
}
