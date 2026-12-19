package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.MetaPreview
import java.util.Locale

internal const val SEARCH_TYPO_MIN_LENGTH = 5
internal const val SEARCH_TYPO_MIN_SIMILARITY = 0.82

private val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
private val SEASON_SUFFIX_REGEX = Regex(
    """\s*[-–:,(]*\s*(?:season|stagione|series|volume|vol|part(?:e)?)\s*[-]?\s*\d{1,3}\s*\)?$""",
    RegexOption.IGNORE_CASE
)
private val YEAR_SUFFIX_REGEX = Regex("""\s*[(\[【]?\s*(?:19|20)\d{2}\s*[)\]】]?\s*$""")
private val NON_ALNUM_REGEX = Regex("""[^0-9a-zà-öø-ÿ]+""")
private val WHITESPACE_REGEX = Regex("""\s+""")

/** 0 = exact title match, lower is closer to the typed query. */
internal fun searchMatchQuality(query: String, title: String): Int {
    val q = searchNormalizeText(query)
    val t = searchNormalizeText(title)
    if (q.isEmpty() || t.isEmpty()) return Int.MAX_VALUE
    val qt = searchNormalizeTitle(query)
    val tt = searchNormalizeTitle(title)
    // "the mentalist (2008)" typed against "The Mentalist" is an exact hit, so
    // decorations are stripped from both sides before comparing. A decorated
    // *title* only reaches bucket 0 when it carries no season number, otherwise
    // a single season entry would tie with — and then outrank — the bare show.
    val decoratedExact = qt.isNotEmpty() && tt == qt && SEASON_NUMBER_REGEX.find(title) == null
    return when {
        t == q -> 0
        decoratedExact -> 0
        t.startsWith(q) -> 1
        t.split(' ').any { it.startsWith(q) } -> 2
        // Contiguous phrase implies every token is present, so it ranks above
        // the looser "all tokens somewhere in the title" match.
        t.contains(q) -> 3
        q.split(' ').all { token -> token.isNotEmpty() && t.contains(token) } -> 4
        else -> 5
    }
}

/**
 * Person-specific variant of [searchMatchQuality]. A single-word query like
 * "cranston" must score the same whether it matches a first name ("Cranston
 * Johnson") or a surname ("Bryan Cranston"), so popularity can pick the famous
 * person. The title version gives `startsWith` an extra bucket, which made the
 * obscure actor win just because his name begins with the query.
 */
internal fun personMatchQuality(query: String, name: String): Int {
    val q = searchNormalizeText(query)
    val n = searchNormalizeText(name)
    if (q.isEmpty() || n.isEmpty()) return Int.MAX_VALUE
    val tokens = n.split(' ').filter { it.isNotEmpty() }
    return when {
        n == q -> 0
        tokens.any { it == q } -> 1
        n.startsWith(q) -> 2
        tokens.any { it.startsWith(q) } -> 2
        n.contains(q) -> 3
        q.split(' ').all { token -> token.isNotEmpty() && n.contains(token) } -> 4
        else -> 5
    }
}

/**
 * Franchise root: shorter titles that are a strict prefix of longer ones
 * (e.g. "dexter" owns "dexter new blood") share one family so sequels can sit
 * in release order under the original.
 */
internal fun searchTitleFamily(name: String, allNormalized: List<String>): String {
    val self = searchNormalizeTitle(name)
    if (self.isEmpty()) return self
    var family = self
    for (candidate in allNormalized) {
        if (candidate.length < family.length &&
            family.startsWith(candidate) &&
            (family.length == candidate.length || !family[candidate.length].isLetter())
        ) {
            family = candidate
        }
    }
    return family
}

internal fun searchReleaseYear(item: MetaPreview): Int? {
    listOfNotNull(item.released, item.releaseInfo).forEach { raw ->
        YEAR_REGEX.find(raw)?.value?.toIntOrNull()?.let { return it }
    }
    return null
}

/**
 * Every year advertised by an addon item. Series put the last episode date in
 * [MetaPreview.released] and the full run in [MetaPreview.releaseInfo]:
 * Breaking Bad is "2013-09-29" + "2008-2013". Strict person matching compares
 * against TMDB's first-air year, so it must accept 2008 here, not only 2013.
 */
