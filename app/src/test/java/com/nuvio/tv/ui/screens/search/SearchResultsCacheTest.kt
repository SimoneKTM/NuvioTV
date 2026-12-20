package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaBehaviorHints
import com.nuvio.tv.domain.model.MetaLink
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.MetaTrailer
import com.nuvio.tv.domain.model.PosterShape
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class SearchResultsCacheTest {

    @Test
    fun `cached search survives a new store instance with rows and intent intact`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-roundtrip").toFile()
        try {
            var now = 1_700_000_000_000L
            val clock = { now }
            val writer = SearchResultsCacheStore(directory = dir, clock = clock)
            val rows = listOf(sampleRow(), sampleMovieRow())
            val intent = sampleIntent()

            writer.put("dextr|false|it|a", intent, rows)

            // Fresh store: memory is empty, so this must come from disk.
            now += 5_000L
            val reader = SearchResultsCacheStore(directory = dir, clock = clock)
            val cached = reader.get("dextr|false|it|a")

            assertNotNull(cached)
            assertEquals(rows, cached!!.rows)
            assertEquals(intent, cached.intent)
            assertEquals("Dexter: Early Cuts", cached.intent?.sameSaga?.firstOrNull()?.displayTitle)
            assertEquals(1095, cached.intent?.fameByTitle?.get("la casa di carta: il fenomeno"))
            assertEquals("2006-09-30", cached.rows.first().items.first().released)
            assertEquals(listOf("Thriller"), cached.rows.first().items.first().genres)
            assertEquals("Netflix", cached.rows.first().items.first().links.first().name)
            assertEquals("yt-1", cached.rows.first().items.first().trailers.first().ytId)
            assertEquals("video-1", cached.rows.first().items.first().behaviorHints?.defaultVideoId)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `expired entry is discarded instead of shown`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-ttl").toFile()
        try {
            var now = 1_700_000_000_000L
            val clock = { now }
            val store = SearchResultsCacheStore(directory = dir, ttlMs = 1_000L, clock = clock)

            store.put("dexter|false|it|a", sampleIntent(), listOf(sampleRow()))
            assertNotNull(store.get("dexter|false|it|a"))

            now += 1_001L
            assertNull(store.get("dexter|false|it|a"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `oldest searches are pruned above the entry limit`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-limit").toFile()
        try {
            var now = 1_700_000_000_000L
            val clock = { now }
            val store = SearchResultsCacheStore(directory = dir, maxEntries = 2, clock = clock)

            store.put("a|false|it|1", sampleIntent(), listOf(sampleRow()))
            now += 10_000L
            store.put("b|false|it|1", sampleIntent(), listOf(sampleRow()))
            now += 10_000L
            store.put("c|false|it|1", sampleIntent(), listOf(sampleRow()))

            assertNull(store.get("a|false|it|1"))
            assertNotNull(store.get("b|false|it|1"))
            assertNotNull(store.get("c|false|it|1"))
            val files = dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty()
            assertEquals(2, files.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `different request keys do not collide`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-keys").toFile()
        try {
            val store = SearchResultsCacheStore(directory = dir)
            store.put("dexter|false|it|a", sampleIntent(), listOf(sampleRow()))

            assertNull(store.get("dexter|true|it|a"))
            assertNull(store.get("dextr|false|it|a"))
            val cached = store.get("dexter|false|it|a")
            assertNotNull(cached)
            assertEquals(1, cached!!.rows.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unresolved and empty snapshots are rejected`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-reject").toFile()
        try {
            val store = SearchResultsCacheStore(directory = dir)
            val unresolved = sampleIntent().copy(primary = emptyList(), related = emptyList())
            assertFalse(unresolved.isResolved)

            assertFalse(store.put("null-intent", null, listOf(sampleRow())))
            assertFalse(store.put("unresolved", unresolved, listOf(sampleRow())))
            assertFalse(store.put("empty-rows", sampleIntent(), emptyList()))
            assertFalse(
                store.put(
                    "only-same-cast",
                    unresolved.copy(sameCastOrCrew = sampleIntent().sameCastOrCrew),
                    listOf(sampleRow())
                )
            )

            assertNull(store.get("null-intent"))
            assertNull(store.get("unresolved"))
            assertNull(store.get("empty-rows"))
            assertNull(store.get("only-same-cast"))
            assertEquals(0, dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `legacy schema and unresolved files on disk are discarded`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-legacy").toFile()
        try {
            var now = 1_700_000_000_000L
            val store = SearchResultsCacheStore(directory = dir, clock = { now })
            val json = Json { encodeDefaults = true }
            val legacyKey = "dextr|false|it|legacy"
            cacheFile(dir, legacyKey).writeText(
                json.encodeToString(
                    CachedSearchSnapshot(
                        schema = 1,
                        key = legacyKey,
                        savedAtMs = now,
                        intent = sampleIntent(),
                        rows = listOf(sampleRow())
                    )
                )
            )
            // Files from the first release had no "schema" key at all because
            // it matched the default and encodeDefaults was false: they must
            // decode as schema 0 (legacy) and be discarded too.
            val legacyNoFieldKey = "dextr|false|it|legacy-no-field"
            val sparseJson = Json { encodeDefaults = false; explicitNulls = true }
            val legacyNoField = sparseJson.encodeToString(
                CachedSearchSnapshot(
                    schema = 0,
                    key = legacyNoFieldKey,
                    savedAtMs = now,
                    intent = sampleIntent(),
                    rows = listOf(sampleRow())
                )
            )
            assertFalse(legacyNoField.contains("\"schema\""))
            cacheFile(dir, legacyNoFieldKey).writeText(legacyNoField)
            val unresolvedKey = "dex|false|it|unresolved"
            cacheFile(dir, unresolvedKey).writeText(
                json.encodeToString(
                    CachedSearchSnapshot(
                        schema = SEARCH_CACHE_SCHEMA,
                        key = unresolvedKey,
                        savedAtMs = now,
                        intent = sampleIntent().copy(primary = emptyList(), related = emptyList()),
                        rows = listOf(sampleRow())
                    )
                )
            )

            assertNull(store.get(legacyKey))
            assertNull(store.get(legacyNoFieldKey))
            assertNull(store.get(unresolvedKey))
            assertFalse(cacheFile(dir, legacyKey).exists())
            assertFalse(cacheFile(dir, legacyNoFieldKey).exists())
            assertFalse(cacheFile(dir, unresolvedKey).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `valid snapshot still round-trips with current schema`() = runBlocking {
        val dir = Files.createTempDirectory("search-cache-current").toFile()
        try {
            val store = SearchResultsCacheStore(directory = dir)
            val key = "dextr|false|it|current"
            assertTrue(store.put(key, sampleIntent(), listOf(sampleRow(), sampleMovieRow())))
            val cached = SearchResultsCacheStore(directory = dir).get(key)
            assertNotNull(cached)
            assertEquals(SEARCH_CACHE_SCHEMA, cached!!.schema)
            assertTrue(cached.intent!!.isResolved)
            assertEquals(2, cached.rows.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun cacheFile(dir: File, key: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xFF)
        }
        return File(dir, "$hash.json")
    }

    private fun sampleIntent(): SearchIntent = SearchIntent(
        query = "dextr",
        primary = listOf(
            SearchIntentTitle(
                displayTitle = "Dexter",
                displayNormalized = "dexter",
                aliases = listOf("dexter"),
                year = 2006,
                type = ContentType.SERIES,
                fame = 6130,
                expansionQuery = "Dexter"
            )
        ),
        related = listOf(
            SearchIntentTitle(
                displayTitle = "Dexter: New Blood",
                displayNormalized = "dexter new blood",
                year = 2021,
                type = ContentType.SERIES,
                fame = 3000,
                expansionQuery = "Dexter: New Blood"
            )
        ),
        sameCastOrCrew = listOf(
            SearchIntentTitle(
                displayTitle = "Friends",
                displayNormalized = "friends",
                year = 1994,
                type = ContentType.SERIES,
                fame = 9000
            )
        ),
        sameSaga = listOf(
            SearchIntentTitle(
                displayTitle = "Dexter: Early Cuts",
                displayNormalized = "dexter early cuts",
                year = 2009,
                type = ContentType.SERIES,
                fame = 44,
                expansionQuery = "Dexter: Early Cuts"
            )
        ),
        inspiration = listOf(
            SearchIntentTitle(
                displayTitle = "La casa di carta: Il fenomeno",
                displayNormalized = "la casa di carta il fenomeno",
                year = 2020,
                type = ContentType.MOVIE,
                fame = 1095
            )
        ),
        expansionQueries = listOf("Dexter", "Dexter: New Blood"),
        fameByTitle = mapOf(
            "la casa di carta: il fenomeno" to 1095,
            "dexter" to 6130
        ),
        strictPrimaryMatching = false,
        isDirectLookup = true,
        typoAnchorTitle = "Dexter"
    )

    private fun sampleRow(): CatalogRow = CatalogRow(
        addonId = "easy",
        addonName = "Easy Catalogs",
        addonBaseUrl = "https://easy.test",
        catalogId = "tmdb.series.search",
        catalogName = "Serie TV",
        type = ContentType.SERIES,
        rawType = "series",
        items = listOf(
            MetaPreview(
                id = "tmdb:2190",
                type = ContentType.SERIES,
                name = "Dexter",
                poster = "https://img.test/dexter.jpg",
                posterShape = PosterShape.POSTER,
                background = "https://img.test/dexter-bg.jpg",
                logo = null,
                description = "Forensic expert by day, vigilante by night.",
                releaseInfo = "2006-2013",
                imdbRating = 8.6f,
                genres = listOf("Thriller"),
                runtime = "53 min",
                status = "Ended",
                ageRating = "16+",
                language = "en",
                released = "2006-09-30",
                country = "US",
                imdbId = "tt0773262",
                slug = "dexter",
                landscapePoster = "https://img.test/dexter-land.jpg",
                rawPosterUrl = "https://img.test/dexter-raw.jpg",
                director = listOf("John Dahl"),
                writer = listOf("James Manos Jr."),
                links = listOf(MetaLink("Netflix", "stream", "https://netflix.test/dexter")),
                behaviorHints = MetaBehaviorHints(
                    defaultVideoId = "video-1",
                    hasScheduledVideos = false
                ),
                trailers = listOf(MetaTrailer(source = "YouTube", type = "Trailer", name = "Dexter", ytId = "yt-1", lang = "en")),
                trailerYtIds = listOf("yt-1"),
                seasonCount = 8,
                voteCount = 6130,
                sourceAddonBaseUrl = "https://easy.test",
                awards = "Emmy"
            )
        ),
        isLoading = false,
        hasMore = true,
        currentPage = 0,
        supportsSkip = true,
        skipStep = 100,
        nextSkip = 100,
        extraArgs = mapOf("search" to "dexter")
    )

    private fun sampleMovieRow(): CatalogRow = CatalogRow(
        addonId = "easy",
        addonName = "Easy Catalogs",
        addonBaseUrl = "https://easy.test",
        catalogId = "tmdb.movie.search",
        catalogName = "Film",
        type = ContentType.MOVIE,
        rawType = "movie",
        items = listOf(
            MetaPreview(
                id = "tmdb:689249",
                type = ContentType.MOVIE,
                name = "La casa di carta: Il fenomeno",
                poster = "https://img.test/fenomeno.jpg",
                posterShape = PosterShape.POSTER,
                background = null,
                logo = null,
                description = null,
                releaseInfo = "2020",
                imdbRating = 7.1f,
                genres = listOf("Documentario"),
                voteCount = 1095
            )
        ),
        isLoading = false,
        hasMore = false,
        currentPage = 0,
        supportsSkip = false,
        skipStep = 100,
        nextSkip = 0,
        extraArgs = mapOf("search" to "La casa di carta: Il fenomeno")
    )
}
