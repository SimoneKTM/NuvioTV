package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.Collection

/**
 * Mapping fra le sezioni del prototipo "Catalogo Completo" e i dati che
 * l'app ha davvero: cataloghi degli addon, generi dichiarati dal catalogo e
 * collezioni dell'utente. Niente contenuti inventati.
 */

internal fun isDocumentaryGenre(genre: String): Boolean {
    val normalized = genre.trim().lowercase()
    return "document" in normalized || "documentar" in normalized
}

/**
 * Il genere "Documentario" può essere esposto dal catalogo già selezionato
 * oppure da un altro catalogo installato. In quest'ultimo caso restituiamo
 * anche il catalogo da selezionare prima di applicare il genere.
 */
internal fun findDocumentaryTarget(
    catalogs: List<DiscoverCatalog>,
    selectedCatalog: DiscoverCatalog?
): Pair<DiscoverCatalog, String>? {
    selectedCatalog?.genres
        ?.firstOrNull(::isDocumentaryGenre)
        ?.let { genre -> return selectedCatalog to genre }

    for (catalog in catalogs) {
        val genre = catalog.genres.firstOrNull(::isDocumentaryGenre) ?: continue
        return catalog to genre
    }
    return null
}

/** "Nuove Uscite" è il catalogo "Ultime Uscite" già presente negli addon. */
internal fun findNewReleasesCatalog(catalogs: List<DiscoverCatalog>): DiscoverCatalog? =
    catalogs.firstOrNull { catalog ->
        val name = catalog.catalogName.trim().lowercase()
        name.contains("ultime uscite") ||
            name.contains("new releases") ||
            catalog.catalogId.contains("recently_added", ignoreCase = true)
    }

/**
 * Sceglie due rail reali: un catalogo film (di norma "Top 10 ...") e un
 * catalogo serie ("Potrebbero Piacerti" o "Top 10 ..."). Se i nomi noti non
 * esistono, ripiega sui primi cataloghi disponibili per tipo.
 *
 * I cataloghi già in cache vengono preferiti per mostrare subito la rail,
 * senza aspettare la rete; il nome noto resta comunque il primo criterio.
 */
internal fun previewRailCatalogs(
    catalogs: List<DiscoverCatalog>,
    cachedCatalogKeys: Set<String> = emptySet()
): List<DiscoverCatalog> {
    val newReleases = findNewReleasesCatalog(catalogs)
    val movieCandidates = catalogs.filter { catalog ->
        catalog.type == "movie" && catalog.key != newReleases?.key
    }
    fun DiscoverCatalog.hasKnownMovieName(): Boolean =
        catalogName.contains("top 10", ignoreCase = true) ||
            catalogName.contains("classici", ignoreCase = true) ||
            catalogName.contains("cinema", ignoreCase = true)

    val movieRail = movieCandidates.firstOrNull {
        it.hasKnownMovieName() && it.key in cachedCatalogKeys
    } ?: movieCandidates.firstOrNull { it.hasKnownMovieName() }
        ?: movieCandidates.firstOrNull { it.key in cachedCatalogKeys }
        ?: movieCandidates.firstOrNull()

    val seriesCandidates = catalogs.filter { catalog ->
        catalog.type == "tv" && catalog.catalogName != movieRail?.catalogName
    }
    val seriesRail = seriesCandidates.firstOrNull { catalog ->
        catalog.catalogName.contains("potrebbero", ignoreCase = true)
    } ?: seriesCandidates.firstOrNull { catalog ->
        catalog.catalogName.contains("top 10", ignoreCase = true)
    } ?: seriesCandidates.firstOrNull()
        ?: catalogs.firstOrNull { it.type == "tv" }

    return listOfNotNull(movieRail, seriesRail).distinctBy { it.key }
}

/**
 * Una collezione può essere riprodotta nel catalogo solo se contiene una
 * sorgente addon già presente fra i cataloghi Discover. Le collezioni fatte
 * solo di sorgenti TMDB/Trakt restano visibili ma non diventano un filtro.
 */
internal fun Collection.toDiscoverCatalogKey(catalogs: List<DiscoverCatalog>): String? {
    val sources = folders.asSequence()
        .flatMap { folder -> folder.sources.asSequence() }
        .filterIsInstance<AddonCatalogCollectionSource>()

    for (source in sources) {
        val exact = catalogs.firstOrNull { catalog ->
            catalog.addonId == source.addonId &&
                catalog.catalogId == source.catalogId &&
                (
                    catalog.apiType.equals(source.type, ignoreCase = true) ||
                        catalog.type.equals(source.type, ignoreCase = true) ||
                        catalog.type == source.type.trim().lowercase()
                    )
        }
        if (exact != null) return exact.key

        // Alcuni addon espongono lo stesso catalogo con un tipo "raw" diverso
        // (es. "serie tv" invece di "series"): l'addon e l'id bastano.
        val loose = catalogs.firstOrNull { catalog ->
            catalog.addonId == source.addonId && catalog.catalogId == source.catalogId
        }
        if (loose != null) return loose.key
    }
    return null
}