internal fun searchReleaseYears(item: MetaPreview): Set<Int> {
    val years = LinkedHashSet<Int>()
    listOfNotNull(item.released, item.releaseInfo).forEach { raw ->
        YEAR_REGEX.findAll(raw).forEach { match ->
            match.value.toIntOrNull()?.let { years.add(it) }
        }
    }
    return years
}

/**
 * Intent ladder for a resolved query, lower = earlier: the titles the user
 * means (A), the same universe/franchise (B), other works by the same cast or
 * director (C), other good textual matches (D) and weak matches (E). The old
 * hardcoded "berlino" ladder is gone: the groups now come from [SearchIntent],
 * resolved through TMDB for any query.
 */
private val SEASON_NUMBER_REGEX = Regex(
    """\s(?:season|stagione|series|s|volume|vol|part(?:e)?)\s*[-]?\s*(\d{1,3})(?:\s*[(\[]?(?:19|20)\d{2}[)\]]?)?\s*$""",
    RegexOption.IGNORE_CASE
)

/** Season number extracted from titles like "Show Season 10" so episodes sort 1, 2, 10. */
internal fun searchSeasonNumber(item: MetaPreview): Int? =
    SEASON_NUMBER_REGEX.find(item.name)?.groupValues?.get(1)?.toIntOrNull()

private val QUERY_SEASON_REGEX = Regex(
    """\s+(?:season|stagione|series|s|vol(?:ume)?|part(?:e)?)\s*[-#]?\s*(\d{1,3})\s*$""",
    RegexOption.IGNORE_CASE
)

/**
 * "dexter stagione 2" -> ("dexter", 2): the caller ranks against the base
 * title and [searchResultsComparator] promotes the requested season on top.
 */
internal fun searchQuerySeason(query: String): Pair<String, Int>? {
    val match = QUERY_SEASON_REGEX.find(query) ?: return null
    val season = match.groupValues[1].toIntOrNull() ?: return null
    val base = query.substring(0, match.range.first).trim()
    if (base.isEmpty()) return null
    return base to season
}

/**
 * Similarity used to recover from small typos ("dextr", "breking bad").
 * Short queries stay exact-only so common words cannot pull in unrelated titles.
 */
internal fun searchTypoSimilarity(query: String, title: String): Double {
    val q = searchNormalizeText(query)
    val t = searchNormalizeText(title)
    if (q.length < SEARCH_TYPO_MIN_LENGTH || t.isEmpty()) return 0.0
    val longest = maxOf(q.length, t.length)
    if (longest == 0) return 0.0
    return 1.0 - levenshteinDistance(q, t).toDouble() / longest
}

private fun levenshteinDistance(a: String, b: String): Int {
    var previous = IntArray(b.length + 1) { it }
    var current = IntArray(b.length + 1)
    for (i in a.indices) {
        current[0] = i + 1
        for (j in b.indices) {
            val substitution = previous[j] + if (a[i] == b[j]) 0 else 1
            current[j + 1] = minOf(
                current[j] + 1,
                previous[j + 1] + 1,
                substitution
            )
        }
        val swap = previous
        previous = current
        current = swap
    }
    return previous[b.length]
}

internal fun searchNormalizeTitle(name: String): String {
    var base = searchNormalizeText(name)
    while (true) {
        val noSeason = base.replace(SEASON_SUFFIX_REGEX, "").trim()
        val noYear = noSeason.replace(YEAR_SUFFIX_REGEX, "").trim()
        if (noYear == base) break
        base = noYear
    }
    return base.trim()
}

internal fun searchNormalizeText(value: String): String =
    NON_ALNUM_REGEX
        .replace(value.lowercase(Locale.ROOT), " ")
        .trim()
        .replace(WHITESPACE_REGEX, " ")

/** Popularity of one franchise branch: best rating in the branch + its root title. */
internal data class SearchFranchiseRank(val bestRating: Float, val franchise: String)

