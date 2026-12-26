package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.network.safeApiCall
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CatalogSnapshotEntry
import com.nuvio.tv.data.local.CatalogSnapshotStore
import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.CatalogResponseDto
import com.nuvio.tv.domain.model.Addon
import com.squareup.moshi.Moshi
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.skipStep
import com.nuvio.tv.domain.model.supportsExtra
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.AnimeAddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.domain.repository.ExtraAddonRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import com.nuvio.tv.core.util.enabledAddonsNow
import com.nuvio.tv.core.util.enabledAnimeAddonsNow
import com.nuvio.tv.core.util.enabledExtraAddonsNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CatalogRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: AddonApi,
    private val addonRepository: AddonRepository,
    private val animeAddonRepository: AnimeAddonRepository,
    private val extraAddonRepository: ExtraAddonRepository,
    private val profileManager: ProfileManager,
    private val snapshotStore: CatalogSnapshotStore,
    private val moshi: Moshi
) : CatalogRepository {
    companion object {
        private const val TAG = "CatalogRepository"
        // Finestra di attesa del delta all'avvio con la cache già popolata:
        // durante il loader si verifica ogni prima pagina (fetch + firma);
        // scaduta la finestra il gate si apre comunque con la cache attuale.
        private const val DELTA_WAIT_MS = 25_000L
        // Primo avvio / cache vuota: non c'è nulla da dipingere, si aspetta
        // il fetch completo (fino a 30 minuti, allineato al gate di avvio).
        private const val FIRST_BOOT_WAIT_MS = 1_800_000L
        private const val WARM_CONCURRENCY = 4
    }

    private data class CacheEntry(
        val row: CatalogRow,
        val cachedAtMs: Long
    )

    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var warmJob: Job? = null
    private var profileWatchJob: Job? = null
    private var addonWatchJob: Job? = null
    private val catalogCache = ConcurrentHashMap<String, CacheEntry>()
    // Url serviti dallo snapshot su disco: vanno comunque aggiornati dalla rete.
    private val diskSeededUrls = ConcurrentHashMap.newKeySet<String>()
    private var diskSnapshot: Map<String, CatalogSnapshotEntry> = emptyMap()
    private val dtoAdapter by lazy { moshi.adapter(CatalogResponseDto::class.java) }
    private val _warmComplete = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val warmComplete: kotlinx.coroutines.flow.StateFlow<Boolean> = _warmComplete

    init {
        profileWatchJob = warmScope.launch {
            var lastProfileId = profileManager.activeProfileId.value
            profileManager.activeProfileId.collect { profileId ->
                if (profileId != lastProfileId) {
                    lastProfileId = profileId
                    catalogCache.clear()
                    _warmComplete.value = false
                    Log.d(TAG, "Active profile changed to $profileId — catalog cache cleared, rewarming")
                    warmJob?.cancel()
                    warmJob = null
                    warmUp()
                }
            }
        }
        addonWatchJob = warmScope.launch {
            kotlinx.coroutines.flow.combine(
                addonRepository.getInstalledAddons(),
                animeAddonRepository.getInstalledAnimeAddons(),
                extraAddonRepository.getInstalledExtraAddons()
            ) { regular, anime, extra ->
                (regular + anime + extra)
                    .map { "${it.id}|${it.enabled}|${it.version}" }
                    .sorted()
            }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    catalogCache.clear()
                    // Lo snapshot su disco va invalidato insieme alla cache di
                    // memoria: con la TTL lunga, altrimenti, le righe del vecchio
                    // addon resterebbero servite per ore.
                    diskSnapshot = emptyMap()
                    runCatching { snapshotStore.clear() }
                        .onFailure { Log.w(TAG, "Snapshot clear on addon change failed: ${it.message}") }
                    Log.d(TAG, "Installed addons changed — catalog cache cleared")
                }
        }
    }

    override fun warmUp() {
        // Una sola verifica per sessione: StartupSyncService e il preloader
        // la richiedono entrambi a pochi secondi di distanza e il secondo
        // non deve rifare il fetch delta.
        if (warmJob != null) return
        _warmComplete.value = false
        warmJob = warmScope.launch {
            try {
                profileManager.activeProfileReady.first { it }
                val regular = addonRepository.enabledAddonsNow()
                val anime = animeAddonRepository.enabledAnimeAddonsNow()
                val extra = extraAddonRepository.enabledExtraAddonsNow()

                val targets = buildList {
                    addAll(warmTargets(regular))
                    addAll(warmTargets(anime))
                    addAll(warmTargets(extra))
                }
                if (targets.isEmpty()) {
                    Log.d(TAG, "Catalog warm-up: no show-in-home catalogs")
                    _warmComplete.value = true
                    return@launch
                }

                // Disco prima di rete: le prime pagine note vengono servite
                // come base del confronto. Poi la verifica delta gira PRIMA
                // di aprire il gate: quando la Home compare, le liste sono
                // già allineate (o il gate si apre comunque scaduta la
                // finestra, col fetch che prosegue in sottofondo).
                val seeded = seedFromDisk(targets)
                val hadCache = seeded > 0
                val waitMs = if (hadCache) DELTA_WAIT_MS else FIRST_BOOT_WAIT_MS

                Log.d(
                    TAG,
                    "Catalog warm-up: ${targets.size} first-page catalogs " +
                        "(home=${regular.size} anime=${anime.size} extra=${extra.size}, " +
                        "fromDisk=$seeded waitMs=$waitMs)"
                )

                val fetchAll = async { refreshTargets(targets) }
                val finished = withTimeoutOrNull(waitMs) { fetchAll.await() } != null
                if (!finished) {
                    Log.w(TAG, "Catalog warm-up: delta window (${waitMs}ms) expired — gate opens with current cache, fetch continues")
                }
                _warmComplete.value = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Catalog warm-up failed: ${e.message}")
                _warmComplete.value = true
            }
        }
    }

    override fun clearCache() {
        catalogCache.clear()
        diskSnapshot = emptyMap()
        warmScope.launch {
            runCatching { snapshotStore.clear() }
                .onFailure { Log.w(TAG, "Snapshot clear failed: ${it.message}") }
        }
    }

    /** Copia sul cache in memoria tutte le prime pagine presenti nello snapshot su disco. */
    private suspend fun seedFromDisk(targets: List<Pair<Addon, CatalogDescriptor>>): Int {
        ensureDiskSnapshot()
        var seeded = 0
        targets.forEach { (addon, catalog) ->
            val url = targetUrl(addon, catalog)
            if (catalogCache.containsKey(url)) return@forEach
            val entry = diskSnapshot[url] ?: return@forEach
            decodeSnapshot(entry)?.let {
                catalogCache[url] = it
                diskSeededUrls.add(url)
                seeded++
            }
        }
        return seeded
    }

    /** Aggiorna dalla rete le prime pagine scadute (senza bloccare la Home). */
    private suspend fun refreshTargets(targets: List<Pair<Addon, CatalogDescriptor>>) {
        val semaphore = Semaphore(WARM_CONCURRENCY)
        kotlinx.coroutines.coroutineScope {
            targets.forEach { (addon, catalog) ->
                launch {
                    semaphore.withPermit { warmCatalogPage(addon, catalog) }
                }
            }
        }
    }

    private fun targetUrl(addon: Addon, catalog: CatalogDescriptor): String = buildCatalogUrl(
        baseUrl = addon.baseUrl,
        type = catalog.apiType,
        catalogId = catalog.id,
        skip = 0,
        extraArgs = emptyMap()
    )

    private suspend fun ensureDiskSnapshot() {
        if (diskSnapshot.isEmpty()) {
            diskSnapshot = snapshotStore.readAll()
        }
    }

    private fun decodeSnapshot(entry: CatalogSnapshotEntry): CacheEntry? = runCatching {
        val dto = dtoAdapter.fromJson(entry.body) ?: return null
        val items = dto.metas
            .map { it.toDomain(entry.rawType, entry.addonBaseUrl) }
            .distinctBy { it.id }
        val row = CatalogRow(
            addonId = entry.addonId,
            addonName = entry.addonName,
            addonBaseUrl = entry.addonBaseUrl,
            catalogId = entry.catalogId,
            catalogName = entry.catalogName,
            type = ContentType.fromString(entry.rawType),
            rawType = entry.rawType,
            items = items,
            isLoading = false,
            hasMore = entry.supportsSkip && items.isNotEmpty(),
            currentPage = 0,
            supportsSkip = entry.supportsSkip,
            skipStep = entry.skipStep,
            nextSkip = if (entry.supportsSkip && items.isNotEmpty()) items.size else 0,
            extraArgs = emptyMap()
        )
        CacheEntry(row, entry.savedAtMs)
    }.getOrNull()

    private suspend fun persistSnapshot(
        url: String,
        dto: CatalogResponseDto,
        addonId: String,
        addonName: String,
        addonBaseUrl: String,
        catalogId: String,
        catalogName: String,
        rawType: String,
        supportsSkip: Boolean,
        skipStep: Int
    ) {
        runCatching {
            snapshotStore.put(
                url,
                CatalogSnapshotEntry(
                    savedAtMs = System.currentTimeMillis(),
                    body = dtoAdapter.toJson(dto),
                    addonId = addonId,
                    addonName = addonName,
                    addonBaseUrl = addonBaseUrl,
                    catalogId = catalogId,
                    catalogName = catalogName,
                    rawType = rawType,
                    supportsSkip = supportsSkip,
                    skipStep = skipStep
                )
            )
        }.onFailure { Log.w(TAG, "Snapshot persist failed url=$url ${it.message}") }
    }

    private fun warmTargets(addons: List<Addon>): List<Pair<Addon, CatalogDescriptor>> =
        addons.flatMap { addon ->
            addon.catalogs
                .filter { catalog -> shouldWarmCatalog(catalog) }
                .map { catalog -> addon to catalog }
        }

    private fun shouldWarmCatalog(catalog: CatalogDescriptor): Boolean {
        val isSearchOnly = catalog.extra.any {
            it.name.equals("search", ignoreCase = true) && it.isRequired
        }
        if (isSearchOnly) return false
        return !catalog.hasExplicitShowInHome || catalog.showInHome
    }

    /**
     * Sintesi leggibile del delta di una pagina catalogo per i log: aggiunti,
     * rimossi, item con lo stesso id ma campi diversi (primo con i campi),
     * e se è cambiato solo l'ordine.
     */
    private fun catalogDeltaSummary(
        previous: List<MetaPreview>,
        current: List<MetaPreview>
    ): String {
        val prevById = previous.associateBy { it.id }
        val curById = current.associateBy { it.id }
        val added = curById.keys.count { it !in prevById }
        val removed = prevById.keys.count { it !in curById }
        val changed = current.filter { it.id in prevById && prevById[it.id] != it }
        val sameOrder = previous.map { it.id } == current.map { it.id }
        val first = changed.firstOrNull()?.let { item ->
            val p = prevById.getValue(item.id)
            val diffs = buildList {
                if (p.name != item.name) add("name")
                if (p.type != item.type || p.rawType != item.rawType) add("type")
                if (p.poster != item.poster) add("poster")
                if (p.posterShape != item.posterShape) add("posterShape")
                if (p.background != item.background) add("background")
                if (p.logo != item.logo) add("logo")
                if (p.description != item.description) add("description")
                if (p.releaseInfo != item.releaseInfo) add("releaseInfo(${p.releaseInfo}->${item.releaseInfo})")
                if (p.imdbRating != item.imdbRating) add("imdbRating(${p.imdbRating}->${item.imdbRating})")
                if (p.genres != item.genres) add("genres")
                if (p.runtime != item.runtime) add("runtime")
                if (p.status != item.status) add("status")
                if (p.ageRating != item.ageRating) add("ageRating")
                if (p.language != item.language) add("language")
                if (p.released != item.released) add("released")
                if (p.country != item.country) add("country")
                if (p.seasonCount != item.seasonCount) add("seasonCount")
                if (p.voteCount != item.voteCount) add("voteCount")
                if (p.awards != item.awards) add("awards")
                if (p.links != item.links) add("links")
                if (p.trailers != item.trailers) add("trailers")
                if (p.behaviorHints != item.behaviorHints) add("behaviorHints")
                if (p.director != item.director) add("director")
                if (p.writer != item.writer) add("writer")
                if (p.landscapePoster != item.landscapePoster) add("landscapePoster")
                if (p.rawPosterUrl != item.rawPosterUrl) add("rawPosterUrl")
                if (p.sourceAddonBaseUrl != item.sourceAddonBaseUrl) add("sourceAddonBaseUrl")
            }
            "${item.id}[${diffs.joinToString(",").ifEmpty { "?" }}]"
        }
        return "added=$added removed=$removed changed=${changed.size} sameOrder=$sameOrder first=$first"
    }

    private suspend fun warmCatalogPage(
        addon: Addon,
        catalog: CatalogDescriptor
    ) {
        val url = targetUrl(addon, catalog)
        ensureDiskSnapshot()
        when (val result = safeApiCall(context) { api.getCatalog(url) }) {
            is NetworkResult.Success -> {
                val row = result.data.metas
                    .map { it.toDomain(catalog.apiType, addon.baseUrl) }
                    .distinctBy { it.id }
                    .let { items ->
                        CatalogRow(
                            addonId = addon.id,
                            addonName = addon.displayName,
                            addonBaseUrl = addon.baseUrl,
                            catalogId = catalog.id,
                            catalogName = catalog.name,
                            type = ContentType.fromString(catalog.apiType),
                            rawType = catalog.apiType,
                            items = items,
                            isLoading = false,
                            hasMore = catalog.supportsExtra("skip") && items.isNotEmpty(),
                            currentPage = 0,
                            supportsSkip = catalog.supportsExtra("skip"),
                            skipStep = catalog.skipStep(),
                            nextSkip = if (catalog.supportsExtra("skip") && items.isNotEmpty()) items.size else 0,
                            extraArgs = emptyMap()
                        )
                    }
                val previous = catalogCache[url]?.row
                // Confronto della lista: la data class calcola hashCode su
                // tutti i campi → la "firma" è il suo hashCode, e equals
                // conferma. Se identica: zero scritture, zero persistenza.
                if (previous != null && previous.items == row.items) {
                    Log.d(TAG, "Warm delta unchanged addonId=${addon.id} type=${catalog.apiType} catalogId=${catalog.id} items=${row.items.size}")
                    return
                }
                val deltaSummary = previous?.let { catalogDeltaSummary(it.items, row.items) } ?: "initial"
                catalogCache[url] = CacheEntry(row, System.currentTimeMillis())
                diskSeededUrls.remove(url)
                persistSnapshot(
                    url = url,
                    dto = result.data,
                    addonId = addon.id,
                    addonName = addon.displayName,
                    addonBaseUrl = addon.baseUrl,
                    catalogId = catalog.id,
                    catalogName = catalog.name,
                    rawType = catalog.apiType,
                    supportsSkip = catalog.supportsExtra("skip"),
                    skipStep = catalog.skipStep()
                )
                Log.d(TAG, "Warm delta applied addonId=${addon.id} type=${catalog.apiType} catalogId=${catalog.id} items=${row.items.size} (was=${previous?.items?.size ?: 0}) $deltaSummary")
            }
            is NetworkResult.Error -> {
                Log.d(TAG, "Warm skipped addonId=${addon.id} catalogId=${catalog.id} code=${result.code}")
            }
            NetworkResult.Loading -> Unit
        }
    }

    override fun getCatalog(
        addonBaseUrl: String,
        addonId: String,
        addonName: String,
        catalogId: String,
        catalogName: String,
        type: String,
        skip: Int,
        skipStep: Int,
        extraArgs: Map<String, String>,
        supportsSkip: Boolean
    ): Flow<NetworkResult<CatalogRow>> = flow {
        emit(NetworkResult.Loading)

        val url = buildCatalogUrl(addonBaseUrl, type, catalogId, skip, extraArgs)
        val cacheable = skip == 0 && extraArgs.isEmpty()

        if (cacheable) {
            // Cache permanente: la verifica di freschezza avviene nel
            // warm-up all'avvio (delta + firma). Qui si serve ciò che c'è,
            // senza scadenze né round-trip di rete, e si dipinge subito.
            catalogCache[url]?.let { entry ->
                Log.d(TAG, "Catalog cache hit addonId=$addonId type=$type catalogId=$catalogId")
                emit(NetworkResult.Success(entry.row))
                return@flow
            }
            ensureDiskSnapshot()
            diskSnapshot[url]?.let { entry ->
                decodeSnapshot(entry)?.let { snapshot ->
                    catalogCache[url] = snapshot
                    diskSeededUrls.add(url)
                    val ageMs = System.currentTimeMillis() - entry.savedAtMs
                    Log.d(TAG, "Catalog disk snapshot hit addonId=$addonId catalogId=$catalogId ageMs=$ageMs")
                    emit(NetworkResult.Success(snapshot.row))
                    return@flow
                }
            }
        }

        Log.d(
            TAG,
            "Fetching catalog addonId=$addonId addonName=$addonName type=$type catalogId=$catalogId skip=$skip skipStep=$skipStep supportsSkip=$supportsSkip url=$url"
        )

        when (val result = safeApiCall(context) { api.getCatalog(url) }) {
            is NetworkResult.Success -> {
                val items = result.data.metas.map { it.toDomain(type, addonBaseUrl) }.distinctBy { it.id }
                Log.d(
                    TAG,
                    "Catalog fetch success addonId=$addonId type=$type catalogId=$catalogId items=${items.size}"
                )

                val catalogRow = CatalogRow(
                    addonId = addonId,
                    addonName = addonName,
                    addonBaseUrl = addonBaseUrl,
                    catalogId = catalogId,
                    catalogName = catalogName,
                    type = ContentType.fromString(type),
                    rawType = type,
                    items = items,
                    isLoading = false,
                    hasMore = supportsSkip && items.isNotEmpty(),
                    currentPage = if (skipStep > 0) skip / skipStep else 0,
                    supportsSkip = supportsSkip,
                    skipStep = skipStep,
                    nextSkip = if (supportsSkip && items.isNotEmpty()) skip + items.size else skip,
                    extraArgs = extraArgs
                )
                if (cacheable) {
                    catalogCache[url] = CacheEntry(catalogRow, System.currentTimeMillis())
                    diskSeededUrls.remove(url)
                    persistSnapshot(
                        url = url,
                        dto = result.data,
                        addonId = addonId,
                        addonName = addonName,
                        addonBaseUrl = addonBaseUrl,
                        catalogId = catalogId,
                        catalogName = catalogName,
                        rawType = type,
                        supportsSkip = supportsSkip,
                        skipStep = skipStep
                    )
                }
                emit(NetworkResult.Success(catalogRow))
            }
            is NetworkResult.Error -> {
                Log.w(
                    TAG,
                    "Catalog fetch failed addonId=$addonId type=$type catalogId=$catalogId code=${result.code} message=${result.message} url=$url"
                )
                // Serve a stale first page if the network is down but we warmed earlier.
                if (cacheable) {
                    catalogCache[url]?.let { entry ->
                        Log.d(TAG, "Catalog cache fallback addonId=$addonId catalogId=$catalogId")
                        emit(NetworkResult.Success(entry.row))
                        return@flow
                    }
                }
                emit(result)
            }
            NetworkResult.Loading -> { /* Already emitted */ }
        }
    }.flowOn(Dispatchers.IO)

    override fun firstPageRows(): List<CatalogRow> = catalogCache.values.map { it.row }

}

