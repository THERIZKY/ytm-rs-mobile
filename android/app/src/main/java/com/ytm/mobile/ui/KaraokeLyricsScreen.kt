package com.ytm.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytm.mobile.R
import com.ytm.mobile.data.LyricsEnrichment
import com.ytm.mobile.data.LyricsTranslator
import com.ytm.mobile.ffi.FfiLyricLine
import com.ytm.mobile.ffi.FfiLyricPart
import com.ytm.mobile.ffi.FfiLyricsSource
import com.ytm.mobile.ffi.FfiLyricsSync
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.YtmColors
import java.util.Locale

/**
 * Apple Music / Better Lyrics style 3-Layer Karaoke Synced Lyrics page designed to embed
 * seamlessly inside the HorizontalPager drawer of NowPlayingScreen:
 * - Soft dynamic ambient gradient derived from the current track's album art Palette
 * - Left-aligned large bold lyrics with left-to-right sweep highlight (WORD or LINE sync)
 * - Automatic 3-layer / 2-layer / 1-layer rendering:
 *     * Non-Latin script (JP/KR/CN/etc.): Original + Romaji/Latin + Indonesian translation
 *     * Foreign Latin script (EN/ES/etc.): Original + Indonesian translation (no duplicate Romaji)
 *     * Indonesian (`id`): Original lyrics only
 * - Smooth fade-in as background translation completes, smooth auto-scroll, tap-to-seek.
 */