/**
 * One result with every ranking key already computed once. The previous
 * comparator recalculated normalization, regexes and intent matches for both
 * items on every comparison: a 130-item grid spent 3-4 seconds paging the TV
 * CPU and kept the old order on screen. Keys are immutable and cheap to sort.
 */
private data class RankCandidate(
    val item: MetaPreview,
    val matchQuality: Int,
    val seasonMatch: Int,
    val familyRank: Int,
    val franchiseRating: Float,
    val franchise: String,
    val releaseYear: Int,
    val seasonNumber: Int,
    val rating: Float,
    val lowerName: String
)

/**
 * Relevance first (closer title match), then more popular franchises, and
 * within one franchise oldest release first (Dexter before Dexter: New Blood).
 * [familyRankByTitle] maps normalized title -> family popularity rank and is
 * computed once per result set by [rankSearchResults] (no shared mutable state).
 * [franchiseRankByTitle] ranks the branch each title belongs to (e.g. every
 * "Tokyo Ghoul*" spin-off under the "Tokyo Ghoul" branch) by its best rating,
 * so popular spin-off groups stay together and rank by popularity while deep
 * cuts of the same root word fall behind even when they are older releases.
 * When [requiredSeason] is set (query ended with "season N"), items matching
 * that season win among equally relevant title matches.
 */
private fun rankCandidates(
    query: String,
    familyRankByTitle: Map<String, Int>,
    requiredSeason: Int?,
    franchiseRankByTitle: Map<String, SearchFranchiseRank>,
    items: List<MetaPreview>
): List<RankCandidate> = items.map { item ->
    val normalized = searchNormalizeTitle(item.name)
    val franchise = franchiseRankByTitle[normalized]
    val seasonNumber = searchSeasonNumber(item)
    RankCandidate(
        item = item,
        matchQuality = searchMatchQuality(query, item.name),
        seasonMatch = if (requiredSeason == null || seasonNumber == requiredSeason) 0 else 1,
        familyRank = familyRankByTitle[normalized] ?: 0,
        franchiseRating = franchise?.bestRating ?: -1f,
        franchise = franchise?.franchise ?: normalized,
        releaseYear = searchReleaseYear(item) ?: Int.MAX_VALUE,
        seasonNumber = seasonNumber ?: Int.MAX_VALUE,
        rating = item.imdbRating ?: -1f,
        lowerName = item.name.lowercase(Locale.ROOT)
    )
}

private val RANK_CANDIDATE_COMPARATOR: Comparator<RankCandidate> =
    compareBy<RankCandidate> { it.matchQuality }
        .thenBy { it.seasonMatch }
        .thenBy { it.familyRank }
        .thenByDescending { it.franchiseRating }
        .thenBy { it.franchise }
        .thenBy { it.releaseYear }
        .thenBy { it.seasonNumber }
        .thenByDescending { it.rating }
        .thenBy { it.lowerName }
        .thenBy { it.item.id }

/**
 * Sorts a merged search grid: best title matches first, popular franchises
 * ahead of deep cuts, and sequels after their original in release order.
 */
