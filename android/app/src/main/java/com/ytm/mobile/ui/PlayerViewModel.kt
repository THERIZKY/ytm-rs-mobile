package com.ytm.mobile.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytm.mobile.data.LocalPlaylist
import com.ytm.mobile.data.LocalStorage
import com.ytm.mobile.data.SavedCollection
import com.ytm.mobile.data.YtmRepository
import com.ytm.mobile.ffi.FfiArtistDetails
import com.ytm.mobile.ffi.FfiCollectionDetails
import com.ytm.mobile.ffi.FfiLyrics
import com.ytm.mobile.ffi.FfiLyricsSource
import com.ytm.mobile.ffi.FfiSearchResults
import com.ytm.mobile.ffi.FfiStreamKind
import com.ytm.mobile.ffi.FfiTopResult
import com.ytm.mobile.ffi.FfiTopResultKind
import com.ytm.mobile.ffi.FfiTrack
import com.ytm.mobile.playback.PlaybackQueueStore
import com.ytm.mobile.playback.PlaybackSnapshot
import com.ytm.mobile.playback.PlayerConnection
import com.ytm.mobile.playback.QueueState
import com.ytm.mobile.ui.theme.AlbumColors
import com.ytm.mobile.ui.theme.DynamicPaletteExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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

enum class NowPlayingOverlay {
    CLOSED,
    PLAYER,
    QUEUE,
    LYRICS,
}

enum class SearchCategoryFilter {
    SONGS,
    VIDEOS,
    ALBUMS,
    ARTISTS,
    PLAYLISTS,
}

sealed interface DetailPage {
    data class LocalMix(
        val id: String,
        val title: String,
        val subtitle: String,
        val coverUrl: String?,
        val tracks: List<FfiTrack>,
        val isCustomPlaylist: Boolean = false,
    ) : DetailPage

