package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.data.remote.mood.MoodChip
import com.nuvio.tv.data.remote.mood.MoodFilters
import com.nuvio.tv.data.remote.mood.MoodResult

sealed interface SearchEvent {
    data class QueryChanged(val query: String) : SearchEvent
    data object SubmitSearch : SearchEvent
    data object ClearRecentSearches : SearchEvent

    data class LoadMoreCatalog(
        val catalogId: String,
        val addonId: String,
        val type: String
    ) : SearchEvent

    data object Retry : SearchEvent

    data class DiscoverTypeChanged(val type: String) : SearchEvent
    data class DiscoverCatalogChanged(val catalogKey: String) : SearchEvent
    data class DiscoverGenreChanged(val genre: String?) : SearchEvent
    data object LoadMoreDiscoverResults : SearchEvent
    data object RetryDiscoverLoadMore : SearchEvent

    // ---- Ricerca Ispirazione (mood) ----
    data class MoodFiltersChanged(val filters: MoodFilters) : SearchEvent
    data class MoodDiscoveryChanged(val discovery: Float) : SearchEvent
    data class RemoveMoodChip(val chip: MoodChip) : SearchEvent
    data class MoodFiltersPanelChanged(val visible: Boolean) : SearchEvent
    data class MoodFeedback(val result: MoodResult, val status: String) : SearchEvent
    data class MoodFeedbackRequested(val result: MoodResult?) : SearchEvent
    data object MoodRetry : SearchEvent
    data object MoodNoticeShown : SearchEvent
}