internal fun rankSearchResults(query: String, items: List<MetaPreview>): List<MetaPreview> {
    if (items.size <= 1) return items

    val (baseQuery, requiredSeason) = searchQuerySeason(query) ?: (query to null)

    val normalizedTitles = items
        .map { searchNormalizeTitle(it.name) }
        .filter { it.isNotEmpty() }
        .distinct()
        .sortedBy { it.length }

    val families = LinkedHashMap<String, String>()
    normalizedTitles.forEach { normalized ->
        families[normalized] = searchTitleFamily(
            name = normalized,
            allNormalized = normalizedTitles
        )
    }

    val bestRatingByFamily = HashMap<String, Float>()
    items.forEach { item ->
        val family = families[searchNormalizeTitle(item.name)] ?: searchNormalizeTitle(item.name)
        val rating = item.imdbRating ?: -1f
        if (rating > (bestRatingByFamily[family] ?: Float.NEGATIVE_INFINITY)) {
            bestRatingByFamily[family] = rating
        }
    }

    val familyRank = bestRatingByFamily.entries
        .sortedWith(
            compareByDescending<Map.Entry<String, Float>> { it.value }
                .thenBy { it.key }
        )
        .mapIndexed { index, entry -> entry.key to index }
        .toMap()

    val familyRankByTitle = families.entries
        .map { (normalized, family) -> normalized to (familyRank[family] ?: Int.MAX_VALUE) }
        .toMap()

    // Branch structure: each title's parent is the longest shorter result title
    // that prefixes it ("tokyo ghoul re" -> "tokyo ghoul" -> "tokyo").
    val parentOf = HashMap<String, String>(normalizedTitles.size)
    normalizedTitles.forEach { title ->
        var longest: String? = null
        normalizedTitles.forEach { candidate ->
            if (candidate.length < title.length &&
                title.startsWith(candidate) &&
                !title[candidate.length].isLetter() &&
                (longest == null || candidate.length > longest!!.length)
            ) {
                longest = candidate
            }
        }
        longest?.let { parentOf[title] = it }
    }
    val branchHeads = HashSet<String>()
    parentOf.values.forEach { branchHeads.add(it) }

    // Franchise branch: a title that has spin-offs heads its own branch; a
    // childless title keeps its own branch instead of collapsing into the bare
    // root word ("Tokyo Godfathers" stays its own franchise even when a result
    // titled exactly "Tokyo" exists), otherwise it climbs to the branch head.
    val franchiseOf = HashMap<String, String>(normalizedTitles.size)
    normalizedTitles.forEach { title ->
        var current = title
        var guard = 0
        while (guard++ <= normalizedTitles.size) {
            val parent = parentOf[current] ?: break
            if (current in branchHeads) break
            if (parentOf[parent] == null) break
            current = parent
        }
        franchiseOf[title] = current
    }

    val bestRatingByFranchise = HashMap<String, Float>()
    items.forEach { item ->
        val normalized = searchNormalizeTitle(item.name)
        val franchise = franchiseOf[normalized] ?: normalized
        val rating = item.imdbRating ?: -1f
        if (rating > (bestRatingByFranchise[franchise] ?: Float.NEGATIVE_INFINITY)) {
            bestRatingByFranchise[franchise] = rating
        }
    }

    val franchiseRankByTitle = normalizedTitles
        .map { normalized ->
            val franchise = franchiseOf[normalized] ?: normalized
            normalized to SearchFranchiseRank(
                bestRating = bestRatingByFranchise[franchise] ?: -1f,
                franchise = franchise
            )
        }
        .toMap()

    return rankCandidates(
        query = baseQuery,
        familyRankByTitle = familyRankByTitle,
        requiredSeason = requiredSeason,
        franchiseRankByTitle = franchiseRankByTitle,
        items = items
    ).sortedWith(RANK_CANDIDATE_COMPARATOR).map { it.item }
}

/** Sort orderings offered for the merged search results grid. */
internal enum class SearchSortMode { POPULARITY, RELEASE, RATING }

private val ISO_DATE_REGEX = Regex("""(\d{4})-(\d{2})-(\d{2})""")
private val DAY_FIRST_DATE_REGEX = Regex("""(\d{1,2})/(\d{1,2})/(\d{4})""")

/**
 * Comparable release stamp (yyyyMMdd) for the RELEASE sort: full dates keep day
 * precision, year-only values land on Jan 1 of that year, unknown dates return
 * null so they sink to the end of a descending sort.
 */
internal fun searchReleaseStamp(item: MetaPreview): Long? {
    listOfNotNull(item.released, item.releaseInfo).forEach { raw ->
        ISO_DATE_REGEX.find(raw)?.let { match ->
            val (year, month, day) = match.destructured
            return year.toLong() * 10000L + month.toLong() * 100L + day.toLong()
        }
        DAY_FIRST_DATE_REGEX.find(raw)?.let { match ->
            val (day, month, year) = match.destructured
            return year.toLong() * 10000L + month.toLong() * 100L + day.toLong()
        }
        YEAR_REGEX.find(raw)?.value?.toIntOrNull()?.let { return it * 10000L + 101L }
    }
    return null
}

