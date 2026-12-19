package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.Immutable
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.serialization.Serializable

/** Intent bands used by the popularity sort. Lower = earlier. */
internal const val SEARCH_GROUP_PRIMARY = 0
internal const val SEARCH_GROUP_RELATED = 1
internal const val SEARCH_GROUP_CAST_CREW = 2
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
@Serializable
data class SearchIntentTitle(
    val displayTitle: String,
    val displayNormalized: String,
    val aliases: List<String> = emptyList(),
    val year: Int? = null,
    val type: ContentType? = null,
    val fame: Int = 0,
    val expansionQuery: String? = null
) {
    fun matches(item: MetaPreview, strict: Boolean = false): Boolean =
        matchesNormalized(
            normalized = searchNormalizeTitle(item.name),
            item = item,
            strict = strict
        )

    /**
     * [matches] with the item title already normalized and its years already
     * parsed. Ranking calls this dozens of times per result; without the cached
     * inputs it re-ran the same regexes on every comparison.
     */
    internal fun matchesNormalized(
        normalized: String,
        item: MetaPreview,
        strict: Boolean,
        itemYears: Set<Int> = searchReleaseYears(item)
    ): Boolean {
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
            if (itemYears.isNotEmpty() && year !in itemYears) return false
        }
        if (type != null && item.type != ContentType.UNKNOWN && item.type != type) return false
        return true
    }
}

/** Group, position and fame for one item, computed once per sort. */
internal data class SearchIntentRank(
    val group: Int,
    val order: Int,
    val fame: Int,
    /**
     * True inside D/E: direct continuation confirmed by shared network/company/
     * collection. A typo query puts even the saga continuation in E ("dextr" →
     * "Dexter: Early Cuts"), so it must still lead its band.
     */
    val confirmedSaga: Boolean = false
)

/**
 * Search intent for one query, resolved from TMDB before ranking:
 *
 *  - [primary] (A): titles the user most likely means, ordered by match quality
 *    then votes (e.g. "Berlino e i gioielli di Parigi", "Berlino e la Dama…");
 *  - [related] (B): same universe/franchise even without the typed word, ordered
 *    by fame (e.g. "La casa di carta" for "berlino");
 *  - [sameCastOrCrew] (C): other works sharing the anchor's cast or director;
 *  - [expansionQueries]: additional addon queries that make B/C results arrive;
 *  - [fameByTitle]: TMDB vote counts by normalized title, used to rank D/E by
 *    real fame instead of the addon's missing vote count.
 */
