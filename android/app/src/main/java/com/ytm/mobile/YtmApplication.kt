package com.ytm.mobile

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.ytm.mobile.ffi.FfiConfig
import com.ytm.mobile.ffi.initClient
import java.io.File
import java.util.Locale
import java.util.TimeZone

class YtmApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        initRustCore()
    }

    /**
     * Global Coil ImageLoader tuned for 60–120 FPS scrolling and Airplane Mode resilience:
     * - 25% available heap memory cache for instant recycled thumbnail hits
     * - 150 MB persistent disk cache with `respectCacheHeaders(false)` for offline covers
     * - Hardware bitmaps enabled by default and lightweight 150 ms crossfade
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.25)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "image_cache"))
                .maxSizeBytes(150L * 1024L * 1024L)
                .build()
        }
        .allowHardware(true)
        .respectCacheHeaders(false)
        .crossfade(150)
        .build()

    private fun initRustCore() {
        val dataDir = File(filesDir, "ytm_core").apply { mkdirs() }
        val cacheDir = File(cacheDir, "ytm_core").apply { mkdirs() }
        val locale = Locale.getDefault()
        val timeZone = TimeZone.getDefault()
        val utcOffsetMinutes = timeZone.getOffset(System.currentTimeMillis()) / 60_000

        val config = FfiConfig(
            dataDir = dataDir.absolutePath,
            cacheDir = cacheDir.absolutePath,
            hl = locale.language.ifBlank { "en" },
            gl = locale.country.ifBlank { "US" },
            timeZone = timeZone.id,
            utcOffsetMinutes = utcOffsetMinutes,
        )

        runCatching {
            initClient(config)
        }.onFailure { err ->
            Log.e(TAG, "Failed to initialize Rust ytm-core client", err)
        }
    }

    companion object {
        private const val TAG = "YtmApplication"
    }
}
