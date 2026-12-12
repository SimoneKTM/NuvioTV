package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbCollectionPart
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbMultiSearchResult
import com.nuvio.tv.data.remote.api.TmdbRecommendationResult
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
private const val MIN_PRIMARY_VOTES = 25
private const val MAX_PRIMARY_VOTES = 400
private const val MAX_PRIMARY_TITLES = 6
private const val MAX_INSPIRATION_TITLES = 8
private const val MAX_RELATED_TITLES = 3
private const val MAX_RELATED_CANDIDATES = 8
private const val MAX_RELATED_COMPANIES = 4
private const val MAX_RECOMMENDED_RELATED = 3
private const val MAX_MOVIE_RELATED_CANDIDATES = 3
private const val MAX_ANCHOR_CAST = 15
private const val TMDB_GENRE_DOCUMENTARY = 99
private const val MAX_EXPANSION_QUERIES = 2
private const val RESOLVE_TIMEOUT_MS = 7_000L

private val SPIN_OFF_KEYWORDS = setOf("spin off", "spin-off", "prequel")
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

    private suspend fun buildIntent(query: String, language: String): SearchIntent? {
        val multi = safeCall {
            tmdbApi.searchMulti(TMDB_API_KEY, query, language).body()?.results
        }.orEmpty()

        val candidates = multi.mapNotNull { it.toCandidate(query) }
        val anchor = candidates
            .filter { it.quality <= 1 }
            .minWithOrNull(compareBy<IntentCandidate> { -it.votes }.thenBy { it.quality })
            ?: return null
        if (anchor.votes < MIN_ANCHOR_VOTES) return null

        // Group A: main titles the query points at. The threshold follows the
        // anchor's fame so obscure namesakes cannot ride along with a famous show.
        val primaryThreshold = maxOf(
            MIN_PRIMARY_VOTES,
            minOf(anchor.votes / 10, MAX_PRIMARY_VOTES)
        )
        val primaryPool = LinkedHashMap<String, IntentCandidate>()
        candidates.forEach { primaryPool[it.key] = it }
        val (recommendations, similarTitles, genreSimilarTitles) = coroutineScope {
            val recommendationsJob = async { recommendationsFor(anchor, query, language) }
            val similarJob = async { similarTitlesFor(anchor, query, language) }
            val genreSimilarJob = async { genreSimilarTitlesFor(anchor, query, language) }
            Triple(recommendationsJob.await(), similarJob.await(), genreSimilarJob.await())
        }
        recommendations.forEach { primaryPool.putIfAbsent(it.key, it) }

        val primaryCandidates = primaryPool.values
            .filter { it.quality <= 1 && it.votes >= primaryThreshold }
            .sortedWith(compareBy<IntentCandidate> { it.quality }.thenByDescending { it.votes })
            .take(MAX_PRIMARY_TITLES)
        val primary = primaryCandidates.map { it.toIntentTitle() }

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
            excluded = excluded
        )
        val expansionQueries = expansionQueries(query, anchor, related, language)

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
        multi.forEach { result ->
            val votes = result.voteCount ?: 0
            register(result.title, votes)
            register(result.name, votes)
            register(result.originalTitle, votes, alias = true)
            register(result.originalName, votes, alias = true)
        }
        primaryCandidates.forEach { candidate ->
            register(candidate.title, candidate.votes)
            register(candidate.originalTitle, candidate.votes, alias = true)
        }
        related.forEach { entry ->
            register(entry.displayTitle, entry.fame)
            entry.aliases.forEach { register(it, entry.fame, alias = true) }
        }

        return SearchIntent(
            query = query,
            primary = primary,
            related = related,
            inspiration = inspiration,
            expansionQueries = expansionQueries,
            fameByTitle = fame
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

    private suspend fun resolveRelated(
        anchor: IntentCandidate,
        multiCandidates: List<IntentCandidate>,
        recommendations: List<IntentCandidate>,
        language: String,
        excluded: Set<String>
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
            val (recommended, movies, byCompany) = coroutineScope {
                val recommendedJob = async {
                    relatedByRecommendedSpinOffs(recommendations, excluded)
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
                Triple(
                    recommendedJob.await(),
                    moviesJob.await(),
                    companyJob.await()
                )
            }
            val combined = (recommended + movies + byCompany)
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
     * Spin-off già suggeriti da TMDB per il titolo cercato. A differenza delle
     * raccomandazioni generiche teniamo solo quelli taggati come spin-off,
     * prequel o sequel: è il caso di Better Call Saul per Breaking Bad, che il
     * discover per casa di produzione non trova perché è fuori dai primi
     * candidati ordinati per popolarità.
     */
    private suspend fun relatedByRecommendedSpinOffs(
        recommendations: List<IntentCandidate>,
        excluded: Set<String>
    ): List<SearchIntentTitle> = coroutineScope {
        recommendations
            .asSequence()
            .filter { it.mediaType == "tv" }
            .filter { "tv:${it.tmdbId}" !in excluded }
            .filter { it.votes >= MIN_ANCHOR_VOTES }
            .take(MAX_RECOMMENDED_RELATED)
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
                    candidate.takeIf { isSpinOff }
                }
            }
            .awaitAll()
            .filterNotNull()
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
        if (anchorKey.isEmpty() || anchorCast.isEmpty()) return emptyList()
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
            .filter { searchNormalizeTitle(it.title).contains(anchorKey) }
            .distinctBy { it.tmdbId }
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
                        candidate to shared
                    }
                }
            }.awaitAll()
        }

        return scored
            .filterNotNull()
            .filter { (_, shared) -> shared > 0 }
            .sortedWith(
                compareByDescending<Pair<IntentCandidate, Int>> { it.second }
                    .thenByDescending { it.first.votes }
            )
            .map { (candidate, _) -> candidate.toIntentTitle(expansionQuery = candidate.title) }
    }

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
     * Extra addon queries: franchise titles first, and the localized original
     * title/aliases only when no franchise was found (e.g. a show whose spin-off
     * is not shipped by TMDB under the same company).
     */
    private suspend fun expansionQueries(
        query: String,
        anchor: IntentCandidate,
        related: List<SearchIntentTitle>,
        language: String
    ): List<String> {
        val queries = linkedSetOf<String>()
        related.forEach { entry ->
            entry.expansionQuery?.let { queries.add(it) }
        }
        if (queries.isEmpty()) {
            val original = anchor.originalTitle
            if (!original.isNullOrBlank() &&
                searchNormalizeTitle(original) != searchNormalizeTitle(anchor.title)
            ) {
                queries.add(original)
            }
            val alternatives = safeCall {
                when (anchor.mediaType) {
                    "tv" -> tmdbApi.getTvAlternativeTitles(anchor.tmdbId, TMDB_API_KEY).body()?.tvTitles
                    else -> tmdbApi.getMovieAlternativeTitles(anchor.tmdbId, TMDB_API_KEY).body()?.movieTitles
                }
            }.orEmpty()
            alternatives
                .sortedBy { countryPriority(it.countryCode) }
                .mapNotNull { it.title }
                .forEach { queries.add(it) }
        }

        return queries
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= MIN_INTENT_QUERY_LENGTH }
            .filter { !it.equals(query, ignoreCase = true) }
            .distinctBy { searchNormalizeText(it) }
            .take(MAX_EXPANSION_QUERIES)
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

private data class IntentCandidate(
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

    fun toIntentTitle(expansionQuery: String? = null): SearchIntentTitle {
        val display = searchNormalizeTitle(title)
        val original = searchNormalizeTitle(originalTitle.orEmpty())
        val aliases = buildList {
            if (original.isNotEmpty() && original != display) add(original)
        }
        return SearchIntentTitle(
            displayTitle = title,
            displayNormalized = display,
            aliases = aliases,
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
