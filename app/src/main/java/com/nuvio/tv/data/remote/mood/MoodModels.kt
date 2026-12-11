package com.nuvio.tv.data.remote.mood

import androidx.compose.runtime.Immutable
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * Filtri espliciti della ricerca Ispirazione.
 *
 * Sono gli stessi campi accettati da `mood-search`: il client li invia
 * sempre e il backend fa vincere la UI sul testo libero.
 */
@Immutable
@JsonClass(generateAdapter = true)
data class MoodFilters(
    @Json(name = "media_types") val mediaTypes: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    @Json(name = "runtime_min") val runtimeMin: Int? = null,
    @Json(name = "runtime_max") val runtimeMax: Int? = null,
    @Json(name = "year_min") val yearMin: Int? = null,
    @Json(name = "year_max") val yearMax: Int? = null,
    @Json(name = "series_status") val seriesStatus: List<String> = emptyList(),
    val providers: List<String> = emptyList(),
    val country: String? = null,
    @Json(name = "exclude_tags") val excludeTags: List<String> = emptyList()
) {
    val activeCount: Int
        get() = mediaTypes.size +
            genres.size +
            cast.size +
            seriesStatus.size +
            providers.size +
            excludeTags.size +
            (if (runtimeMin != null || runtimeMax != null) 1 else 0) +
            (if (yearMin != null || yearMax != null) 1 else 0) +
            (if (!country.isNullOrBlank()) 1 else 0)
}

@Immutable
@JsonClass(generateAdapter = true)
data class MoodRemovedFilters(
    val keys: List<String> = emptyList(),
    val values: Map<String, List<String>> = emptyMap()
) {
    val isEmpty: Boolean
        get() = keys.isEmpty() && values.values.all { it.isEmpty() }

    fun removeKey(key: String): MoodRemovedFilters =
        if (key in keys) this else copy(keys = keys + key)

    fun removeValue(key: String, value: String): MoodRemovedFilters {
        val current = values[key].orEmpty()
        if (value in current) return this
        return copy(values = values + (key to (current + value)))
    }
}

@Immutable
@JsonClass(generateAdapter = true)
data class MoodSearchRequest(
    val query: String,
    val filters: MoodFilters = MoodFilters(),
    @Json(name = "removed_filters") val removedFilters: MoodRemovedFilters = MoodRemovedFilters(),
    val discovery: Float = 0f,
    val limit: Int = 60,
    @Json(name = "partner_user_id") val partnerUserId: String? = null
)

@Immutable
@JsonClass(generateAdapter = true)
data class MoodChip(
    val key: String = "",
    val label: String = "",
    val value: String = "",
    val display: String = "",
    val source: String = "input"
)

@Immutable
@JsonClass(generateAdapter = true)
data class MoodResult(
    val id: Long = 0,
    @Json(name = "tmdb_id") val tmdbId: Int = 0,
    @Json(name = "media_type") val mediaType: String = "movie",
    @Json(name = "imdb_id") val imdbId: String? = null,
    val title: String = "",
    @Json(name = "original_title") val originalTitle: String? = null,
    val overview: String = "",
    val year: Int? = null,
    @Json(name = "runtime_minutes") val runtimeMinutes: Int? = null,
    @Json(name = "episode_runtime_minutes") val episodeRuntimeMinutes: Int? = null,
    val seasons: Int? = null,
    val status: String? = null,
    val genres: List<String> = emptyList(),
    @Json(name = "tone_tags") val toneTags: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    @Json(name = "poster_path") val posterPath: String? = null,
    @Json(name = "poster_url") val posterUrl: String? = null,
    @Json(name = "backdrop_url") val backdropUrl: String? = null,
    @Json(name = "vote_average") val voteAverage: Double = 0.0,
    @Json(name = "vote_count") val voteCount: Int = 0,
    val score: Double = 0.0,
    val reason: String = "",
    @Json(name = "semantic_score") val semanticScore: Double? = null,
    @Json(name = "profile_score") val profileScore: Double? = null,
    @Json(name = "pair_score") val pairScore: Double? = null,
    val agreement: Double? = null,
    @Json(name = "discovery_score") val discoveryScore: Double? = null,
    @Json(name = "detail_id") val detailId: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class MoodSearchResponse(
    val query: String = "",
    @Json(name = "semantic_query") val semanticQuery: String = "",
    val chips: List<MoodChip> = emptyList(),
    val discovery: Double = 0.0,
    @Json(name = "partner_active") val partnerActive: Boolean = false,
    val results: List<MoodResult> = emptyList()
)

@Immutable
@JsonClass(generateAdapter = true)
data class MoodFeedbackRequest(
    val action: String = "feedback",
    val status: String,
    @Json(name = "tmdb_id") val tmdbId: Int,
    @Json(name = "media_type") val mediaType: String
)

@Immutable
@JsonClass(generateAdapter = true)
data class MoodFeedbackResponse(
    val ok: Boolean = false,
    @Json(name = "title_id") val titleId: Long? = null,
    val status: String? = null,
    @Json(name = "profile_updated") val profileUpdated: Boolean = false
)
