package com.ytm.mobile.ui

import com.ytm.mobile.ffi.FfiLyricLine
import java.util.Locale

fun formatDurationMs(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSeconds = durationMs / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatDurationSecs(durationSecs: UInt?): String? {
    val secs = durationSecs?.toLong() ?: return null
    if (secs <= 0L) return null
    return formatDurationMs(secs * 1_000L)
}

fun formatByteSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        safe >= gb -> String.format(Locale.US, "%.2f GB", safe / gb)
        safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
        safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
        else -> "0.0 MB"
    }
}

fun formatFreqHz(hz: Int): String = when {
    hz >= 1_000 -> {
        val khz = hz / 1_000.0
        if (khz % 1.0 == 0.0) String.format(Locale.US, "%.0f kHz", khz)
        else String.format(Locale.US, "%.1f kHz", khz)
    }
    else -> "$hz Hz"
}

/**
 * Returns the index of the currently active lyric line for [positionMs] via binary search,
 * or `-1` before the first line starts.
 */
fun findActiveLyricIndex(lines: List<FfiLyricLine>, positionMs: Long): Int {
    if (lines.isEmpty()) return -1
    var low = 0
    var high = lines.lastIndex
    var best = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].startMs.toLong() <= positionMs) {
            best = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}