/**
 * Stremio path-style catalog URL, e.g.
 * `https://addon/catalog/movie/top/search=batman%20begins.json`.
 * Package-private for unit tests.
 */
internal fun buildCatalogUrl(
    baseUrl: String,
    type: String,
    catalogId: String,
    skip: Int,
    extraArgs: Map<String, String>
): String {
    val trimmedBase = baseUrl.trimEnd('/')
    val queryStart = trimmedBase.indexOf('?')
    val basePath = if (queryStart >= 0) trimmedBase.substring(0, queryStart).trimEnd('/') else trimmedBase
    val baseQuery = if (queryStart >= 0) trimmedBase.substring(queryStart) else ""

    val catalogPath = if (extraArgs.isEmpty()) {
        if (skip > 0) {
            "$basePath/catalog/$type/$catalogId/skip=$skip.json"
        } else {
            "$basePath/catalog/$type/$catalogId.json"
        }
    } else {
        val allArgs = LinkedHashMap<String, String>()
        allArgs.putAll(extraArgs)

        if (!allArgs.containsKey("skip") && skip > 0) {
            allArgs["skip"] = skip.toString()
        }

        val encodedArgs = allArgs.entries.joinToString("&") { (key, value) ->
            "${encodeCatalogArg(key)}=${encodeCatalogArg(value)}"
        }

        "$basePath/catalog/$type/$catalogId/$encodedArgs.json"
    }

    return catalogPath + baseQuery
}

private fun encodeCatalogArg(value: String): String {
    return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
