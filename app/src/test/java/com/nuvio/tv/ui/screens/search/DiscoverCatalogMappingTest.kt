package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverCatalogMappingTest {

    @Test
    fun `documentary detection accepts localized and english labels`() {
        assertTrue(isDocumentaryGenre("Documentario"))
        assertTrue(isDocumentaryGenre("Documentaries"))
        assertTrue(isDocumentaryGenre("documentary"))
        assertTrue(!isDocumentaryGenre("Dramma"))
    }

    @Test
    fun `documentary target prefers the selected catalog`() {
        val selected = catalog(
            key = "selected",
            catalogId = "recently_added",
            catalogName = "Ultime Uscite",
            type = "movie",
            genres = listOf("Azione", "Documentario")
        )
        val other = catalog(
            key = "other",
            catalogId = "documentaries",
            catalogName = "Documentari",
            type = "movie",
            genres = listOf("Documentario")
        )

        val target = findDocumentaryTarget(listOf(other, selected), selected)

        assertEquals(selected, target?.first)
        assertEquals("Documentario", target?.second)
    }

    @Test
    fun `documentary target falls back to another installed catalog`() {
        val selected = catalog(
            key = "selected",
            catalogId = "movies",
            catalogName = "Film",
            type = "movie",
            genres = listOf("Azione")
        )
        val other = catalog(
            key = "other",
            catalogId = "documentaries",
            catalogName = "Documentari",
            type = "movie",
            genres = listOf("Documentario")
        )

        val target = findDocumentaryTarget(listOf(selected, other), selected)

        assertEquals(other, target?.first)
    }

    @Test
    fun `new releases catalog is matched by name and by id`() {
        val byName = catalog(
            key = "name",
            catalogId = "streaming.latest",
            catalogName = "Ultime Uscite",
            type = "movie"
        )
        val byId = catalog(
            key = "id",
            catalogId = "flixpatrol.recently_added.movie",
            catalogName = "Novita",
            type = "movie"
        )
        val unrelated = catalog(
            key = "other",
            catalogId = "top10",
            catalogName = "Top 10 Netflix",
            type = "movie"
        )

        assertEquals(byName, findNewReleasesCatalog(listOf(unrelated, byName)))
        assertEquals(byId, findNewReleasesCatalog(listOf(unrelated, byId)))
        assertNull(findNewReleasesCatalog(listOf(unrelated)))
    }

    @Test
    fun `preview rails use real movie and series catalogs and skip new releases`() {
        val newReleases = catalog(
            key = "new",
            catalogId = "recently_added",
            catalogName = "Ultime Uscite",
            type = "movie"
        )
        val topMovies = catalog(
            key = "top-movies",
            catalogId = "top10.movie",
            catalogName = "Top 10 Netflix",
            type = "movie"
        )
        val topSeries = catalog(
            key = "top-series",
            catalogId = "top10.series",
            catalogName = "Top 10 Netflix",
            type = "tv"
        )
        val suggestionSeries = catalog(
            key = "suggested",
            catalogId = "suggested.series",
            catalogName = "Potrebbero Piacerti",
            type = "tv"
        )

        val rails = previewRailCatalogs(
            listOf(newReleases, topMovies, topSeries, suggestionSeries)
        )

        assertEquals(listOf(topMovies, suggestionSeries), rails)
    }

    @Test
    fun `preview rails prefer a cached movie catalog without changing the known name rule`() {
        val topNetflix = catalog(
            key = "netflix",
            catalogId = "top10.netflix.movie",
            catalogName = "Top 10 Netflix",
            type = "movie"
        )
        val topApple = catalog(
            key = "apple",
            catalogId = "top10.apple.movie",
            catalogName = "Top 10 Apple TV+",
            type = "movie"
        )
        val suggestionSeries = catalog(
            key = "suggested",
            catalogId = "suggested.series",
            catalogName = "Potrebbero Piacerti",
            type = "tv"
        )

        val rails = previewRailCatalogs(
            catalogs = listOf(topNetflix, topApple, suggestionSeries),
            cachedCatalogKeys = setOf("apple")
        )

        assertEquals(listOf(topApple, suggestionSeries), rails)
    }

    @Test
    fun `preview rails fall back to the first catalog of each type`() {
        val movie = catalog(
            key = "movie",
            catalogId = "movies",
            catalogName = "Film",
            type = "movie"
        )
        val series = catalog(
            key = "series",
            catalogId = "series",
            catalogName = "Serie TV",
            type = "tv"
        )

        assertEquals(listOf(movie, series), previewRailCatalogs(listOf(movie, series)))
    }

    @Test
    fun `collection maps to the matching addon catalog`() {
        val movie = catalog(
            key = "movie",
            catalogId = "top10.movie",
            catalogName = "Top 10 Netflix",
            type = "movie",
            apiType = "movie"
        )
        val collection = collection(
            AddonCatalogCollectionSource(
                addonId = "addon",
                type = "movie",
                catalogId = "top10.movie"
            )
        )

        assertEquals("movie", collection.toDiscoverCatalogKey(listOf(movie)))
    }

    @Test
    fun `collection still maps when the addon exposes a raw type`() {
        val series = catalog(
            key = "series",
            catalogId = "top10.series",
            catalogName = "Top 10 Netflix",
            type = "tv",
            apiType = "Serie TV"
        )
        val collection = collection(
            AddonCatalogCollectionSource(
                addonId = "addon",
                type = "Serie TV",
                catalogId = "top10.series"
            )
        )

        assertEquals("series", collection.toDiscoverCatalogKey(listOf(series)))
    }

    @Test
    fun `collection without addon sources stays out of the catalog filters`() {
        val movie = catalog(
            key = "movie",
            catalogId = "top10.movie",
            catalogName = "Top 10 Netflix",
            type = "movie"
        )
        val collection = collection(
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Film degli anni 90"
            )
        )

        assertNull(collection.toDiscoverCatalogKey(listOf(movie)))
    }

    private fun catalog(
        key: String,
        catalogId: String,
        catalogName: String,
        type: String,
        apiType: String = type,
        genres: List<String> = emptyList()
    ) = DiscoverCatalog(
        key = key,
        addonId = "addon",
        addonName = "Addon",
        addonBaseUrl = "https://addon.example",
        catalogId = catalogId,
        catalogName = catalogName,
        type = type,
        apiType = apiType,
        genres = genres,
        supportsSkip = false,
        skipStep = 100
    )

    private fun collection(vararg sources: com.nuvio.tv.domain.model.CollectionSource) =
        Collection(
            id = "collection",
            title = "Raccolta",
            folders = listOf(
                CollectionFolder(
                    id = "folder",
                    title = "Cartella",
                    sources = sources.toList()
                )
            )
        )
}