@Composable
fun KaraokeLyricsContent(
    albumColors: AlbumColors,
    lyricsState: LyricsUiState,
    isVisible: Boolean,
    isPlaying: Boolean,
    isLoadingPlayback: Boolean,
    positionMs: Long,
    durationMs: Long,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onSelectProvider: (Int) -> Unit,
    onSeekTo: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgTop by animateColorAsState(
        targetValue = albumColors.sheetSurface,
        animationSpec = tween(durationMillis = 550),
        label = "karaokeBgTop",
    )
    val bgMiddle by animateColorAsState(
        targetValue = albumColors.backgroundMiddle,
        animationSpec = tween(durationMillis = 550),
        label = "karaokeBgMid",
    )
    val bgBottom by animateColorAsState(
        targetValue = albumColors.backgroundBottom,
        animationSpec = tween(durationMillis = 550),
        label = "karaokeBgBot",
    )
    val glowAccent by animateColorAsState(
        targetValue = albumColors.accent,
        animationSpec = tween(durationMillis = 550),
        label = "karaokeAccent",
    )

    val sources = lyricsState.lyrics?.sources.orEmpty()
    val activeSource: FfiLyricsSource? = lyricsState.activeSource

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to bgTop,
                    0.48f to bgMiddle,
                    1f to bgBottom,
                ),
            ),
    ) {
        // Subtle ambient radial bloom for Apple Music depth
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            glowAccent.copy(alpha = 0.14f),
                            Color.Transparent,
                        ),
                        center = Offset(280f, 320f),
                        radius = 900f,
                    ),
                ),
        )

        Column(modifier = Modifier.fillMaxSize()) {
            // Provider chips (if multiple sources) + subtle translating indicator
            if (sources.size > 1 || lyricsState.isTranslating) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (sources.size > 1) {
                        itemsIndexed(sources) { index, source ->
                            val selected = index == lyricsState.selectedSourceIndex
                            Surface(
                                onClick = { onSelectProvider(index) },
                                shape = RoundedCornerShape(50),
                                color = if (selected) YtmColors.White else Color(0x22FFFFFF),
                            ) {
                                Text(
                                    text = source.providerName,
                                    color = if (selected) YtmColors.Black else Color(0xDDFFFFFF),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    if (lyricsState.isTranslating) {
                        item(key = "translating_badge") {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0x1EFFFFFF),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        color = Color(0xCCFFFFFF),
                                        strokeWidth = 1.6.dp,
                                        modifier = Modifier.size(11.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.translating_lyrics),
                                        color = Color(0xCCFFFFFF),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Main lyrics scroll viewport with soft top & bottom gradient edge fades
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    lyricsState.isLoading -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(
                                color = YtmColors.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(30.dp),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.lyrics_loading),
                                color = Color(0xB3FFFFFF),
                                fontSize = 14.sp,
                            )
                        }
                    }

                    lyricsState.errorMessage != null -> {
                        Text(
                            text = lyricsState.errorMessage,
                            color = Color(0xDDFF9A9A),
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 32.dp),
                        )
                    }

                    activeSource == null || activeSource.lines.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.lyrics_unavailable),
                            color = Color(0x99FFFFFF),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 32.dp),
                        )
                    }

                    else -> {
                        KaraokeLyricsList(
                            source = activeSource,
                            enrichment = lyricsState.enrichment,
                            isVisible = isVisible,
                            positionMs = positionMs,
                            onSeekTo = onSeekTo,
                        )
                    }
                }

                // Soft top edge fade into bgTop
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(bgTop.copy(alpha = 0.92f), Color.Transparent),
                            ),
                        ),
                )

                // Soft bottom edge fade into bgBottom
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, bgBottom.copy(alpha = 0.95f)),
                            ),
                        ),
                )
            }

            // Compact bottom seekbar & transport controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            ) {
                YtmSeekBar(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onSeekTo = onSeekTo,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onSkipPrevious,
                        enabled = hasPrevious || positionMs > 3_000L,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = stringResource(R.string.previous_track),
                            tint = if (hasPrevious || positionMs > 3_000L) YtmColors.White else Color(0x55FFFFFF),
                            modifier = Modifier.size(32.dp),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(YtmColors.White)
                            .clickable(enabled = !isLoadingPlayback, onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isLoadingPlayback) {
                            CircularProgressIndicator(
                                color = YtmColors.Black,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                                tint = YtmColors.Black,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = onSkipNext,
                        enabled = hasNext,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = stringResource(R.string.next_track),
                            tint = if (hasNext) YtmColors.White else Color(0x55FFFFFF),
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KaraokeLyricsList(
    source: FfiLyricsSource,
    enrichment: LyricsEnrichment?,
    isVisible: Boolean,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
) {
    val isSynced = source.sync != FfiLyricsSync.NONE
    val activeIndex = if (isSynced) {
        findActiveLyricIndex(source.lines, positionMs)
    } else {
        -1
    }

    val sourceHasNonLatin = remember(source.providerKey, source.lines) {
        source.lines.any { !it.instrumental && LyricsTranslator.containsNonLatinScript(it.text) }
    }
    val detectedLang = enrichment?.detectedLanguage?.takeIf { it.isNotBlank() } ?: source.language
    val isIndonesianSong = LyricsTranslator.isIndonesianCode(detectedLang) && !sourceHasNonLatin

    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val focusTopOffsetPx = remember(density) { with(density) { 112.dp.roundToPx() } }

    LaunchedEffect(activeIndex, source.providerKey, isVisible) {
        if (isVisible && isSynced && activeIndex >= 0 && !listState.isScrollInProgress) {
            listState.animateScrollToItem(
                index = activeIndex,
                scrollOffset = -focusTopOffsetPx,
            )
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 24.dp,
            end = 24.dp,
            top = 40.dp,
            bottom = 180.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        itemsIndexed(
            items = source.lines,
            key = { index, line -> "${source.providerKey}_${index}_${line.startMs}" },
        ) { index, line ->
            val nextStartMs = source.lines.getOrNull(index + 1)?.startMs?.toLong()
            KaraokeLyricLineRow(
                line = line,
                sync = source.sync,
                isActive = isSynced && index == activeIndex,
                isPast = isSynced && activeIndex >= 0 && index < activeIndex,
                positionMs = positionMs,
                nextLineStartMs = nextStartMs,
                isIndonesianSong = isIndonesianSong,
                enrichedRomaji = enrichment?.romajiByIndex?.get(index),
                enrichedIndonesian = enrichment?.indonesianByIndex?.get(index),
                hasEnrichment = enrichment != null,
                onClick = if (isSynced) {
                    { onSeekTo(line.startMs.toLong()) }
                } else {
                    null
                },
            )
        }

        if (source.songwriters.isNotEmpty() || source.providerName.isNotBlank()) {
            item(key = "lyrics_credits") {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    if (source.songwriters.isNotEmpty()) {
                        Text(
                            text = "Songwriters: ${source.songwriters.joinToString(", ")}",
                            color = Color(0x66FFFFFF),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    if (source.providerName.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Lyrics provided by ${source.providerName}",
                            color = Color(0x52FFFFFF),
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KaraokeLyricLineRow(
    line: FfiLyricLine,
    sync: FfiLyricsSync,
    isActive: Boolean,
    isPast: Boolean,
    positionMs: Long,
    nextLineStartMs: Long?,
    isIndonesianSong: Boolean,
    enrichedRomaji: String?,
    enrichedIndonesian: String?,
    hasEnrichment: Boolean,
    onClick: (() -> Unit)?,
) {
    val targetScale = when {
        sync == FfiLyricsSync.NONE -> 1f
        isActive -> 1.035f
        else -> 0.985f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "lyricLineScale",
    )

    val inactiveAlpha by animateFloatAsState(
        targetValue = when {
            sync == FfiLyricsSync.NONE -> 0.92f
            isActive -> 1f
            isPast -> 0.34f
            else -> 0.36f
        },
        animationSpec = tween(durationMillis = 260),
        label = "lyricLineAlpha",
    )

    val interactionSource = remember { MutableInteractionSource() }
    val rowModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0.5f)
        }
        .clip(RoundedCornerShape(10.dp))
        .let { base ->
            if (onClick != null) {
                base.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
            } else {
                base
            }
        }
        .padding(vertical = 2.dp)

    if (line.instrumental) {
        InstrumentalPulseDots(
            isActive = isActive,
            modifier = rowModifier,
        )
        return
    }

    val mainParts = remember(line.parts) { line.parts.filterNot { it.isBackground } }
    val backgroundParts = remember(line.parts) { line.parts.filter { it.isBackground } }
    val isNonLatinLine = remember(line.text) { LyricsTranslator.containsNonLatinScript(line.text) }

    // Layer 2 (Romaji/Latin): ONLY for non-Latin lines on non-Indonesian songs
    val hasTimedRoman = !isIndonesianSong && isNonLatinLine && line.timedRoman.isNotEmpty()
    val staticRoman = remember(isIndonesianSong, isNonLatinLine, line.romanization, enrichedRomaji, line.text) {
        if (isIndonesianSong || !isNonLatinLine) {
            null
        } else {
            val candidate = line.romanization?.takeIf { it.isNotBlank() }
                ?: enrichedRomaji?.takeIf { it.isNotBlank() }
            candidate?.takeIf { !it.equals(line.text, ignoreCase = true) }
        }
    }

    // Layer 3 (Indonesian translation): ONLY for non-Indonesian songs (3rd line for JP/KR/CN, 2nd line for EN/ES)
    val indonesianLine = remember(isIndonesianSong, line.translations, enrichedIndonesian, hasEnrichment, line.text) {
        if (isIndonesianSong) {
            null
        } else {
            val existingIndonesian = line.translations.firstOrNull {
                LyricsTranslator.isIndonesianCode(it.language)
            }?.text?.takeIf { it.isNotBlank() }

            val candidate = existingIndonesian
                ?: enrichedIndonesian?.takeIf { it.isNotBlank() }
                ?: if (!hasEnrichment) pickPreferredTranslation(line) else null

            candidate?.takeIf { !it.equals(line.text, ignoreCase = true) }
        }
    }

    val lineStartMs = line.startMs.toLong()
    val lineDurationMs = when {
        line.durMs > 0 -> line.durMs.toLong()
        nextLineStartMs != null && nextLineStartMs > lineStartMs ->
            (nextLineStartMs - lineStartMs).coerceAtMost(8_000L)
        else -> 3_500L
    }

    Column(modifier = rowModifier) {
        // Layer 1: Primary Original Lyric with Apple Music / Better Lyrics left-to-right karaoke sweep
        when {
            sync == FfiLyricsSync.WORD && isActive && mainParts.isNotEmpty() -> {
                val karaokeText = buildWordSweepAnnotatedString(
                    parts = mainParts,
                    positionMs = positionMs,
                    unsungAlpha = 0.35f,
                    sungAlpha = 1f,
                    glowEnabled = true,
                )
                Text(
                    text = karaokeText,
                    fontSize = 26.sp,
                    lineHeight = 35.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                )
            }

            sync == FfiLyricsSync.LINE && isActive -> {
                val progress = ((positionMs - lineStartMs).toFloat() / lineDurationMs.coerceAtLeast(300L))
                    .coerceIn(0f, 1f)
                val sweepText = buildLineSweepAnnotatedString(
                    text = line.text,
                    progress = progress,
                    unsungAlpha = 0.44f,
                    sungAlpha = 1f,
                )
                Text(
                    text = sweepText,
                    fontSize = 26.sp,
                    lineHeight = 35.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                )
            }

            else -> {
                val mainText = if (mainParts.isNotEmpty()) {
                    mainParts.joinToString(separator = "") { it.text }
                } else {
                    line.text
                }
                Text(
                    text = mainText,
                    color = YtmColors.White.copy(alpha = inactiveAlpha),
                    fontSize = if (sync == FfiLyricsSync.NONE) 22.sp else 25.sp,
                    lineHeight = if (sync == FfiLyricsSync.NONE) 31.sp else 34.sp,
                    fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                )
            }
        }

        // Background vocals (e.g. Better Lyrics TTML `x-bg` agent vocals)
        if (backgroundParts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            if (sync == FfiLyricsSync.WORD && isActive) {
                val bgText = buildWordSweepAnnotatedString(
                    parts = backgroundParts,
                    positionMs = positionMs,
                    unsungAlpha = 0.26f,
                    sungAlpha = 0.80f,
                    glowEnabled = false,
                )
                Text(
                    text = bgText,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Italic,
                )
            } else {
                Text(
                    text = backgroundParts.joinToString(separator = "") { it.text },
                    color = YtmColors.White.copy(alpha = if (isActive) 0.72f else 0.25f),
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Italic,
                )
            }
        }

        // Layer 2: Romaji / Latin transliteration (only for non-Latin scripts)
        AnimatedVisibility(
            visible = hasTimedRoman || staticRoman != null,
            enter = fadeIn(tween(260)) + expandVertically(tween(260)),
            exit = fadeOut(tween(150)),
        ) {
            Column {
                Spacer(modifier = Modifier.height(5.dp))
                if (hasTimedRoman && isActive) {
                    val romanSweep = buildWordSweepAnnotatedString(
                        parts = line.timedRoman,
                        positionMs = positionMs,
                        unsungAlpha = 0.34f,
                        sungAlpha = 0.86f,
                        glowEnabled = false,
                    )
                    Text(
                        text = romanSweep,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Normal,
                        fontStyle = FontStyle.Italic,
                    )
                } else {
                    val romanText = staticRoman ?: line.timedRoman.joinToString(separator = "") { it.text }
                    if (romanText.isNotBlank()) {
                        Text(
                            text = romanText,
                            color = YtmColors.White.copy(alpha = if (isActive) 0.78f else 0.28f),
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Normal,
                            fontStyle = FontStyle.Italic,
                        )
                    }
                }
            }
        }

        // Layer 3: Indonesian translation (shown for all non-Indonesian songs)
        AnimatedVisibility(
            visible = !indonesianLine.isNullOrBlank(),
            enter = fadeIn(tween(280)) + expandVertically(tween(280)),
            exit = fadeOut(tween(150)),
        ) {
            Column {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = indonesianLine.orEmpty(),
                    color = YtmColors.White.copy(alpha = if (isActive) 0.64f else 0.22f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        }
    }
}

/**
 * Builds a character-feathered left-to-right sweep across timed word/syllable parts.
 * Works seamlessly across wrapped multi-line text while giving fluid syllable progression.
 */
private fun buildWordSweepAnnotatedString(
    parts: List<FfiLyricPart>,
    positionMs: Long,
    unsungAlpha: Float,
    sungAlpha: Float,
    glowEnabled: Boolean,
): AnnotatedString = buildAnnotatedString {
    val activeGlow = if (glowEnabled) {
        Shadow(
            color = Color(0x55FFFFFF),
            offset = Offset.Zero,
            blurRadius = 12f,
        )
    } else {
        null
    }

    parts.forEach { part ->
        val start = part.startMs.toLong()
        val duration = part.durMs.toLong().coerceAtLeast(120L)
        val rawProgress = (positionMs - start).toFloat() / duration.toFloat()

        when {
            rawProgress >= 1f -> {
                withStyle(
                    SpanStyle(
                        color = YtmColors.White.copy(alpha = sungAlpha),
                        shadow = activeGlow,
                    ),
                ) {
                    append(part.text)
                }
            }

            rawProgress <= 0f -> {
                withStyle(
                    SpanStyle(
                        color = YtmColors.White.copy(alpha = unsungAlpha),
                    ),
                ) {
                    append(part.text)
                }
            }

            else -> {
                val chars = part.text
                val len = chars.length.coerceAtLeast(1)
                val cursor = rawProgress * len
                val feather = 1.4f
                for (i in chars.indices) {
                    val charProgress = ((cursor - i) / feather).coerceIn(0f, 1f)
                    val alpha = unsungAlpha + (sungAlpha - unsungAlpha) * charProgress
                    val charShadow = if (glowEnabled && charProgress > 0.55f) {
                        Shadow(
                            color = Color.White.copy(alpha = 0.34f * charProgress),
                            offset = Offset.Zero,
                            blurRadius = 12f * charProgress,
                        )
                    } else {
                        null
                    }
                    withStyle(
                        SpanStyle(
                            color = YtmColors.White.copy(alpha = alpha),
                            shadow = charShadow,
                        ),
                    ) {
                        append(chars[i])
                    }
                }
            }
        }
    }
}

/**
 * Smooth left-to-right highlight sweep fallback for line-synced lyrics (e.g. LRCLib / YTM).
 */
private fun buildLineSweepAnnotatedString(
    text: String,
    progress: Float,
    unsungAlpha: Float,
    sungAlpha: Float,
): AnnotatedString = buildAnnotatedString {
    if (text.isEmpty()) return@buildAnnotatedString
    val len = text.length
    val clamped = progress.coerceIn(0f, 1f)
    val feather = (len * 0.22f).coerceIn(2.5f, 8f)
    val cursor = clamped * (len + feather)

    for (i in text.indices) {
        val t = ((cursor - i) / feather).coerceIn(0f, 1f)
        val alpha = unsungAlpha + (sungAlpha - unsungAlpha) * t
        val glow = if (t > 0.6f) {
            Shadow(
                color = Color.White.copy(alpha = 0.28f * t),
                offset = Offset.Zero,
                blurRadius = 10f * t,
            )
        } else {
            null
        }
        withStyle(
            SpanStyle(
                color = YtmColors.White.copy(alpha = alpha),
                shadow = glow,
            ),
        ) {
            append(text[i])
        }
    }
}

@Composable
private fun InstrumentalPulseDots(
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "instrumentalPulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dotAlpha",
    )

    Row(
        modifier = modifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            val dotAlpha = if (isActive) {
                ((pulse + index * 0.18f) % 1f).coerceIn(0.45f, 1f)
            } else {
                0.28f
            }
            Box(
                modifier = Modifier
                    .size(if (isActive) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(YtmColors.White.copy(alpha = dotAlpha)),
            )
        }
    }
}

private fun pickPreferredTranslation(line: FfiLyricLine): String? {
    if (line.translations.isEmpty()) return null
    val deviceLang = Locale.getDefault().language.lowercase(Locale.US)
    val preferred = line.translations.firstOrNull {
        LyricsTranslator.isIndonesianCode(it.language)
    } ?: line.translations.firstOrNull {
        it.language.lowercase(Locale.US).startsWith(deviceLang)
    } ?: line.translations.firstOrNull {
        it.language.lowercase(Locale.US).startsWith("en")
    } ?: line.translations.firstOrNull()
    return preferred?.text?.takeIf { it.isNotBlank() && !it.equals(line.text, ignoreCase = true) }
}
