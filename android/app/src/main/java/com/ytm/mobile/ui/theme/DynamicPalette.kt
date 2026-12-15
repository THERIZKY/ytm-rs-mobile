package com.ytm.mobile.ui.theme

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Dynamic ambient colors extracted from the current track's album artwork.
 * Brightness values are clamped so pure white foreground text always stays high-contrast.
 */
@Immutable
data class AlbumColors(
    val backgroundTop: Color,
    val backgroundMiddle: Color,
    val backgroundBottom: Color,
    val miniPlayerSurface: Color,
    val sheetSurface: Color,
    val accent: Color,
) {
    companion object {
        val Default = AlbumColors(
            backgroundTop = Color(0xFF28262B),
            backgroundMiddle = Color(0xFF151417),
            backgroundBottom = Color(0xFF09090B),
            miniPlayerSurface = Color(0xFF212121),
            sheetSurface = Color(0xFF19191C),
            accent = Color(0xFFFFFFFF),
        )
    }
}

object DynamicPaletteExtractor {
    private const val MAX_CACHE_ENTRIES = 200
    private val cache = ConcurrentHashMap<String, AlbumColors>()

    suspend fun extract(context: Context, imageUrl: String?): AlbumColors {
        if (imageUrl.isNullOrBlank()) return AlbumColors.Default
        cache[imageUrl]?.let { return it }

        val extracted = withContext(Dispatchers.Default) {
            runCatching {
                val bitmap = withContext(Dispatchers.IO) {
                    val request = ImageRequest.Builder(context.applicationContext)
                        .data(imageUrl)
                        .size(96)
                        .allowHardware(false)
                        .crossfade(false)
                        .build()
                    val result = context.applicationContext.imageLoader.execute(request) as? SuccessResult
                    (result?.drawable as? BitmapDrawable)?.bitmap
                } ?: return@runCatching AlbumColors.Default

                val palette = Palette.from(bitmap)
                    .resizeBitmapArea(96 * 96)
                    .maximumColorCount(12)
                    .generate()
                colorsFromPalette(palette)
            }.getOrDefault(AlbumColors.Default)
        }

        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[imageUrl] = extracted
        return extracted
    }

    private fun colorsFromPalette(palette: Palette): AlbumColors {
        val primarySeed = palette.darkVibrantSwatch?.rgb
            ?: palette.vibrantSwatch?.rgb
            ?: palette.mutedSwatch?.rgb
            ?: palette.darkMutedSwatch?.rgb
            ?: palette.dominantSwatch?.rgb
            ?: return AlbumColors.Default

        val secondarySeed = palette.darkMutedSwatch?.rgb
            ?: palette.mutedSwatch?.rgb
            ?: palette.dominantSwatch?.rgb
            ?: primarySeed

        val accentSeed = palette.lightVibrantSwatch?.rgb
            ?: palette.vibrantSwatch?.rgb
            ?: palette.dominantSwatch?.rgb
            ?: AndroidColor.WHITE

        return AlbumColors(
            backgroundTop = adjustHsv(
                colorInt = primarySeed,
                minSat = 0.28f,
                maxSat = 0.72f,
                minVal = 0.24f,
                maxVal = 0.38f,
            ),
            backgroundMiddle = adjustHsv(
                colorInt = secondarySeed,
                minSat = 0.22f,
                maxSat = 0.62f,
                minVal = 0.14f,
                maxVal = 0.23f,
            ),
            backgroundBottom = adjustHsv(
                colorInt = secondarySeed,
                minSat = 0.18f,
                maxSat = 0.50f,
                minVal = 0.06f,
                maxVal = 0.11f,
            ),
            miniPlayerSurface = adjustHsv(
                colorInt = primarySeed,
                minSat = 0.26f,
                maxSat = 0.66f,
                minVal = 0.18f,
                maxVal = 0.27f,
            ),
            sheetSurface = adjustHsv(
                colorInt = primarySeed,
                minSat = 0.22f,
                maxSat = 0.56f,
                minVal = 0.14f,
                maxVal = 0.22f,
            ),
            accent = adjustHsv(
                colorInt = accentSeed,
                minSat = 0.25f,
                maxSat = 0.80f,
                minVal = 0.78f,
                maxVal = 0.96f,
            ),
        )
    }

    private fun adjustHsv(
        colorInt: Int,
        minSat: Float,
        maxSat: Float,
        minVal: Float,
        maxVal: Float,
    ): Color {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(colorInt, hsv)
        // Preserve grayscale covers without injecting fake hue saturation.
        if (hsv[1] > 0.06f) {
            hsv[1] = hsv[1].coerceIn(minSat, maxSat)
        }
        hsv[2] = hsv[2].coerceIn(minVal, maxVal)
        return Color(AndroidColor.HSVToColor(hsv))
    }
}