@Immutable
@Serializable
data class SearchIntent(
    val query: String,
    val primary: List<SearchIntentTitle> = emptyList(),
    val related: List<SearchIntentTitle> = emptyList(),
    /** Group C: other titles with the same top-billed cast or director/creator. */
    val sameCastOrCrew: List<SearchIntentTitle> = emptyList(),
    /**
     * Group D tie-break only: direct continuations of the anchor title
     * ("La casa di carta: Corea") confirmed by a strong TMDB link (same
     * network, production company, collection or exact original title).
     * They stay in D but lead the other textual matches.
     */
    val sameSaga: List<SearchIntentTitle> = emptyList(),
    /** Similar titles for the explicit Inspiration mode; each is still resolved against add-ons. */
    val inspiration: List<SearchIntentTitle> = emptyList(),
    val expansionQueries: List<String> = emptyList(),
    val fameByTitle: Map<String, Int> = emptyMap(),
    /** True when [primary] is a person's filmography: match year/type strictly. */
    val strictPrimaryMatching: Boolean = false,
    /**
     * True when the query itself names a title (or a person) resolved by TMDB.
     * In that case the semantic/inspiration block must stay out of the grid: the
     * user asked for a specific title, not for genre neighbours. Free-form
     * queries keep the mood suggestions.
     */
    val isDirectLookup: Boolean = false,
    /**
     * Corrected title when TMDB recovered a typo ("dextr" -> "Dexter"). The
     * literal spelling is meaningless, so the grid keeps only the resolved saga
     * plus titles that actually start with the corrected title.
     */
    val typoAnchorTitle: String? = null
) {
    val isResolved: Boolean
        get() = primary.isNotEmpty() || related.isNotEmpty()

    /**
     * True when the item carries the same normalized name as a resolved primary
     * title, every such title has a known year, and the item's years match none
     * of them. This is the "Ted" 2004 unknown short case: the loose display-name
     * match alone must not drag an unrelated namesake into the saga.
     */
    fun isUnrelatedNamesake(item: MetaPreview): Boolean {
        val normalized = searchNormalizeTitle(item.name)
        if (normalized.isEmpty()) return false
        val itemYears = searchReleaseYears(item)
        if (itemYears.isEmpty()) return false
        // A work matched through the anchor's cast/crew is never an unrelated
        // namesake: "ted" 2026 (the animated series) shares Seth MacFarlane and
        // Mark Wahlberg with the 2012 movie, even though "ted" 2024 exists.
        if (sameCastOrCrew.any { it.matchesNormalized(normalized, item, strict = true, itemYears = itemYears) }) {
            return false
        }
        val sameName = primary.filter { it.displayNormalized == normalized }
        if (sameName.isEmpty()) return false
        if (sameName.any { it.year == null }) return false
        return sameName.none { it.year in itemYears }
    }

    /**
     * True when the query was a recovered typo and the item is just a literal
     * hit of the misspelling. "dextr" must show the Dexter saga, not DEXTRA_1,
     * DEXTROSE or "Heritage Minutes: Dextraze": only the primary/related blocks
     * and titles starting with the corrected word survive.
     */
    fun isOutsideTypoUniverse(item: MetaPreview): Boolean {
        val anchorKey = typoAnchorTitle
            ?.let(::searchNormalizeTitle)
            ?.takeIf { it.isNotEmpty() }
            ?: return false
        // The resolved saga is always kept, whatever the user typed.
        if (groupOf(item) <= SEARCH_GROUP_CAST_CREW) return false
        val titleKey = searchNormalizeTitle(item.name)
        return titleKey != anchorKey && !titleKey.startsWith("$anchorKey ")
    }

    /**
     * Titles the post-search fallback must fetch when the base catalogs did not
     * answer. Expansion queries are already scheduled by the resolver, so only
     * the saga titles they do not cover are returned; [isPresent] keeps titles
     * that a successful catalog already delivered.
     */
    internal fun fallbackTitles(
        expansionKeys: Set<String>,
        maxTitles: Int,
        isPresent: (SearchIntentTitle) -> Boolean
    ): List<SearchIntentTitle> {
        if (!isDirectLookup || !isResolved || maxTitles <= 0) return emptyList()
        return (primary + related + sameCastOrCrew)
            .distinctBy { "${it.displayNormalized}|${it.year}|${it.type}" }
            .filterNot { it.displayNormalized in expansionKeys }
            .filterNot(isPresent)
            .take(maxTitles)
    }

    fun groupOf(item: MetaPreview): Int {
        val normalized = searchNormalizeTitle(item.name)
        val years = searchReleaseYears(item)
        return when {
            primary.any { it.matchesNormalized(normalized, item, strictPrimaryMatching, years) } ->
                SEARCH_GROUP_PRIMARY
            related.any { it.matchesNormalized(normalized, item, strict = false, itemYears = years) } ->
                SEARCH_GROUP_RELATED
            sameCastOrCrew.any { it.matchesNormalized(normalized, item, strict = true, itemYears = years) } ->
                SEARCH_GROUP_CAST_CREW
            searchMatchQuality(query, item.name) <= 3 -> SEARCH_GROUP_TEXT
            else -> SEARCH_GROUP_WEAK
        }
    }

    /** Position inside A/B/C (the resolver already sorted them); 0 for D/E. */
    fun intentOrderOf(item: MetaPreview): Int {
        val normalized = searchNormalizeTitle(item.name)
        val years = searchReleaseYears(item)
        // Same normalized name can belong to different works ("Ted" 2012 and the
        // "ted" 2024 series). Try a strict year/type match first so the resolved
        // order is respected instead of keeping whichever addon row arrived first.
        primary.forEachIndexed { index, entry ->
            if (entry.matchesNormalized(normalized, item, strict = true, itemYears = years)) return index
        }
        primary.forEachIndexed { index, entry ->
            if (entry.matchesNormalized(normalized, item, strictPrimaryMatching, years)) return index
        }
        related.forEachIndexed { index, entry ->
            if (entry.matchesNormalized(normalized, item, strict = false, itemYears = years)) return index
        }
        sameCastOrCrew.forEachIndexed { index, entry ->
            if (entry.matchesNormalized(normalized, item, strict = true, itemYears = years)) return index
        }
        return 0
    }

    /**
     * Vote count used for the popularity sort: TMDB votes when the title was
     * resolved, otherwise the addon's vote count, otherwise the rating as a weak
     * proxy (the addon rarely ships vote counts).
     */
    fun fameOf(item: MetaPreview): Int = fameOfNormalized(searchNormalizeTitle(item.name), item)

    /**
     * Group, position and fame in one pass. The popularity sort used to call
     * [groupOf], [intentOrderOf] and [fameOf] inside every comparison, each one
     * normalizing the title and re-parsing its years again: a 130-item grid took
     * seconds before showing the correct order.
     */
    internal fun rankOf(item: MetaPreview): SearchIntentRank {
        val normalized = searchNormalizeTitle(item.name)
        val years = searchReleaseYears(item)
        val group = when {
            primary.any { it.matchesNormalized(normalized, item, strictPrimaryMatching, years) } ->
                SEARCH_GROUP_PRIMARY
            related.any { it.matchesNormalized(normalized, item, strict = false, itemYears = years) } ->
                SEARCH_GROUP_RELATED
            sameCastOrCrew.any { it.matchesNormalized(normalized, item, strict = true, itemYears = years) } ->
                SEARCH_GROUP_CAST_CREW
            searchMatchQuality(query, item.name) <= 3 -> SEARCH_GROUP_TEXT
            else -> SEARCH_GROUP_WEAK
        }
        val order = when {
            primary.any { it.matchesNormalized(normalized, item, strict = true, itemYears = years) } ->
                primary.indexOfFirst { it.matchesNormalized(normalized, item, strict = true, itemYears = years) }
            primary.any { it.matchesNormalized(normalized, item, strictPrimaryMatching, years) } ->
                primary.indexOfFirst { it.matchesNormalized(normalized, item, strictPrimaryMatching, years) }
            related.any { it.matchesNormalized(normalized, item, strict = false, itemYears = years) } ->
                related.indexOfFirst { it.matchesNormalized(normalized, item, strict = false, itemYears = years) }
            sameCastOrCrew.any { it.matchesNormalized(normalized, item, strict = true, itemYears = years) } ->
                sameCastOrCrew.indexOfFirst { it.matchesNormalized(normalized, item, strict = true, itemYears = years) }
            else -> 0
        }
        val confirmedSaga = group >= SEARCH_GROUP_TEXT && sameSaga.any {
            it.matchesNormalized(normalized, item, strict = true, itemYears = years)
        }
        return SearchIntentRank(
            group = group,
            order = order,
            fame = fameOfNormalized(normalized, item),
            confirmedSaga = confirmedSaga
        )
    }

    private fun fameOfNormalized(normalized: String, item: MetaPreview): Int {
        fameByTitle[normalized]?.let { return it }
        item.voteCount?.let { return it }
        return ((item.imdbRating ?: 0f) * 100f).toInt()
    }
}
