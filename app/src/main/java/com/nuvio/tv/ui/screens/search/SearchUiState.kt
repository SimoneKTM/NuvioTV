package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.Immutable
import com.nuvio.tv.data.remote.mood.MoodChip
import com.nuvio.tv.data.remote.mood.MoodFilters
import com.nuvio.tv.data.remote.mood.MoodResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.MetaPreview

internal const val MIN_SEARCH_QUERY_LENGTH = 2

internal fun submittedSearchQuery(rawQuery: String): String =
    rawQuery.trim().takeIf { it.length >= MIN_SEARCH_QUERY_LENGTH }.orEmpty()

@Immutable
data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val isSearching: Boolean = false,
    val error: String? = null,
    val catalogRows: List<CatalogRow> = emptyList(),
    /** What the current query means, resolved through TMDB (A/B/C/D ranking). */
    val searchIntent: SearchIntent? = null,
    val installedAddons: List<Addon> = emptyList(),
    val discoverLocation: DiscoverLocation = DiscoverLocation.IN_SEARCH,
    val discoverInitialized: Boolean = false,
    val discoverLoading: Boolean = false,
    val discoverLoadingMore: Boolean = false,
    val discoverCatalogs: List<DiscoverCatalog> = emptyList(),
    val selectedDiscoverType: String = "movie",
    val selectedDiscoverCatalogKey: String? = null,
    val selectedDiscoverGenre: String? = null,
    val discoverResults: List<MetaPreview> = emptyList(),
    val pendingDiscoverResults: List<MetaPreview> = emptyList(),
    val discoverHasMore: Boolean = true,
    val discoverPage: Int = 1,
    /** Rail reali del Catalogo Completo: primi titoli di cataloghi già installati. */
    val discoverPreviewRails: List<DiscoverRail> = emptyList(),
    /** Ultimi titoli visti, usati dalla card "I Tuoi Più Guardati". */
    val discoverRecentWatched: List<DiscoverRecentWatch> = emptyList(),
    val posterLabelsEnabled: Boolean = true,
    val catalogTypeSuffixEnabled: Boolean = true,
    val posterCardWidthDp: Int = 126,
    val posterCardHeightDp: Int = 189,
    val posterCardCornerRadiusDp: Int = 12,
    val recentSearches: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),

    // ---- Ricerca Ispirazione (mood) ----
    val moodFilters: MoodFilters = MoodFilters(),
    val moodChips: List<MoodChip> = emptyList(),
    val moodResults: List<MoodResult> = emptyList(),
    val moodCandidateTitles: List<String> = emptyList(),
    val moodLoading: Boolean = false,
    val moodError: String? = null,
    val moodHasSearched: Boolean = false,
    val moodSemanticQuery: String = "",
    val moodPartnerActive: Boolean = false,
    val moodDiscovery: Float = 0f,
    val moodFiltersPanelVisible: Boolean = false,
    val moodFeedbackTitle: MoodResult? = null,
    val moodNotice: String? = null
)

@Immutable
data class DiscoverCatalog(
    val key: String,
    val addonId: String,
    val addonName: String,
    val addonBaseUrl: String,
    val catalogId: String,
    val catalogName: String,
    val type: String,
    val apiType: String,
    val genres: List<String>,
    val supportsSkip: Boolean,
    val skipStep: Int
)

@Immutable
data class DiscoverRail(
    val catalogKey: String,
    val title: String,
    val type: String,
    val items: List<MetaPreview>
)

@Immutable
data class DiscoverRecentWatch(
    val contentId: String,
    val title: String,
    val poster: String?,
    val contentType: String
)