/**
 * Popularity proxy for the POPULARITY sort:
 *
 *  1. When an intent was resolved, its groups come first: A (the titles the
 *     user means), B (same universe/franchise), C (same cast or director),
 *     D (other good textual matches), E (weak matches). Inside A/B/C the
 *     resolver's order decides, so a famous franchise can outrank an obscure
 *     namesake without any hardcoded title.
 *  2. Inside D/E: match quality first (exact → prefix → word prefix → contains
 *     → all tokens → no match), then real fame (TMDB votes when known). In D
 *     and E only, confirmed same-saga titles (shared network/company/
 *     collection) lead before the other textual matches: "dextr" resolves to
 *     Dexter, so "Dexter: Early Cuts" stays in E (typo) but leads it.
 *  3. Without an intent (TMDB unavailable) the previous textual ranking still
 *     applies: match quality, then votes, then rating.
 */
private data class PopularityCandidate(
    val item: MetaPreview,
    val group: Int,
    val order: Int,
    val sagaPriority: Int,
    val matchQuality: Int,
    val fame: Int,
    val votes: Int,
    val rating: Float
)

private val INTENT_POPULARITY_COMPARATOR: Comparator<PopularityCandidate> =
    compareBy<PopularityCandidate> { it.group }
        .thenBy { it.order }
        .thenBy { it.sagaPriority }
        .thenBy { it.matchQuality }
        .thenByDescending { it.fame }
        .thenByDescending { it.rating }

private val TEXT_POPULARITY_COMPARATOR: Comparator<PopularityCandidate> =
    compareBy<PopularityCandidate> { it.matchQuality }
        .thenByDescending { it.votes }
        .thenByDescending { it.rating }

private fun popularityCandidates(
    query: String,
    intent: SearchIntent?,
    items: List<MetaPreview>
): Pair<List<PopularityCandidate>, Comparator<PopularityCandidate>> {
    if (intent != null && intent.isResolved) {
        val candidates = items.map { item ->
            val rank = intent.rankOf(item)
            PopularityCandidate(
                item = item,
                group = rank.group,
                order = rank.order,
                sagaPriority = if (rank.group >= SEARCH_GROUP_TEXT && !rank.confirmedSaga) 1 else 0,
                matchQuality = if (rank.group >= SEARCH_GROUP_TEXT) {
                    searchMatchQuality(query, item.name)
                } else {
                    0
                },
                fame = rank.fame,
                votes = item.voteCount ?: -1,
                rating = item.imdbRating ?: Float.NEGATIVE_INFINITY
            )
        }
        return candidates to INTENT_POPULARITY_COMPARATOR
    }
    val candidates = items.map { item ->
        PopularityCandidate(
            item = item,
            group = 0,
            order = 0,
            sagaPriority = 0,
            matchQuality = searchMatchQuality(query, item.name),
            fame = 0,
            votes = item.voteCount ?: -1,
            rating = item.imdbRating ?: Float.NEGATIVE_INFINITY
        )
    }
    return candidates to TEXT_POPULARITY_COMPARATOR
}

/**
 * Re-orders already-ranked results for the selected mode. POPULARITY follows
 * the intent bands; RELEASE and RATING are rigid descending sorts that ignore
 * relevance (as requested), and every sort is stable so ties keep the relevance
 * order computed by [rankSearchResults].
 */
internal fun orderSearchResults(
    mode: SearchSortMode,
    items: List<MetaPreview>,
    query: String = "",
    intent: SearchIntent? = null
): List<MetaPreview> =
    when (mode) {
        SearchSortMode.POPULARITY -> {
            val (candidates, comparator) = popularityCandidates(query, intent, items)
            candidates.sortedWith(comparator).map { it.item }
        }
        SearchSortMode.RELEASE ->
            items.sortedWith(
                compareByDescending<MetaPreview> {
                    searchReleaseStamp(it) ?: Long.MIN_VALUE
                }
            )
        SearchSortMode.RATING ->
            items.sortedWith(
                compareByDescending<MetaPreview> {
                    it.imdbRating ?: Float.NEGATIVE_INFINITY
                }
            )
    }
