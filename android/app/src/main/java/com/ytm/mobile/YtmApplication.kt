package com.ytm.mobile

import android.app.Application
import android.util.Log
import com.ytm.mobile.ffi.FfiConfig
import com.ytm.mobile.ffi.initClient
import java.io.File
import java.util.Locale
import java.util.TimeZone

class YtmApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initRustCore()
    }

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
