package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbCollectionPart
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbMultiSearchResult
import com.nuvio.tv.data.remote.api.TmdbPersonCreditCast
import com.nuvio.tv.data.remote.api.TmdbPersonCreditCrew
import com.nuvio.tv.data.remote.api.TmdbRecommendationResult
import com.nuvio.tv.data.remote.mood.MoodFilters
import com.nuvio.tv.domain.model.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private val TMDB_API_KEY = BuildConfig.TMDB_API_KEY

private const val MIN_INTENT_QUERY_LENGTH = 3
private const val MIN_ANCHOR_VOTES = 25
private const val MAX_PRIMARY_TITLES = 6
private const val MAX_INSPIRATION_TITLES = 8
private const val MAX_RELATED_TITLES = 3
private const val MAX_SAME_SAGA_CANDIDATES = 6
private const val MAX_RELATED_CANDIDATES = 8
private const val MAX_RELATED_COMPANIES = 4
private const val MAX_RECOMMENDED_RELATED = 3
/** Recommendations are scanned beyond the first few: spin-offs are not always the most popular. */
private const val MAX_RECOMMENDED_SCAN = 10
private const val MAX_MOVIE_RELATED_CANDIDATES = 6
private const val MIN_MOVIE_KEYWORD_SPIN_OFF_VOTES = 50
/** Group C "same cast or director": only the billed leads and the director/creator. */
private const val MAX_CAST_CREW_CAST = 3
private const val MAX_CAST_CREW_DIRECTORS = 2
private const val MAX_CAST_CREW_TITLES = 8
private const val MAX_CAST_CREW_EXPANSION_QUERIES = 2
/** A shared cast member needs some fame; a shared director/creator does not. */
private const val MIN_CAST_CREW_VOTES = 50
private const val MIN_CAST_CREW_CREW_VOTES = 0
private const val CAST_CREW_CAST_WEIGHT = 1
private const val CAST_CREW_CREATOR_WEIGHT = 2
private const val MAX_ANCHOR_CAST = 15
private const val TMDB_GENRE_DOCUMENTARY = 99
private const val MAX_EXPANSION_QUERIES = 4
/** Exact lookups already get sequels from the base query; cast/crew titles need room too. */
private const val MAX_EXACT_EXPANSION_QUERIES = 4
private const val MAX_PERSON_TITLES = 6
private const val MAX_PERSON_CAST_NAMES = 4
private const val MAX_ALT_TITLE_LOOKUPS = 3
private const val MAX_INTENT_CACHE = 128
private const val MAX_MOOD_CACHE = 32
private const val MAX_RECOVERY_QUERIES = 6
private const val RESOLVE_TIMEOUT_MS = 7_000L
private const val LOCAL_MOOD_TIMEOUT_MS = 9_000L

private val DIRECTOR_JOBS = setOf("director", "creator", "writer", "screenplay", "story")
private val PERSON_EXCLUDED_GENRES = setOf(10763, 10764, 10767)
private val CAST_CREW_EXCLUDED_GENRES = PERSON_EXCLUDED_GENRES + TMDB_GENRE_DOCUMENTARY
private val CAST_CREW_DIRECTOR_JOBS = setOf("director", "creator")
private val SEQUEL_SUFFIX_REGEX = Regex(
    """(?:part|chapter|capitolo)?\s*(?:\d{1,3}|i{1,3}|iv|v|vi{0,3}|ix|x{1,3})""",
    RegexOption.IGNORE_CASE
)

/** TMDB movie genre ids by the Italian labels used by the filter dialog. */
private val MOOD_MOVIE_GENRES = mapOf(
    "azione" to 28,
    "avventura" to 12,
    "animazione" to 16,
    "commedia" to 35,
    "crime" to 80,
    "documentario" to 99,
    "dramma" to 18,
    "famiglia" to 10751,
    "fantasy" to 14,
    "guerra" to 10752,
    "horror" to 27,
    "mistero" to 9648,
    "musica" to 10402,
    "romantico" to 10749,
    "fantascienza" to 878,
    "storia" to 36,
    "thriller" to 53,
    "western" to 37
)

/** TV has a different id set; several movie genres have no direct TV equivalent. */
private val MOOD_TV_GENRES = mapOf(
    "azione" to 10759,
    "avventura" to 10759,
    "animazione" to 16,
    "commedia" to 35,
    "crime" to 80,
    "documentario" to 99,
    "dramma" to 18,
    "famiglia" to 10751,
    "fantasy" to 10765,
    "guerra" to 10768,
    "horror" to 9648,
    "mistero" to 9648,
    "musica" to 10767,
    "romantico" to 18,
    "fantascienza" to 10765,
    "storia" to 18,
    "thriller" to 9648,
    "western" to 37
)

/** Movie genre id -> closest TV genre id for mood searches. */
private val MOVIE_TO_TV_GENRE = mapOf(
    28 to 10759,
    12 to 10759,
    14 to 10765,
    27 to 9648,
    878 to 10765,
    10749 to 18,
    36 to 18,
    10402 to 10767,
    10752 to 10768,
    53 to 9648
)

/** Provider ids accepted by discover, limited to the services offered by the dialog. */
private val MOOD_PROVIDER_IDS = mapOf(
    "netflix" to 8,
    "amazon prime video" to 119,
    "disney plus" to 337,
    "now tv" to 39,
    "rai play" to 222,
    "mediaset infinity" to 359,
    "apple tv plus" to 350,
    "paramount plus" to 531,
    "max" to 1899,
    "crunchyroll" to 283,
    "timvision" to 109
)

private val SPIN_OFF_KEYWORDS = setOf("spin off", "spin-off", "prequel")
/** Franchise continuations may only carry the broader "sequel" tag (Dexter: New Blood). */
private val SAGA_KEYWORDS = SPIN_OFF_KEYWORDS + "sequel"
private val INSPIRATION_GENRES = linkedMapOf(
    "crime" to 80,
    "poliz" to 80,
    "rapina" to 80,
    "thriller" to 53,
    "suspense" to 53,
    "psicologic" to 53,
    "psychologic" to 53,
    "mind bending" to 9648,
    "mind-bending" to 9648,
    "mister" to 9648,
    "mystery" to 9648,
    "dramm" to 18,
    "drama" to 18,
    "commedi" to 35,
    "comedy" to 35,
    "romantic" to 10749,
    "romant" to 10749,
    "fantascienz" to 878,
    "sci fi" to 878,
    "science fiction" to 878,
    "distopic" to 878,
    "dystopian" to 878,
    "dark" to 53,
    "feel good" to 35,
    "feel-good" to 35,
    "horror" to 27,
    "azione" to 28,
    "action" to 28
)

/**
 * Resolves what the user actually means by a search query with TMDB, so the
 * results grid can rank intent and franchise instead of literal text only.
 *
 * Resolution is best effort: any network failure simply yields no intent and
 * the search keeps the plain textual ranking. Successful resolutions are cached
 * per query+language for the app session.
 */
