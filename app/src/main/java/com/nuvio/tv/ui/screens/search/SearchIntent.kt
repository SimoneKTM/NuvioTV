package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.Immutable
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview

/** Intent bands used by the popularity sort. Lower = earlier. */
internal const val SEARCH_GROUP_PRIMARY = 0
internal const val SEARCH_GROUP_RELATED = 1
internal const val SEARCH_GROUP_RECOMMENDED = 2
internal const val SEARCH_GROUP_TEXT = 3
internal const val SEARCH_GROUP_WEAK = 4

/**
 * One title resolved by TMDB for the current query.
 *
 * [displayNormalized] is the catalog title the user is expected to see (localized
 * name). It matches on its own; [aliases] (original title, alternative titles) only
 * match when the year/type agree, so a "[query] (1999)" namesake cannot inherit the
 * fame of the 2023 show.
 */
@Immutable
data class SearchIntentTitle(
    val displayTitle: String,
    val displayNormalized: String,
    val aliases: List<String> = emptyList(),
    val year: Int? = null,
    val type: ContentType? = null,
    val fame: Int = 0,
    val expansionQuery: String? = null
) {
    fun matches(item: MetaPreview, strict: Boolean = false): Boolean {
        val normalized = searchNormalizeTitle(item.name)
        if (normalized.isEmpty()) return false
        if (normalized == displayNormalized) {
            // Title searches keep the historical loose display-name match: the
            // addon copy can carry a slightly different year. Person searches are
            // strict, otherwise every namesake ("Drive" 2014) would ride along
            // with the actor's actual film ("Drive" 2011).
            if (!strict) return true
        } else if (normalized !in aliases) {
            return false
        }
        if (year != null) {
            // Compare against every year the item advertises: series list the
            // last episode in `released` and the full range in `releaseInfo`.
            val itemYears = searchReleaseYears(item)
            if (itemYears.isNotEmpty() && year !in itemYears) return false
        }
        if (type != null && item.type != ContentType.UNKNOWN && item.type != type) return false
        return true
    }
}

/**
 * Search intent for one query, resolved from TMDB before ranking:
 *
 *  - [primary] (A): titles the user most likely means, ordered by match quality
 *    then votes (e.g. "Berlino e i gioielli di Parigi", "Berlino e la Dama…");
 *  - [related] (B): same universe/franchise even without the typed word, ordered
 *    by fame (e.g. "La casa di carta" for "berlino");
 *  - [expansionQueries]: additional addon queries that make B results arrive;
 *  - [fameByTitle]: TMDB vote counts by normalized title, used to rank C/D by
 *    real fame instead of the addon's missing vote count.
 */
@Immutable
data class SearchIntent(
    val query: String,
    val primary: List<SearchIntentTitle> = emptyList(),
    val related: List<SearchIntentTitle> = emptyList(),
    /** Similar titles for the explicit Inspiration mode; each is still resolved against add-ons. */
    val inspiration: List<SearchIntentTitle> = emptyList(),
    val expansionQueries: List<String> = emptyList(),
    val fameByTitle: Map<String, Int> = emptyMap(),
    /** True when [primary] is a person's filmography: match year/type strictly. */
    val strictPrimaryMatching: Boolean = false
) {
    val isResolved: Boolean
        get() = primary.isNotEmpty() || related.isNotEmpty()

    fun groupOf(item: MetaPreview): Int = when {
        primary.any { it.matches(item, strict = strictPrimaryMatching) } -> SEARCH_GROUP_PRIMARY
        related.any { it.matches(item) } -> SEARCH_GROUP_RELATED
        inspiration.any { it.matches(item) } -> SEARCH_GROUP_RECOMMENDED
        searchMatchQuality(query, item.name) <= 3 -> SEARCH_GROUP_TEXT
        else -> SEARCH_GROUP_WEAK
    }

    /** Position inside A/B (the resolver already sorted them); 0 for C/D. */
    fun intentOrderOf(item: MetaPreview): Int {
        primary.forEachIndexed { index, entry ->
            if (entry.matches(item, strict = strictPrimaryMatching)) return index
        }
        related.forEachIndexed { index, entry ->
            if (entry.matches(item)) return index
        }
        inspiration.forEachIndexed { index, entry ->
            if (entry.matches(item)) return index
        }
        return 0
    }

    /**
     * Vote count used for the popularity sort: TMDB votes when the title was
     * resolved, otherwise the addon's vote count, otherwise the rating as a weak
     * proxy (the addon rarely ships vote counts).
     */
    fun fameOf(item: MetaPreview): Int {
        val normalized = searchNormalizeTitle(item.name)
        fameByTitle[normalized]?.let { return it }
        item.voteCount?.let { return it }
        return ((item.imdbRating ?: 0f) * 100f).toInt()
    }
}
