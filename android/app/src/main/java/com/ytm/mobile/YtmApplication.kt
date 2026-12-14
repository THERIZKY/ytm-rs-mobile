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
     * Configures a persistent 100 MB disk cache for Coil album artwork and disables strict
     * HTTP cache-header expiry so downloaded tracks display cover art seamlessly offline.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.20)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "image_cache"))
                .maxSizeBytes(100L * 1024L * 1024L)
                .build()
        }
        .respectCacheHeaders(false)
        .crossfade(true)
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