    data class Artist(
        val browseId: String,
        val previewName: String,
        val previewSubtitle: String? = null,
        val previewThumbnailUrl: String? = null,
        val isLoading: Boolean = true,
        val details: FfiArtistDetails? = null,
        val errorMessage: String? = null,
    ) : DetailPage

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

data class HomeUiState(
    val selectedMood: String? = null,
    val quickPicks: List<FfiTrack> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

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

data class LibraryUiState(
    val selectedFilter: String? = null,
    val isGridView: Boolean = false,
    val recentTracks: List<FfiTrack> = emptyList(),
    val likedTracks: List<FfiTrack> = emptyList(),
    val customPlaylists: List<LocalPlaylist> = emptyList(),
    val savedCollections: List<SavedCollection> = emptyList(),
)

data class LyricsUiState(
    val trackId: String? = null,
    val isLoading: Boolean = false,
    val lyrics: FfiLyrics? = null,
    val selectedSourceIndex: Int = 0,
    val errorMessage: String? = null,
) {
    val activeSource: FfiLyricsSource?
        get() = lyrics?.sources?.getOrNull(selectedSourceIndex) ?: lyrics?.primary
}

data class NavigationUiState(
    val activeTab: AppTab = AppTab.HOME,
    val detailStack: List<DetailPage> = emptyList(),
    val nowPlayingOverlay: NowPlayingOverlay = NowPlayingOverlay.CLOSED,
) {
    val activeDetail: DetailPage?
        get() = detailStack.lastOrNull()
}

data class MainUiState(
    val navigation: NavigationUiState = NavigationUiState(),
    val home: HomeUiState = HomeUiState(),
    val search: SearchUiState = SearchUiState(),
    val library: LibraryUiState = LibraryUiState(),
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

    private var homeLoadJob: Job? = null
    private var searchJob: Job? = null
    private var lyricsJob: Job? = null
    private var paletteJob: Job? = null
    private var radioFetchJob: Job? = null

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

    val uiState: StateFlow<MainUiState> = combine(
        contentGroup,
        mediaGroup,
    ) { content, media ->
        MainUiState(
            navigation = content.nav,
            home = content.home,
            search = content.search,
            library = content.library,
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
        observeCurrentTrackChanges()
        loadInitialHomeFeed()
    }

    private fun observeCurrentTrackChanges() {
        viewModelScope.launch {
            PlaybackQueueStore.state
                .map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collect { track ->
                    if (track == null) {
                        lyricsJob?.cancel()
                        paletteJob?.cancel()
                        lyricsState.value = LyricsUiState()
                        albumColorsState.value = AlbumColors.Default
                    } else {
                        viewModelScope.launch {
                            localStorage.recordPlayedTrack(track)
                        }
                        loadLyricsFor(track)
                        extractPaletteFor(track)
                    }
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

    private fun loadInitialHomeFeed() {
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            homeState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val recent = localStorage.recentTracks.first()
                val tracks = if (recent.isNotEmpty()) {
                    runCatching { YtmRepository.fetchRadioQueue(recent.first().id) }
                        .getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                        ?: YtmRepository.search(DEFAULT_HOME_QUERY)
                } else {
                    YtmRepository.search(DEFAULT_HOME_QUERY)
                }
                homeState.update {
                    it.copy(
                        quickPicks = tracks,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                homeState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = YtmRepository.formatError(e),
                    )
                }
            }
        }
    }

    fun selectMood(mood: String) {
        val currentMood = homeState.value.selectedMood
        val nextMood = if (currentMood == mood) null else mood
        homeState.update { it.copy(selectedMood = nextMood, isLoading = true, errorMessage = null) }
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            try {
                val query = if (nextMood != null) {
                    "$nextMood music"
                } else {
                    DEFAULT_HOME_QUERY
                }
                val tracks = YtmRepository.search(query)
                homeState.update {
                    it.copy(
                        quickPicks = tracks,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                homeState.update {
                    it.copy(
                        isLoading = false,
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
                homeState.update { it.copy(isLoading = true, errorMessage = null) }
                try {
                    val tracks = YtmRepository.search("$mood music")
                    homeState.update { it.copy(quickPicks = tracks, isLoading = false) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    homeState.update {
                        it.copy(isLoading = false, errorMessage = YtmRepository.formatError(e))
                    }
                }
            }
        } else {
            loadInitialHomeFeed()
        }
    }

    fun selectTab(tab: AppTab) {
        navigationState.update {
            it.copy(
                activeTab = tab,
                detailStack = emptyList(),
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

    /**
     * Plays a single tapped track immediately by resetting any old queue and fetching a
     * matching Auto-Mix Radio queue (`RDAMVM<video_id>`) on [Dispatchers.IO] in the background.
     */
    fun playSingleTrackWithRadio(track: FfiTrack, openPlayer: Boolean = false) {
        persistActiveSearchQuery()
        radioFetchJob?.cancel()
        val generation = playerConnection.playQueue(
            tracks = listOf(track),
            startIndex = 0,
            sourceLabel = "Playing from Radio",
            autoMixEnabled = true,
        )
        PlaybackQueueStore.setLoadingRadio(generation, true)
        if (openPlayer) {
            setNowPlayingOverlay(NowPlayingOverlay.PLAYER)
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

    /**
     * Plays a whole Album, Playlist, Artist Top Songs, or Liked Songs list starting from [startIndex].
     */
    fun playCollection(
        tracks: List<FfiTrack>,
        startIndex: Int = 0,
        sourceLabel: String = "Playing from Playlist",
        openPlayer: Boolean = false,
    ) {
        if (tracks.isEmpty()) return
        radioFetchJob?.cancel()
        val clamped = startIndex.coerceIn(0, tracks.lastIndex)
        playerConnection.playQueue(
            tracks = tracks,
            startIndex = clamped,
            sourceLabel = sourceLabel,
            autoMixEnabled = true,
        )
        if (openPlayer) {
            setNowPlayingOverlay(NowPlayingOverlay.PLAYER)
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
        if (PlaybackQueueStore.state.value.currentTrack == null) {
            playSingleTrackWithRadio(track, openPlayer = false)
            return
        }
        PlaybackQueueStore.insertNext(track)
        toastState.value = "Playing \"${track.title}\" next"
    }

    fun addToQueue(track: FfiTrack) {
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
        setNowPlayingOverlay(NowPlayingOverlay.CLOSED)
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

    fun skipToNext() {
        playerConnection.skipToNext()
    }

    fun skipToPrevious() {
        playerConnection.skipToPrevious()
    }

    fun openNowPlaying() {
        if (PlaybackQueueStore.state.value.currentTrack != null) {
            setNowPlayingOverlay(NowPlayingOverlay.PLAYER)
        }
    }

    fun openQueueOverlay() {
        if (PlaybackQueueStore.state.value.currentTrack != null) {
            setNowPlayingOverlay(NowPlayingOverlay.QUEUE)
        }
    }

    fun openKaraokeLyrics() {
        if (PlaybackQueueStore.state.value.currentTrack != null) {
            setNowPlayingOverlay(NowPlayingOverlay.LYRICS)
        }
    }

    fun closeNowPlaying() {
        setNowPlayingOverlay(NowPlayingOverlay.CLOSED)
    }

    fun returnToPlayerFromSubOverlay() {
        setNowPlayingOverlay(NowPlayingOverlay.PLAYER)
    }

    private fun setNowPlayingOverlay(overlay: NowPlayingOverlay) {
        navigationState.update { it.copy(nowPlayingOverlay = overlay) }
        playerConnection.setHighFrequencyPolling(overlay == NowPlayingOverlay.LYRICS)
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
        lyricsState.update { it.copy(selectedSourceIndex = index) }
    }

    fun dismissPlaybackError() {
        PlaybackQueueStore.clearError()
    }

    fun dismissToast() {
        toastState.value = null
    }

    private fun loadLyricsFor(track: FfiTrack) {
        lyricsJob?.cancel()
        lyricsState.value = LyricsUiState(trackId = track.id, isLoading = true)
        lyricsJob = viewModelScope.launch {
            try {
                val result = YtmRepository.fetchLyrics(track)
                lyricsState.value = LyricsUiState(
                    trackId = track.id,
                    isLoading = false,
                    lyrics = result,
                    selectedSourceIndex = 0,
                    errorMessage = null,
                )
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

    companion object {
        private const val DEFAULT_HOME_QUERY = "top global music hits"
    }
}