@Singleton
class SearchIntentResolver @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore
) {
    private val cache = ConcurrentHashMap<String, SearchIntent>()
    private val alternativeTitleCache = ConcurrentHashMap<String, List<String>>()
    private val localMoodCache = ConcurrentHashMap<String, List<SearchIntentTitle>>()
    private val personCreditsCache = ConcurrentHashMap<String, List<SearchIntentTitle>>()

    suspend fun resolve(query: String): SearchIntent? {
        val trimmed = query.trim()
        if (trimmed.length < MIN_INTENT_QUERY_LENGTH || TMDB_API_KEY.isBlank()) return null
        val language = runCatching {
            tmdbSettingsDataStore.settings.first().language
        }.getOrDefault("en")
        val key = "${trimmed.lowercase(Locale.ROOT)}|$language"
        cache[key]?.let { return it }

        val resolved = try {
            withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { buildIntent(trimmed, language) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        if (resolved != null && resolved.isResolved) {
            if (cache.size >= MAX_INTENT_CACHE) cache.clear()
            cache[key] = resolved
            return resolved
        }
        return null
    }

    /** Suggestions for Inspiration: title recommendations first, mood genres otherwise. */
    suspend fun inspirationCandidates(query: String): List<SearchIntentTitle> {
        val trimmed = query.trim()
        val language = runCatching {
            tmdbSettingsDataStore.settings.first().language
        }.getOrDefault("en")
        val key = "${trimmed.lowercase(Locale.ROOT)}|$language"
        val intent = cache[key]
        val titleSuggestions = (intent?.inspiration.orEmpty() + intent?.related.orEmpty())
            .distinctBy { it.displayNormalized }
            .take(MAX_INSPIRATION_TITLES)
        if (titleSuggestions.isNotEmpty()) return titleSuggestions
        if (TMDB_API_KEY.isBlank()) return emptyList()

        android.util.Log.w(
            "SearchIntentResolver",
            "inspiration fallback start query='$trimmed' language='$language' cacheHit=${intent != null}"
        )

        // Do not call resolve() here: it also waits for recommendation, similar,
        // franchise and cast requests. Inspiration must still work when one of
        // those endpoints is unavailable or slow.
        val searchResults = try {
            tmdbApi.searchMulti(TMDB_API_KEY, trimmed, language).body()?.results.orEmpty()
        } catch (error: Exception) {
            android.util.Log.w("SearchIntentResolver", "inspiration title lookup failed", error)
            emptyList()
        }
        val anchor = searchResults.mapNotNull { it.toCandidate(trimmed) }
            .filter { it.quality <= 1 && it.votes >= MIN_ANCHOR_VOTES }
            .maxByOrNull { it.votes }
        android.util.Log.w(
            "SearchIntentResolver",
            "inspiration title lookup rows=${searchResults.size} anchor=${anchor?.title} id=${anchor?.tmdbId}"
        )
        if (anchor != null) {
            val popularByGenre = genreSimilarTitlesFor(anchor, trimmed, language)
                .filter { it.votes >= MIN_ANCHOR_VOTES }
                .distinctBy { it.key }
                .take(MAX_INSPIRATION_TITLES)
                .map { it.toIntentTitle(expansionQuery = it.title) }
            android.util.Log.w(
                "SearchIntentResolver",
                "inspiration genre candidates count=${popularByGenre.size} titles=${popularByGenre.map { it.displayTitle }}"
            )
            if (popularByGenre.isNotEmpty()) return popularByGenre
        }
        val normalized = searchNormalizeText(query)
        val genreIds = INSPIRATION_GENRES.entries
            .filter { (term, _) -> normalized.contains(searchNormalizeText(term)) }
            .map { it.value }
            .distinct()
        if (genreIds.isEmpty()) return emptyList()

        val genres = genreIds.joinToString("|")
        val results = coroutineScope {
            val movies = async {
                safeCall {
                    tmdbApi.discoverMovies(
                        apiKey = TMDB_API_KEY,
                        language = language,
                        page = 1,
                        sortBy = "popularity.desc",
                        voteCountGte = 30,
                        withGenres = genres
                    ).body()?.results.orEmpty().map { it.toIntentTitle("movie") }
                }.orEmpty()
            }
            val series = async {
                safeCall {
                    tmdbApi.discoverTv(
                        apiKey = TMDB_API_KEY,
                        language = language,
                        page = 1,
                        sortBy = "popularity.desc",
                        voteCountGte = 30,
                        withGenres = genres
                    ).body()?.results.orEmpty().map { it.toIntentTitle("tv") }
                }.orEmpty()
            }
            (movies.await() + series.await())
        }
        return results
            .distinctBy { it.displayNormalized }
            .sortedByDescending { it.fame }
            .take(MAX_INSPIRATION_TITLES)
            .map { it.copy(expansionQuery = it.displayTitle) }
    }

    /**
     * Local reserve for the semantic search. Used when the Edge Function fails:
     * title queries reuse the TMDB recommendations, while filter-only searches
     * are mapped to discover (genres, years, runtime, country, providers,
     * status and excluded keywords). Results are still resolved against addons.
     */
    suspend fun localMoodCandidates(
        query: String,
        filters: MoodFilters
    ): List<SearchIntentTitle> {
        val trimmed = query.trim()
        if (trimmed.length < MIN_INTENT_QUERY_LENGTH && filters.activeCount == 0) {
            return emptyList()
        }
        if (TMDB_API_KEY.isBlank()) return emptyList()
        val language = runCatching {
            tmdbSettingsDataStore.settings.first().language
        }.getOrDefault("en")
        val key = "mood|${trimmed.lowercase(Locale.ROOT)}|$language|${filters.hashCode()}"
        localMoodCache[key]?.let { return it }

        val resolved = try {
            withTimeoutOrNull(LOCAL_MOOD_TIMEOUT_MS) {
                buildLocalMoodCandidates(trimmed, filters, language)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }.orEmpty()
            .distinctBy { "${it.type}:${it.displayNormalized}:${it.year ?: 0}" }
            .take(MAX_INSPIRATION_TITLES)

        if (resolved.isNotEmpty()) {
            if (localMoodCache.size >= MAX_MOOD_CACHE) localMoodCache.clear()
            localMoodCache[key] = resolved
        }
        return resolved
    }

    private suspend fun buildLocalMoodCandidates(
        query: String,
        filters: MoodFilters,
        language: String
    ): List<SearchIntentTitle> {
        if (filters.activeCount == 0) {
            val inspiration = inspirationCandidates(query)
            if (inspiration.isNotEmpty()) return inspiration
            val person = findPerson(query, language) ?: return emptyList()
            return personTitles(person, language).take(MAX_INSPIRATION_TITLES)
        }

        val types = when {
            filters.mediaTypes.contains("movie") && !filters.mediaTypes.contains("tv") ->
                listOf("movie")
            filters.mediaTypes.contains("tv") && !filters.mediaTypes.contains("movie") ->
                listOf("tv")
            else -> listOf("movie", "tv")
        }
        val castNames = filters.cast
            .flatMap { it.split(",") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { searchNormalizeText(it) }
            .take(MAX_PERSON_CAST_NAMES)
        if (castNames.isNotEmpty()) {
            return castFilteredTitles(castNames, types, filters, language)
        }

        val anchor = if (query.length >= MIN_INTENT_QUERY_LENGTH) {
            findTitleAnchor(query, language)
        } else {
            null
        }
        val anchorGenres = if (anchor != null) {
            genresFor(anchor, language)
        } else {
            emptyList()
        }
        val (textMovieGenres, textTvGenres) = queryGenreIds(query)
        val movieGenres = filtersGenreIds(filters.genres, MOOD_MOVIE_GENRES)
        val tvGenres = filtersGenreIds(filters.genres, MOOD_TV_GENRES)
        val providerIds = filters.providers.mapNotNull { value ->
            MOOD_PROVIDER_IDS[searchNormalizeText(value)]
        }.distinct()
        val withoutKeywords = keywordIdsFor(filters.excludeTags)
        val watchRegion = filters.country?.takeIf { it.isNotBlank() } ?: "IT"

        val discovered = coroutineScope {
            types.map { mediaType ->
                async {
                    val genreIds = when {
                        filters.genres.isNotEmpty() -> {
                            if (mediaType == "movie") movieGenres else tvGenres
                        }
                        anchor != null && anchor.mediaType == mediaType -> anchorGenres
                        else -> {
                            if (mediaType == "movie") textMovieGenres else textTvGenres
                        }
                    }
                    discoverMoodTitles(
                        mediaType = mediaType,
                        genreIds = genreIds,
                        filters = filters,
                        providerIds = providerIds,
                        withoutKeywords = withoutKeywords,
                        watchRegion = watchRegion,
                        language = language
                    )
                }
            }.awaitAll().flatten()
        }

        return discovered
            .distinctBy { "${it.type}:${it.displayNormalized}:${it.year ?: 0}" }
            .sortedWith(
                compareByDescending<SearchIntentTitle> { it.fame }
                    .thenByDescending { it.year ?: 0 }
            )
            .take(MAX_INSPIRATION_TITLES)
    }

    private suspend fun castFilteredTitles(
        castNames: List<String>,
        types: List<String>,
        filters: MoodFilters,
        language: String
    ): List<SearchIntentTitle> {
        val people = castNames.mapNotNull { name -> findPerson(name, language) }
            .distinctBy { it.id }
        if (people.isEmpty()) return emptyList()
        val perPerson = people.map { person ->
            personTitles(person, language).associateBy {
                "${it.type}:${it.displayNormalized}:${it.year ?: 0}"
            }
        }
        val merged = if (perPerson.size == 1) {
            perPerson.first().values.toList()
        } else {
            val commonKeys = perPerson.map { it.keys }.reduce { acc, keys -> acc intersect keys }
            perPerson.first().filterKeys { it in commonKeys }.values.toList()
        }
        val allowedTypes = types.mapTo(mutableSetOf()) { if (it == "movie") ContentType.MOVIE else ContentType.SERIES }
        return merged
            .filter { it.type == null || it.type in allowedTypes }
            .filter { title ->
                (filters.yearMin == null || (title.year ?: Int.MIN_VALUE) >= filters.yearMin) &&
                    (filters.yearMax == null || (title.year ?: Int.MAX_VALUE) <= filters.yearMax)
            }
            .sortedByDescending { it.fame }
            .take(MAX_INSPIRATION_TITLES)
    }

    private suspend fun discoverMoodTitles(
        mediaType: String,
        genreIds: List<Int>,
        filters: MoodFilters,
        providerIds: List<Int>,
        withoutKeywords: List<Int>,
        watchRegion: String,
        language: String
    ): List<SearchIntentTitle> {
        val genres = genreIds.distinct().take(4).joinToString("|").takeIf { it.isNotBlank() }
        val providers = providerIds.take(4).joinToString("|").takeIf { it.isNotBlank() }
        val excluded = withoutKeywords.distinct().joinToString(",").takeIf { it.isNotBlank() }
        val yearMin = filters.yearMin?.let { "$it-01-01" }
        val yearMax = filters.yearMax?.let { "$it-12-31" }
        val results = safeCall {
            when (mediaType) {
                "movie" -> tmdbApi.discoverMovies(
                    apiKey = TMDB_API_KEY,
                    language = language,
                    page = 1,
                    sortBy = "popularity.desc",
                    voteCountGte = MIN_ANCHOR_VOTES,
                    withGenres = genres,
                    releaseDateGte = yearMin,
                    releaseDateLte = yearMax,
                    runtimeGte = filters.runtimeMin,
                    runtimeLte = filters.runtimeMax,
                    withOriginCountry = filters.country,
                    watchRegion = watchRegion.takeIf { providers != null },
                    withWatchProviders = providers,
                    withoutKeywords = excluded
                ).body()?.results
                else -> tmdbApi.discoverTv(
                    apiKey = TMDB_API_KEY,
                    language = language,
                    page = 1,
                    sortBy = "popularity.desc",
                    voteCountGte = MIN_ANCHOR_VOTES,
                    withGenres = genres,
                    firstAirDateGte = yearMin,
                    firstAirDateLte = yearMax,
                    runtimeGte = filters.runtimeMin,
                    runtimeLte = filters.runtimeMax,
                    withOriginCountry = filters.country,
                    withStatus = filters.seriesStatus.takeIf { it.isNotEmpty() }?.joinToString("|"),
                    watchRegion = watchRegion.takeIf { providers != null },
                    withWatchProviders = providers,
                    withoutKeywords = excluded
                ).body()?.results
            }
        }.orEmpty()
        return results.mapNotNull { it.toIntentTitle(mediaType) }
    }

    private suspend fun findTitleAnchor(query: String, language: String): IntentCandidate? {
        val multi = safeCall {
            tmdbApi.searchMulti(TMDB_API_KEY, query, language).body()?.results
        }.orEmpty()
        val candidates = multi.mapNotNull { it.toCandidate(query) }
        val exact = candidates
            .filter { it.quality <= 1 && it.votes >= MIN_ANCHOR_VOTES }
            .minWithOrNull(compareBy<IntentCandidate> { -it.votes }.thenBy { it.quality })
        return exact ?: fuzzyAnchor(candidates, query)
    }

    private suspend fun findPerson(name: String, language: String): PersonCandidate? {
        val multi = safeCall {
            tmdbApi.searchMulti(TMDB_API_KEY, name, language).body()?.results
        }.orEmpty()
        return multi.mapNotNull { it.toPersonCandidate(name) }
            .minWithOrNull(
                compareBy<PersonCandidate> { it.quality }
                    .thenByDescending { it.popularity }
            )
    }

    private suspend fun genresFor(anchor: IntentCandidate, language: String): List<Int> =
        safeCall {
            when (anchor.mediaType) {
                "tv" -> tmdbApi.getTvDetails(anchor.tmdbId, TMDB_API_KEY, language)
                    .body()?.genres
                else -> tmdbApi.getMovieDetails(anchor.tmdbId, TMDB_API_KEY, language)
                    .body()?.genres
            }
        }.orEmpty().map { it.id }.distinct()

    private fun filtersGenreIds(names: List<String>, mapping: Map<String, Int>): List<Int> =
        names.mapNotNull { mapping[searchNormalizeText(it)] }.distinct()

    private fun queryGenreIds(query: String): Pair<List<Int>, List<Int>> {
        val normalized = searchNormalizeText(query)
        if (normalized.isEmpty()) return emptyList<Int>() to emptyList()
        val movie = INSPIRATION_GENRES.entries
            .filter { (term, _) -> normalized.contains(searchNormalizeText(term)) }
            .map { it.value }
            .distinct()
        val tv = movie.mapNotNull { MOVIE_TO_TV_GENRE[it] }.distinct()
        return movie to tv
    }

    private suspend fun keywordIdsFor(tags: List<String>): List<Int> = coroutineScope {
        tags
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { searchNormalizeText(it) }
            .map { tag ->
                async {
                    safeCall {
                        tmdbApi.searchKeywords(TMDB_API_KEY, tag).body()
                            ?.results?.firstOrNull()?.id
                    }
                }
            }
            .awaitAll()
            .filterNotNull()
    }

    private suspend fun personTitles(
        person: PersonCandidate,
        language: String
    ): List<SearchIntentTitle> {
        val key = "${person.id}|$language"
        personCreditsCache[key]?.let { return it }
        val credits = safeCall {
            tmdbApi.getPersonCombinedCredits(person.id, TMDB_API_KEY, language).body()
        } ?: return emptyList()
        val titles = buildList {
            credits.cast.orEmpty().forEach { add(it.toPersonIntentTitle()) }
            credits.crew.orEmpty()
                .filter { crew -> crew.job?.trim()?.lowercase(Locale.ROOT) in DIRECTOR_JOBS }
                .forEach { add(it.toPersonIntentTitle()) }
        }
            .filterNotNull()
            .filter { it.fame >= MIN_ANCHOR_VOTES }
            .distinctBy { "${it.type}:${it.displayNormalized}:${it.year ?: 0}" }
            .sortedByDescending { it.fame }
            .take(MAX_PERSON_TITLES)
        if (titles.isNotEmpty()) {
            personCreditsCache[key] = titles
        }
        return titles
    }

    private suspend fun buildIntent(query: String, language: String): SearchIntent? {
        val multi = safeCall {
            tmdbApi.searchMulti(TMDB_API_KEY, query, language).body()?.results
        }.orEmpty()

        val candidates = multi.mapNotNull { it.toCandidate(query) }
        val exactAnchor = candidates
            .filter { it.quality <= 1 && it.votes >= MIN_ANCHOR_VOTES }
            .minWithOrNull(compareBy<IntentCandidate> { -it.votes }.thenBy { it.quality })
        // Exact person names are unambiguous ("Bryan Cranston"): do not spend
        // recovery calls first when the person endpoint can answer immediately.
        val exactPerson = multi.mapNotNull { it.toPersonCandidate(query) }
            .filter { it.quality == 0 }
            .maxByOrNull { it.popularity }
        if (exactAnchor == null && exactPerson != null) {
            return buildPersonIntent(exactPerson, query, language)
        }

        // A wrong letter should not lose the whole franchise. TMDB itself is not
        // fuzzy, so recovery retries the tokens/prefixes and matches the full
        // query against what comes back.
        var searchResults = multi
        var typoAnchor = if (exactAnchor == null) fuzzyAnchor(candidates, query) else null
        if (exactAnchor == null && typoAnchor == null) {
            val recovered = recoverSearchResults(query, language)
            if (recovered.isNotEmpty()) {
                searchResults = multi + recovered
                typoAnchor = fuzzyAnchor(
                    recovered.mapNotNull { it.toCandidate(query) },
                    query
                )
            }
        }
        val anchor = exactAnchor ?: typoAnchor
        if (anchor == null) {
            // "Bryan Cranston", "Vince Gilligan": with no title match, treat an
            // exact/prefix person name as a filmography search.
            val person = searchResults.mapNotNull { it.toPersonCandidate(query) }
                .minWithOrNull(
                    compareBy<PersonCandidate> { it.quality }
                        .thenByDescending { it.popularity }
                )
            if (person != null) return buildPersonIntent(person, query, language)
            return null
        }
        if (typoAnchor != null) {
            android.util.Log.d(
                "SearchIntentResolver",
                "typo anchor query='$query' title='${typoAnchor.title}' votes=${typoAnchor.votes}"
            )
        }

        // Group A: the anchor and its own title branch (same name/direct numbered
        // sequels). Prefix hits like "Teddy" or "Ted Lasso" are good textual
        // matches, not titles the user means, so they fall to group D.
        val anchorTitleKey = searchNormalizeTitle(anchor.title)
        val primaryPool = LinkedHashMap<String, IntentCandidate>()
        candidates.forEach { primaryPool[it.key] = it }
        // A recovered typo anchor is not in the literal search payload: add it so
        // the main title still opens the block ahead of its recommendations.
        primaryPool[anchor.key] = anchor
        val (recommendations, similarTitles, genreSimilarTitles) = coroutineScope {
            val recommendationsJob = async { recommendationsFor(anchor, query, language) }
            val similarJob = async { similarTitlesFor(anchor, query, language) }
            val genreSimilarJob = async { genreSimilarTitlesFor(anchor, query, language) }
            Triple(recommendationsJob.await(), similarJob.await(), genreSimilarJob.await())
        }
        recommendations.forEach { primaryPool.putIfAbsent(it.key, it) }

        val primaryCandidates = orderPrimarySaga(
            candidates = primaryPool.values
                .filter { candidate ->
                    if (candidate.key == anchor.key) return@filter true
                    val titleKey = searchNormalizeTitle(candidate.title)
                    candidate.quality == 0 ||
                        (anchorTitleKey.isNotEmpty() &&
                            (titleKey == anchorTitleKey ||
                                searchIsSameTitleBranch(titleKey, anchorTitleKey)))
                }
                .sortedWith(
                    compareBy<IntentCandidate> { if (it.key == anchor.key) 0 else 1 }
                        .thenBy { it.quality }
                        .thenByDescending { it.votes }
                )
                .take(MAX_PRIMARY_TITLES),
            anchor = anchor
        )
        val primary = enrichPrimaryTitles(primaryCandidates)

        val excluded = (primaryCandidates + anchor).mapTo(mutableSetOf()) { it.key }
        val inspiration = (genreSimilarTitles + recommendations + similarTitles)
            .filter { it.key !in excluded && it.votes >= MIN_ANCHOR_VOTES }
            .distinctBy { it.key }
            .take(MAX_INSPIRATION_TITLES)
            .map { it.toIntentTitle(expansionQuery = it.title) }
        val related = resolveRelated(
            anchor = anchor,
            multiCandidates = candidates,
            recommendations = recommendations,
            language = language,
            excluded = excluded,
            allowSameFranchiseSearch = typoAnchor != null
        )
        // Group C: other works by the anchor's top-billed cast or its director.
        val sameCastOrCrew = sameCastOrCrewTitles(
            anchor = anchor,
            excludedTitles = (primary + related + inspiration)
                .mapTo(HashSet()) { it.displayNormalized },
            language = language
        )
        // Group D tie-break: direct continuations of the anchor title confirmed by
        // strong TMDB metadata (same network/company/collection/original title).
        // They stay in D but lead the other textual matches.
        val sameSaga = sameSagaTitles(
            anchor = anchor,
            candidates = candidates,
            excludedKeys = (primaryCandidates + anchor).mapTo(HashSet()) { it.key },
            excludedTitles = (primary + related + sameCastOrCrew)
                .mapTo(HashSet()) { it.displayNormalized },
            language = language
        )
        val expansionQueries = expansionQueries(
            query = query,
            anchor = anchor,
            related = related,
            sameCastOrCrew = sameCastOrCrew,
            language = language
        )

        val fame = HashMap<String, Int>()
        fun register(title: String?, votes: Int, alias: Boolean = false) {
            val normalized = searchNormalizeTitle(title.orEmpty())
            if (normalized.isEmpty()) return
            if (alias) {
                if (normalized !in fame) fame[normalized] = votes
            } else if (votes >= (fame[normalized] ?: 0)) {
                fame[normalized] = votes
            }
        }
        searchResults.forEach { result ->
            val votes = result.voteCount ?: 0
            register(result.title, votes)
            register(result.name, votes)
            register(result.originalTitle, votes, alias = true)
            register(result.originalName, votes, alias = true)
        }
        primary.forEach { entry ->
            register(entry.displayTitle, entry.fame)
            entry.aliases.forEach { register(it, entry.fame, alias = true) }
        }
        related.forEach { entry ->
            register(entry.displayTitle, entry.fame)
            entry.aliases.forEach { register(it, entry.fame, alias = true) }
        }

        return SearchIntent(
            query = query,
            primary = primary,
            related = related,
            sameCastOrCrew = sameCastOrCrew,
            sameSaga = sameSaga,
            inspiration = inspiration,
            expansionQueries = expansionQueries,
            fameByTitle = fame,
            isDirectLookup = true,
            typoAnchorTitle = typoAnchor?.title
        )
    }

    private fun fuzzyAnchor(candidates: List<IntentCandidate>, query: String): IntentCandidate? =
        candidates.asSequence()
            .filter { it.votes >= MIN_ANCHOR_VOTES }
            .map { candidate -> candidate to searchTypoSimilarity(query, candidate.title) }
            .filter { (_, similarity) -> similarity >= SEARCH_TYPO_MIN_SIMILARITY }
            .maxWithOrNull(
                compareBy<Pair<IntentCandidate, Double>> { it.second }
                    .thenBy { it.first.votes }
            )
            ?.first

    /**
     * TMDB search is not fuzzy: "dextr" or "breking bad" return no usable title.
     * Retry a few deduped token/prefix variants and merge what comes back. The
     * caller still matches the *full* query against these candidates with
     * [searchTypoSimilarity], so a partial match (e.g. the token "bad") cannot
     * become an anchor unless the whole query looks like the title.
     */
    private suspend fun recoverSearchResults(
        query: String,
        language: String
    ): List<TmdbMultiSearchResult> {
        val normalized = searchNormalizeText(query)
        if (normalized.length < SEARCH_TYPO_MIN_LENGTH) return emptyList()
        val tokens = normalized.split(" ")
            .filter { it.length >= MIN_INTENT_QUERY_LENGTH }
        val variants = linkedSetOf<String>()
        fun addVariant(value: String) {
            val trimmed = value.trim()
            val key = searchNormalizeText(trimmed)
            if (key.isNotEmpty() && key != normalized) variants.add(trimmed)
        }
        // Drop the final character: "dextr" -> "dext", which TMDB can prefix-match.
        addVariant(normalized.dropLast(1))
        tokens.sortedByDescending { it.length }.forEach { token ->
            addVariant(token)
            if (token.length >= 6) addVariant(token.dropLast(1))
        }
        if (variants.isEmpty()) return emptyList()

        return coroutineScope {
            variants
                .take(MAX_RECOVERY_QUERIES)
                .map { variant ->
                    async {
                        safeCall {
                            tmdbApi.searchMulti(TMDB_API_KEY, variant, language)
                                .body()?.results
                        }.orEmpty()
                    }
                }
                .awaitAll()
                .flatten()
                .distinctBy { "${it.mediaType}:${it.id}" }
        }
    }

    /**
     * Adds TMDB alternative titles to the first few primary cards. Catalogs often
     * ship the original/English name while TMDB shows the localized one, so the
     * aliases let both copies join the same saga instead of splitting the block.
     */
    private suspend fun enrichPrimaryTitles(
        candidates: List<IntentCandidate>
    ): List<SearchIntentTitle> = coroutineScope {
        candidates.mapIndexed { index, candidate ->
            async {
                val alternatives = if (index < MAX_ALT_TITLE_LOOKUPS) {
                    alternativeTitlesFor(candidate)
                } else {
                    emptyList()
                }
                candidate.toIntentTitle(aliases = alternatives)
            }
        }.awaitAll()
    }

    private suspend fun alternativeTitlesFor(candidate: IntentCandidate): List<String> {
        alternativeTitleCache[candidate.key]?.let { return it }
        val titles = safeCall {
            when (candidate.mediaType) {
                "tv" -> tmdbApi.getTvAlternativeTitles(candidate.tmdbId, TMDB_API_KEY)
                    .body()?.tvTitles
                else -> tmdbApi.getMovieAlternativeTitles(candidate.tmdbId, TMDB_API_KEY)
                    .body()?.movieTitles
            }
        }.orEmpty()
            .sortedBy { countryPriority(it.countryCode) }
            .mapNotNull { it.title?.trim() }
            .filter { it.length >= MIN_INTENT_QUERY_LENGTH }
            .distinctBy { searchNormalizeText(it) }
            .take(4)
        alternativeTitleCache[candidate.key] = titles
        return titles
    }

    /**
     * Person query ("Bryan Cranston", "Vince Gilligan"): the top filmography
     * entries become the primary block, so the same first-block ordering used by
     * sagas applies, and the titles are queried against the installed addons.
     */
    private suspend fun buildPersonIntent(
        person: PersonCandidate,
        query: String,
        language: String
    ): SearchIntent? {
        val titles = personTitles(person, language)
        if (titles.isEmpty()) return null

        val fame = HashMap<String, Int>()
        titles.forEach { entry ->
            fame[entry.displayNormalized] = maxOf(fame[entry.displayNormalized] ?: 0, entry.fame)
            entry.aliases.forEach { alias ->
                fame[alias] = maxOf(fame[alias] ?: 0, entry.fame)
            }
        }
        android.util.Log.d(
            "SearchIntentResolver",
            "person intent query='$query' person='${person.name}' titles=${titles.map { it.displayTitle }}"
        )
        return SearchIntent(
            query = query,
            primary = titles,
            expansionQueries = titles.map { it.displayTitle }
                .filter { !it.equals(query, ignoreCase = true) }
                .distinctBy { searchNormalizeText(it) },
            fameByTitle = fame,
            strictPrimaryMatching = true,
            isDirectLookup = true
        )
    }

    private suspend fun recommendationsFor(
        anchor: IntentCandidate,
        query: String,
        language: String
    ): List<IntentCandidate> = safeCall {
        when (anchor.mediaType) {
            "tv" -> tmdbApi.getTvRecommendations(anchor.tmdbId, TMDB_API_KEY, language)
                .body()?.results?.mapNotNull { it.toCandidate("tv", query) }
            else -> tmdbApi.getMovieRecommendations(anchor.tmdbId, TMDB_API_KEY, language)
                .body()?.results?.mapNotNull { it.toCandidate("movie", query) }
        }
    }.orEmpty()

    private suspend fun similarTitlesFor(
        anchor: IntentCandidate,
        query: String,
        language: String
    ): List<IntentCandidate> = safeCall {
        when (anchor.mediaType) {
            "tv" -> tmdbApi.getTvSimilar(anchor.tmdbId, TMDB_API_KEY, language)
                .body()?.results?.mapNotNull { it.toCandidate("tv", query) }
            else -> emptyList()
        }
    }.orEmpty()

    /**
     * Similar/recommendation endpoints can be sparse or unrelated for older
     * titles. Reuse the anchor's genres to find well-known titles with the same
     * combination, ordered by TMDB popularity; cards are still loaded from addons.
     */
    private suspend fun genreSimilarTitlesFor(
        anchor: IntentCandidate,
        query: String,
        language: String
    ): List<IntentCandidate> {
        val genres = safeCall {
            when (anchor.mediaType) {
                "tv" -> tmdbApi.getTvDetails(anchor.tmdbId, TMDB_API_KEY, language)
                    .body()?.genres
                else -> tmdbApi.getMovieDetails(anchor.tmdbId, TMDB_API_KEY, language)
                    .body()?.genres
            }
        }.orEmpty().map { it.id }.distinct()
        android.util.Log.w(
            "SearchIntentResolver",
            "inspiration anchor genres id=${anchor.tmdbId} type=${anchor.mediaType} genres=$genres"
        )
        if (genres.isEmpty()) return emptyList()

        val genreFilter = genres.joinToString(",")
        val results = safeCall {
            when (anchor.mediaType) {
                "tv" -> tmdbApi.discoverTv(
                    apiKey = TMDB_API_KEY,
                    language = language,
                    page = 1,
                    sortBy = "popularity.desc",
                    voteCountGte = MIN_ANCHOR_VOTES,
                    withGenres = genreFilter
                ).body()?.results?.mapNotNull { it.toCandidate("tv", query) }
                else -> tmdbApi.discoverMovies(
                    apiKey = TMDB_API_KEY,
                    language = language,
                    page = 1,
                    sortBy = "popularity.desc",
                    voteCountGte = MIN_ANCHOR_VOTES,
                    withGenres = genreFilter
                ).body()?.results?.mapNotNull { it.toCandidate("movie", query) }
            }
        }.orEmpty()
        android.util.Log.w("SearchIntentResolver", "inspiration discover results=${results.size} query='$query'")
        return results
    }

    /**
     * Group D tie-break: direct continuations of the anchor title with a
     * subtitle ("La casa di carta: Corea", "La casa di carta - Il fenomeno")
     * and a strong TMDB proof (same network/company/collection/original title).
     * Text shape alone is not enough: "Wanted - Vivo o morto" has the same
     * shape but a different studio, so it stays where fame puts it.
     */
    private suspend fun sameSagaTitles(
        anchor: IntentCandidate,
        candidates: List<IntentCandidate>,
        excludedKeys: Set<String>,
        excludedTitles: Set<String>,
        language: String
    ): List<SearchIntentTitle> {
        val anchorTitle = anchor.title
        val anchorOriginal = anchor.originalTitle.orEmpty()
        // A partial query ("la casa di") may not return every direct
        // continuation ("La casa di carta: Il fenomeno"): ask TMDB for the
        // resolved title itself to complete the set.
        val exactTitleCandidates = safeCall {
            tmdbApi.searchMulti(TMDB_API_KEY, anchorTitle, language).body()?.results
        }.orEmpty().mapNotNull { it.toCandidate(anchorTitle) }
        val continuations = (candidates + exactTitleCandidates)
            .asSequence()
            .filter { it.key != anchor.key && it.key !in excludedKeys }
            .filter { searchNormalizeTitle(it.title) !in excludedTitles }
            .filter { candidate ->
                searchIsTitleContinuation(anchorTitle, candidate.title) ||
                    (anchorOriginal.isNotBlank() &&
                        searchIsTitleContinuation(anchorOriginal, candidate.originalTitle.orEmpty()))
            }
            .distinctBy { it.key }
            .sortedByDescending { it.votes }
            .take(MAX_SAME_SAGA_CANDIDATES)
            .toList()
        if (continuations.isEmpty()) return emptyList()
        val (anchorMetadata, candidateMetadata) = coroutineScope {
            val anchorJob = async { sagaMetadata(anchor, language) }
            val candidateJobs = continuations.map { candidate ->
                async { sagaMetadata(candidate, language) }
            }
            anchorJob.await() to candidateJobs.awaitAll()
        }
        if (anchorMetadata == null) return emptyList()
        val confirmed = continuations.zip(candidateMetadata).mapNotNull { (candidate, metadata) ->
            if (metadata != null && hasConfirmedSagaProof(anchorMetadata, metadata)) {
                candidate.toIntentTitle(expansionQuery = candidate.title)
            } else {
                null
            }
        }
        return confirmed
            .distinctBy { it.displayNormalized }
            .sortedWith(
                compareByDescending<SearchIntentTitle> { it.fame }
                    .thenBy { it.displayTitle.lowercase(Locale.ROOT) }
            )
    }

    private suspend fun sagaMetadata(
        candidate: IntentCandidate,
        language: String
    ): SagaMetadata? {
        val details = safeCall {
            when (candidate.mediaType) {
                "tv" -> tmdbApi.getTvDetails(candidate.tmdbId, TMDB_API_KEY, language).body()
                else -> tmdbApi.getMovieDetails(candidate.tmdbId, TMDB_API_KEY, language).body()
            }
        } ?: return null
        return SagaMetadata(
            networkIds = details.networks.orEmpty().mapNotNull { it.id }.toSet(),
            companyIds = details.productionCompanies.orEmpty().mapNotNull { it.id }.toSet(),
            collectionId = details.belongsToCollection?.id,
            originalTitleKey = searchNormalizeTitle(
                details.originalName ?: details.originalTitle.orEmpty()
            )
        )
    }

    private suspend fun resolveRelated(
        anchor: IntentCandidate,
        multiCandidates: List<IntentCandidate>,
        recommendations: List<IntentCandidate>,
        language: String,
        excluded: Set<String>,
        allowSameFranchiseSearch: Boolean
    ): List<SearchIntentTitle> {
        if (anchor.mediaType == "tv") {
            val details = safeCall {
                tmdbApi.getTvDetails(anchor.tmdbId, TMDB_API_KEY, language).body()
            }
            val companies = details?.productionCompanies.orEmpty().mapNotNull { it.id }
            val cast = safeCall {
                tmdbApi.getTvCredits(anchor.tmdbId, TMDB_API_KEY, language).body()
            }?.cast.orEmpty().mapNotNull { it.name }
            // Le raccomandazioni TMDB contengono spesso lo spin-off che il
            // discover per casa di produzione non trova (es. Better Call Saul
            // è la prima raccomandazione di Breaking Bad, ma è fuori dai primi
            // candidati per popolarità). I film collegati non compaiono nelle
            // raccomandazioni TV: li recuperiamo dai risultati della ricerca
            // multi, verificando che condividano il cast (es. El Camino).
            val (recommended, movies, byCompany, sameFranchise) = coroutineScope {
                val recommendedJob = async {
                    relatedByRecommendedSpinOffs(
                        recommendations = recommendations,
                        anchorTitle = anchor.title,
                        anchorCast = cast,
                        anchorCompanyIds = companies.toSet(),
                        language = language,
                        excluded = excluded
                    )
                }
                val moviesJob = async {
                    relatedMovieSpinOffs(
                        anchor = anchor,
                        candidates = multiCandidates,
                        anchorCast = cast,
                        language = language,
                        excluded = excluded
                    )
                }
                val companyJob = async {
                    relatedByCompany(
                        mediaType = "tv",
                        companyIds = companies,
                        anchorCast = cast,
                        language = language,
                        excluded = excluded
                    )
                }
                // Un errore di battitura può nascondere una continuation che
                // TMDB non mette nelle raccomandazioni e che non ha una casa di
                // produzione (Dexter: New Blood). Solo in quel caso cerchiamo i
                // titoli con lo stesso nome, accettando cast condiviso o keyword
                // di saga, così "Dexter's Laboratory" resta fuori.
                val franchiseJob = async {
                    if (!allowSameFranchiseSearch) {
                        return@async emptyList<SearchIntentTitle>()
                    }
                    relatedBySameFranchise(
                        anchor = anchor,
                        anchorCast = cast,
                        language = language,
                        excluded = excluded
                    )
                }
                listOf(
                    recommendedJob.await(),
                    moviesJob.await(),
                    companyJob.await(),
                    franchiseJob.await()
                )
            }
            val combined = (recommended + movies + byCompany + sameFranchise)
                .distinctBy { it.displayNormalized }
            if (combined.isNotEmpty()) return combined.take(MAX_RELATED_TITLES)
            return relatedByKeywords(anchor, language, excluded)
        }

        val details = safeCall {
            tmdbApi.getMovieDetails(anchor.tmdbId, TMDB_API_KEY, language).body()
        }
        val collectionId = details?.belongsToCollection?.id
        if (collectionId != null) {
            val parts = safeCall {
                tmdbApi.getCollectionDetails(collectionId, TMDB_API_KEY, language).body()?.parts
            }.orEmpty()
            val collection = parts
                .filter { it.id != anchor.tmdbId }
                .sortedBy { it.releaseDate.orEmpty() }
                .take(MAX_RELATED_TITLES)
                .map { it.toIntentTitle() }
            if (collection.isNotEmpty()) return collection
        }
        val companies = details?.productionCompanies.orEmpty().mapNotNull { it.id }
        val cast = safeCall {
            tmdbApi.getMovieCredits(anchor.tmdbId, TMDB_API_KEY, language).body()
        }?.cast.orEmpty().mapNotNull { it.name }
        return relatedByCompany(
            mediaType = "movie",
            companyIds = companies,
            anchorCast = cast,
            language = language,
            excluded = excluded
        )
    }

    /**
     * Group C: other works sharing the anchor's top-billed cast or its director
     * (creator for TV). Each person's combined credits are scanned once; a work
     * is ranked by how many of those people it involves, then by fame.
     */
    private suspend fun sameCastOrCrewTitles(
        anchor: IntentCandidate,
        excludedTitles: Set<String>,
        language: String
    ): List<SearchIntentTitle> {
        val people = LinkedHashMap<Int, Int>()
        fun addPerson(id: Int?, weight: Int) {
            if (id == null || id <= 0) return
            people[id] = (people[id] ?: 0) + weight
        }
        if (anchor.mediaType == "tv") {
            val credits = safeCall {
                tmdbApi.getTvCredits(anchor.tmdbId, TMDB_API_KEY, language).body()
            }
            credits?.cast.orEmpty().take(MAX_CAST_CREW_CAST).forEach { member ->
                addPerson(member.id, CAST_CREW_CAST_WEIGHT)
            }
            val details = safeCall {
                tmdbApi.getTvDetails(anchor.tmdbId, TMDB_API_KEY, language).body()
            }
            details?.createdBy.orEmpty()
                .mapNotNull { it.id }
                .distinct()
                .take(MAX_CAST_CREW_DIRECTORS)
                .forEach { addPerson(it, CAST_CREW_CREATOR_WEIGHT) }
            credits?.crew.orEmpty()
                .filter { it.job?.trim()?.equals("Director", ignoreCase = true) == true }
                .mapNotNull { it.id }
                .distinct()
                .take(MAX_CAST_CREW_DIRECTORS)
                .forEach { addPerson(it, CAST_CREW_CREATOR_WEIGHT) }
        } else {
            val credits = safeCall {
                tmdbApi.getMovieCredits(anchor.tmdbId, TMDB_API_KEY, language).body()
            }
            credits?.cast.orEmpty().take(MAX_CAST_CREW_CAST).forEach { member ->
                addPerson(member.id, CAST_CREW_CAST_WEIGHT)
            }
            credits?.crew.orEmpty()
                .filter { it.job?.trim()?.equals("Director", ignoreCase = true) == true }
                .mapNotNull { it.id }
                .distinct()
                .take(MAX_CAST_CREW_DIRECTORS)
                .forEach { addPerson(it, CAST_CREW_CREATOR_WEIGHT) }
        }
        if (people.isEmpty()) return emptyList()

        val creditsByPerson = coroutineScope {
            people.entries.map { (personId, weight) ->
                async {
                    weight to safeCall {
                        tmdbApi.getPersonCombinedCredits(personId, TMDB_API_KEY, language).body()
                    }
                }
            }.awaitAll()
        }
        val anchorKey = "${anchor.mediaType}:${anchor.tmdbId}"
        val works = HashMap<String, CastCrewWork>()
        creditsByPerson.forEach { (weight, credits) ->
            // One person counts once per title even when listed in both cast and crew.
            val personWorks = HashMap<String, CastCrewWork>()
            credits?.cast.orEmpty().forEach { credit ->
                credit.toCastCrewWork(anchorKey, excludedTitles)?.let { work ->
                    personWorks.putIfAbsent("${work.mediaType}:${work.id}", work)
                }
            }
            credits?.crew.orEmpty()
                .filter { credit ->
                    credit.job?.trim()?.lowercase(Locale.ROOT) in CAST_CREW_DIRECTOR_JOBS
                }
                .forEach { credit ->
                    credit.toCastCrewWork(anchorKey, excludedTitles)?.let { work ->
                        // Same person might be credited both as cast and as
                        // director/creator on the same title: keep one entry
                        // and remember the stronger crew link.
                        val key = "${work.mediaType}:${work.id}"
                        val existing = personWorks[key]
                        if (existing == null) {
                            personWorks[key] = work
                        } else {
                            existing.viaCrew = true
                        }
                    }
                }
            personWorks.forEach { (key, work) ->
                val current = works[key]
                if (current == null) {
                    works[key] = work.copy(sharedWeight = weight)
                } else {
                    current.sharedWeight += weight
                    current.viaCrew = current.viaCrew || work.viaCrew
                }
            }
        }

        // Franchise titles first ("ted: the animated series" for "ted"), then
        // titles reached through the anchor's director/creator, then cast-only
        // works, then the most famous ones.
        val anchorTitleKey = searchNormalizeTitle(anchor.title)
        fun isSameFranchise(title: String): Boolean {
            if (anchorTitleKey.isEmpty()) return false
            val key = searchNormalizeTitle(title)
            return key == anchorTitleKey || key.startsWith("$anchorTitleKey ")
        }
        return works.values
            .sortedWith(
                compareByDescending<CastCrewWork> { isSameFranchise(it.title) }
                    .thenByDescending { it.viaCrew }
                    .thenByDescending { it.sharedWeight }
                    .thenByDescending { it.votes }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )
            .take(MAX_CAST_CREW_TITLES)
            .map { work ->
                val displayNormalized = searchNormalizeTitle(work.title)
                // Addons sometimes shorten "ted: the animated series" to "ted".
                // The pre-colon part is a safe alias because it still has to
                // match the TMDB year and media type.
                val baseAlias = work.title
                    .substringBefore(':')
                    .trim()
                    .takeIf { it.isNotEmpty() && it.length < work.title.length }
                SearchIntentTitle(
                    displayTitle = work.title,
                    displayNormalized = displayNormalized,
                    aliases = listOfNotNull(work.originalTitle, baseAlias)
                        .map(::searchNormalizeTitle)
                        .filter { it.isNotEmpty() && it != displayNormalized }
                        .distinct(),
                    year = work.year,
                    type = if (work.mediaType == "tv") ContentType.SERIES else ContentType.MOVIE,
                    fame = work.votes,
                    expansionQuery = work.title
                )
            }
    }

    /**
     * Spin-off già suggeriti da TMDB per il titolo cercato. A differenza delle
     * raccomandazioni generiche teniamo solo quelli taggati come spin-off,
     * prequel o sequel: è il caso di Better Call Saul per Breaking Bad, che il
     * discover per casa di produzione non trova perché è fuori dai primi
     * candidati ordinati per popolarità.
     *
     * Il solo keyword "spin-off" non basta: The Penguin è uno spin-off di The
     * Batman ma compare tra le raccomandazioni di Better Call Saul. Il titolo
     * entra solo se condivide cast, casa di produzione o parte del nome con
     * l'anchor, così non trascina espansioni fuori universo.
     */
    private suspend fun relatedByRecommendedSpinOffs(
        recommendations: List<IntentCandidate>,
        anchorTitle: String,
        anchorCast: List<String>,
        anchorCompanyIds: Set<Int>,
        language: String,
        excluded: Set<String>
    ): List<SearchIntentTitle> = coroutineScope {
        val anchorKey = searchNormalizeTitle(anchorTitle)
        val anchorCastNames = anchorCast
            .asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .take(MAX_ANCHOR_CAST)
            .toSet()
        val anchorCompanies = anchorCompanyIds.filter { it > 0 }.toSet()

        recommendations
            .asSequence()
            .filter { it.mediaType == "tv" }
            .filter { "tv:${it.tmdbId}" !in excluded }
            .filter { it.votes >= MIN_ANCHOR_VOTES }
            .take(MAX_RECOMMENDED_SCAN)
            .toList()
            .map { candidate ->
                async {
                    val keywords = safeCall {
                        tmdbApi.getTvKeywords(candidate.tmdbId, TMDB_API_KEY)
                            .body()?.results
                    }.orEmpty()
                    val isSpinOff = keywords.any { keyword ->
                        keyword.name?.trim()?.lowercase(Locale.ROOT) in SPIN_OFF_KEYWORDS
                    }
                    if (!isSpinOff) return@async null

                    val candidateKey = searchNormalizeTitle(candidate.title)
                    val titleLinked = anchorKey.isNotEmpty() &&
                        candidateKey.isNotEmpty() &&
                        (candidateKey.contains(anchorKey) || anchorKey.contains(candidateKey))
                    val hasSharedCast = !titleLinked && safeCall {
                        tmdbApi.getTvCredits(candidate.tmdbId, TMDB_API_KEY, language)
                            .body()?.cast
                    }.orEmpty().any { member ->
                        member.name?.trim()?.lowercase(Locale.ROOT)
                            ?.let { it in anchorCastNames } == true
                    }
                    val sharesCompany = !titleLinked &&
                        !hasSharedCast &&
                        anchorCompanies.isNotEmpty() &&
                        safeCall {
                            tmdbApi.getTvDetails(candidate.tmdbId, TMDB_API_KEY, language)
                                .body()?.productionCompanies
                        }.orEmpty().any { it.id in anchorCompanies }
                    candidate.takeIf { titleLinked || hasSharedCast || sharesCompany }
                }
            }
            .awaitAll()
            .filterNotNull()
            .take(MAX_RECOMMENDED_RELATED)
            .map { it.toIntentTitle(expansionQuery = it.title) }
    }

    /**
     * Film legati a una serie TV (es. El Camino per Breaking Bad). Il titolo
     * deve contenere quello della serie e il cast deve sovrapporsi, così un
     * film omonimo ma estraneo non entra nella saga. I documentari "making of"
     * (es. "No Half Measures") vengono esclusi: raccontano la serie ma non ne
     * fanno parte.
     */
    private suspend fun relatedMovieSpinOffs(
        anchor: IntentCandidate,
        candidates: List<IntentCandidate>,
        anchorCast: List<String>,
        language: String,
        excluded: Set<String>
    ): List<SearchIntentTitle> {
        val anchorKey = searchNormalizeTitle(anchor.title)
        if (anchorKey.isEmpty()) return emptyList()
        val anchorCastNames = anchorCast
            .asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .take(MAX_ANCHOR_CAST)
            .toSet()
        val movieCandidates = candidates
            .asSequence()
            .filter { it.mediaType == "movie" }
            .filter { "movie:${it.tmdbId}" !in excluded }
            .filter { it.votes >= MIN_ANCHOR_VOTES }
            .distinctBy { it.tmdbId }
            .sortedWith(
                compareByDescending<IntentCandidate> {
                    searchNormalizeTitle(it.title).contains(anchorKey)
                }.thenByDescending { it.votes }
            )
            .take(MAX_MOVIE_RELATED_CANDIDATES)
            .toList()
        if (movieCandidates.isEmpty()) return emptyList()

        val scored = coroutineScope {
            movieCandidates.map { candidate ->
                async {
                    val details = safeCall {
                        tmdbApi.getMovieDetails(candidate.tmdbId, TMDB_API_KEY, language)
                            .body()
                    }
                    val isDocumentary = details?.genres.orEmpty()
                        .any { it.id == TMDB_GENRE_DOCUMENTARY }
                    if (isDocumentary) {
                        null
                    } else {
                        val credits = safeCall {
                            tmdbApi.getMovieCredits(candidate.tmdbId, TMDB_API_KEY, language)
                                .body()
                        }
                        val shared = credits?.cast.orEmpty().count { member ->
                            member.name?.trim()?.lowercase(Locale.ROOT)
                                ?.let { it in anchorCastNames } == true
                        }
                        val hasSpinOffKeyword = safeCall {
                            tmdbApi.getMovieKeywords(candidate.tmdbId, TMDB_API_KEY)
                                .body()?.movieKeywords
                        }.orEmpty().any { keyword ->
                            keyword.name?.trim()?.lowercase(Locale.ROOT) in SPIN_OFF_KEYWORDS
                        }
                        val titleContains = searchNormalizeTitle(candidate.title).contains(anchorKey)
                        val accepted = (titleContains && (shared > 0 || hasSpinOffKeyword)) ||
                            (hasSpinOffKeyword && candidate.votes >= MIN_MOVIE_KEYWORD_SPIN_OFF_VOTES)
                        if (!accepted) {
                            null
                        } else {
                            MovieSpinOffScore(candidate, shared, hasSpinOffKeyword, titleContains)
                        }
                    }
                }
            }.awaitAll()
        }

        return scored
            .filterNotNull()
            .sortedWith(
                compareByDescending<MovieSpinOffScore> { it.titleContains }
                    .thenByDescending { it.sharedCast }
                    .thenByDescending { it.hasSpinOffKeyword }
                    .thenByDescending { it.candidate.votes }
            )
            .take(MAX_RELATED_TITLES)
            .map { it.candidate.toIntentTitle(expansionQuery = it.candidate.title) }
    }

    private data class MovieSpinOffScore(
        val candidate: IntentCandidate,
        val sharedCast: Int,
        val hasSpinOffKeyword: Boolean,
        val titleContains: Boolean
    )

    private suspend fun relatedByCompany(
        mediaType: String,
        companyIds: List<Int>,
        anchorCast: List<String>,
        language: String,
        excluded: Set<String>
    ): List<SearchIntentTitle> {
        if (companyIds.isEmpty() || anchorCast.isEmpty()) return emptyList()
        val companies = companyIds
            .take(MAX_RELATED_COMPANIES)
            .joinToString("|")
        val discover = safeCall {
            when (mediaType) {
                "tv" -> tmdbApi.discoverTv(
                    apiKey = TMDB_API_KEY,
                    language = language,
                    page = 1,
                    sortBy = "popularity.desc",
                    withCompanies = companies,
                    voteCountGte = MIN_ANCHOR_VOTES
                ).body()?.results
                else -> tmdbApi.discoverMovies(
                    apiKey = TMDB_API_KEY,
                    language = language,
                    page = 1,
                    sortBy = "popularity.desc",
                    withCompanies = companies,
                    voteCountGte = MIN_ANCHOR_VOTES
                ).body()?.results
            }
        }.orEmpty()

        val anchorCastNames = anchorCast
            .asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .take(MAX_ANCHOR_CAST)
            .toSet()
        val candidates = discover
            .filter { "$mediaType:${it.id}" !in excluded }
            .take(MAX_RELATED_CANDIDATES)
        if (candidates.isEmpty()) return emptyList()

        val scored = coroutineScope {
            candidates.map { candidate ->
                async {
                    val credits = safeCall {
                        when (mediaType) {
                            "tv" -> tmdbApi.getTvCredits(candidate.id, TMDB_API_KEY, language).body()
                            else -> tmdbApi.getMovieCredits(candidate.id, TMDB_API_KEY, language).body()
                        }
                    }
                    val shared = credits?.cast.orEmpty().count { member ->
                        member.name?.trim()?.lowercase(Locale.ROOT)?.let { it in anchorCastNames } == true
                    }
                    candidate to shared
                }
            }.awaitAll()
        }

        return scored
            .filter { (_, shared) -> shared > 0 }
            .sortedWith(
                compareByDescending<Pair<TmdbDiscoverResult, Int>> { it.second }
                    .thenByDescending { it.first.voteCount ?: 0 }
            )
            .take(MAX_RELATED_TITLES)
            .map { (result, _) -> result.toIntentTitle(mediaType) }
    }

    /**
     * Continuation with the same name that TMDB does not put in the anchor's
     * recommendations and that has no production company on file (Dexter: New
     * Blood). Match requires a spin-off/sequel keyword or a shared cast member,
     * so "Dexter's Laboratory" is not dragged in.
     */
    private suspend fun relatedBySameFranchise(
        anchor: IntentCandidate,
        anchorCast: List<String>,
        language: String,
        excluded: Set<String>
    ): List<SearchIntentTitle> {
        if (anchor.mediaType != "tv") return emptyList()
        val anchorKey = searchNormalizeTitle(anchor.title)
        if (anchorKey.isEmpty()) return emptyList()
        val results = safeCall {
            tmdbApi.searchMulti(TMDB_API_KEY, anchor.title, language).body()?.results
        }.orEmpty()
        val candidates = results
            .mapNotNull { it.toCandidate(anchor.title) }
            .filter { it.mediaType == "tv" }
            .filter { it.key !in excluded }
            .filter {
                val key = searchNormalizeTitle(it.title)
                key == anchorKey || key.startsWith("$anchorKey ")
            }
            .filter { it.votes >= MIN_ANCHOR_VOTES }
            .distinctBy { it.key }
            .take(MAX_RECOMMENDED_SCAN)
        if (candidates.isEmpty()) return emptyList()

        val anchorCastNames = anchorCast
            .asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .take(MAX_ANCHOR_CAST)
            .toSet()

        val accepted = coroutineScope {
            candidates.map { candidate ->
                async {
                    val hasSagaKeyword = safeCall {
                        tmdbApi.getTvKeywords(candidate.tmdbId, TMDB_API_KEY).body()?.results
                    }.orEmpty().any { keyword ->
                        keyword.name?.trim()?.lowercase(Locale.ROOT) in SAGA_KEYWORDS
                    }
                    val sharesCast = !hasSagaKeyword && anchorCastNames.isNotEmpty() && safeCall {
                        tmdbApi.getTvCredits(candidate.tmdbId, TMDB_API_KEY, language)
                            .body()?.cast
                    }.orEmpty().any { member ->
                        member.name?.trim()?.lowercase(Locale.ROOT)
                            ?.let { it in anchorCastNames } == true
                    }
                    candidate.takeIf { hasSagaKeyword || sharesCast }
                }
            }.awaitAll().filterNotNull()
        }

        return accepted
            .sortedWith(
                compareByDescending<IntentCandidate> { it.year ?: 0 }
                    .thenByDescending { it.votes }
            )
            .take(MAX_RELATED_TITLES)
            .map { it.toIntentTitle(expansionQuery = it.title) }
    }

    private suspend fun relatedByKeywords(
        anchor: IntentCandidate,
        language: String,
        excluded: Set<String>
    ): List<SearchIntentTitle> {
        if (anchor.mediaType != "tv") return emptyList()
        val keywordIds = safeCall {
            tmdbApi.getTvKeywords(anchor.tmdbId, TMDB_API_KEY).body()?.results
        }.orEmpty()
            .filter { result ->
                val name = result.name?.trim()?.lowercase(Locale.ROOT).orEmpty()
                name in SPIN_OFF_KEYWORDS
            }
            .mapNotNull { it.id }
        if (keywordIds.isEmpty()) return emptyList()

        val discover = safeCall {
            tmdbApi.discoverTv(
                apiKey = TMDB_API_KEY,
                language = language,
                page = 1,
                sortBy = "popularity.desc",
                withKeywords = keywordIds.joinToString("|"),
                voteCountGte = MIN_ANCHOR_VOTES
            ).body()?.results
        }.orEmpty()

        return discover
            .filter { "tv:${it.id}" !in excluded }
            .take(MAX_RELATED_TITLES)
            .map { it.toIntentTitle("tv") }
    }

    /**
     * Extra addon queries: franchise titles first, then group C cast/crew
     * titles, and the localized original title/aliases only when slots remain.
     */
    private suspend fun expansionQueries(
        query: String,
        anchor: IntentCandidate,
        related: List<SearchIntentTitle>,
        sameCastOrCrew: List<SearchIntentTitle>,
        language: String
    ): List<String> {
        val queries = linkedSetOf<String>()
        val queryKey = searchNormalizeTitle(query)
        val anchorKey = searchNormalizeTitle(anchor.title)
        // A typo query needs the corrected title, otherwise the addons never see
        // what TMDB actually resolved.
        val typoRecovered = anchorKey.isNotEmpty() && anchorKey != queryKey
        if (typoRecovered) {
            queries.add(anchor.title)
        }
        val limit = if (typoRecovered) MAX_EXPANSION_QUERIES else MAX_EXACT_EXPANSION_QUERIES
        related.forEach { entry ->
            entry.expansionQuery?.let { queries.add(it) }
        }
        sameCastOrCrew.take(MAX_CAST_CREW_EXPANSION_QUERIES).forEach { entry ->
            entry.expansionQuery?.let { queries.add(it) }
        }
        if (queries.size < limit) {
            val original = anchor.originalTitle
            if (!original.isNullOrBlank() &&
                searchNormalizeTitle(original) != anchorKey
            ) {
                queries.add(original)
            }
            alternativeTitlesFor(anchor).forEach { queries.add(it) }
        }

        return queries
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= MIN_INTENT_QUERY_LENGTH }
            .filter { !it.equals(query, ignoreCase = true) }
            .distinctBy { searchNormalizeText(it) }
            .take(limit)
            .toList()
    }

    private fun countryPriority(code: String?): Int = when (code?.uppercase(Locale.ROOT)) {
        "IT" -> 0
        "US", "GB" -> 1
        null -> 3
        else -> 2
    }

    private suspend fun <T> safeCall(block: suspend () -> T?): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private data class PersonCandidate(
    val id: Int,
    val name: String,
    val popularity: Double,
    val quality: Int
)

private val SAGA_SPACE_REGEX = Regex("""\s+""")
private val TITLE_CONTINUATION_REGEX = Regex("""^(?:\s*:\s*|\s+[-–—]\s+)\S""")

/** Strong TMDB facts used to confirm a same-saga continuation in group D. */
internal data class SagaMetadata(
    val networkIds: Set<Int> = emptySet(),
    val companyIds: Set<Int> = emptySet(),
    val collectionId: Int? = null,
    val originalTitleKey: String = ""
)

/**
 * True only with factual proof: same network (TV), same production company,
 * same collection or exact original title. Genre/type alone is intentionally
 * excluded: "Wanted: Dead or Alive" is an action/crime movie like "Wanted"
 * but shares none of these.
 */
internal fun hasConfirmedSagaProof(anchor: SagaMetadata, candidate: SagaMetadata): Boolean {
    if (candidate.networkIds.any { it in anchor.networkIds }) return true
    if (candidate.companyIds.any { it in anchor.companyIds }) return true
    if (anchor.collectionId != null && anchor.collectionId == candidate.collectionId) return true
    return anchor.originalTitleKey.isNotEmpty() &&
        anchor.originalTitleKey == candidate.originalTitleKey
}

/**
 * True only when [candidateTitle] is the full [anchorTitle] followed by a real
 * subtitle separator (":" or a spaced dash). A mere shared prefix is not
 * enough: "La casa di carta" does not match "La casa di Jack", "House" does
 * not match "House of Cards" and "Ant" does not match "Ant-Man".
 */
internal fun searchIsTitleContinuation(anchorTitle: String, candidateTitle: String): Boolean {
    val anchor = anchorTitle.trim().replace(SAGA_SPACE_REGEX, " ")
    val candidate = candidateTitle.trim().replace(SAGA_SPACE_REGEX, " ")
    if (anchor.isEmpty() || candidate.length <= anchor.length) return false
    if (!candidate.startsWith(anchor, ignoreCase = true)) return false
    return TITLE_CONTINUATION_REGEX.containsMatchIn(candidate.substring(anchor.length))
}

/**
 * True for a title itself and its direct numbered sequels, using normalized
 * titles ("ted" → "ted", "ted 2", "ted part 2"). A different suffix means a
 * different franchise branch ("ted lasso", "ted bundy").
 */
internal fun searchIsSameTitleBranch(normalizedTitle: String, normalizedAnchor: String): Boolean {
    if (normalizedTitle == normalizedAnchor) return true
    if (!normalizedTitle.startsWith("$normalizedAnchor ")) return false
    return SEQUEL_SUFFIX_REGEX.matches(normalizedTitle.removePrefix("$normalizedAnchor ").trim())
}

/**
 * Keeps the anchor and its direct numbered sequels in release order ahead of
 * the rest of the primary block. For "ted": 2012, Ted 2 (2015), ted (2024);
 * "Ted Lasso"/"Ted Bundy" stay behind because they are different branches.
 */
internal fun orderPrimarySaga(
    candidates: List<IntentCandidate>,
    anchor: IntentCandidate
): List<IntentCandidate> {
    if (candidates.size <= 1) return candidates
    val anchorName = searchNormalizeTitle(anchor.title)
    if (anchorName.isEmpty()) return candidates
    val (saga, others) = candidates.partition { candidate ->
        searchIsSameTitleBranch(searchNormalizeTitle(candidate.title), anchorName)
    }
    if (saga.size <= 1) return candidates
    val orderedSaga = saga.sortedWith(
        compareBy<IntentCandidate> { if (it.key == anchor.key) 0 else 1 }
            .thenBy { it.year ?: Int.MAX_VALUE }
            .thenByDescending { it.votes }
    )
    return orderedSaga + others
}

internal data class IntentCandidate(
    val tmdbId: Int,
    val mediaType: String,
    val title: String,
    val originalTitle: String?,
    val year: Int?,
    val votes: Int,
    val quality: Int
) {
    val key: String get() = "$mediaType:$tmdbId"

    val type: ContentType
        get() = if (mediaType == "tv") ContentType.SERIES else ContentType.MOVIE

    fun toIntentTitle(
        expansionQuery: String? = null,
        aliases: List<String> = emptyList()
    ): SearchIntentTitle {
        val display = searchNormalizeTitle(title)
        val original = searchNormalizeTitle(originalTitle.orEmpty())
        val mergedAliases = buildList {
            if (original.isNotEmpty() && original != display) add(original)
            aliases.forEach { alias ->
                val normalized = searchNormalizeTitle(alias)
                if (normalized.isNotEmpty() && normalized != display && normalized !in this) {
                    add(normalized)
                }
            }
        }
        return SearchIntentTitle(
            displayTitle = title,
            displayNormalized = display,
            aliases = mergedAliases,
            year = year,
            type = type,
            fame = votes,
            expansionQuery = expansionQuery
        )
    }
}

private fun TmdbMultiSearchResult.toCandidate(query: String): IntentCandidate? {
    val type = mediaType?.takeIf { it == "movie" || it == "tv" } ?: return null
    val display = if (type == "tv") name ?: originalName else title ?: originalTitle
    val clean = display?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return IntentCandidate(
        tmdbId = id,
        mediaType = type,
        title = clean,
        originalTitle = if (type == "tv") originalName else originalTitle,
        year = (if (type == "tv") firstAirDate else releaseDate)?.take(4)?.toIntOrNull(),
        votes = voteCount ?: 0,
        quality = searchMatchQuality(query, clean)
    )
}

private fun TmdbMultiSearchResult.toPersonCandidate(query: String): PersonCandidate? {
    if (mediaType != "person") return null
    val clean = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val quality = personMatchQuality(query, clean)
    if (quality > 2) return null
    return PersonCandidate(
        id = id,
        name = clean,
        popularity = popularity ?: 0.0,
        quality = quality
    )
}

private fun TmdbPersonCreditCast.toPersonIntentTitle(): SearchIntentTitle? {
    if (mediaType != "movie" && mediaType != "tv") return null
    if (genreIds.orEmpty().any { it in PERSON_EXCLUDED_GENRES }) return null
    return personIntentTitle(
        title = title ?: name,
        originalTitle = originalTitle ?: originalName,
        mediaType = mediaType,
        date = releaseDate ?: firstAirDate,
        votes = voteCount ?: 0
    )
}

private fun TmdbPersonCreditCrew.toPersonIntentTitle(): SearchIntentTitle? {
    if (mediaType != "movie" && mediaType != "tv") return null
    if (genreIds.orEmpty().any { it in PERSON_EXCLUDED_GENRES }) return null
    return personIntentTitle(
        title = title ?: name,
        originalTitle = originalTitle ?: originalName,
        mediaType = mediaType,
        date = releaseDate ?: firstAirDate,
        votes = voteCount ?: 0
    )
}

private fun personIntentTitle(
    title: String?,
    originalTitle: String?,
    mediaType: String?,
    date: String?,
    votes: Int
): SearchIntentTitle? {
    val display = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val displayNormalized = searchNormalizeTitle(display)
    return SearchIntentTitle(
        displayTitle = display,
        displayNormalized = displayNormalized,
        aliases = listOfNotNull(originalTitle)
            .map { searchNormalizeTitle(it) }
            .filter { it.isNotEmpty() && it != displayNormalized },
        year = date?.take(4)?.toIntOrNull(),
        type = if (mediaType == "tv") ContentType.SERIES else ContentType.MOVIE,
        fame = votes,
        expansionQuery = display
    )
}

private fun TmdbRecommendationResult.toCandidate(
    mediaType: String,
    query: String
): IntentCandidate? {
    val display = if (mediaType == "tv") name ?: originalName else title ?: originalTitle
    val clean = display?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return IntentCandidate(
        tmdbId = id,
        mediaType = mediaType,
        title = clean,
        originalTitle = if (mediaType == "tv") originalName else originalTitle,
        year = (if (mediaType == "tv") firstAirDate else releaseDate)?.take(4)?.toIntOrNull(),
        votes = voteCount ?: 0,
        quality = searchMatchQuality(query, clean)
    )
}

private fun TmdbDiscoverResult.toCandidate(
    mediaType: String,
    query: String
): IntentCandidate? {
    val display = if (mediaType == "tv") name ?: originalName else title ?: originalTitle
    val clean = display?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return IntentCandidate(
        tmdbId = id,
        mediaType = mediaType,
        title = clean,
        originalTitle = if (mediaType == "tv") originalName else originalTitle,
        year = (if (mediaType == "tv") firstAirDate else releaseDate)?.take(4)?.toIntOrNull(),
        votes = voteCount ?: 0,
        quality = searchMatchQuality(query, clean)
    )
}

private fun TmdbCollectionPart.toIntentTitle(): SearchIntentTitle {
    val title = this.title ?: originalTitle.orEmpty()
    return SearchIntentTitle(
        displayTitle = title,
        displayNormalized = searchNormalizeTitle(title),
        aliases = listOfNotNull(originalTitle)
            .map { searchNormalizeTitle(it) }
            .filter { it.isNotEmpty() && it != searchNormalizeTitle(title) },
        year = releaseDate?.take(4)?.toIntOrNull(),
        type = ContentType.MOVIE,
        fame = voteCount ?: 0,
        expansionQuery = title.takeIf { it.isNotBlank() }
    )
}

/** Group C candidate: one work of the anchor's cast or director/creator. */
private data class CastCrewWork(
    val mediaType: String,
    val id: Int,
    val title: String,
    val originalTitle: String?,
    val year: Int?,
    val votes: Int,
    var sharedWeight: Int = 0,
    var viaCrew: Boolean = false
)

private fun TmdbPersonCreditCast.toCastCrewWork(
    anchorKey: String,
    excludedTitles: Set<String>
): CastCrewWork? = buildCastCrewWork(
    mediaType = mediaType,
    id = id,
    rawTitle = if (mediaType == "tv") name ?: originalName else title ?: originalTitle,
    originalTitle = if (mediaType == "tv") originalName else originalTitle,
    date = if (mediaType == "tv") firstAirDate else releaseDate,
    votes = voteCount,
    genres = genreIds,
    anchorKey = anchorKey,
    excludedTitles = excludedTitles,
    viaCrew = false
)

private fun TmdbPersonCreditCrew.toCastCrewWork(
    anchorKey: String,
    excludedTitles: Set<String>
): CastCrewWork? = buildCastCrewWork(
    mediaType = mediaType,
    id = id,
    rawTitle = if (mediaType == "tv") name ?: originalName else title ?: originalTitle,
    originalTitle = if (mediaType == "tv") originalName else originalTitle,
    date = if (mediaType == "tv") firstAirDate else releaseDate,
    votes = voteCount,
    genres = genreIds,
    anchorKey = anchorKey,
    excludedTitles = excludedTitles,
    viaCrew = true
)

private fun buildCastCrewWork(
    mediaType: String?,
    id: Int,
    rawTitle: String?,
    originalTitle: String?,
    date: String?,
    votes: Int?,
    genres: List<Int>?,
    anchorKey: String,
    excludedTitles: Set<String>,
    viaCrew: Boolean
): CastCrewWork? {
    if (mediaType != "movie" && mediaType != "tv") return null
    if ("$mediaType:$id" == anchorKey) return null
    val cleanTitle = rawTitle?.trim().orEmpty()
    if (cleanTitle.isEmpty()) return null
    if (searchNormalizeTitle(cleanTitle) in excludedTitles) return null
    val voteCount = votes ?: 0
    // A shared director/creator is a strong link even on a brand-new title
    // (e.g. "ted: the animated series" had 3 TMDB votes on release day).
    val minVotes = if (viaCrew) MIN_CAST_CREW_CREW_VOTES else MIN_CAST_CREW_VOTES
    if (voteCount < minVotes) return null
    if (genres.orEmpty().any { it in CAST_CREW_EXCLUDED_GENRES }) return null
    return CastCrewWork(
        mediaType = mediaType,
        id = id,
        title = cleanTitle,
        originalTitle = originalTitle,
        year = date?.take(4)?.toIntOrNull(),
        votes = voteCount,
        viaCrew = viaCrew
    )
}

private fun TmdbDiscoverResult.toIntentTitle(mediaType: String): SearchIntentTitle {
    val display = (if (mediaType == "tv") name ?: originalName else title ?: originalTitle)
        ?.trim()
        .orEmpty()
    val original = if (mediaType == "tv") originalName else originalTitle
    return SearchIntentTitle(
        displayTitle = display,
        displayNormalized = searchNormalizeTitle(display),
        aliases = listOfNotNull(original)
            .map { searchNormalizeTitle(it) }
            .filter { it.isNotEmpty() && it != searchNormalizeTitle(display) },
        year = (if (mediaType == "tv") firstAirDate else releaseDate)?.take(4)?.toIntOrNull(),
        type = if (mediaType == "tv") ContentType.SERIES else ContentType.MOVIE,
        fame = voteCount ?: 0,
        expansionQuery = display.takeIf { it.isNotBlank() }
    )
}
