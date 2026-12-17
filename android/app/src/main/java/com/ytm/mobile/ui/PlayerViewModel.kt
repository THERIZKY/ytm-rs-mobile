package com.ytm.mobile.ui

import android.app.Application
import android.media.AudioManager
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytm.mobile.data.AppSettings
import com.ytm.mobile.data.AudioQualityPref
import com.ytm.mobile.data.DownloadedTrack
import com.ytm.mobile.data.LocalPlaylist
import com.ytm.mobile.data.LocalStorage
import com.ytm.mobile.data.LyricsEnrichment
import com.ytm.mobile.data.LyricsTranslator
import com.ytm.mobile.data.OfflineDownloadManager
import com.ytm.mobile.data.OfflineLyricsCache
import com.ytm.mobile.data.PlayHistoryEntry
import com.ytm.mobile.data.SavedCollection
import com.ytm.mobile.data.YtmRepository
import com.ytm.mobile.ffi.FfiAlbumItem
import com.ytm.mobile.ffi.FfiArtistDetails
import com.ytm.mobile.ffi.FfiArtistItem
import com.ytm.mobile.ffi.FfiCollectionDetails
import com.ytm.mobile.ffi.FfiLyrics
import com.ytm.mobile.ffi.FfiLyricsSource
import com.ytm.mobile.ffi.FfiSearchResults
import com.ytm.mobile.ffi.FfiStreamKind
import com.ytm.mobile.ffi.FfiTopResult
import com.ytm.mobile.ffi.FfiTopResultKind
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.AudioCacheManager
import com.ytm.mobile.playback.EqualizerState
import com.ytm.mobile.playback.PlaybackQueueStore
import com.ytm.mobile.playback.PlaybackRuntimeState
import com.ytm.mobile.playback.PlaybackSnapshot
import com.ytm.mobile.playback.PlayerConnection
import com.ytm.mobile.playback.QueueState
import com.ytm.mobile.playback.SleepTimerState
import com.ytm.mobile.playback.SyncFeedbackMessage
import com.ytm.mobile.playback.SyncPlayManager
import com.ytm.mobile.playback.SyncPlayMetrics
import com.ytm.mobile.playback.SyncPlayUiState
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.DynamicPaletteExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab {
    HOME,
    SEARCH,
    LIBRARY,
}

enum class SearchCategoryFilter {
    SONGS,
    VIDEOS,
    ALBUMS,
    ARTISTS,
    PLAYLISTS,
}

@Immutable
sealed interface DetailPage {
    @Immutable
    data class LocalMix(
        val id: String,
        val title: String,
        val subtitle: String,
        val coverUrl: String?,
        val tracks: List<FfiTrack>,
        val isCustomPlaylist: Boolean = false,
    ) : DetailPage

    @Immutable
    data class Artist(
        val browseId: String,
        val previewName: String,
        val previewSubtitle: String? = null,
        val previewThumbnailUrl: String? = null,
        val isLoading: Boolean = true,
        val details: FfiArtistDetails? = null,
        val errorMessage: String? = null,
    ) : DetailPage

    @Immutable
    data class Collection(
        val browseId: String,
        val isAlbumHint: Boolean,
        val previewTitle: String,
        val previewSubtitle: String? = null,
        val previewThumbnailUrl: String? = null,
        val isLoading: Boolean = true,
        val details: FfiCollectionDetails? = null,
        val errorMessage: String? = null,
    ) : DetailPage
}

@Immutable
data class HomeUiState(
    val selectedMood: String? = null,
    val speedDialTracks: List<FfiTrack> = emptyList(),
    val quickPicks: List<FfiTrack> = emptyList(),
    val similarSectionTitle: String? = null,
    val similarTracks: List<FfiTrack> = emptyList(),
    val similarAlbums: List<FfiAlbumItem> = emptyList(),
    val similarArtists: List<FfiArtistItem> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

@Immutable
data class SearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val selectedFilter: SearchCategoryFilter? = null,
    val results: FfiSearchResults? = null,
    val history: List<String> = emptyList(),
    val errorMessage: String? = null,
) {
    val isEmptyResults: Boolean
        get() {
            val r = results ?: return true
            return r.topResult == null &&
                r.songs.isEmpty() &&
                r.videos.isEmpty() &&
                r.artists.isEmpty() &&
                r.albums.isEmpty() &&
                r.playlists.isEmpty()
        }
}

@Immutable
data class LibraryUiState(
    val selectedFilter: String? = null,
    val isGridView: Boolean = false,
    val recentTracks: List<FfiTrack> = emptyList(),
    val likedTracks: List<FfiTrack> = emptyList(),
    val customPlaylists: List<LocalPlaylist> = emptyList(),
    val savedCollections: List<SavedCollection> = emptyList(),
)

@Immutable
data class LyricsUiState(
    val trackId: String? = null,
    val isLoading: Boolean = false,
    val lyrics: FfiLyrics? = null,
    val selectedSourceIndex: Int = 0,
    val enrichment: LyricsEnrichment? = null,
    val isTranslating: Boolean = false,
    val errorMessage: String? = null,
) {
    val activeSource: FfiLyricsSource?
        get() = lyrics?.sources?.getOrNull(selectedSourceIndex) ?: lyrics?.primary
}

@Immutable
data class NavigationUiState(
    val activeTab: AppTab = AppTab.HOME,
    val detailStack: List<DetailPage> = emptyList(),
    val isSettingsOpen: Boolean = false,
    val isPlayerExpanded: Boolean = false,
    val isDrawerExpanded: Boolean = false,
    val drawerTab: Int = 0, // 0 = UP NEXT, 1 = LYRICS
) {
    val activeDetail: DetailPage?
        get() = detailStack.lastOrNull()
}

@Immutable
data class DownloadsUiState(
    val tracks: List<DownloadedTrack> = emptyList(),
    val progressById: Map<String, Float> = emptyMap(),
) {
    val downloadedIds: Set<String> = tracks.mapTo(HashSet(tracks.size)) { it.track.id }

    val totalSizeBytes: Long
        get() = tracks.sumOf { it.fileSizeBytes }

    fun isDownloaded(videoId: String?): Boolean =
        !videoId.isNullOrBlank() && videoId in downloadedIds

    fun progressFor(videoId: String?): Float? =
        if (videoId.isNullOrBlank()) null else progressById[videoId]
}

@Immutable
data class StorageStats(
    val streamCacheBytes: Long = 0L,
    val downloadsBytes: Long = 0L,
    val isCalculating: Boolean = false,
)

@Immutable
data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val storage: StorageStats = StorageStats(),
    val audioSessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE,
    val equalizer: EqualizerState = EqualizerState(),
)

