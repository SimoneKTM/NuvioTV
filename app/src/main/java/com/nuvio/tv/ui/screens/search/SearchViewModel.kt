package com.nuvio.tv.ui.screens.search

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.SearchHistoryDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.mood.MoodApiException
import com.nuvio.tv.data.remote.mood.MoodChip
import com.nuvio.tv.data.remote.mood.MoodFeedbackRequest
import com.nuvio.tv.data.remote.mood.MoodFilters
import com.nuvio.tv.data.remote.mood.MoodRemovedFilters
import com.nuvio.tv.data.remote.mood.MoodResult
import com.nuvio.tv.data.remote.mood.MoodSearchApi
import com.nuvio.tv.data.remote.mood.MoodSearchRequest
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.catalogRowStableKey
import com.nuvio.tv.domain.model.mergeCatalogPage
import com.nuvio.tv.domain.model.nextCatalogSkip
import com.nuvio.tv.domain.model.skipStep
import com.nuvio.tv.domain.model.stableKey
import com.nuvio.tv.domain.model.supportsExtra
import com.nuvio.tv.core.util.filterReleasedItems
import com.nuvio.tv.core.util.isUnreleased
import com.nuvio.tv.core.util.enabledAddonsNow
import com.nuvio.tv.core.util.enabledAnimeAddonsNow
import com.nuvio.tv.core.util.enabledExtraAddonsNow
import com.nuvio.tv.domain.repository.AddonRepository
import java.time.LocalDate
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL
import com.nuvio.tv.domain.repository.CatalogRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val addonRepository: AddonRepository,
    private val animeAddonRepository: com.nuvio.tv.domain.repository.AnimeAddonRepository,
    private val extraAddonRepository: com.nuvio.tv.domain.repository.ExtraAddonRepository,
    private val catalogRepository: CatalogRepository,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val searchHistoryDataStore: SearchHistoryDataStore,
    private val watchProgressRepository: com.nuvio.tv.domain.repository.WatchProgressRepository,
    private val watchedSeriesStateHolder: com.nuvio.tv.data.local.WatchedSeriesStateHolder,
    val posterOptions: com.nuvio.tv.ui.components.posteroptions.PosterOptionsController,
    private val searchIntentResolver: SearchIntentResolver,
    private val searchResultsCache: SearchResultsCache,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val moodSearchApi: MoodSearchApi,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    /** Saved focus state for restoring scroll/focus position after returning from details. */
    var savedFocusRowKey: String? = null
    var savedFocusItemIndex: Int = -1
    var savedResultsScrollPosition: Pair<Int, Int>? = null
    var hasSavedSearchFocus: Boolean = false

    private val _watchedMovieIds = MutableStateFlow<Set<String>>(emptySet())
    val watchedMovieIds: StateFlow<Set<String>> = _watchedMovieIds.asStateFlow()

    private fun normalizeDiscoverType(apiType: String): String {
        val lower = apiType.lowercase().trim()
        return when {
            lower == "movie" || "film" in lower || "movie" in lower -> "movie"
            lower == "series" || lower == "tv" || "series" in lower || "tv" in lower -> "tv"
            lower == "anime" || "anime" in lower -> "anime"
            else -> "altro"
        }
    }
    val watchedSeriesIds: StateFlow<Set<String>> = watchedSeriesStateHolder.fullyWatchedSeriesIds

    private val catalogsMap = linkedMapOf<String, CatalogRow>()
    private val catalogOrder = mutableListOf<String>()

    private var activeSearchJobs: List<Job> = emptyList()
    private var searchRunJob: Job? = null
    private var activeSearchQuery: String? = null
    private var searchGeneration = 0L
    private var discoverJob: Job? = null
    // Guard sincrono: discoverLoadingMore viene impostato solo dentro la
    // coroutine, quindi piu' card vicine al fondo possono superare il
    // controllo nello stesso frame e duplicare la richiesta.
    private var discoverLoadMoreInFlight = false
    // Ogni fetch riceve un token: solo il job piu' recente puo' azzerare il
    // guard. Senza token, il completion handler di un job cancellato sblocca
    // il flag mentre la richiesta nuova e' ancora in volo (richieste duplicate).
    private var discoverFetchGeneration = 0
    private var catalogRowsUpdateJob: Job? = null
    private var suggestionJob: Job? = null
    private var liveSearchJob: Job? = null
    private var recentSearchSaveJob: Job? = null
    private var lastRequestKey: String? = null
    private var lastCompletedRequestKey: String? = null
    /** Query key whose finished grid is waiting to be written to [searchResultsCache]. */
    private var pendingCacheRequestKey: String? = null
    private var pendingCacheGeneration = 0L
    private var cacheSaveJob: Job? = null
    private var hasRenderedFirstCatalog = false
    private var pendingCatalogResponses = 0
    /**
     * La griglia resta sullo shimmer finché TMDB non ha risolto l'intento:
     * i primi risultati pubblicati sono già nell'ordine giusto (Ted prima di
     * Teddy), senza mostrare l'ordine testuale per poi riordinarlo.
     */
    private var catalogRowsGateOpen = true
    private var searchIntentGate: CompletableDeferred<Unit>? = null
    private var hideUnreleasedContent = false
    private var searchIncludeExtraTab = true
    private var searchIncludeAnimeTab = true
    private var animeTabVisible = true
    private var moodSearchJob: Job? = null
    private var moodFiltersJob: Job? = null
    private var moodRemovedFilters = MoodRemovedFilters()
    private var lastMoodSubmittedQuery: String? = null
    private var moodGeneration = 0L

    /** Anime results require both the search toggle and a visible Anime tab. */
    private val includeAnimeAddons: Boolean
        get() = searchIncludeAnimeTab && animeTabVisible
    private var savedDiscoverKey: String? = null

    private companion object {
        /**
         * Valori che alcuni addon mettono tra le opzioni "genre" ma che non
         * sono generi veri ("None" nei cataloghi Top 10, "All", ecc.).
         */
        val DISCOVER_GENRE_PLACEHOLDERS = setOf(
            "none", "nessuno", "n/a", "na", "all", "any", "qualsiasi", "tutti"
        )

        /**
         * Cataloghi "Top 10" dell'addon FlixPatrol: nascosti da Scopri in
         * entrambe le tipologie (Film e Serie TV). Restano visibili gli altri.
         */
        val HIDDEN_DISCOVER_CATALOG_NAMES = setOf(
            "top 10 netflix",
            "top 10 disney+",
            "top 10 apple tv+",
            "top 10 prime video",
            "top 10 paramount+",
            "top 10 hbo max"
        )

        /**
         * Suggestions used to start catalog queries 100 ms before live search, so the same query
         * was fetched twice in parallel (suggestions + search) and the addon could answer the
         * real search seconds late. Keep this well above the live-search debounce: when live
         * search starts it cancels the suggestion job before any network call leaves the app.
         */
        const val SUGGESTION_DEBOUNCE_MS = 900L

        /**
         * Live search fires while typing, but each run fans out to every enabled addon catalog.
         * A TV remote sends a key roughly every 400-700 ms; 450 ms coalesces a typed word into
         * one run without making the first results feel delayed.
         */
        const val LIVE_SEARCH_DEBOUNCE_MS = 450L

        /** Quiet time after the last row update before the completed search is cached. */
        const val SEARCH_CACHE_SETTLE_MS = 900L

        const val MAX_SUGGESTIONS = 8
        const val MAX_RECENT_SEARCHES = 8
        /**
         * A search is written to history only after the query stays settled:
         * intermediate live-search prefixes ("de", "dex", "dext") must not be
         * recorded while the user is still typing "dextr".
         */
        const val RECENT_SEARCH_SETTLE_MS = 600L

        /**
         * OkHttp alone allows 30s connect / 60s read. One dead addon used to hold
         * isSearching (and the full-screen skeleton) until that budget expired.
         * Live addons answer in 0.4-4s, so 8s already covers a loaded provider.
         */
        const val SEARCH_PER_CATALOG_TIMEOUT_MS = 8_000L

        /**
         * A timed-out catalog gets a single retry, not two: three 12s attempts
         * turned one slow addon into a 36s wait for the exact title. 429/5xx keep
         * the full retry budget because there the failure is explicit and fast.
         */
        const val SEARCH_TIMEOUT_MAX_ATTEMPTS = 2

        /**
         * Addons such as the Anime one throttle bursts with HTTP 429: without a
         * retry their row simply never showed up for the current query, and the
         * user had to delete and retype letters to get those results. Base
         * searches get two retries, franchise expansions one, so a rate-limited
         * addon still lands while the query stays the same.
         */
        const val SEARCH_MAX_ATTEMPTS = 3
        const val SEARCH_EXPANSION_MAX_ATTEMPTS = 2
        const val SEARCH_RETRY_FIRST_DELAY_MS = 900L
        const val SEARCH_RETRY_SECOND_DELAY_MS = 2_200L

        /**
         * Easy Catalogs occasionally takes longer than the 8 s per-catalog
         * budget. When it times out the textual search leaves a hole that only
         * the anime addon fills, even though TMDB already resolved the saga.
         * After the base pass, fetch those missing titles from the catalogs
         * that failed. The cap and the shared semaphore keep this a recovery
         * path, not a second fan-out that triggers 429.
         */
        const val SEARCH_FALLBACK_MAX_TITLES = 4
        const val SEARCH_FALLBACK_INTENT_WAIT_MS = 3_000L
        const val SEARCH_FALLBACK_TITLE_TIMEOUT_MS = 5_000L
        const val SEARCH_FALLBACK_TOTAL_TIMEOUT_MS = 12_000L

        /** Slider/filtri Ispirazione: una sola richiesta dopo una raffica di tocchi. */
        const val MOOD_FILTER_DEBOUNCE_MS = 350L
        /**
         * Attesa breve prima della richiesta semantica: il titolo viene risolto
         * in parallelo e una ricerca di titolo non deve mai chiamare il servizio
         * mood né mostrare il suo footer di caricamento.
         */
        const val MOOD_DIRECT_LOOKUP_GRACE_MS = 350L
        const val MOOD_RESULT_LIMIT = 60
        const val MAX_MOOD_ADDON_CANDIDATES = 6
        const val MAX_NORMAL_RECOMMENDATION_QUERIES = 2
        /** Attesa massima del gate intento prima di risolvere i candidati semantici. */
        const val MOOD_INTENT_GATE_TIMEOUT_MS = 8_000L
    }

    init {
        posterOptions.bind(viewModelScope)
        viewModelScope.launch {
            watchProgressRepository.observeWatchedMovieIds()
                .collect { ids -> _watchedMovieIds.value = ids }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.discoverLocation.distinctUntilChanged().collectLatest { location ->
                _uiState.update { it.copy(discoverLocation = location) }
                if (location == DiscoverLocation.OFF) {
                    discoverJob?.cancel()
                    discoverJob = null
                    _uiState.update {
                        it.copy(
                            discoverInitialized = false,
                            discoverLoading = false,
                            discoverResults = emptyList(),
                            discoverAllResults = emptyList(),
                            discoverAvailableGenres = emptyList(),
                            discoverNextSkip = 0
                        )
                    }
                }
            }
        }
        // Combine all layout preference flows into a single collector to reduce coroutine overhead
        viewModelScope.launch {
            combine(
                layoutPreferenceDataStore.posterCardWidthDp,
                layoutPreferenceDataStore.posterLabelsEnabled,
                layoutPreferenceDataStore.posterCardHeightDp,
                layoutPreferenceDataStore.posterCardCornerRadiusDp
            ) { widthDp, labelsEnabled, heightDp, cornerRadiusDp ->
                LayoutPrefs(widthDp, labelsEnabled, heightDp, cornerRadiusDp)
            }.collectLatest { prefs ->
                _uiState.update {
                    it.copy(
                        posterCardWidthDp = prefs.widthDp,
                        posterLabelsEnabled = prefs.labelsEnabled,
                        posterCardHeightDp = prefs.heightDp,
                        posterCardCornerRadiusDp = prefs.cornerRadiusDp
                    )
                }
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.catalogTypeSuffixEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(catalogTypeSuffixEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.hideUnreleasedContent.collectLatest { enabled ->
                hideUnreleasedContent = enabled
                scheduleCatalogRowsUpdate()
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.searchIncludeExtraTab.collectLatest { enabled ->
                searchIncludeExtraTab = enabled
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.animeTabVisible.collectLatest { visible ->
                // Hiding the Anime tab also removes anime results from search/discover,
                // otherwise the "hidden" tab content would still leak here.
                animeTabVisible = visible
                scheduleCatalogRowsUpdate()
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.searchIncludeAnimeTab.collectLatest { enabled ->
                searchIncludeAnimeTab = enabled
            }
        }
        viewModelScope.launch {
            searchHistoryDataStore.recentSearches.collectLatest { recent ->
                _uiState.update { it.copy(recentSearches = recent.take(MAX_RECENT_SEARCHES)) }
            }
        }
        viewModelScope.launch {
            combine(
                addonRepository.getInstalledAddons(),
                animeAddonRepository.getInstalledAnimeAddons(),
                extraAddonRepository.getInstalledExtraAddons()
            ) { regular, anime, extra ->
                (regular + anime + extra)
                    .map { "${it.id}|${it.enabled}" }
                    .sorted()
            }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    val wasDiscoverInitialized = _uiState.value.discoverInitialized
                    discoverJob?.cancel()
                    discoverJob = null
                    _uiState.update {
                        it.copy(
                            discoverInitialized = false,
                            discoverLoading = wasDiscoverInitialized,
                            discoverLoadingMore = false,
                            discoverResults = emptyList(),
                            discoverAllResults = emptyList(),
                            discoverAvailableGenres = emptyList(),
                            discoverNextSkip = 0,
                            discoverHasMore = true
                        )
                    }
                    val addons = mutableListOf<Addon>()
                    addons.addAll(addonRepository.enabledAddonsNow())
                    if (searchIncludeAnimeTab) {
                        addons.addAll(animeAddonRepository.enabledAnimeAddonsNow())
                    }
                    if (searchIncludeExtraTab) {
                        addons.addAll(extraAddonRepository.enabledExtraAddonsNow())
                    }
                    _uiState.update { it.copy(installedAddons = addons) }
                    if (wasDiscoverInitialized) {
                        ensureDiscoverLoaded()
                    }
                }
        }
    }

    private data class LayoutPrefs(
        val widthDp: Int,
        val labelsEnabled: Boolean,
        val heightDp: Int,
        val cornerRadiusDp: Int
    )

    fun ensureDiscoverLoaded() {
        val state = _uiState.value
        if (state.discoverLocation == DiscoverLocation.OFF) return
        if (state.discoverInitialized || state.discoverLoading) return
        viewModelScope.launch { loadDiscoverCatalogs() }
    }

    private fun onDiscoverTypeChanged(type: String) {
        val state = _uiState.value
        val catalog = state.discoverCatalogs.firstOrNull { it.type == type }
            ?: state.discoverCatalogs.firstOrNull()
        savedDiscoverKey = catalog?.key
        _uiState.update {
            it.copy(
                selectedDiscoverType = type,
                selectedDiscoverCatalogKey = catalog?.key,
                selectedDiscoverGenre = null,
                discoverResults = emptyList(),
                discoverAllResults = emptyList(),
                discoverAvailableGenres = catalog?.genres.orEmpty(),
                discoverNextSkip = 0,
                discoverHasMore = true,
                discoverLoading = true
            )
        }
        fetchDiscoverContent(reset = true)
    }

    private fun onDiscoverCatalogChanged(catalogKey: String) {
        savedDiscoverKey = catalogKey
        val catalog = _uiState.value.discoverCatalogs.find { it.key == catalogKey }
        _uiState.update {
            it.copy(
                selectedDiscoverCatalogKey = catalogKey,
                selectedDiscoverGenre = null,
                discoverResults = emptyList(),
                discoverAllResults = emptyList(),
                discoverAvailableGenres = catalog?.genres.orEmpty(),
                discoverNextSkip = 0,
                discoverHasMore = true,
                discoverLoading = true,
                selectedDiscoverType = catalog?.type ?: it.selectedDiscoverType
            )
        }
        fetchDiscoverContent(reset = true)
    }

    private fun onDiscoverGenreChanged(genre: String?) {
        val state = _uiState.value
        val catalog = state.discoverCatalogs.find { it.key == state.selectedDiscoverCatalogKey }
        val serverGenres = catalog?.genres.orEmpty()

        // Catalogo senza extra "genre": il filtro viene applicato ai contenuti
        // già caricati, senza rimandare la stessa pagina al server.
        if (catalog != null && serverGenres.isEmpty()) {
            _uiState.update {
                it.copy(
                    selectedDiscoverGenre = genre,
                    discoverResults = filterDiscoverByGenre(it.discoverAllResults, genre)
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                selectedDiscoverGenre = genre,
                discoverResults = emptyList(),
                discoverAllResults = emptyList(),
                discoverAvailableGenres = serverGenres,
                discoverNextSkip = 0,
                discoverHasMore = true,
                discoverLoading = true
            )
        }
        fetchDiscoverContent(reset = true)
    }

    private fun loadMoreDiscoverResults() {
        val state = _uiState.value
        if (state.discoverLoading || state.discoverLoadingMore || !state.discoverHasMore ||
            state.discoverLoadMoreError || discoverLoadMoreInFlight
        ) {
            android.util.Log.d(
                "SearchVM",
                "loadMore ignored inFlight=$discoverLoadMoreInFlight loading=${state.discoverLoading} " +
                    "loadingMore=${state.discoverLoadingMore} hasMore=${state.discoverHasMore} " +
                    "size=${state.discoverResults.size} nextSkip=${state.discoverNextSkip}"
            )
            return
        }
        discoverLoadMoreInFlight = true
        android.util.Log.d(
            "SearchVM",
            "loadMore start size=${state.discoverResults.size} nextSkip=${state.discoverNextSkip}"
        )
        fetchDiscoverContent(reset = false)
    }

    /**
     * Riprova manuale dopo un errore di paginazione (es. HTTP 429).
     * Non riparte da sola per non martellare l'addon.
     */
    private fun retryDiscoverLoadMore() {
        val state = _uiState.value
        if (discoverLoadMoreInFlight || state.discoverLoading || state.discoverLoadingMore) return
        _uiState.update {
            it.copy(
                discoverLoadMoreError = false,
                discoverHasMore = true
            )
        }
        discoverLoadMoreInFlight = true
        fetchDiscoverContent(reset = false)
    }

    private fun fetchDiscoverContent(reset: Boolean) {
        val generation = ++discoverFetchGeneration
        discoverJob?.cancel()
        discoverJob = viewModelScope.launch {
            val state = _uiState.value
            val selectedKey = state.selectedDiscoverCatalogKey ?: return@launch
            val catalog = state.discoverCatalogs.find { it.key == selectedKey } ?: return@launch
            val addons = state.installedAddons
            val addon = addons.find { it.id == catalog.addonId } ?: return@launch

            if (reset) {
                _uiState.update {
                    it.copy(discoverLoading = true, discoverLoadMoreError = false)
                }
            } else {
                _uiState.update { it.copy(discoverLoadingMore = true) }
            }

            // I cataloghi Stremio non usano sempre skipStep come passo reale:
            // AIOMetadata, per esempio, restituisce 20 elementi anche quando
            // pageSize è 50. Il prossimo offset è quindi quello restituito
            // dalla riga (skip + elementi ricevuti), non un multiplo fisso.
            val skip = if (reset) 0 else state.discoverNextSkip
            val serverGenres = catalog.genres
            val extraArgs = mutableMapOf<String, String>()
            // Il genere va al server solo se il catalogo lo dichiara davvero:
            // per gli altri il filtro è applicato ai risultati caricati.
            state.selectedDiscoverGenre
                ?.takeIf { it != "__default__" && serverGenres.isNotEmpty() }
                ?.let { extraArgs["genre"] = it }

            try {
                catalogRepository.getCatalog(
                    addonBaseUrl = catalog.addonBaseUrl,
                    addonId = catalog.addonId,
                    addonName = catalog.addonName,
                    catalogId = catalog.catalogId,
                    catalogName = catalog.catalogName,
                    type = catalog.apiType,
                    skip = skip,
                    skipStep = catalog.skipStep,
                    extraArgs = extraArgs,
                    supportsSkip = catalog.supportsSkip
                ).collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            val items = result.data.items
                                .filter { item -> _uiState.value.discoverLocation != DiscoverLocation.OFF }
                                .distinctBy { "${it.apiType}:${it.id}" }

                            _uiState.update { current ->
                                val previous = if (reset) emptyList() else current.discoverAllResults
                                val previousKeys = previous
                                    .mapTo(HashSet()) { "${it.apiType}:${it.id}" }
                                val fresh = items.filterNot {
                                    "${it.apiType}:${it.id}" in previousKeys
                                }
                                val allItems = previous + fresh

                                val availableGenres = if (serverGenres.isNotEmpty()) {
                                    serverGenres
                                } else {
                                    sanitizeDiscoverGenres(allItems.flatMap { it.genres })
                                }
                                // Se un genere ricavato dai risultati non esiste
                                // più (catalogo cambiato o pagina diversa), il
                                // filtro torna su "Tutti".
                                val requestedGenre = current.selectedDiscoverGenre
                                val effectiveGenre = requestedGenre?.takeIf { genre ->
                                    availableGenres.any { it.equals(genre, ignoreCase = true) }
                                }
                                val visible = if (serverGenres.isNotEmpty()) {
                                    allItems
                                } else {
                                    filterDiscoverByGenre(allItems, effectiveGenre)
                                }
                                // Una pagina che non porta nessun elemento nuovo
                                // significa che il catalogo ha smesso di avanzare.
                                val canAdvance = reset || fresh.isNotEmpty()
                                val nextSkip = result.data.nextSkip
                                    .takeIf { it > skip }
                                    ?: (skip + items.size)

                                current.copy(
                                    discoverResults = visible,
                                    discoverAllResults = allItems,
                                    discoverAvailableGenres = availableGenres,
                                    selectedDiscoverGenre = effectiveGenre,
                                    discoverNextSkip = nextSkip,
                                    discoverHasMore = result.data.hasMore && canAdvance,
                                    discoverLoadMoreError = false,
                                    discoverLoading = false,
                                    discoverLoadingMore = false
                                )
                            }
                        }
                        is NetworkResult.Error -> {
                            android.util.Log.e("SearchVM", "Discover fetch error: ${result.message}")
                            _uiState.update {
                                it.copy(
                                    discoverLoading = false,
                                    discoverLoadingMore = false,
                                    // Niente retry automatico: un 429 in loop
                                    // peggiora il rate limit e lascia i poster neri.
                                    discoverHasMore = if (reset) it.discoverHasMore else false,
                                    discoverLoadMoreError = true
                                )
                            }
                        }
                        NetworkResult.Loading -> {}
                    }
                }
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    android.util.Log.e("SearchVM", "Discover fetch exception", e)
                    _uiState.update {
                        it.copy(
                            discoverLoading = false,
                            discoverLoadingMore = false,
                            discoverHasMore = if (reset) it.discoverHasMore else false,
                            discoverLoadMoreError = true
                        )
                    }
                }
            }
        }
        discoverJob?.invokeOnCompletion {
            if (generation == discoverFetchGeneration) {
                android.util.Log.d("SearchVM", "discover fetch job completed, inFlight=false")
                discoverLoadMoreInFlight = false
            }
        }
    }

    /**
     * "None", "All" e simili sono segnaposto che alcuni addon mettono tra le
     * opzioni del genere: non sono filtri reali e vanno tolti dall'elenco.
     */
    private fun sanitizeDiscoverGenres(genres: List<String>): List<String> =
        genres.asSequence()
            .map { it.trim() }
            .filter { genre ->
                genre.isNotEmpty() && genre.lowercase() !in DISCOVER_GENRE_PLACEHOLDERS
            }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
            .toList()

    private fun filterDiscoverByGenre(
        items: List<MetaPreview>,
        genre: String?
    ): List<MetaPreview> {
        if (genre == null || genre == "__default__") return items
        return items.filter { item ->
            item.genres.any { itemGenre -> itemGenre.equals(genre, ignoreCase = true) }
        }
    }

    fun onEvent(event: SearchEvent) {
        when (event) {
            is SearchEvent.QueryChanged -> onQueryChanged(event.query)
            SearchEvent.SubmitSearch -> submitSearch()
            SearchEvent.ClearRecentSearches -> clearRecentSearches()
            is SearchEvent.LoadMoreCatalog -> loadMoreCatalogItems(
                catalogId = event.catalogId,
                addonId = event.addonId,
                type = event.type
            )
            SearchEvent.Retry -> {
                lastRequestKey = null
                lastCompletedRequestKey = null
                cancelSearchRun()
                performSearch(
                    uiState.value.submittedQuery.ifBlank { uiState.value.query },
                    bypassCache = true
                )
            }
            is SearchEvent.DiscoverTypeChanged -> onDiscoverTypeChanged(event.type)
            is SearchEvent.DiscoverCatalogChanged -> onDiscoverCatalogChanged(event.catalogKey)
            is SearchEvent.DiscoverGenreChanged -> onDiscoverGenreChanged(event.genre)
            SearchEvent.LoadMoreDiscoverResults -> loadMoreDiscoverResults()
            SearchEvent.RetryDiscoverLoadMore -> retryDiscoverLoadMore()
            is SearchEvent.MoodFiltersChanged -> onMoodFiltersChanged(event.filters)
            is SearchEvent.MoodDiscoveryChanged -> onMoodDiscoveryChanged(event.discovery)
            is SearchEvent.RemoveMoodChip -> onRemoveMoodChip(event.chip)
            is SearchEvent.MoodFiltersPanelChanged ->
                _uiState.update { it.copy(moodFiltersPanelVisible = event.visible) }
            is SearchEvent.MoodFeedbackRequested ->
                _uiState.update { it.copy(moodFeedbackTitle = event.result) }
            is SearchEvent.MoodFeedback -> sendMoodFeedback(event.result, event.status)
            SearchEvent.MoodRetry -> performMoodSearch()
            SearchEvent.MoodNoticeShown -> _uiState.update { it.copy(moodNotice = null) }
        }
    }

    private fun onQueryChanged(query: String) {
        // A typed query is a new search: the detail position saved for the
        // previous one must not restore focus/scroll over the new results.
        hasSavedSearchFocus = false
        // Drop a pending history write for a prefix of what is being typed now.
        cancelPendingRecentSearchSave()
        // The semantic layer describes the previous phrase: drop it while the
        // user types and let the next submit re-resolve it. In-flight mood
        // responses for the old query must not reorder the new results.
        moodFiltersJob?.cancel()
        moodSearchJob?.cancel()
        moodGeneration++
        _uiState.update {
            it.copy(
                moodLoading = false,
                moodHasSearched = false,
                moodCandidateTitles = emptyList(),
                // I chip scelti nella UI restano validi: i filtri non dipendono
                // dalla frase. Quelli estratti dal testo vecchio no.
                moodChips = it.moodChips.filter { chip -> chip.source == "ui" },
                moodSemanticQuery = "",
                moodPartnerActive = false
            )
        }
        _uiState.update {
            val trimmedInput = query.trim()
            it.copy(
                query = query,
                error = null,
                isSearching = false,
                // Keep whatever is on screen while a keystroke waits to run. Clearing here flashed
                // the no-results state on every letter, because on a remote each letter outlasts the
                // debounce. The screen renders skeleton rows for this window instead.
                catalogRows = if (trimmedInput.length < MIN_SEARCH_QUERY_LENGTH) emptyList() else it.catalogRows
            )
        }

        // Drop in-flight requests for the previous keystroke before scheduling the next run.
        cancelSearchRun()

        // Live search: results follow what you type, like mobile. Debounced because each run hits
        // every enabled addon catalog.
        liveSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length >= MIN_SEARCH_QUERY_LENGTH) {
            liveSearchJob = viewModelScope.launch {
                kotlinx.coroutines.delay(LIVE_SEARCH_DEBOUNCE_MS)
                performSearch(query)
            }
        } else {
            // Emptying the field has to retire the submitted query too. Leaving it set kept the
            // screen in its results state with nothing to show, instead of falling back to recent
            // searches, until the screen was rebuilt by navigating away and back.
            performSearch(query)
        }

        fetchSuggestions(trimmed)
    }

    private fun fetchSuggestions(query: String) {
        suggestionJob?.cancel()

        if (query.length < MIN_SEARCH_QUERY_LENGTH) {
            _uiState.update { it.copy(suggestions = emptyList()) }
            return
        }

        // Don't show suggestions if the query already matches the submitted search
        if (query == _uiState.value.submittedQuery.trim() && _uiState.value.catalogRows.isNotEmpty()) {
            _uiState.update { it.copy(suggestions = emptyList()) }
            return
        }

        suggestionJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SUGGESTION_DEBOUNCE_MS)

            val addons = mutableListOf<Addon>()
            addons.addAll(addonRepository.enabledAddonsNow())
            if (includeAnimeAddons) {
                addons.addAll(animeAddonRepository.enabledAnimeAddonsNow())
            }
            if (searchIncludeExtraTab) {
                addons.addAll(extraAddonRepository.enabledExtraAddonsNow())
            }
            if (addons.isEmpty()) {
                return@launch
            }

            val allTargets = buildSearchTargets(addons)
            val firstAddonId = allTargets.firstOrNull()?.first?.id
            val searchTargets = if (firstAddonId != null) allTargets.filter { it.first.id == firstAddonId } else emptyList()
            if (searchTargets.isEmpty()) {
                _uiState.update { it.copy(suggestions = emptyList()) }
                return@launch
            }

            val collectedNames = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            val queryLower = query.lowercase()
            val suggestionJobs = searchTargets.map { (addon, catalog) ->
                launch {
                    try {
                        catalogRepository.getCatalog(
                            addonBaseUrl = addon.baseUrl,
                            addonId = addon.id,
                            addonName = addon.displayName,
                            catalogId = catalog.id,
                            catalogName = catalog.name,
                            type = catalog.apiType,
                            skip = 0,
                            skipStep = 100,
                            extraArgs = mapOf("search" to query),
                            supportsSkip = false
                        ).collect { result ->
                            if (result is NetworkResult.Success && _uiState.value.query.trim() == query) {
                                var added = false
                                result.data.items.forEach { item ->
                                    if (collectedNames.add(item.name)) added = true
                                }
                                // Push updated suggestions immediately as each addon responds
                                if (added) {
                                    val sorted = collectedNames
                                        .sortedWith(
                                            compareByDescending<String> { it.lowercase().startsWith(queryLower) }
                                                .thenBy { it.lowercase() }
                                        )
                                        .take(MAX_SUGGESTIONS)
                                    _uiState.update { it.copy(suggestions = sorted) }
                                }
                            }
                        }
                    } catch (_: Exception) {
                        // Ignore per-catalog errors for suggestions
                    }
                }
            }

            suggestionJobs.joinAll()
        }
    }

    private fun submitSearch() {
        // An explicit submit just skips the remaining debounce; the live run would land anyway.
        liveSearchJob?.cancel()
        val query = _uiState.value.query.trim()
        performSearch(query)
        // Barra unica: ogni invio chiede anche l'ordinamento semantico. Senza
        // testo e senza filtri non c'è nulla da interpretare, quindi si evita
        // una chiamata inutile al servizio.
        if (query.length >= MIN_SEARCH_QUERY_LENGTH || _uiState.value.moodFilters.activeCount > 0) {
            performMoodSearch()
        }
    }

    // ============================================================
    // Ricerca Ispirazione (mood)
    // ============================================================

    private fun onMoodFiltersChanged(filters: MoodFilters) {
        _uiState.update { it.copy(moodFilters = filters) }
        scheduleMoodSearch()
    }

    private fun onMoodDiscoveryChanged(discovery: Float) {
        _uiState.update { it.copy(moodDiscovery = discovery.coerceIn(0f, 1f)) }
        scheduleMoodSearch()
    }

    private fun scheduleMoodSearch() {
        moodFiltersJob?.cancel()
        val state = _uiState.value
        if (state.query.trim().length < MIN_SEARCH_QUERY_LENGTH &&
            state.moodFilters.activeCount == 0
        ) {
            moodSearchJob?.cancel()
            moodGeneration++
            _uiState.update {
                it.copy(
                    moodLoading = false,
                    moodHasSearched = false,
                    moodCandidateTitles = emptyList(),
                    moodResults = emptyList(),
                    moodChips = emptyList(),
                    moodSemanticQuery = "",
                    moodPartnerActive = false
                )
            }
            return
        }
        moodFiltersJob = viewModelScope.launch {
            delay(MOOD_FILTER_DEBOUNCE_MS)
            performMoodSearch()
        }
    }

    private fun submitMoodSearch() {
        liveSearchJob?.cancel()
        val query = _uiState.value.query.trim()
        if (query != lastMoodSubmittedQuery) {
            // Nuova frase: le soppressioni dei chip riguardavano il testo precedente.
            moodRemovedFilters = MoodRemovedFilters()
        }
        _uiState.update {
            it.copy(submittedQuery = query, error = null, isSearching = false)
        }
        // Keep the installed add-on catalogs as a useful fallback. The semantic
        // endpoint can return an empty list even when the query names a title
        // available from an add-on (or the mood service is temporarily stale).
        // The inspiration results remain preferred when they are available.
        performSearch(query)
        performMoodSearch()
    }

    /**
     * A query TMDB resolved to a concrete title/person is not a mood prompt.
     * Keep the semantic fallback (and its genre neighbours) out of that grid.
     * Explicit mood filters still win: selecting them is a deliberate request.
     */
    private fun isCurrentDirectLookup(query: String): Boolean {
        val state = _uiState.value
        if (state.moodFilters.activeCount > 0) return false
        val intent = state.searchIntent ?: return false
        return intent.isDirectLookup && intent.query.equals(query, ignoreCase = true)
    }

    private fun clearSemanticResults() {
        _uiState.update {
            it.copy(
                moodLoading = false,
                moodHasSearched = false,
                moodCandidateTitles = emptyList(),
                moodResults = emptyList(),
                moodChips = it.moodChips.filter { chip -> chip.source == "ui" },
                moodSemanticQuery = "",
                moodPartnerActive = false,
                moodError = null
            )
        }
    }

    private fun performMoodSearch() {
        moodFiltersJob?.cancel()
        moodSearchJob?.cancel()
        val generation = ++moodGeneration
        val state = _uiState.value
        val query = state.query.trim()
        if (isCurrentDirectLookup(query)) {
            clearSemanticResults()
            return
        }
        if (query != lastMoodSubmittedQuery) {
            if (lastMoodSubmittedQuery != null) {
                moodRemovedFilters = MoodRemovedFilters()
            }
            lastMoodSubmittedQuery = query
        }

        val request = MoodSearchRequest(
            query = query,
            filters = state.moodFilters,
            removedFilters = moodRemovedFilters,
            discovery = state.moodDiscovery,
            limit = MOOD_RESULT_LIMIT
        )
        _uiState.update {
            it.copy(
                moodError = null,
                submittedQuery = query
            )
        }

        moodSearchJob = viewModelScope.launch {
            // The title intent resolves in parallel with the base search. Give it
            // a moment before contacting the mood service: for a concrete title
            // this call is pure noise and its loading footer made the search look
            // slow for seconds.
            delay(MOOD_DIRECT_LOOKUP_GRACE_MS)
            if (generation != moodGeneration) return@launch
            if (isCurrentDirectLookup(query)) {
                clearSemanticResults()
                return@launch
            }
            _uiState.update { it.copy(moodLoading = true) }
            try {
                val response = moodSearchApi.search(request)
                if (generation != moodGeneration) return@launch
                if (isCurrentDirectLookup(query)) {
                    clearSemanticResults()
                    return@launch
                }
                val candidateTitles = response.results.map { it.title }
                    .normalizedMoodCandidateTitles(query)
                val candidateTypes = response.results.associate { result ->
                    searchNormalizeText(result.title) to if (result.mediaType.equals("movie", true)) {
                        ContentType.MOVIE
                    } else {
                        ContentType.SERIES
                    }
                }
                _uiState.update {
                    it.copy(
                        moodLoading = true,
                        moodResults = response.results,
                        moodCandidateTitles = candidateTitles,
                        moodChips = response.chips,
                        moodSemanticQuery = response.semanticQuery,
                        moodPartnerActive = response.partnerActive,
                        moodHasSearched = true,
                        moodError = null
                    )
                }
                // The service only supplies candidate titles. Resolve every visible
                // card against installed catalogs so posters, detail ids and playback
                // remain owned by the add-ons, just like standard search.
                searchMoodCandidatesInAddons(query, candidateTitles, candidateTypes)
                if (generation == moodGeneration) {
                    _uiState.update { it.copy(moodLoading = false) }
                }
                if (query.isNotEmpty()) {
                    scheduleRecentSearchSave(query)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != moodGeneration) return@launch
                if (isCurrentDirectLookup(query)) {
                    clearSemanticResults()
                    return@launch
                }
                android.util.Log.w("SearchVM", "mood search failed", error)
                // Supabase's mood endpoint is unavailable in some installs. The
                // local reserve uses TMDB recommendations for titles and discover
                // for the filters, so the cards shown still respect them.
                val fallbackCandidates = runCatching {
                    searchIntentResolver.localMoodCandidates(
                        query,
                        _uiState.value.moodFilters
                    )
                }.getOrDefault(emptyList())
                    .filter { it.type == ContentType.MOVIE || it.type == ContentType.SERIES }
                    .distinctBy { searchNormalizeText(it.displayTitle) }
                    .take(MAX_MOOD_ADDON_CANDIDATES)
                val fallbackTitles = fallbackCandidates.map { it.displayTitle }
                val fallbackTypes = fallbackCandidates.associate {
                    searchNormalizeText(it.displayTitle) to it.type!!
                }
                android.util.Log.w("SearchVM", "inspiration fallback query='$query' candidates=$fallbackTitles")
                _uiState.update {
                    it.copy(
                        moodLoading = fallbackTitles.isNotEmpty(),
                        moodResults = emptyList(),
                        moodCandidateTitles = fallbackTitles,
                        moodSemanticQuery = when {
                            fallbackTitles.isEmpty() -> ""
                            query.isNotBlank() -> "Titoli simili a $query"
                            else -> "Risultati per i filtri selezionati"
                        },
                        moodHasSearched = true,
                        moodError = if (fallbackTitles.isEmpty()) moodErrorMessage(error) else null
                    )
                }
                if (fallbackTitles.isNotEmpty()) {
                    searchMoodCandidatesInAddons(query, fallbackTitles, fallbackTypes)
                    if (generation == moodGeneration) _uiState.update { it.copy(moodLoading = false) }
                }
            }
        }
    }

    private fun Iterable<String>.normalizedMoodCandidateTitles(query: String): List<String> =
        asSequence()
            .map(String::trim)
            .filter { it.length >= MIN_SEARCH_QUERY_LENGTH }
            .filterNot { it.equals(query, ignoreCase = true) }
            .distinctBy(::searchNormalizeText)
            .take(MAX_MOOD_ADDON_CANDIDATES)
            .toList()

    private suspend fun searchMoodCandidatesInAddons(
        query: String,
        titles: List<String>,
        candidateTypes: Map<String, ContentType> = emptyMap()
    ) {
        // The intent can resolve while the mood response is in flight: do not
        // load semantic cards into a grid that is showing a concrete title.
        if (isCurrentDirectLookup(query)) return
        val searchGenerationForQuery = searchGeneration
        // During the intent pause no semantic card may slip into the catalog
        // rows: wait for the same gate the results grid waits for, then re-check
        // whether the query is a concrete title.
        searchIntentGate?.let { gate ->
            withTimeoutOrNull(MOOD_INTENT_GATE_TIMEOUT_MS) { gate.await() }
        }
        if (searchGeneration != searchGenerationForQuery) return
        if (isCurrentDirectLookup(query)) return
        // Mood and standard search start together. The mood service can fail
        // before performSearch has finished loading the enabled addon list, so
        // don't silently discard the fallback while installedAddons is empty.
        val addons = _uiState.value.installedAddons.ifEmpty {
            buildList {
                addAll(addonRepository.enabledAddonsNow())
                if (includeAnimeAddons) addAll(animeAddonRepository.enabledAnimeAddonsNow())
                if (searchIncludeExtraTab) addAll(extraAddonRepository.enabledExtraAddonsNow())
            }.also { loadedAddons ->
                _uiState.update { state ->
                    if (state.installedAddons.isEmpty()) state.copy(installedAddons = loadedAddons) else state
                }
            }
        }
        val targets = buildSearchTargets(addons)
        val candidateTitles = titles.normalizedMoodCandidateTitles(query)
        if (targets.isEmpty() || candidateTitles.isEmpty()) {
            android.util.Log.w(
                "SearchVM",
                "inspiration addon resolution skipped query='$query' addons=${addons.size} " +
                    "targets=${targets.size} candidates=${candidateTitles.size}"
            )
            return
        }

        android.util.Log.i(
            "SearchVM",
            "inspiration resolving ${candidateTitles.size} titles across ${targets.size} addon catalogs"
        )

        coroutineScope {
            val semaphore = Semaphore(permits = 2)
            candidateTitles.forEach { title ->
                val expectedType = candidateTypes[searchNormalizeText(title)]
                val compatibleTargets = targets.filter { (_, catalog) ->
                    expectedType == null || catalog.matchesSearchMediaType(expectedType)
                }
                compatibleTargets.forEach { (addon, catalog) ->
                    launch {
                        semaphore.withPermit {
                            android.util.Log.d(
                                "SearchVM",
                                "inspiration addon query title='$title' addon=${addon.displayName} catalog=${catalog.id}"
                            )
                            loadCatalog(
                                addon = addon,
                                catalog = catalog,
                                query = query,
                                generation = searchGenerationForQuery,
                                searchQuery = title,
                                reportErrors = false
                            )
                        }
                    }
                }
            }
        }
    }

    private fun moodErrorMessage(error: Throwable): String = when {
        error is MoodApiException && error.statusCode == 401 ->
            context.getString(R.string.search_mood_error_auth)
        error is MoodApiException && error.statusCode == 404 ->
            context.getString(R.string.search_mood_error_backend)
        else -> context.getString(R.string.search_mood_error_generic)
    }

    private fun onRemoveMoodChip(chip: MoodChip) {
        val state = _uiState.value
        if (chip.source == "ui") {
            // Un filtro scelto nella UI si toglie dalla UI, non con una
            // soppressione: il backend non deve mai nasconderlo.
            val filters = state.moodFilters
            val updated = when (chip.key) {
                "media_types" -> filters.copy(mediaTypes = filters.mediaTypes - chip.value)
                "genres" -> filters.copy(genres = filters.genres - chip.value)
                "cast" -> filters.copy(cast = filters.cast - chip.value)
                "series_status" -> filters.copy(seriesStatus = filters.seriesStatus - chip.value)
                "providers" -> filters.copy(providers = filters.providers - chip.value)
                "exclude_tags" -> filters.copy(excludeTags = filters.excludeTags - chip.value)
                "runtime_min", "runtime_max" -> filters.copy(runtimeMin = null, runtimeMax = null)
                "year_min", "year_max" -> filters.copy(yearMin = null, yearMax = null)
                "country" -> filters.copy(country = null)
                else -> filters
            }
            _uiState.update {
                it.copy(
                    moodFilters = updated,
                    moodChips = it.moodChips.filterNot { item -> item == chip }
                )
            }
        } else {
            // Chip estratto dalla frase: sopprime solo quel vincolo del parser.
            moodRemovedFilters = when (chip.key) {
                "runtime_min", "runtime_max" -> moodRemovedFilters.removeKey("runtime")
                "year_min", "year_max" -> moodRemovedFilters.removeKey("year")
                "media_types", "genres", "cast", "series_status", "providers", "exclude_tags" ->
                    moodRemovedFilters.removeValue(chip.key, chip.value)
                else -> moodRemovedFilters.removeKey(chip.key)
            }
            _uiState.update {
                it.copy(moodChips = it.moodChips.filterNot { item -> item == chip })
            }
        }
        performMoodSearch()
    }

    private fun sendMoodFeedback(result: MoodResult, status: String) {
        _uiState.update { it.copy(moodFeedbackTitle = null) }
        viewModelScope.launch {
            try {
                moodSearchApi.feedback(
                    MoodFeedbackRequest(
                        status = status,
                        tmdbId = result.tmdbId,
                        mediaType = result.mediaType
                    )
                )
                // Qualsiasi feedback esclude il titolo dalle proposte successive.
                _uiState.update {
                    it.copy(
                        moodResults = it.moodResults.filterNot { item -> item.id == result.id },
                        moodNotice = context.getString(R.string.search_mood_feedback_saved)
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("SearchVM", "mood feedback failed", error)
                _uiState.update {
                    it.copy(moodNotice = context.getString(R.string.search_mood_feedback_error))
                }
            }
        }
    }

    private fun clearRecentSearches() {
        viewModelScope.launch {
            searchHistoryDataStore.clearRecentSearches()
        }
    }

    private fun cancelPendingRecentSearchSave() {
        recentSearchSaveJob?.cancel()
        recentSearchSaveJob = null
    }

    /**
     * Records a query only after it remains the current settled search, so live
     * prefixes or stale mood completions never crowd out what the user typed.
     */
    private fun scheduleRecentSearchSave(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        recentSearchSaveJob?.cancel()
        recentSearchSaveJob = viewModelScope.launch {
            delay(RECENT_SEARCH_SETTLE_MS)
            val state = uiState.value
            if (state.query.trim() != normalized || state.submittedQuery.trim() != normalized) {
                return@launch
            }
            searchHistoryDataStore.saveRecentSearch(normalized, MAX_RECENT_SEARCHES)
        }
    }

    private fun hasRealSearchResults(): Boolean =
        catalogsMap.values.any { row -> row.items.any { !it.isSearchPlaceholder() } }

    private fun resetCatalogAccumulator() {
        catalogsMap.clear()
        catalogOrder.clear()
        hasRenderedFirstCatalog = false
        pendingCatalogResponses = 0
    }

    /**
     * Rilascia la griglia dopo che TMDB ha risolto l'intento: le card già
     * arrivate dagli addon vengono pubblicate in blocco, già ordinate.
     */
    private fun openCatalogRowsGate() {
        if (catalogRowsGateOpen) return
        catalogRowsGateOpen = true
        searchIntentGate?.complete(Unit)
        searchIntentGate = null
        updateCatalogRowsNow()
        val hasRealResults = catalogsMap.values.any { row ->
            row.items.any { !it.isSearchPlaceholder() }
        }
        if ((pendingCatalogResponses <= 0 || hasRealResults) && _uiState.value.isSearching) {
            _uiState.update { it.copy(isSearching = false) }
        }
    }

    private fun cancelSearchRun() {
        searchGeneration++
        searchRunJob?.cancel()
        searchRunJob = null
        activeSearchJobs.forEach { it.cancel() }
        activeSearchJobs = emptyList()
        activeSearchQuery = null
        catalogRowsGateOpen = true
        searchIntentGate?.complete(Unit)
        searchIntentGate = null
        pendingCacheRequestKey = null
        pendingCacheGeneration = 0L
        cacheSaveJob?.cancel()
        cacheSaveJob = null
    }

    /**
     * Identifies a search by everything that changes what it would return: the query, the released
     * filter, the search language, and the exact set of catalogs it would hit (with addon versions,
     * so updating an addon invalidates its cached searches). Enabling an addon or flipping the
     * filter changes the key, so those still refetch.
     */
    private fun buildRequestKey(
        query: String,
        searchTargets: List<Pair<Addon, CatalogDescriptor>>,
        language: String
    ): String = buildString {
        append(query.lowercase())
        append('|')
        append(hideUnreleasedContent)
        append('|')
        append(language)
        append('|')
        append(
            searchTargets.joinToString(separator = "|") { (addon, catalog) ->
                "${addon.baseUrl}:${addon.version}:${catalog.apiType}:${catalog.id}"
            }
        )
    }

    /** Rows worth persisting: ordered, real items only, without shimmer placeholders. */
    private fun cacheableSearchRows(): List<CatalogRow> =
        catalogOrder.mapNotNull { key ->
            catalogsMap[key]?.let { row ->
                if (row.items.any { !it.isSearchPlaceholder() }) {
                    row.copy(
                        items = row.items.filterNot { it.isSearchPlaceholder() },
                        isLoading = false
                    )
                } else {
                    null
                }
            }
        }

    private fun displayRows(rows: List<CatalogRow>): List<CatalogRow> {
        if (!hideUnreleasedContent) return rows
        val today = LocalDate.now()
        return rows.map { row -> row.filterReleasedItems(today) }
    }

    /**
     * Persists the current grid shortly after rows stop changing. Expansions and
     * load-more arrive after the base pass, so a single snapshot at base time
     * would miss them; the debounce keeps one write per settled grid.
     */
    private fun scheduleSearchCacheSave() {
        val requestKey = pendingCacheRequestKey ?: return
        val generation = pendingCacheGeneration
        if (generation != searchGeneration) return
        cacheSaveJob?.cancel()
        cacheSaveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SEARCH_CACHE_SETTLE_MS)
            if (generation != searchGeneration || pendingCacheRequestKey != requestKey) return@launch
            // Wait until TMDB intent has resolved: the cached order must be final.
            if (!catalogRowsGateOpen) return@launch
            val state = uiState.value
            val intent = state.searchIntent ?: return@launch
            if (!intent.isResolved) return@launch
            val query = state.submittedQuery.trim()
            if (query.isEmpty() || !intent.query.equals(query, ignoreCase = true)) return@launch
            val rows = cacheableSearchRows()
            if (rows.isEmpty()) return@launch
            searchResultsCache.put(requestKey, intent, rows)
            android.util.Log.d(
                "SearchVM",
                "search cache saved query='$query' " +
                    "rows=${rows.size} items=${rows.sumOf { it.items.size }}"
            )
        }
    }

    private fun performSearch(rawQuery: String, bypassCache: Boolean = false) {
        val query = rawQuery.trim()
        suggestionJob?.cancel()
        _uiState.update {
            it.copy(
                submittedQuery = submittedSearchQuery(query),
                query = rawQuery,
                suggestions = emptyList(),
                // Show the skeleton the moment the query is submitted: reading
                // the enabled addons can span a frame, and in that gap a search
                // without rows flashed "Nessun risultato" before starting.
                isSearching = query.length >= MIN_SEARCH_QUERY_LENGTH
            )
        }

        if (query.length < MIN_SEARCH_QUERY_LENGTH) {
            cancelPendingRecentSearchSave()
            cancelSearchRun()
            catalogRowsUpdateJob?.cancel()
            resetCatalogAccumulator()
            lastRequestKey = null
            lastCompletedRequestKey = null
            _uiState.update {
                it.copy(
                    isSearching = false,
                    error = null,
                    catalogRows = emptyList(),
                    searchIntent = null
                )
            }
            ensureDiscoverLoaded()
            return
        }

        // Submit can immediately follow the debounced live-search launch. Reuse an active run for
        // the same query, but cancel a different query's entire scope before starting this one.
        if (activeSearchQuery == query && searchRunJob?.isActive == true) return
        cancelSearchRun()
        val generation = searchGeneration
        activeSearchQuery = query

        val job = viewModelScope.launch {
            val addons = mutableListOf<Addon>()
            addons.addAll(addonRepository.enabledAddonsNow())
            if (includeAnimeAddons) {
                addons.addAll(animeAddonRepository.enabledAnimeAddonsNow())
            }
            if (searchIncludeExtraTab) {
                addons.addAll(extraAddonRepository.enabledExtraAddonsNow())
            }
            if (addons.isEmpty()) {
                if (generation == searchGeneration && activeSearchQuery == query) {
                    _uiState.update { it.copy(isSearching = false, error = context.getString(com.nuvio.tv.R.string.search_error_load_addons_failed)) }
                }
                return@launch
            }

            if (generation != searchGeneration || activeSearchQuery != query) return@launch

            val searchTargets = buildSearchTargets(addons)

            // Same query against the same catalogs, and that run either finished or is still
            // arriving, so there is nothing new to fetch. Without this, pressing Done after live
            // search had already run the query tore the rows down and refetched everything, and
            // deleting a letter then retyping it did the same. A run that was cancelled part way
            // is deliberately not counted, so it gets to finish rather than staying half filled.
            val metadataLanguage = runCatching {
                tmdbSettingsDataStore.settings.first().language
            }.getOrDefault("en")
            val requestKey = buildRequestKey(query, searchTargets, metadataLanguage)
            // An error on screen is never "already satisfied": Done/Retry must refetch.
            val alreadySatisfied = requestKey == lastRequestKey &&
                (requestKey == lastCompletedRequestKey || activeSearchJobs.any { it.isActive }) &&
                uiState.value.error == null
            if (alreadySatisfied) {
                // The synchronous submit above already raised isSearching.
                _uiState.update { it.copy(isSearching = false) }
                return@launch
            }

            // Repeated search: restore the whole grid (rows + TMDB intent) from the
            // cache instead of waiting for TMDB and the addons again.
            if (!bypassCache) {
                val cached = searchResultsCache.get(requestKey)
                if (cached != null && isCurrentSearch(generation, query) && activeSearchQuery == query) {
                    pendingCacheRequestKey = null
                    pendingCacheGeneration = 0L
                    cacheSaveJob?.cancel()
                    cacheSaveJob = null
                    catalogRowsUpdateJob?.cancel()
                    activeSearchJobs.forEach { it.cancel() }
                    activeSearchJobs = emptyList()
                    resetCatalogAccumulator()
                    cached.rows.forEach { row ->
                        val key = catalogKey(
                            addonId = row.addonId,
                            addonBaseUrl = row.addonBaseUrl,
                            type = row.apiType,
                            catalogId = row.catalogId
                        )
                        catalogsMap[key] = row
                        if (key !in catalogOrder) catalogOrder.add(key)
                    }
                    hasRenderedFirstCatalog = cached.rows.isNotEmpty()
                    pendingCatalogResponses = 0
                    catalogRowsGateOpen = true
                    lastRequestKey = requestKey
                    lastCompletedRequestKey = requestKey
                    val ageMs = (System.currentTimeMillis() - cached.savedAtMs).coerceAtLeast(0L)
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            error = null,
                            installedAddons = addons,
                            searchIntent = cached.intent,
                            catalogRows = displayRows(cached.rows)
                        )
                    }
                    android.util.Log.d(
                        "SearchVM",
                        "search cache hit query='$query' rows=${cached.rows.size} " +
                            "items=${cached.rows.sumOf { it.items.size }} ageMs=$ageMs"
                    )
                    if (cached.rows.any { row -> row.items.any { !it.isSearchPlaceholder() } }) {
                        scheduleRecentSearchSave(query)
                    }
                    return@launch
                }
                android.util.Log.d("SearchVM", "search cache miss query='$query'")
            }
            lastRequestKey = requestKey
            android.util.Log.d(
                "SearchVM",
                "performSearch query='$query' targets=${searchTargets.size} " +
                    "addons=${searchTargets.joinToString { it.first.displayName }}"
            )

            // Committed to a new run: drop the previous query's work and accumulated rows.
            activeSearchJobs.forEach { it.cancel() }
            activeSearchJobs = emptyList()
            catalogRowsUpdateJob?.cancel()
            resetCatalogAccumulator()

            // Rows are left alone here. Clearing them produced an empty frame between the old
            // results and the placeholders below, which is the flash this screen used to show.
            _uiState.update {
                it.copy(
                    isSearching = true,
                    error = null,
                    installedAddons = addons,
                    searchIntent = null
                )
            }

            if (searchTargets.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        error = context.getString(R.string.search_error_no_catalogs),
                        catalogRows = emptyList()
                    )
                }
                return@launch
            }

            // Preserve addon manifest order.
            searchTargets.forEach { (addon, catalog) ->
                val key = catalogKey(
                    addonId = addon.id,
                    addonBaseUrl = addon.baseUrl,
                    type = catalog.apiType,
                    catalogId = catalog.id
                )
                if (key !in catalogOrder) {
                    catalogOrder.add(key)
                }
            }

            // Emit placeholder rows with shimmer items so the UI shows
            // skeleton rows immediately instead of a spinner.
            val placeholderRows = searchTargets.map { (addon, catalog) ->
                val key = catalogKey(
                    addonId = addon.id,
                    addonBaseUrl = addon.baseUrl,
                    type = catalog.apiType,
                    catalogId = catalog.id
                )
                val fakeItems = (0 until 8).map { i ->
                    MetaPreview(
                        id = "__placeholder_${key}_$i",
                        type = ContentType.fromString(catalog.apiType),
                        rawType = catalog.apiType,
                        name = " ",
                        poster = PLACEHOLDER_IMAGE_URL,
                        posterShape = PosterShape.POSTER,
                        background = null,
                        logo = null,
                        description = null,
                        releaseInfo = " ",
                        imdbRating = null,
                        genres = emptyList()
                    )
                }
                CatalogRow(
                    addonId = addon.id,
                    addonName = addon.displayName,
                    addonBaseUrl = addon.baseUrl,
                    catalogId = catalog.id,
                    catalogName = catalog.name,
                    type = ContentType.fromString(catalog.apiType),
                    rawType = catalog.apiType,
                    items = fakeItems,
                    isLoading = true,
                    hasMore = false,
                    currentPage = 0,
                    supportsSkip = false,
                    skipStep = 0,
                    extraArgs = emptyMap()
                )
            }
            // Pause: skeleton until the TMDB intent has ranked the results. Old
            // rows for a previous query must not stay visible and get re-ranked
            // with the new text (that is how "Teddy" used to precede "Ted").
            _uiState.update { it.copy(catalogRows = placeholderRows) }

            val baseSuccessKeys = ConcurrentHashMap.newKeySet<String>()
            // Expansions and the post-base fallback share the same budget: two
            // extra queries at a time keeps a failed base pass from becoming a
            // 20-call burst that the provider answers with 429.
            val extraQuerySemaphore = Semaphore(permits = 2)
            val intentDeferred = CompletableDeferred<SearchIntent?>()
            val expansionKeysDeferred = CompletableDeferred<Set<String>>()
            val intentGate = CompletableDeferred<Unit>()
            searchIntentGate = intentGate
            catalogRowsGateOpen = false
            val baseJobsByKey = searchTargets.associate { (addon, catalog) ->
                val key = catalogKey(
                    addonId = addon.id,
                    addonBaseUrl = addon.baseUrl,
                    type = catalog.apiType,
                    catalogId = catalog.id
                )
                key to launch {
                    if (loadCatalog(addon, catalog, query, generation)) {
                        baseSuccessKeys.add(key)
                    }
                }
            }
            val jobs = baseJobsByKey.values.toList()
            pendingCatalogResponses = jobs.size
            activeSearchJobs = jobs

            // Resolve what the query means in parallel with the textual search,
            // but hold the grid on its shimmer until the intent is ready: the
            // first results shown are already ordered (Ted before Teddy), never
            // the raw textual order replaced a moment later.
            launch {
                val intent = searchIntentResolver.resolve(query)
                if (!isCurrentSearch(generation, query)) {
                    intentDeferred.complete(intent)
                    expansionKeysDeferred.complete(emptySet())
                    return@launch
                }
                if (intent != null) {
                    _uiState.update { it.copy(searchIntent = intent) }
                }
                intentGate.complete(Unit)
                intentDeferred.complete(intent)
                if (intent == null) {
                    expansionKeysDeferred.complete(emptySet())
                    openCatalogRowsGate()
                    return@launch
                }
                val baseKey = searchNormalizeTitle(query)
                fun coveredByBase(rawTitle: String): Boolean {
                    val titleKey = searchNormalizeTitle(rawTitle)
                    return baseKey.isNotEmpty() &&
                        (titleKey == baseKey || titleKey.startsWith("$baseKey "))
                }
                val expansions = buildList {
                    intent.expansionQueries.forEach { add(it to null) }
                    // A title lookup already has its saga; genre neighbours are
                    // only useful for free-form mood prompts.
                    if (!intent.isDirectLookup) {
                        intent.inspiration.take(MAX_NORMAL_RECOMMENDATION_QUERIES)
                            .forEach { title ->
                                title.expansionQuery?.let { add(it to title.type) }
                            }
                    }
                }.mapNotNull { (rawTitle, type) ->
                    val title = rawTitle.trim()
                    when {
                        title.length < MIN_SEARCH_QUERY_LENGTH -> null
                        title.equals(query, true) -> null
                        // "Ted 2" / "Dexter: New Blood" already come back from
                        // the base "[query]" search. Refetching them only adds
                        // duplicate rows after a couple of seconds and moves the
                        // grid while the user is reading it.
                        coveredByBase(title) -> null
                        else -> title to type
                    }
                }.distinctBy { searchNormalizeText(it.first) }
                // The fallback must not refetch what the expansion pass is
                // already scheduled to request.
                expansionKeysDeferred.complete(
                    expansions.mapTo(HashSet()) { searchNormalizeTitle(it.first) }
                )
                openCatalogRowsGate()
                if (expansions.isEmpty()) return@launch
                android.util.Log.d(
                    "SearchVM",
                    "intent query='$query' " +
                        "primary=${intent.primary.map { it.displayTitle }} " +
                        "related=${intent.related.map { it.displayTitle }} " +
                        "castCrew=${intent.sameCastOrCrew.map { it.displayTitle }} " +
                        "saga=${intent.sameSaga.map { it.displayTitle }} " +
                        "expansions=${expansions.map { it.first }}"
                )
                // Don't fan every related title out to every catalog at once: that
                // creates a burst of 20-30 calls and providers respond with 429.
                // A title from TMDB also has a media type, so avoid asking movie
                // catalogs for series (and vice versa).
                expansions.forEach { (expansion, mediaType) ->
                    searchTargets.filter { (_, catalog) ->
                        mediaType == null || catalog.matchesSearchMediaType(mediaType)
                    }.forEach { (addon, catalog) ->
                        val targetKey = catalogKey(
                            addonId = addon.id,
                            addonBaseUrl = addon.baseUrl,
                            type = catalog.apiType,
                            catalogId = catalog.id
                        )
                        launch {
                            // Let the exact query finish on this catalog first. Saga expansions
                            // are extra padding; firing them while the base request is still
                            // open made the addon answer "Ted" (the series) ~12 s late.
                            baseJobsByKey[targetKey]?.join()
                            if (!isCurrentSearch(generation, query)) return@launch
                            extraQuerySemaphore.withPermit {
                                loadCatalog(
                                    addon = addon,
                                    catalog = catalog,
                                    query = query,
                                    generation = generation,
                                    searchQuery = expansion,
                                    reportErrors = false
                                )
                            }
                        }
                    }
                }
            }

            // Wait for all jobs to complete so we can stop showing the global loading state.
            try {
                jobs.joinAll()
            } finally {
                if (
                    generation == searchGeneration &&
                    activeSearchQuery == query &&
                    uiState.value.submittedQuery.trim() == query
                ) {
                    // Stop the skeleton as soon as the base pass is done. The
                    // recovery pass below may still add rows, but the catalogs
                    // that answered are already visible. While the intent gate
                    // is closed the shimmer stays until openCatalogRowsGate().
                    if (catalogRowsGateOpen) {
                        _uiState.update { it.copy(isSearching = false) }
                    }
                    android.util.Log.d(
                        "SearchVM",
                        "search base finished query='$query' catalogsOk=${catalogsMap.size} " +
                            "failed=${searchTargets.size - baseSuccessKeys.size} " +
                            "rows=${uiState.value.catalogRows.size}"
                    )
                    val fallbackComplete = fillMissingResolvedTitles(
                        query = query,
                        generation = generation,
                        searchTargets = searchTargets,
                        baseSuccessKeys = baseSuccessKeys,
                        intentDeferred = intentDeferred,
                        expansionKeysDeferred = expansionKeysDeferred,
                        semaphore = extraQuerySemaphore
                    )
                    if (isCurrentSearch(generation, query)) {
                        val hasRealResults = hasRealSearchResults()
                        val resolvedIntent = uiState.value.searchIntent?.takeIf { it.isResolved }
                        // Only mark the run complete when the base answered or the
                        // fallback filled the hole. A partially failed run that still
                        // has real results and a resolved intent is complete enough:
                        // retrying a 429 catalog automatically would only loop, and
                        // the usable grid must still be cacheable.
                        if (
                            catalogsMap.isNotEmpty() &&
                            (baseSuccessKeys.size >= searchTargets.size ||
                                fallbackComplete ||
                                (resolvedIntent != null && hasRealResults))
                        ) {
                            lastCompletedRequestKey = requestKey
                        }
                        if (hasRealResults) {
                            // Completed run: cache it once the grid settles (gate open,
                            // expansions arrived) so a repeat query opens instantly.
                            // scheduleSearchCacheSave() re-checks that the intent is
                            // resolved and belongs to this query before writing.
                            pendingCacheRequestKey = requestKey
                            pendingCacheGeneration = generation
                            scheduleSearchCacheSave()
                            // Remembered once it has actually returned something, so
                            // backing out still saves what you typed while typos that
                            // match nothing never get recorded.
                            scheduleRecentSearchSave(query)
                        }
                        android.util.Log.d(
                            "SearchVM",
                            "search finished query='$query' catalogsOk=${catalogsMap.size} " +
                                "fallbackComplete=$fallbackComplete " +
                                "intentResolved=${resolvedIntent != null} " +
                                "error=${uiState.value.error} rows=${uiState.value.catalogRows.size}"
                        )
                    }
                }
            }
        }
        searchRunJob = job
    }

    /**
     * Base catalogs can time out while TMDB has already resolved the exact
     * titles. Without this pass the grid keeps only the addons that answered
     * (often just Anime), so a search for "ted" shows unrelated cartoons. Ask
     * only the catalogs that failed for the saga titles still missing, capped
     * and throttled. Returns true when there is nothing left to fetch.
     */
    private suspend fun fillMissingResolvedTitles(
        query: String,
        generation: Long,
        searchTargets: List<Pair<Addon, CatalogDescriptor>>,
        baseSuccessKeys: Set<String>,
        intentDeferred: CompletableDeferred<SearchIntent?>,
        expansionKeysDeferred: CompletableDeferred<Set<String>>,
        semaphore: Semaphore
    ): Boolean {
        if (!isCurrentSearch(generation, query)) return false
        if (baseSuccessKeys.size >= searchTargets.size) return true

        val failedTargets = searchTargets.filter { (addon, catalog) ->
            val key = catalogKey(
                addonId = addon.id,
                addonBaseUrl = addon.baseUrl,
                type = catalog.apiType,
                catalogId = catalog.id
            )
            key !in baseSuccessKeys
        }
        if (failedTargets.isEmpty()) return true

        val intent = withTimeoutOrNull(SEARCH_FALLBACK_INTENT_WAIT_MS) {
            intentDeferred.await()
        } ?: return false
        val expansionKeys = withTimeoutOrNull(SEARCH_FALLBACK_INTENT_WAIT_MS) {
            expansionKeysDeferred.await()
        }.orEmpty()

        val missingTitles = intent.fallbackTitles(
            expansionKeys = expansionKeys,
            maxTitles = SEARCH_FALLBACK_MAX_TITLES,
            isPresent = { title ->
                catalogsMap.values.any { row ->
                    row.items.any { item -> title.matches(item) }
                }
            }
        )
        if (missingTitles.isEmpty()) return true
        if (!isCurrentSearch(generation, query)) return false

        android.util.Log.d(
            "SearchVM",
            "catalog fallback query='$query' failed=${failedTargets.size} " +
                "titles=${missingTitles.map { it.displayTitle }}"
        )

        val allSucceeded = AtomicBoolean(true)
        val finished = withTimeoutOrNull(SEARCH_FALLBACK_TOTAL_TIMEOUT_MS) {
            coroutineScope {
                missingTitles.forEach { title ->
                    failedTargets.filter { (_, catalog) ->
                        title.type == null || catalog.matchesSearchMediaType(title.type)
                    }.forEach { (addon, catalog) ->
                        launch {
                            semaphore.withPermit {
                                if (!isCurrentSearch(generation, query)) return@withPermit
                                val ok = withTimeoutOrNull(SEARCH_FALLBACK_TITLE_TIMEOUT_MS) {
                                    loadCatalog(
                                        addon = addon,
                                        catalog = catalog,
                                        query = query,
                                        generation = generation,
                                        searchQuery = title.displayTitle,
                                        reportErrors = false
                                    )
                                } ?: false
                                if (!ok) allSucceeded.set(false)
                            }
                        }
                    }
                }
            }
        }
        return finished != null && allSucceeded.get()
    }

    private suspend fun loadCatalog(
        addon: Addon,
        catalog: CatalogDescriptor,
        query: String,
        generation: Long,
        searchQuery: String = query,
        reportErrors: Boolean = true
    ): Boolean {
        val supportsSkip = catalog.supportsExtra("skip")
        val skipStep = catalog.skipStep()
        val rowKey = catalogKey(
            addonId = addon.id,
            addonBaseUrl = addon.baseUrl,
            type = catalog.apiType,
            catalogId = catalog.id
        )
        val maxAttempts = if (reportErrors) {
            SEARCH_MAX_ATTEMPTS
        } else {
            SEARCH_EXPANSION_MAX_ATTEMPTS
        }

        var attempt = 0
        var lastError: NetworkResult.Error? = null
        var lastTimedOut = false

        while (true) {
            attempt++
            var succeeded = false
            var emittedError: NetworkResult.Error? = null

            val finished = kotlinx.coroutines.withTimeoutOrNull(SEARCH_PER_CATALOG_TIMEOUT_MS) {
                catalogRepository.getCatalog(
                    addonBaseUrl = addon.baseUrl,
                    addonId = addon.id,
                    addonName = addon.displayName,
                    catalogId = catalog.id,
                    catalogName = catalog.name,
                    type = catalog.apiType,
                    skip = 0,
                    skipStep = skipStep,
                    extraArgs = mapOf("search" to searchQuery),
                    supportsSkip = supportsSkip
                ).collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            if (!isCurrentSearch(generation, query)) return@collect
                            succeeded = true
                            if (!reportErrors) {
                                android.util.Log.d(
                                    "SearchVM",
                                    "catalog expansion success addon=${addon.displayName} catalog=${catalog.id} " +
                                        "query='$searchQuery' items=${result.data.items.size}"
                                )
                            }
                            val key = catalogKey(
                                addonId = addon.id,
                                addonBaseUrl = addon.baseUrl,
                                type = catalog.apiType,
                                catalogId = catalog.id
                            )
                            // Expansion queries add franchise hits to the same row
                            // instead of replacing what the base query returned.
                            // Placeholder items must go: merging kept their shimmer
                            // cards in the row forever, so the grid never stopped
                            // animating even when the real results were on screen.
                            val existing = catalogsMap[key]
                            catalogsMap[key] = if (existing == null) {
                                result.data
                            } else {
                                existing
                                    .copy(items = existing.items.filterNot { it.isSearchPlaceholder() })
                                    .mergeCatalogPage(result.data)
                            }
                            if (reportErrors) {
                                pendingCatalogResponses = (pendingCatalogResponses - 1).coerceAtLeast(0)
                            }
                            // A live addon answered: drop any stale failure from an earlier catalog so
                            // empty results render as "No Results" instead of the error state.
                            if (uiState.value.error != null) {
                                _uiState.update { it.copy(error = null) }
                            }
                            // First real hits are enough for the grid: stop blocking the skeleton
                            // while slower catalogs are still in flight. While the intent gate is
                            // closed the shimmer stays until the ranked rows are published.
                            if (catalogRowsGateOpen && result.data.items.isNotEmpty() && uiState.value.isSearching) {
                                _uiState.update { it.copy(isSearching = false) }
                            }
                            scheduleCatalogRowsUpdate()
                        }
                        is NetworkResult.Error -> {
                            emittedError = result
                        }
                        NetworkResult.Loading -> {
                            // No-op; screen shows global loading when empty.
                        }
                    }
                }
            }

            if (succeeded) return true
            if (!isCurrentSearch(generation, query)) return false

            lastError = emittedError
            lastTimedOut = finished == null && emittedError == null
            // Expansion requests are optional. Retrying them after a 429 multiplies
            // the same burst that caused the provider's rate limit in the first place.
            val retryable = lastTimedOut ||
                (lastError?.code != 429 && isRetryableSearchFailure(lastError?.code))
            val retryBudget = if (lastTimedOut) {
                minOf(maxAttempts, SEARCH_TIMEOUT_MAX_ATTEMPTS)
            } else {
                maxAttempts
            }
            if (attempt < retryBudget && retryable) {
                android.util.Log.d(
                    "SearchVM",
                    "catalog retry addon=${addon.displayName} catalog=${catalog.id} " +
                        "attempt=$attempt code=${lastError?.code} timeout=$lastTimedOut"
                )
                kotlinx.coroutines.delay(searchRetryDelayMs(attempt, lastError?.code))
                if (!isCurrentSearch(generation, query)) return false
                continue
            }
            break
        }

        if (!reportErrors) {
            android.util.Log.d(
                "SearchVM",
                "catalog expansion failed addon=${addon.displayName} catalog=${catalog.id} " +
                    "attempts=$attempt code=${lastError?.code} timeout=$lastTimedOut"
            )
            return false
        }

        pendingCatalogResponses = (pendingCatalogResponses - 1).coerceAtLeast(0)
        if (lastTimedOut) {
            android.util.Log.w(
                "SearchVM",
                "catalog timeout addon=${addon.displayName} catalog=${catalog.id} " +
                    "after=${SEARCH_PER_CATALOG_TIMEOUT_MS}ms attempts=$attempt"
            )
            dropSearchPlaceholderRow(rowKey)
            scheduleCatalogRowsUpdate()
            return false
        }

        val detail = lastError?.message?.ifBlank {
            lastError?.code?.let { "HTTP $it" }
                ?: context.getString(com.nuvio.tv.R.string.search_error_failed)
        } ?: context.getString(com.nuvio.tv.R.string.search_error_failed)
        android.util.Log.w(
            "SearchVM",
            "catalog error addon=${addon.displayName} catalog=${catalog.id} " +
                "type=${catalog.apiType} code=${lastError?.code} msg=$detail attempts=$attempt"
        )
        // Surface the first failure while nothing else has loaded. Any later
        // Success clears it again (see branch above).
        if (catalogsMap.isEmpty()) {
            val labeled = if (detail.contains(':')) {
                detail
            } else {
                "${addon.displayName}: $detail"
            }
            _uiState.update { it.copy(error = labeled) }
        }
        dropSearchPlaceholderRow(rowKey)
        scheduleCatalogRowsUpdate()
        return false
    }

    /** The skeleton cards use this id prefix; they must never outlive the real page. */
    private fun MetaPreview.isSearchPlaceholder(): Boolean = id.startsWith("__placeholder_")

    private fun dropSearchPlaceholderRow(key: String) {
        val row = catalogsMap[key] ?: return
        catalogsMap[key] = row.copy(
            items = row.items.filterNot { it.isSearchPlaceholder() },
            isLoading = false
        )
    }

    private fun isRetryableSearchFailure(code: Int?): Boolean =
        code == null || code == 429 || code in 500..599

    private fun searchRetryDelayMs(attempt: Int, code: Int?): Long = when {
        code == 429 -> 4_000L * attempt
        attempt <= 1 -> SEARCH_RETRY_FIRST_DELAY_MS
        else -> SEARCH_RETRY_SECOND_DELAY_MS
    }

    private fun CatalogDescriptor.matchesSearchMediaType(mediaType: ContentType): Boolean =
        when (mediaType) {
            ContentType.MOVIE -> apiType.equals("movie", ignoreCase = true)
            ContentType.SERIES -> apiType.equals("series", ignoreCase = true) ||
                apiType.equals("tv", ignoreCase = true) ||
                apiType.equals("anime", ignoreCase = true)
            else -> true
        }

    private fun isCurrentSearch(generation: Long, query: String): Boolean =
        generation == searchGeneration && uiState.value.submittedQuery.trim() == query

    private fun loadMoreCatalogItems(catalogId: String, addonId: String, type: String) {
        val (key, currentRow) = catalogsMap.entries.firstOrNull { (_, row) ->
            row.addonId == addonId && row.apiType == type && row.catalogId == catalogId
        }?.let { it.key to it.value } ?: return

        if (currentRow.isLoading || !currentRow.hasMore) {
            return
        }

        catalogsMap[key] = currentRow.copy(isLoading = true)
        scheduleCatalogRowsUpdate()

        val query = uiState.value.query.trim()
        if (query.isBlank()) {
            return
        }

        viewModelScope.launch {
            val addon = uiState.value.installedAddons.find { it.id == addonId && it.baseUrl == currentRow.addonBaseUrl }
                ?: uiState.value.installedAddons.find { it.id == addonId } ?: run {
                catalogsMap[key] = currentRow.copy(isLoading = false)
                scheduleCatalogRowsUpdate()
                return@launch
            }

            val nextSkip = currentRow.nextCatalogSkip()
            catalogRepository.getCatalog(
                addonBaseUrl = addon.baseUrl,
                addonId = addon.id,
                addonName = addon.displayName,
                catalogId = catalogId,
                catalogName = currentRow.catalogName,
                type = currentRow.apiType,
                skip = nextSkip,
                skipStep = currentRow.skipStep,
                extraArgs = mapOf("search" to query),
                supportsSkip = currentRow.supportsSkip
            ).collect { result ->
                when (result) {
                    is NetworkResult.Success -> {
                        val latestRow = catalogsMap[key] ?: currentRow
                        val mergedRow = latestRow.mergeCatalogPage(result.data)
                        catalogsMap[key] = mergedRow
                        scheduleCatalogRowsUpdate()
                    }
                    is NetworkResult.Error -> {
                        catalogsMap[key] = currentRow.copy(isLoading = false)
                        scheduleCatalogRowsUpdate()
                    }
                    NetworkResult.Loading -> Unit
                }
            }
        }
    }

    private fun scheduleCatalogRowsUpdate() {
        if (!catalogRowsGateOpen) return
        catalogRowsUpdateJob?.cancel()
        catalogRowsUpdateJob = viewModelScope.launch {
            if (!hasRenderedFirstCatalog && catalogsMap.isNotEmpty()) {
                hasRenderedFirstCatalog = true
                updateCatalogRowsNow()
                return@launch
            }
            val debounceMs = when {
                pendingCatalogResponses > 5 -> 220L
                pendingCatalogResponses > 0 -> 140L
                else -> 90L
            }
            kotlinx.coroutines.delay(debounceMs)
            updateCatalogRowsNow()
        }
    }

    private fun updateCatalogRowsNow() {
        _uiState.update { state ->
            val orderedRows = catalogOrder.map { key ->
                catalogsMap[key]
                    ?: state.catalogRows.find {
                        it.stableKey() == key
                    }
            }.filterNotNull().filter { row ->
                // Keep placeholder rows (shimmer) and rows with real items.
                // Drop rows that came back empty from the API.
                val isPlaceholder = row.isLoading &&
                    row.items.firstOrNull()?.id?.startsWith("__placeholder_") == true
                isPlaceholder || row.items.isNotEmpty()
            }
            val filteredRows = if (hideUnreleasedContent) {
                val today = LocalDate.now()
                orderedRows.map { row ->
                    if (row.isLoading && row.items.firstOrNull()?.id?.startsWith("__placeholder_") == true) {
                        row
                    } else {
                        row.filterReleasedItems(today)
                    }
                }
            } else {
                orderedRows
            }
            state.copy(
                catalogRows = filteredRows
            )
        }
        // Expansions and load-more land after the base search finished: refresh
        // the cached snapshot once the grid stops changing.
        scheduleSearchCacheSave()
    }

    private suspend fun loadDiscoverCatalogs() {
        if (_uiState.value.discoverLocation == DiscoverLocation.OFF) return
        _uiState.update { it.copy(discoverLoading = true) }
        val addons = mutableListOf<Addon>()
        addons.addAll(addonRepository.enabledAddonsNow())
        if (searchIncludeAnimeTab) {
            addons.addAll(animeAddonRepository.enabledAnimeAddonsNow())
        }
        if (searchIncludeExtraTab) {
            addons.addAll(extraAddonRepository.enabledExtraAddonsNow())
        }

        android.util.Log.d("SearchVM", "loadDiscoverCatalogs: addons=${addons.size}")
        addons.forEach { addon ->
            addon.catalogs.forEach { catalog ->
                android.util.Log.d("SearchVM", "  addon=${addon.displayName} catalogId=${catalog.id} catalogName=${catalog.name} type=${catalog.type} rawType=${catalog.rawType} apiType=${catalog.apiType} normalized=${normalizeDiscoverType(catalog.apiType)}")
            }
        }

        val discoverCatalogs = addons.flatMap { addon ->
            addon.catalogs
                .filter { catalog ->
                    val hasUnsupportedRequired = catalog.extra.any { prop ->
                        prop.isRequired && !prop.name.equals("genre", ignoreCase = true)
                    }
                    !hasUnsupportedRequired &&
                        catalog.name.trim().lowercase() !in HIDDEN_DISCOVER_CATALOG_NAMES
                }
                .map { catalog ->
                    DiscoverCatalog(
                        key = "${addon.id}_${normalizeDiscoverType(catalog.apiType)}_${catalog.id}",
                        addonId = addon.id,
                        addonName = addon.displayName,
                        addonBaseUrl = addon.baseUrl,
                        catalogId = catalog.id,
                        catalogName = catalog.name,
                        type = normalizeDiscoverType(catalog.apiType),
                        apiType = catalog.apiType,
                        genres = sanitizeDiscoverGenres(
                            catalog.extra
                                .firstOrNull { it.name.equals("genre", ignoreCase = true) }
                                ?.options
                                .orEmpty()
                        ),
                        supportsSkip = catalog.supportsExtra("skip"),
                        skipStep = catalog.skipStep()
                    )
                }
        }
            .distinctBy { it.key }

        val selectedKey = savedDiscoverKey?.takeIf { key -> discoverCatalogs.any { it.key == key } }
            ?: discoverCatalogs.firstOrNull()?.key
        val selectedType = discoverCatalogs.find { it.key == selectedKey }?.type
            ?: discoverCatalogs.firstOrNull()?.type
            ?: "movie"

        val selectedCatalogGenres = discoverCatalogs
            .find { it.key == selectedKey }
            ?.genres
            .orEmpty()

        _uiState.update {
            it.copy(
                installedAddons = addons,
                discoverInitialized = true,
                discoverCatalogs = discoverCatalogs,
                selectedDiscoverType = selectedType,
                selectedDiscoverCatalogKey = selectedKey,
                selectedDiscoverGenre = null,
                discoverResults = emptyList(),
                discoverAllResults = emptyList(),
                discoverAvailableGenres = selectedCatalogGenres,
                discoverNextSkip = 0,
                discoverHasMore = true
            )
        }

        if (selectedKey != null) {
            fetchDiscoverContent(reset = true)
        } else {
            _uiState.update { it.copy(discoverLoading = false) }
        }
    }

    private fun buildSearchTargets(addons: List<Addon>): List<Pair<Addon, CatalogDescriptor>> {
        val allSearchTargets = addons.flatMap { addon ->
            addon.catalogs
                .filter { catalog -> catalog.isSearchable() }
                .map { catalog -> addon to catalog }
        }

        return allSearchTargets
    }

    /**
     * A catalog is only searchable if a search is all it needs. One that also requires something we
     * cannot supply, a mandatory genre for instance, answers with an error or nothing at all, so
     * querying it just costs a request per keystroke and leaves a row that never fills in.
     */
    private fun CatalogDescriptor.isSearchable(): Boolean =
        supportsExtra("search") &&
            extra.none { property ->
                property.isRequired && !property.name.equals("search", ignoreCase = true)
            }

    private fun catalogKey(addonId: String, addonBaseUrl: String, type: String, catalogId: String): String {
        return catalogRowStableKey(addonId, addonBaseUrl, type, catalogId)
    }
}