@Immutable
data class MainUiState(
    val navigation: NavigationUiState = NavigationUiState(),
    val home: HomeUiState = HomeUiState(),
    val search: SearchUiState = SearchUiState(),
    val library: LibraryUiState = LibraryUiState(),
    val downloads: DownloadsUiState = DownloadsUiState(),
    val settings: SettingsUiState = SettingsUiState(),
    val queue: QueueState = QueueState(),
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    val lyrics: LyricsUiState = LyricsUiState(),
    val albumColors: AlbumColors = AlbumColors.Default,
    val toastMessage: String? = null,
) {
    val currentTrack: FfiTrack?
        get() = queue.currentTrack

    val streamKind: FfiStreamKind?
        get() = queue.currentStream?.kind

    fun isTrackLiked(videoId: String?): Boolean {
        if (videoId.isNullOrBlank()) return false
        return library.likedTracks.any { it.id == videoId }
    }

    val isCurrentTrackLiked: Boolean
        get() = isTrackLiked(currentTrack?.id)

    fun isTrackDownloaded(videoId: String?): Boolean = downloads.isDownloaded(videoId)

    fun downloadProgress(videoId: String?): Float? = downloads.progressFor(videoId)

    fun isCollectionSaved(browseId: String?): Boolean {
        if (browseId.isNullOrBlank()) return false
        return library.savedCollections.any { it.browseId == browseId }
    }
}

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val localStorage = LocalStorage(application)
    private val playerConnection = PlayerConnection(application)

    private val navigationState = MutableStateFlow(NavigationUiState())
    private val homeState = MutableStateFlow(HomeUiState(isLoading = true))
    private val searchCoreState = MutableStateFlow(SearchUiState())
    private val libraryFilterState = MutableStateFlow<Pair<String?, Boolean>>(null to false)
    private val lyricsState = MutableStateFlow(LyricsUiState())
    private val albumColorsState = MutableStateFlow(AlbumColors.Default)
    private val toastState = MutableStateFlow<String?>(null)
    private val storageStatsState = MutableStateFlow(StorageStats())

    private var homeLoadJob: Job? = null
    private var searchJob: Job? = null
    private var lyricsJob: Job? = null
    private var enrichmentJob: Job? = null
    private var paletteJob: Job? = null
    private var radioFetchJob: Job? = null

    private var lastDefaultHomeQuery: String? = null
    private var qualifiedPlayTrackedFor: Pair<Long, String>? = null

    private val searchCombined = combine(
        searchCoreState,
        localStorage.searchHistory,
    ) { search, history ->
        search.copy(history = history)
    }

    private val libraryCombined = combine(
        libraryFilterState,
        localStorage.recentTracks,
        localStorage.likedTracks,
        localStorage.customPlaylists,
        localStorage.savedCollections,
    ) { (filter, isGrid), recent, liked, playlists, saved ->
        LibraryUiState(
            selectedFilter = filter,
            isGridView = isGrid,
            recentTracks = recent,
            likedTracks = liked,
            customPlaylists = playlists,
            savedCollections = saved,
        )
    }

    private val contentGroup = combine(
        navigationState,
        homeState,
        searchCombined,
        libraryCombined,
        toastState,
    ) { nav, home, search, library, toast ->
        ContentBundle(nav, home, search, library, toast)
    }

    private val mediaGroup = combine(
        PlaybackQueueStore.state,
        playerConnection.snapshot,
        lyricsState,
        albumColorsState,
    ) { queue, playback, lyrics, colors ->
        MediaBundle(queue, playback, lyrics, colors)
    }

    private val downloadsCombined = combine(
        localStorage.downloadedTracks,
        OfflineDownloadManager.progress,
    ) { downloaded, progress ->
        DownloadsUiState(tracks = downloaded, progressById = progress)
    }

    private val settingsCombined = combine(
        localStorage.appSettings,
        storageStatsState,
        PlaybackRuntimeState.audioSessionId,
        PlaybackRuntimeState.equalizer,
    ) { settings, storage, sessionId, eq ->
        SettingsUiState(
            settings = settings,
            storage = storage,
            audioSessionId = sessionId,
            equalizer = eq,
        )
    }

    /** High-frequency playback position isolated from [uiState] to keep scrolling at 60–120 FPS. */
    val playbackPositionMs: StateFlow<Long> = playerConnection.positionMs

    /** Periodic Sleep Timer countdown isolated from [uiState] so ticks only recompose timer badges. */
    val sleepTimerState: StateFlow<SleepTimerState> = PlaybackRuntimeState.sleepTimer

    /**
     * Sync Play session & live telemetry isolated from [uiState] so Home, Search, and Library
     * never recompose on periodic RTT pings or drift adjustments (preserving 60–120 FPS).
     */
    val syncPlayState: StateFlow<SyncPlayUiState> = SyncPlayManager.state
    val syncPlayMetrics: StateFlow<SyncPlayMetrics> = SyncPlayManager.metrics
    val syncPlayToastFeedback: StateFlow<SyncFeedbackMessage?> = SyncPlayManager.toastFeedback

    private val extrasGroup = combine(
        downloadsCombined,
        settingsCombined,
    ) { downloads, settings ->
        ExtrasBundle(downloads, settings)
    }

    val uiState: StateFlow<MainUiState> = combine(
        contentGroup,
        mediaGroup,
        extrasGroup,
    ) { content, media, extras ->
        MainUiState(
            navigation = content.nav,
            home = content.home,
            search = content.search,
            library = content.library,
            downloads = extras.downloads,
            settings = extras.settings,
            queue = media.queue,
            playback = media.playback,
            lyrics = media.lyrics,
            albumColors = media.colors,
            toastMessage = content.toast,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState(),
    )

    init {
        OfflineDownloadManager.initialize(application)
        observeCurrentTrackChanges()
        observeQualifiedPlayCounts()
        observeSleepTimerCompletion()
        refreshStorageStats()
        generateDynamicHomeFeed(isRefresh = false)
    }

    private fun observeSleepTimerCompletion() {
        viewModelScope.launch {
            var lastEvent = PlaybackRuntimeState.sleepTimerPausedEvent.value
            PlaybackRuntimeState.sleepTimerPausedEvent.collect { ts ->
                if (ts > 0L && ts != lastEvent) {
                    lastEvent = ts
                    toastState.value = "Playback paused by Sleep Timer"
                }
            }
        }
        viewModelScope.launch {
            var lastNoticeId = PlaybackRuntimeState.playbackNotice.value?.first ?: 0L
            PlaybackRuntimeState.playbackNotice.collect { notice ->
                if (notice != null && notice.first != lastNoticeId) {
                    lastNoticeId = notice.first
                    toastState.value = notice.second
                }
            }
        }
    }

    private fun observeCurrentTrackChanges() {
        viewModelScope.launch {
            PlaybackQueueStore.state
                .map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collect { track ->
                    if (track == null) {
                        lyricsJob?.cancel()
                        enrichmentJob?.cancel()
                        paletteJob?.cancel()
                        lyricsState.value = LyricsUiState()
                        albumColorsState.value = AlbumColors.Default
                    } else {
                        viewModelScope.launch {
                            localStorage.recordPlayedTrack(track, incrementPlayCount = false)
                        }
                        loadLyricsFor(track)
                        extractPaletteFor(track)
                    }
                }
        }
    }

    /**
     * Increments persistent `playCount` once a track has actively played past 10 seconds
     * so Home feed personalization weights tracks and artists the user genuinely listens to.
     */
    private fun observeQualifiedPlayCounts() {
        viewModelScope.launch {
            combine(
                PlaybackQueueStore.state,
                playerConnection.snapshot,
                playerConnection.positionMs,
            ) { queue, snapshot, positionMs ->
                QualifiedPlayTick(queue.queueGeneration, queue.currentTrack, snapshot.isPlaying, positionMs)
            }.collect { tick ->
                val track = tick.track
                if (track == null || !tick.isPlaying || tick.positionMs < QUALIFIED_PLAY_MS) {
                    return@collect
                }
                val key = tick.generation to track.id
                if (qualifiedPlayTrackedFor == key) return@collect
                qualifiedPlayTrackedFor = key
                localStorage.recordPlayedTrack(track, incrementPlayCount = true)
            }
        }
    }

    private fun extractPaletteFor(track: FfiTrack) {
        paletteJob?.cancel()
        paletteJob = viewModelScope.launch {
            val colors = DynamicPaletteExtractor.extract(
                context = getApplication(),
                imageUrl = track.thumbnailUrl,
            )
            albumColorsState.value = colors
        }
    }

    /**
     * Dynamically constructs a fresh personalized Home feed on every cold start and Pull-to-Refresh
     * by mixing random seeds from Recent Play History, Liked Songs, and top frequent artists.
     */
    private fun generateDynamicHomeFeed(isRefresh: Boolean) {
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            val hasExistingContent = homeState.value.quickPicks.isNotEmpty()
            homeState.update {
                it.copy(
                    selectedMood = null,
                    isLoading = !isRefresh && !hasExistingContent,
                    isRefreshing = isRefresh,
                    errorMessage = null,
                )
            }
            try {
                val history = localStorage.playHistory.first()
                val liked = localStorage.likedTracks.first()

                if (history.isEmpty() && liked.isEmpty()) {
                    loadDefaultColdStartHome()
                    return@launch
                }

                // 1. Speed Dial / Replay Mix rotation combining frequent, recent, and liked songs
                val speedDialPool = buildRotatedSpeedDial(history, liked)

                // 2. Pick 2–3 distinct random track seeds from Recent History + Liked Songs
                val seedPool = buildList {
                    val seen = HashSet<String>()
                    history.take(12).forEach { entry ->
                        if (seen.add(entry.track.id)) add(entry.track)
                    }
                    liked.take(15).forEach { track ->
                        if (seen.add(track.id)) add(track)
                    }
                }.shuffled()
                val trackSeeds = seedPool.take(3)

                // 3. Pick 1 random favorite artist weighted by playCount + likes
                val favoriteArtist = pickWeightedFavoriteArtist(history, liked)

                // 4. Fetch Radio queues & artist discovery in parallel on Dispatchers.IO
                val (radioLists, artistResults) = coroutineScope {
                    val radioDeferreds = trackSeeds.map { seed ->
                        async(Dispatchers.IO) {
                            runCatching { YtmRepository.fetchRadioQueue(seed.id) }
                                .getOrDefault(emptyList())
                        }
                    }
                    val artistDeferred = favoriteArtist?.let { artist ->
                        async(Dispatchers.IO) {
                            runCatching { YtmRepository.searchAllCategories(artist) }.getOrNull()
                        }
                    }
                    radioDeferreds.awaitAll() to artistDeferred?.await()
                }

                // Interleave radio tracks across seeds, dedup, and lightly shuffle in windows of 4
                val interleavedQuickPicks = interleaveAndLightShuffle(radioLists, maxSize = 20)
                val finalQuickPicks = when {
                    interleavedQuickPicks.isNotEmpty() -> interleavedQuickPicks
                    !artistResults?.songs.isNullOrEmpty() -> artistResults!!.songs.shuffled().take(18)
                    else -> YtmRepository.search(nextDefaultQuery())
                }

                val quickPickHeadIds = finalQuickPicks.take(6).mapTo(HashSet()) { it.id }
                val similarTracks = artistResults?.songs
                    .orEmpty()
                    .filterNot { it.id in quickPickHeadIds }
                    .ifEmpty { artistResults?.songs.orEmpty() }
                    .shuffled()
                    .take(8)

                val similarTitle = when {
                    favoriteArtist != null &&
                        (similarTracks.isNotEmpty() || !artistResults?.albums.isNullOrEmpty() || !artistResults?.artists.isNullOrEmpty()) ->
                        "Similar to $favoriteArtist"

                    else -> "Mixed for you"
                }

                homeState.update {
                    it.copy(
                        selectedMood = null,
                        speedDialTracks = if (speedDialPool.isNotEmpty()) speedDialPool else finalQuickPicks.take(12),
                        quickPicks = finalQuickPicks,
                        similarSectionTitle = similarTitle,
                        similarTracks = similarTracks,
                        similarAlbums = artistResults?.albums.orEmpty().take(10),
                        similarArtists = artistResults?.artists.orEmpty().take(10),
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                homeState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = YtmRepository.formatError(e),
                    )
                }
            }
        }
    }

    private suspend fun loadDefaultColdStartHome() {
        val query = nextDefaultQuery()
        val results = YtmRepository.searchAllCategories(query)
        val songs = results.songs.ifEmpty { YtmRepository.search(DEFAULT_HOME_QUERIES.first()) }
        val lightlyShuffled = songs.chunked(4).flatMap { it.shuffled() }
        homeState.update {
            it.copy(
                selectedMood = null,
                speedDialTracks = lightlyShuffled.take(10),
                quickPicks = lightlyShuffled.take(20),
                similarSectionTitle = "Mixed for you",
                similarTracks = emptyList(),
                similarAlbums = results.albums.take(10),
                similarArtists = results.artists.take(10),
                isLoading = false,
                isRefreshing = false,
                errorMessage = null,
            )
        }
    }

    private fun nextDefaultQuery(): String {
        val candidates = DEFAULT_HOME_QUERIES.filterNot { it == lastDefaultHomeQuery }
        val chosen = (candidates.ifEmpty { DEFAULT_HOME_QUERIES }).random()
        lastDefaultHomeQuery = chosen
        return chosen
    }

    private fun buildRotatedSpeedDial(
        history: List<PlayHistoryEntry>,
        liked: List<FfiTrack>,
    ): List<FfiTrack> {
        val topPlayed = history.sortedByDescending { it.playCount }.take(10).map { it.track }
        val mostRecent = history.take(10).map { it.track }
        val seen = HashSet<String>()
        val combined = buildList {
            mostRecent.take(3).forEach { if (seen.add(it.id)) add(it) }
            (topPlayed + liked.take(12) + mostRecent.drop(3))
                .shuffled()
                .forEach { if (seen.add(it.id)) add(it) }
        }
        return combined.take(16)
    }

    private fun pickWeightedFavoriteArtist(
        history: List<PlayHistoryEntry>,
        liked: List<FfiTrack>,
    ): String? {
        val scores = LinkedHashMap<String, Int>()
        val displayNames = LinkedHashMap<String, String>()

        fun addScore(track: FfiTrack, weight: Int) {
            val artist = track.artists.firstOrNull()?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("Unknown artist", ignoreCase = true) }
                ?: track.artistLine.split(",", "&", "•").firstOrNull()?.trim()
                    ?.takeIf { it.isNotBlank() && !it.equals("Unknown artist", ignoreCase = true) }
                ?: return
            val key = artist.lowercase()
            displayNames.putIfAbsent(key, artist)
            scores[key] = (scores[key] ?: 0) + weight
        }

        history.forEach { entry -> addScore(entry.track, entry.playCount.coerceAtLeast(1)) }
        liked.forEach { track -> addScore(track, 3) }

        val topKeys = scores.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { it.key }
        val chosenKey = topKeys.randomOrNull() ?: return null
        return displayNames[chosenKey]
    }

    private fun interleaveAndLightShuffle(
        lists: List<List<FfiTrack>>,
        maxSize: Int,
    ): List<FfiTrack> {
        val nonEmpty = lists.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val interleaved = ArrayList<FfiTrack>()
        val maxLen = nonEmpty.maxOf { it.size }
        for (i in 0 until maxLen) {
            for (list in nonEmpty) {
                val track = list.getOrNull(i) ?: continue
                if (seen.add(track.id)) {
                    interleaved.add(track)
                    if (interleaved.size >= maxSize) break
                }
            }
            if (interleaved.size >= maxSize) break
        }
        return interleaved.chunked(4).flatMap { it.shuffled() }
    }

    fun selectMood(mood: String) {
        val currentMood = homeState.value.selectedMood
        val nextMood = if (currentMood == mood) null else mood
        if (nextMood == null) {
            generateDynamicHomeFeed(isRefresh = false)
            return
        }
        homeState.update { it.copy(selectedMood = nextMood, isLoading = true, errorMessage = null) }
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            try {
                val results = YtmRepository.searchAllCategories("$nextMood music")
                val tracks = results.songs.chunked(4).flatMap { it.shuffled() }
                homeState.update {
                    it.copy(
                        quickPicks = tracks,
                        similarSectionTitle = "$nextMood playlists & albums",
                        similarTracks = emptyList(),
                        similarAlbums = results.albums.take(10),
                        similarArtists = results.artists.take(10),
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                homeState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = YtmRepository.formatError(e),
                    )
                }
            }
        }
    }

    fun refreshHomeFeed() {
        val mood = homeState.value.selectedMood
        if (mood != null) {
            homeLoadJob?.cancel()
            homeLoadJob = viewModelScope.launch {
                homeState.update { it.copy(isRefreshing = true, errorMessage = null) }
                try {
                    val results = YtmRepository.searchAllCategories("$mood music")
                    val tracks = results.songs.shuffled()
                    homeState.update {
                        it.copy(
                            quickPicks = tracks,
                            similarAlbums = results.albums.take(10),
                            similarArtists = results.artists.take(10),
                            isRefreshing = false,
                            isLoading = false,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    homeState.update {
                        it.copy(
                            isRefreshing = false,
                            isLoading = false,
                            errorMessage = YtmRepository.formatError(e),
                        )
                    }
                }
            }
        } else {
            generateDynamicHomeFeed(isRefresh = true)
        }
    }

    fun selectTab(tab: AppTab) {
        navigationState.update {
            it.copy(
                activeTab = tab,
                detailStack = emptyList(),
                isSettingsOpen = false,
            )
        }
    }

    fun openLocalMix(
        id: String,
        title: String,
        subtitle: String,
        coverUrl: String?,
        tracks: List<FfiTrack>,
        isCustomPlaylist: Boolean = false,
    ) {
        val page = DetailPage.LocalMix(
            id = id,
            title = title,
            subtitle = subtitle,
            coverUrl = coverUrl ?: tracks.firstOrNull()?.thumbnailUrl,
            tracks = tracks,
            isCustomPlaylist = isCustomPlaylist,
        )
        navigationState.update { it.copy(detailStack = it.detailStack + page) }
    }

    fun openArtist(
        browseId: String,
        name: String,
        subtitle: String? = null,
        thumbnailUrl: String? = null,
    ) {
        val id = browseId.trim()
        if (id.isEmpty()) return
        persistActiveSearchQuery()
        val placeholder = DetailPage.Artist(
            browseId = id,
            previewName = name,
            previewSubtitle = subtitle,
            previewThumbnailUrl = thumbnailUrl,
            isLoading = true,
        )
        navigationState.update { it.copy(detailStack = it.detailStack + placeholder) }
        loadArtistDetails(id)
    }

    fun openCollection(
        browseId: String,
        isAlbumHint: Boolean,
        title: String,
        subtitle: String? = null,
        thumbnailUrl: String? = null,
    ) {
        val id = browseId.trim()
        if (id.isEmpty()) return
        persistActiveSearchQuery()
        val placeholder = DetailPage.Collection(
            browseId = id,
            isAlbumHint = isAlbumHint,
            previewTitle = title,
            previewSubtitle = subtitle,
            previewThumbnailUrl = thumbnailUrl,
            isLoading = true,
        )
        navigationState.update { it.copy(detailStack = it.detailStack + placeholder) }
        loadCollectionDetails(id)
    }

    fun retryActiveDetail() {
        when (val top = navigationState.value.activeDetail) {
            is DetailPage.Artist -> {
                updateArtistPage(top.browseId) { it.copy(isLoading = true, errorMessage = null) }
                loadArtistDetails(top.browseId)
            }

            is DetailPage.Collection -> {
                updateCollectionPage(top.browseId) { it.copy(isLoading = true, errorMessage = null) }
                loadCollectionDetails(top.browseId)
            }

            else -> Unit
        }
    }

    fun popDetail() {
        navigationState.update { nav ->
            if (nav.detailStack.isEmpty()) nav
            else nav.copy(detailStack = nav.detailStack.dropLast(1))
        }
    }

    private fun loadArtistDetails(browseId: String) {
        viewModelScope.launch {
            try {
                val details = YtmRepository.fetchArtistDetails(browseId)
                updateArtistPage(browseId) {
                    it.copy(
                        isLoading = false,
                        details = details,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateArtistPage(browseId) {
                    it.copy(
                        isLoading = false,
                        errorMessage = YtmRepository.formatError(e),
                    )
                }
            }
        }
    }

    private fun loadCollectionDetails(browseId: String) {
        viewModelScope.launch {
            try {
                val details = YtmRepository.fetchCollection(browseId)
                updateCollectionPage(browseId) {
                    it.copy(
                        isLoading = false,
                        details = details,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateCollectionPage(browseId) {
                    it.copy(
                        isLoading = false,
                        errorMessage = YtmRepository.formatError(e),
                    )
                }
            }
        }
    }

    private fun updateArtistPage(
        browseId: String,
        transform: (DetailPage.Artist) -> DetailPage.Artist,
    ) {
        navigationState.update { nav ->
            nav.copy(
                detailStack = nav.detailStack.map { page ->
                    if (page is DetailPage.Artist && page.browseId == browseId) {
                        transform(page)
                    } else {
                        page
                    }
                },
            )
        }
    }

    private fun updateCollectionPage(
        browseId: String,
        transform: (DetailPage.Collection) -> DetailPage.Collection,
    ) {
        navigationState.update { nav ->
            nav.copy(
                detailStack = nav.detailStack.map { page ->
                    if (page is DetailPage.Collection && page.browseId == browseId) {
                        transform(page)
                    } else {
                        page
                    }
                },
            )
        }
    }

    fun onQueryChange(newQuery: String) {
        searchCoreState.update { it.copy(query = newQuery, errorMessage = null) }
        searchJob?.cancel()
        val trimmed = newQuery.trim()
        if (trimmed.isEmpty()) {
            searchCoreState.update {
                it.copy(
                    isSearching = false,
                    hasSearched = false,
                    selectedFilter = null,
                    results = null,
                    errorMessage = null,
                )
            }
            return
        }
        searchJob = viewModelScope.launch {
            delay(480L)
            executeSearch(trimmed, persistHistory = false)
        }
    }

    fun submitSearch() {
        val trimmed = searchCoreState.value.query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            executeSearch(trimmed, persistHistory = true)
        }
    }

    fun selectSearchFilter(filter: SearchCategoryFilter?) {
        searchCoreState.update { current ->
            val next = if (filter == null || current.selectedFilter == filter) null else filter
            current.copy(selectedFilter = next)
        }
    }

    fun onHistoryItemClicked(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        searchCoreState.update {
            it.copy(
                query = trimmed,
                selectedFilter = null,
                errorMessage = null,
            )
        }
        searchJob = viewModelScope.launch {
            executeSearch(trimmed, persistHistory = true)
        }
    }

    fun onHistoryPopulateClicked(query: String) {
        val populated = query.trim()
        searchCoreState.update {
            it.copy(
                query = populated,
                hasSearched = false,
                selectedFilter = null,
                results = null,
                errorMessage = null,
            )
        }
    }

    fun onHistoryDeleteClicked(query: String) {
        viewModelScope.launch {
            localStorage.removeSearchQuery(query)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            localStorage.clearSearchHistory()
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchCoreState.value = SearchUiState()
    }

    private suspend fun executeSearch(query: String, persistHistory: Boolean) {
        if (persistHistory) {
            localStorage.addSearchQuery(query)
        }
        searchCoreState.update { it.copy(isSearching = true, errorMessage = null) }
        try {
            val results = YtmRepository.searchAllCategories(query)
            searchCoreState.update {
                it.copy(
                    isSearching = false,
                    hasSearched = true,
                    results = results,
                    errorMessage = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            searchCoreState.update {
                it.copy(
                    isSearching = false,
                    hasSearched = true,
                    errorMessage = YtmRepository.formatError(e),
                )
            }
        }
    }

    private fun persistActiveSearchQuery() {
        val activeQuery = searchCoreState.value.query.trim()
        if (activeQuery.isNotEmpty() && navigationState.value.activeTab == AppTab.SEARCH) {
            viewModelScope.launch {
                localStorage.addSearchQuery(activeQuery)
            }
        }
    }

    fun playSingleTrackWithRadio(track: FfiTrack, openPlayer: Boolean = false) {
        persistActiveSearchQuery()
        if (SyncPlayManager.isGuestActive) {
            SyncPlayManager.requestGuestPlayTrack(track)
            if (openPlayer && PlaybackQueueStore.state.value.currentTrack != null) {
                setPlayerExpanded(true)
            }
            return
        }
        radioFetchJob?.cancel()
        val generation = playerConnection.playQueue(
            tracks = listOf(track),
            startIndex = 0,
            sourceLabel = "Playing from Radio",
            autoMixEnabled = true,
        )
        PlaybackQueueStore.setLoadingRadio(generation, true)
        if (openPlayer) {
            setPlayerExpanded(true)
        }

        radioFetchJob = viewModelScope.launch {
            try {
                val radioTracks = YtmRepository.fetchRadioQueue(track.id)
                PlaybackQueueStore.appendTracks(generation, radioTracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PlaybackQueueStore.setLoadingRadio(generation, false)
            }
        }
    }

    fun playCollection(
        tracks: List<FfiTrack>,
        startIndex: Int = 0,
        sourceLabel: String = "Playing from Playlist",
        openPlayer: Boolean = false,
        autoMixEnabled: Boolean = true,
    ) {
        if (tracks.isEmpty()) return
        val clamped = startIndex.coerceIn(0, tracks.lastIndex)
        if (SyncPlayManager.isGuestActive) {
            SyncPlayManager.requestGuestPlayTrack(tracks[clamped])
            if (openPlayer && PlaybackQueueStore.state.value.currentTrack != null) {
                setPlayerExpanded(true)
            }
            return
        }
        radioFetchJob?.cancel()
        playerConnection.playQueue(
            tracks = tracks,
            startIndex = clamped,
            sourceLabel = sourceLabel,
            autoMixEnabled = autoMixEnabled,
        )
        if (openPlayer) {
            setPlayerExpanded(true)
        }
    }

    fun onTopResultCardClicked(top: FfiTopResult) {
        persistActiveSearchQuery()
        when (top.kind) {
            FfiTopResultKind.ARTIST -> {
                val id = top.browseId ?: return
                openArtist(
                    browseId = id,
                    name = top.title,
                    subtitle = top.subtitle,
                    thumbnailUrl = top.thumbnailUrl,
                )
            }

            FfiTopResultKind.ALBUM -> {
                val id = top.browseId ?: return
                openCollection(
                    browseId = id,
                    isAlbumHint = true,
                    title = top.title,
                    subtitle = top.subtitle,
                    thumbnailUrl = top.thumbnailUrl,
                )
            }

            FfiTopResultKind.PLAYLIST -> {
                val id = top.browseId ?: return
                openCollection(
                    browseId = id,
                    isAlbumHint = false,
                    title = top.title,
                    subtitle = top.subtitle,
                    thumbnailUrl = top.thumbnailUrl,
                )
            }

            FfiTopResultKind.SONG -> {
                val track = top.track ?: return
                playSingleTrackWithRadio(track, openPlayer = true)
            }
        }
    }

    fun onTopResultQuickPlay(top: FfiTopResult, shuffle: Boolean) {
        persistActiveSearchQuery()
        radioFetchJob?.cancel()

        when (top.kind) {
            FfiTopResultKind.SONG -> {
                val track = top.track ?: return
                playSingleTrackWithRadio(track, openPlayer = true)
            }

            FfiTopResultKind.ARTIST -> {
                val immediate = buildList {
                    val seen = HashSet<String>()
                    top.featuredTracks.forEach { if (seen.add(it.id)) add(it) }
                    searchCoreState.value.results?.songs.orEmpty().forEach { if (seen.add(it.id)) add(it) }
                }
                if (immediate.isNotEmpty()) {
                    val queue = if (shuffle) immediate.shuffled() else immediate
                    playCollection(queue, startIndex = 0, sourceLabel = "Playing from ${top.title}", openPlayer = true)
                    return
                }
                val id = top.browseId ?: return
                radioFetchJob = viewModelScope.launch {
                    runCatching { YtmRepository.fetchArtistDetails(id) }
                        .onSuccess { artist ->
                            val queue = if (shuffle) artist.topSongs.shuffled() else artist.topSongs
                            if (queue.isNotEmpty()) {
                                playCollection(queue, startIndex = 0, sourceLabel = "Playing from ${artist.name}", openPlayer = true)
                            }
                        }
                        .onFailure { PlaybackQueueStore.setError(YtmRepository.formatError(it)) }
                }
            }

            FfiTopResultKind.ALBUM, FfiTopResultKind.PLAYLIST -> {
                val id = top.browseId ?: return
                val sourcePrefix = if (top.kind == FfiTopResultKind.ALBUM) "Playing from Album" else "Playing from Playlist"
                radioFetchJob = viewModelScope.launch {
                    runCatching { YtmRepository.fetchCollection(id) }
                        .onSuccess { col ->
                            val queue = if (shuffle) col.tracks.shuffled() else col.tracks
                            if (queue.isNotEmpty()) {
                                playCollection(queue, startIndex = 0, sourceLabel = sourcePrefix, openPlayer = true)
                            }
                        }
                        .onFailure { PlaybackQueueStore.setError(YtmRepository.formatError(it)) }
                }
            }
        }
    }

    fun playArtistRadio(seedTrack: FfiTrack) {
        playSingleTrackWithRadio(seedTrack, openPlayer = true)
    }

    fun playNext(track: FfiTrack) {
        if (SyncPlayManager.isGuestActive) {
            SyncPlayManager.requestGuestPlayNext(track)
            return
        }
        if (PlaybackQueueStore.state.value.currentTrack == null) {
            playSingleTrackWithRadio(track, openPlayer = false)
            return
        }
        PlaybackQueueStore.insertNext(track)
        toastState.value = "Playing \"${track.title}\" next"
    }

    fun addToQueue(track: FfiTrack) {
        if (SyncPlayManager.isGuestActive) {
            SyncPlayManager.requestGuestAddToQueue(track)
            return
        }
        if (PlaybackQueueStore.state.value.currentTrack == null) {
            playSingleTrackWithRadio(track, openPlayer = false)
            return
        }
        PlaybackQueueStore.addToQueue(track)
        toastState.value = "Added \"${track.title}\" to queue"
    }

    fun toggleLikeTrack(track: FfiTrack) {
        viewModelScope.launch {
            val liked = localStorage.toggleLikedTrack(track)
            toastState.value = if (liked) "Added to Liked Songs" else "Removed from Liked Songs"
        }
    }

    fun toggleLikeCurrentTrack() {
        val track = PlaybackQueueStore.state.value.currentTrack ?: return
        toggleLikeTrack(track)
    }

    fun createLocalPlaylist(name: String, initialTrack: FfiTrack? = null) {
        viewModelScope.launch {
            val created = localStorage.createPlaylist(name, initialTrack)
            toastState.value = if (initialTrack != null) {
                "Added to \"${created.name}\""
            } else {
                "Created playlist \"${created.name}\""
            }
        }
    }

    fun deleteLocalPlaylist(playlistId: String) {
        viewModelScope.launch {
            localStorage.deletePlaylist(playlistId)
            navigationState.update { nav ->
                nav.copy(detailStack = nav.detailStack.filterNot { it is DetailPage.LocalMix && it.id == playlistId })
            }
            toastState.value = "Playlist deleted"
        }
    }

    fun addTrackToPlaylist(playlistId: String, playlistName: String, track: FfiTrack) {
        viewModelScope.launch {
            val added = localStorage.addTrackToPlaylist(playlistId, track)
            toastState.value = if (added) {
                "Saved to \"$playlistName\""
            } else {
                "Already in \"$playlistName\""
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        viewModelScope.launch {
            localStorage.removeTrackFromPlaylist(playlistId, trackId)
            toastState.value = "Removed from playlist"
        }
    }

    fun toggleSaveCollection(
        browseId: String,
        isAlbum: Boolean,
        title: String,
        subtitle: String,
        thumbnailUrl: String?,
    ) {
        viewModelScope.launch {
            val saved = localStorage.toggleSavedCollection(
                SavedCollection(
                    browseId = browseId,
                    isAlbum = isAlbum,
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = thumbnailUrl,
                    savedAtMs = System.currentTimeMillis(),
                ),
            )
            toastState.value = if (saved) "Saved to Library" else "Removed from Library"
        }
    }

    fun goToArtistForTrack(track: FfiTrack) {
        val browseId = track.artistBrowseId
        val artistName = track.artists.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: track.artistLine.split(",", "&", "•").firstOrNull()?.trim().orEmpty()
        setPlayerExpanded(false)
        if (!browseId.isNullOrBlank()) {
            openArtist(
                browseId = browseId,
                name = artistName.ifBlank { track.title },
            )
        } else if (artistName.isNotBlank()) {
            navigationState.update {
                it.copy(
                    activeTab = AppTab.SEARCH,
                    detailStack = emptyList(),
                )
            }
            onHistoryItemClicked(artistName)
        }
    }

    fun playQueueIndex(index: Int) {
        playerConnection.playQueueIndex(index)
    }

    fun shuffleQueue() {
        if (SyncPlayManager.isGuestActive) {
            SyncPlayManager.notifyGuestShuffleBlocked()
            return
        }
        PlaybackQueueStore.shuffleUpcoming()
    }

    fun toggleRepeatOne() {
        playerConnection.toggleRepeatOne()
    }

    fun togglePlayPause() {
        playerConnection.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playerConnection.seekTo(positionMs)
    }

    fun seekByDelta(deltaMs: Long) {
        playerConnection.seekByDelta(deltaMs)
    }

    fun skipToNext() {
        playerConnection.skipToNext()
    }

    fun skipToPrevious() {
        playerConnection.skipToPrevious()
    }

    fun setPlayerExpanded(expanded: Boolean) {
        if (expanded && PlaybackQueueStore.state.value.currentTrack == null) return
        navigationState.update {
            it.copy(
                isPlayerExpanded = expanded,
                isDrawerExpanded = if (expanded) it.isDrawerExpanded else false,
            )
        }
        if (!expanded) {
            playerConnection.setHighFrequencyPolling(false)
        }
    }

    fun setDrawerExpanded(expanded: Boolean, tab: Int? = null) {
        if (expanded && PlaybackQueueStore.state.value.currentTrack == null) return
        navigationState.update {
            it.copy(
                isPlayerExpanded = if (expanded) true else it.isPlayerExpanded,
                isDrawerExpanded = expanded,
                drawerTab = tab ?: it.drawerTab,
            )
        }
    }

    fun setDrawerTab(tab: Int) {
        navigationState.update { it.copy(drawerTab = tab.coerceIn(0, 1)) }
    }

    fun setKaraokePollingActive(active: Boolean) {
        playerConnection.setHighFrequencyPolling(active)
    }

    fun selectLibraryFilter(filter: String) {
        libraryFilterState.update { (current, isGrid) ->
            (if (current == filter) null else filter) to isGrid
        }
    }

    fun toggleLibraryGridView() {
        libraryFilterState.update { (filter, isGrid) ->
            filter to !isGrid
        }
    }

    fun selectLyricsProvider(index: Int) {
        lyricsState.update {
            it.copy(
                selectedSourceIndex = index,
                enrichment = null,
                isTranslating = false,
            )
        }
        val state = lyricsState.value
        val trackId = state.trackId ?: return
        val source = state.activeSource ?: return
        enrichLyricsSource(trackId, source)
    }

    fun dismissPlaybackError() {
        PlaybackQueueStore.clearError()
    }

    fun dismissToast() {
        toastState.value = null
    }

    fun openSettings() {
        navigationState.update { it.copy(isSettingsOpen = true, isPlayerExpanded = false, isDrawerExpanded = false) }
        playerConnection.syncEqualizer()
        refreshStorageStats()
    }

    fun closeSettings() {
        navigationState.update { it.copy(isSettingsOpen = false) }
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            storageStatsState.update { it.copy(isCalculating = true) }
            val app = getApplication<Application>()
            val cacheBytes = AudioCacheManager.computeCacheSizeBytes(app)
            val downloadBytes = OfflineDownloadManager.computeDownloadsSizeBytes(app)
            storageStatsState.value = StorageStats(
                streamCacheBytes = cacheBytes,
                downloadsBytes = downloadBytes,
                isCalculating = false,
            )
        }
    }

    fun setAudioQuality(quality: AudioQualityPref) {
        viewModelScope.launch {
            localStorage.setAudioQuality(quality)
        }
    }

    fun setVolumeNormalizationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            localStorage.setVolumeNormalizationEnabled(enabled)
        }
    }

    fun setStreamCacheLimitMb(limitMb: Int) {
        viewModelScope.launch {
            localStorage.setStreamCacheLimitMb(limitMb)
            AudioCacheManager.updateLimitMb(getApplication(), limitMb)
            refreshStorageStats()
        }
    }

    fun clearStreamCache() {
        viewModelScope.launch {
            AudioCacheManager.clearCache(getApplication())
            refreshStorageStats()
            toastState.value = "Stream cache cleared"
        }
    }

    fun setBluetoothAutoResumeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            localStorage.setBluetoothAutoResumeEnabled(enabled)
        }
    }

    fun setAppLanguage(languageCode: String) {
        viewModelScope.launch {
            localStorage.setAppLanguage(languageCode)
        }
    }

    fun setSyncDisplayName(displayName: String) {
        viewModelScope.launch {
            localStorage.setSyncDisplayName(displayName)
        }
    }

    fun setCustomSyncServerUrl(rawUrl: String): Result<String> {
        val validated = SyncPlayManager.validateCustomServerUrl(rawUrl)
        validated.onSuccess { normalized ->
            viewModelScope.launch {
                localStorage.setCustomSyncServerUrl(normalized)
            }
        }
        return validated
    }

    fun createSyncRoom(
        displayName: String,
        allowGuestControl: Boolean,
        allowGuestQueue: Boolean,
    ) {
        val trimmedName = displayName.trim()
        viewModelScope.launch {
            localStorage.setSyncDisplayName(trimmedName)
        }
        val customServer = uiState.value.settings.settings.customSyncServerUrl.trim().takeIf { it.isNotEmpty() }
        SyncPlayManager.createRoom(
            context = getApplication(),
            displayName = trimmedName,
            allowGuestControl = allowGuestControl,
            allowGuestQueue = allowGuestQueue,
            customServerUrl = customServer,
        )
    }

    fun joinSyncRoom(codeOrLink: String, displayName: String) {
        val trimmedName = displayName.trim()
        viewModelScope.launch {
            localStorage.setSyncDisplayName(trimmedName)
        }
        val customServer = uiState.value.settings.settings.customSyncServerUrl.trim().takeIf { it.isNotEmpty() }
        SyncPlayManager.joinRoom(
            context = getApplication(),
            rawCodeOrLink = codeOrLink,
            displayName = trimmedName,
            customServerUrl = customServer,
        )
    }

    fun leaveSyncRoom(endRoom: Boolean) {
        SyncPlayManager.leaveRoom(endRoom = endRoom)
    }

    fun updateSyncPermissions(allowGuestControl: Boolean, allowGuestQueue: Boolean) {
        SyncPlayManager.updateHostPermissions(
            allowGuestControl = allowGuestControl,
            allowGuestQueue = allowGuestQueue,
        )
    }

    fun forceSyncResync() {
        SyncPlayManager.forceResync()
    }

    fun dismissSyncToastFeedback() {
        SyncPlayManager.dismissToastFeedback()
    }

    fun clearSyncErrorFeedback() {
        SyncPlayManager.clearErrorFeedback()
    }

    fun showToast(message: String) {
        toastState.value = message
    }

    fun syncEqualizer() {
        playerConnection.syncEqualizer()
    }

    fun updateEqualizerConfig(
        enabled: Boolean,
        bandLevelsMb: List<Int>,
        bassBoostStrength: Int,
    ) {
        viewModelScope.launch {
            localStorage.setEqualizerConfig(
                enabled = enabled,
                bandLevelsMb = bandLevelsMb,
                bassBoostStrength = bassBoostStrength,
            )
        }
    }

    fun downloadTrack(track: FfiTrack) {
        if (uiState.value.isTrackDownloaded(track.id)) {
            toastState.value = "Already downloaded"
            return
        }
        if (OfflineDownloadManager.isDownloading(track.id)) {
            toastState.value = "Download already in progress"
            return
        }
        toastState.value = "Downloading \"${track.title}\"…"
        OfflineDownloadManager.enqueueDownload(getApplication(), track) { result ->
            viewModelScope.launch {
                refreshStorageStats()
                result.onSuccess {
                    toastState.value = "Downloaded \"${track.title}\""
                }.onFailure { err ->
                    toastState.value = "Download failed: ${YtmRepository.formatError(err)}"
                }
            }
        }
    }

    fun downloadTracksBatch(tracks: List<FfiTrack>) {
        val pending = tracks
            .distinctBy { it.id }
            .filterNot { uiState.value.isTrackDownloaded(it.id) || OfflineDownloadManager.isDownloading(it.id) }
        if (pending.isEmpty()) {
            toastState.value = "All songs are already downloaded"
            return
        }
        toastState.value = if (pending.size == 1) {
            "Downloading 1 song…"
        } else {
            "Downloading ${pending.size} songs…"
        }
        OfflineDownloadManager.enqueueBatch(getApplication(), pending) { succeeded, failed ->
            viewModelScope.launch {
                refreshStorageStats()
                toastState.value = when {
                    succeeded > 0 && failed == 0 ->
                        if (succeeded == 1) "Downloaded 1 song" else "Downloaded $succeeded songs"

                    succeeded > 0 && failed > 0 ->
                        "Downloaded $succeeded songs ($failed failed)"

                    failed > 0 -> "Download failed"
                    else -> null
                }
            }
        }
    }

    fun cancelDownload(videoId: String) {
        OfflineDownloadManager.cancelDownload(getApplication(), videoId)
        toastState.value = "Download canceled"
    }

    fun removeDownload(track: FfiTrack) {
        viewModelScope.launch {
            OfflineDownloadManager.removeDownload(getApplication(), track.id)
            refreshStorageStats()
            toastState.value = "Removed download for \"${track.title}\""
        }
    }

    fun deleteAllDownloads() {
        viewModelScope.launch {
            OfflineDownloadManager.deleteAllDownloads(getApplication())
            refreshStorageStats()
            toastState.value = "All downloads deleted"
        }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        val safe = minutes.coerceIn(1, 480)
        playerConnection.setSleepTimerMinutes(safe)
        toastState.value = "Sleep timer set for $safe min"
    }

    fun setSleepTimerEndOfTrack() {
        playerConnection.setSleepTimerEndOfTrack()
        toastState.value = "Playback will pause after this song"
    }

    fun cancelSleepTimer() {
        playerConnection.cancelSleepTimer()
        toastState.value = "Sleep timer turned off"
    }

    private fun loadLyricsFor(track: FfiTrack) {
        lyricsJob?.cancel()
        enrichmentJob?.cancel()
        lyricsState.value = LyricsUiState(trackId = track.id, isLoading = true)
        lyricsJob = viewModelScope.launch {
            try {
                // Offline-first lyrics check: instant synced lyrics in Airplane Mode or repeat plays
                val cached = OfflineLyricsCache.load(getApplication(), track.id)
                val result = if (cached != null && cached.sources.isNotEmpty()) {
                    cached
                } else {
                    val fetched = YtmRepository.fetchLyrics(track)
                    if (fetched.sources.isNotEmpty()) {
                        OfflineLyricsCache.save(getApplication(), track.id, fetched)
                    }
                    fetched
                }

                val nextState = LyricsUiState(
                    trackId = track.id,
                    isLoading = false,
                    lyrics = result,
                    selectedSourceIndex = 0,
                    enrichment = null,
                    isTranslating = false,
                    errorMessage = null,
                )
                lyricsState.value = nextState
                nextState.activeSource?.let { source ->
                    enrichLyricsSource(track.id, source)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lyricsState.value = LyricsUiState(
                    trackId = track.id,
                    isLoading = false,
                    lyrics = null,
                    errorMessage = YtmRepository.formatError(e),
                )
            }
        }
    }

    /**
     * Runs batched Romaji/Latin transliteration + Indonesian translation asynchronously in the
     * background so original synced lyrics display immediately without waiting.
     */
    private fun enrichLyricsSource(trackId: String, source: FfiLyricsSource) {
        enrichmentJob?.cancel()
        if (source.lines.isEmpty()) return
        lyricsState.update { current ->
            if (current.trackId == trackId && current.activeSource?.providerKey == source.providerKey) {
                current.copy(isTranslating = true)
            } else {
                current
            }
        }
        enrichmentJob = viewModelScope.launch {
            val enriched = LyricsTranslator.enrich(
                context = getApplication(),
                videoId = trackId,
                source = source,
                persistOffline = uiState.value.isTrackDownloaded(trackId),
            )
            lyricsState.update { current ->
                if (current.trackId == trackId && current.activeSource?.providerKey == source.providerKey) {
                    current.copy(enrichment = enriched, isTranslating = false)
                } else {
                    current
                }
            }
        }
    }

    override fun onCleared() {
        playerConnection.release()
        super.onCleared()
    }

    private data class ContentBundle(
        val nav: NavigationUiState,
        val home: HomeUiState,
        val search: SearchUiState,
        val library: LibraryUiState,
        val toast: String?,
    )

    private data class MediaBundle(
        val queue: QueueState,
        val playback: PlaybackSnapshot,
        val lyrics: LyricsUiState,
        val colors: AlbumColors,
    )

    private data class ExtrasBundle(
        val downloads: DownloadsUiState,
        val settings: SettingsUiState,
    )

    private data class QualifiedPlayTick(
        val generation: Long,
        val track: FfiTrack?,
        val isPlaying: Boolean,
        val positionMs: Long,
    )

    companion object {
        private const val QUALIFIED_PLAY_MS = 10_000L
        private val DEFAULT_HOME_QUERIES = listOf(
            "top global music hits",
            "popular pop music hits",
            "trending chill music",
            "best viral songs mix",
        )
    }
}
