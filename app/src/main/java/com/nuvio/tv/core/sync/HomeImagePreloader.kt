package com.nuvio.tv.core.sync

import android.content.Context
import android.util.Log
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.repository.TraktTop10Repository
import com.nuvio.tv.domain.model.CalendarItem
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.domain.model.legacyKey
import com.nuvio.tv.domain.repository.CalendarRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Precarica su disco le immagini della Home, Anime, Extra, "Ultime Uscite",
 * Top 10 Trakt, Calendario e collection. Quando la Home parte le card trovano
 * già i file nella cache disco di Coil e lo scroll non scarica più niente.
 *
 * [warmAll] copre il warm completo (primo avvio / rinnovo): poster di TUTTI gli
 * item (non più un campione di 120), backdrop+logo delle hero (Home e
 * Calendario) e copertine collection. La cache disco di Coil è indicizzata
 * dall'URL e permanente: prima di ogni download si controlla con
 * openSnapshot se il file esiste già, quindi sugli avvii successivi si
 * scaricano solo le novità (delta liste → poster nuovi).
 *
 * La richiesta parte a 300x450 px (decodifica piccola): la cache disco di Coil
 * è indicizzata dall'URL, quindi la successiva richiesta della card (qualsiasi
 * taglia) trova il file già scaricato.
 */
@Singleton
class HomeImagePreloader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalogRepository: CatalogRepository,
    private val calendarRepository: CalendarRepository,
    private val traktTop10Repository: TraktTop10Repository,
    private val collectionsDataStore: CollectionsDataStore,
    private val cwEnrichmentCache: ContinueWatchingEnrichmentCache,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore
) {
    companion object {
        private const val TAG = "HomeImagePreloader"
        // Modalità graduale (RAM < 1.6 GB): warm leggero dopo la Home, come prima.
        private const val GENTLE_ITEMS_PER_ROW = 12
        private const val MAX_GENTLE_IMAGES = 120
        private const val CONCURRENCY = 2
        // Con 8s i due loghi aiometadata andavano in timeout durante il warm:
        // un file da 250-730 KB su host lento ne richiede di più. Il budget
        // totale del gate di avvio resta il limite vero.
        private const val PER_REQUEST_TIMEOUT_MS = 15_000L
        private const val PREFETCH_WIDTH_PX = 300
        private const val PREFETCH_HEIGHT_PX = 450
        private const val WARM_MEMORY_KEY_PREFIX = "warm_"
        private const val PROGRESS_LOG_STEP = 100
        private const val CALENDAR_HERO_MAX_SLIDES = 10
        private const val HOME_HERO_MAX_ITEMS = 10
    }

    /**
     * Warm completo (primo avvio / versionCode nuovo / cache da rinnovare):
     * poster di tutti gli item di Home, Anime, Extra, Ultime Uscite, Top 10 e
     * Calendario, copertine collection, visual hero (backdrop+logo) e CW.
     * Gli URL già presenti nella cache disco vengono saltati: sugli avvii
     * successivi si scaricano solo i poster nuovi.
     */
    suspend fun warmAll(concurrency: Int = CONCURRENCY): Boolean = withContext(Dispatchers.IO) {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val targets = buildWarmTargets()
        if (targets.isEmpty()) {
            Log.d(
                TAG,
                "Warm-all: no targets (catalog warm complete=${catalogRepository.warmComplete.value})"
            )
            return@withContext true
        }
        val ok = warmTargets(targets.toList(), "all", concurrency)
        Log.d(
            TAG,
            "Warm-all finished targets=${targets.size} " +
                "elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}"
        )
        ok
    }

    /**
     * Modalità graduale (Stick da 1 GB): campione leggero delle prime pagine,
     * chiamato dopo che la Home è visibile.
     */
    suspend fun warmImages(concurrency: Int = CONCURRENCY): Boolean = withContext(Dispatchers.IO) {
        val rows = catalogRepository.firstPageRows()
        if (rows.isEmpty()) {
            return@withContext catalogRepository.warmComplete.value
        }
        val urls = LinkedHashSet<String>()
        rowLoop@ for (row in rows) {
            for (item in row.items.take(GENTLE_ITEMS_PER_ROW)) {
                addIfValid(urls, item.poster)
                addIfValid(urls, item.background)
                addIfValid(urls, item.landscapePoster)
                addIfValid(urls, item.logo)
                if (urls.size >= MAX_GENTLE_IMAGES) break@rowLoop
            }
        }
        if (urls.isEmpty()) return@withContext true
        warmTargets(urls.toList(), "catalog", concurrency)
    }

    /**
     * Scarica su disco un set mirato di URL (es. miniature "Continua a
     * guardare" in modalità graduale).
     */
    suspend fun warmUrls(
        urls: Collection<String>,
        label: String,
        concurrency: Int = CONCURRENCY
    ): Boolean = withContext(Dispatchers.IO) {
        val targets = LinkedHashSet<String>()
        urls.forEach { addIfValid(targets, it) }
        if (targets.isEmpty()) return@withContext true
        warmTargets(targets.toList(), label, concurrency)
    }

    /**
     * Costruisce la coda completa in ordine di priorità: prima i poster di
     * tutte le righe (a partire da quelle segnalate vuote: "Potrebbero
     * Piacerti", Top 10 Prime Video/Apple TV+), poi "Ultime Uscite",
     * Calendario, Top 10 Trakt, collection e infine i visual delle hero.
     */
    private suspend fun buildWarmTargets(): LinkedHashSet<String> {
        val targets = LinkedHashSet<String>()

        // 1. Poster di tutti gli item dei cataloghi (Home, Anime, Extra, Sport).
        val rows = catalogRepository.firstPageRows()
        val prioritizedRows = rows.sortedBy { row ->
            when {
                row.isPriorityCatalog() -> 0
                row.addonId.contains("aio-metadata", ignoreCase = true) -> 1
                else -> 2
            }
        }
        prioritizedRows.forEach { row ->
            row.items.forEach { item ->
                addIfValid(targets, item.poster ?: item.backdropUrl)
            }
        }

        // 2. "Ultime Uscite": poster + backdrop + logo di tutti gli item
        //    (prima solo i primi 40); la hero della riga usa backdrop e logo.
        val latest = runCatching { calendarRepository.cachedMonthReleaseItems() }
            .getOrDefault(emptyList())
        latest.forEach { item ->
            addIfValid(targets, item.meta.poster)
            addIfValid(targets, item.meta.background ?: item.meta.landscapePoster)
            addIfValid(targets, item.meta.logo)
        }

        // 3. Calendario principale: poster di tutti gli item della scheda.
        val calendarItems = runCatching { calendarRepository.cachedCalendarItems() }
            .getOrDefault(emptyList())
        calendarItems.forEach { item ->
            addIfValid(targets, item.meta.poster ?: item.meta.backdropUrl)
        }

        // 4. Top 10 Trakt: poster + backdrop + logo.
        val top10 = runCatching { traktTop10Repository.getTopShows() }
            .getOrDefault(emptyList())
        top10.forEach { item ->
            addIfValid(targets, item.poster)
            addIfValid(targets, item.backdropUrl)
            addIfValid(targets, item.logo)
        }

        // 5. Collection: copertine cartelle + sfondo/loghi delle card.
        val collections = runCatching { collectionsDataStore.getCurrentCollections() }
            .getOrDefault(emptyList())
        collections.forEach { collection ->
            addIfValid(targets, collection.backdropImageUrl)
            collection.folders.forEach { folder ->
                addIfValid(targets, folder.coverImageUrl)
                addIfValid(targets, folder.heroBackdropUrl)
                addIfValid(targets, folder.titleLogoUrl)
            }
        }

        // 6. Hero Home: backdrop + logo dei candidati reali (stessa selezione
        //    della Home: hero catalog selezionati oppure prime righe in ordine).
        homeHeroCandidates(rows).forEach { item ->
            addIfValid(targets, item.backdropUrl)
            addIfValid(targets, item.logo)
        }

        // 7. Hero Calendario: backdrop + logo, fino a 10 slide per sezione.
        calendarHeroCandidates(calendarItems).forEach { item ->
            addIfValid(targets, item.meta.background ?: item.meta.landscapePoster)
            addIfValid(targets, item.meta.logo)
        }

        // 8. Continua a guardare: miniature episodio + fallback.
        runCatching {
            cwEnrichmentCache.getNextUpSnapshot().forEach { item ->
                addIfValid(targets, item.thumbnail)
                addIfValid(targets, item.backdrop)
                addIfValid(targets, item.poster)
                addIfValid(targets, item.logo)
            }
            cwEnrichmentCache.getInProgressSnapshot().forEach { item ->
                addIfValid(targets, item.episodeThumbnail)
                addIfValid(targets, item.backdrop)
                addIfValid(targets, item.poster)
                addIfValid(targets, item.logo)
            }
        }

        return targets
    }

    private fun CatalogRow.isPriorityCatalog(): Boolean {
        val name = catalogName.lowercase()
        return catalogId.contains("recent_popular_series") ||
            catalogId.contains("flixpatrol") ||
            name.contains("potrebbero") ||
            name.contains("might like") ||
            name.contains("top 10")
    }

    private fun addIfValid(targets: MutableSet<String>, url: String?) {
        val cleaned = url?.trim()?.takeIf { it.isNotBlank() && !it.isPlaceholder() }
        if (cleaned != null) targets.add(cleaned)
    }

    /**
     * Riproduce la selezione dell'hero della Home (slotShuffled): con hero
     * catalog selezionati pesca da quelle righe, altrimenti 1 candidato dalle
     * prime righe in ordine; in entrambi i casi ordina per stableHeroSortKey
     * come fa HomeViewModel.
     */
    private suspend fun homeHeroCandidates(rows: List<CatalogRow>): List<MetaPreview> {
        if (rows.isEmpty()) return emptyList()
        val heroKeys = runCatching { layoutPreferenceDataStore.heroCatalogSelections.first() }
            .getOrDefault(emptyList())
            .toSet()
        val orderKeys = runCatching { layoutPreferenceDataStore.homeCatalogOrderKeys.first() }
            .getOrDefault(emptyList())
        val byLegacyKey = rows.associateBy { it.legacyKey() }
        val orderedRows = buildList {
            val seen = HashSet<String>()
            orderKeys.forEach { key ->
                byLegacyKey[key]?.let { row -> if (seen.add(row.legacyKey())) add(row) }
            }
            rows.forEach { row -> if (seen.add(row.legacyKey())) add(row) }
        }
        val heroSourceRows = if (heroKeys.isEmpty()) {
            orderedRows
        } else {
            val orderedMatches = orderedRows.filter { it.legacyKey() in heroKeys }
            val matchedKeys = orderedMatches.map { it.legacyKey() }.toSet()
            val extraMatches = heroKeys
                .filter { it !in matchedKeys }
                .mapNotNull { byLegacyKey[it] }
            orderedMatches + extraMatches
        }
        if (heroSourceRows.isEmpty()) return emptyList()
        val total = heroSourceRows.size
        val baseSlot = 7 / total
        val remainder = 7 % total
        val seenIds = HashSet<String>()
        val picked = mutableListOf<MetaPreview>()
        heroSourceRows.forEachIndexed { index, row ->
            if (picked.size >= HOME_HERO_MAX_ITEMS) return@forEachIndexed
            val slot = baseSlot + if (index < remainder) 1 else 0
            if (slot <= 0) return@forEachIndexed
            val candidates = row.items
                .filter { !it.background.isNullOrBlank() && !it.background.isPlaceholder() }
                .sortedWith(
                    compareBy<MetaPreview> {
                        "${row.addonId}|${row.apiType}|${row.catalogId}|${it.id}".hashCode()
                    }.thenBy { it.id }
                )
            var takenForRow = 0
            for (item in candidates) {
                if (takenForRow >= slot || picked.size >= HOME_HERO_MAX_ITEMS) break
                if (seenIds.add(item.id)) {
                    picked.add(item)
                    takenForRow++
                }
            }
        }
        return picked
    }

    /**
     * Sezioni del Calendario (stessa suddivisione di CalendarHomeViewModel) e
     * per ognuna fino a 10 titoli con logo + backdrop + sinossi, gli stessi
     * che ruotano nella hero.
     */
    private fun calendarHeroCandidates(items: List<CalendarItem>): List<CalendarItem> {
        if (items.isEmpty()) return emptyList()
        val today = LocalDate.now()
        val thisWeekEnd = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val thisWeek = items.filter { item ->
            item.releaseDate != null &&
                !item.releaseDate.isBefore(today) &&
                !item.releaseDate.isAfter(thisWeekEnd)
        }
        val nextWeekStart = thisWeekEnd.plusDays(1)
        val nextWeekEnd = nextWeekStart.with(TemporalAdjusters.next(DayOfWeek.SUNDAY))
        val nextWeek = items.filter { item ->
            item.releaseDate != null &&
                !item.releaseDate.isBefore(nextWeekStart) &&
                !item.releaseDate.isAfter(nextWeekEnd)
        }
        val later = items.filter { item ->
            item.releaseDate != null && item.releaseDate.isAfter(nextWeekEnd)
        }
        val sections = buildList {
            if (thisWeek.isNotEmpty()) add(thisWeek)
            if (nextWeek.isNotEmpty()) add(nextWeek)
            later.groupBy { it.releaseDate!!.withDayOfMonth(1) }.values.forEach { add(it) }
        }
        return sections.flatMap { section ->
            section.asSequence()
                .filter { item ->
                    val landscape = item.meta.background ?: item.meta.landscapePoster
                    item.meta.logo != null &&
                        !landscape.isNullOrBlank() &&
                        !item.meta.description.isNullOrBlank()
                }
                .take(CALENDAR_HERO_MAX_SLIDES)
                .toList()
        }
    }

    private suspend fun warmTargets(
        targets: List<String>,
        label: String,
        concurrency: Int
    ): Boolean {
        val imageLoader = context.imageLoader
        // Cache permanente: salta gli URL già su disco (zero download).
        val missing = ArrayList<String>(targets.size)
        var cached = 0
        for (url in targets) {
            val snapshot = runCatching { imageLoader.diskCache?.openSnapshot(url) }.getOrNull()
            if (snapshot != null) {
                runCatching { snapshot.close() }
                cached++
            } else {
                missing.add(url)
            }
        }
        Log.d(TAG, "Warm $label: targets=${targets.size} cached=$cached toDownload=${missing.size}")
        if (missing.isEmpty()) return true

        val startedAt = android.os.SystemClock.elapsedRealtime()
        val failedFirst = downloadBatch(missing, label, concurrency, 0, missing.size)
        val failedFinal = if (failedFirst.isNotEmpty()) {
            Log.d(TAG, "Warm $label: retry ${failedFirst.size} failed/timeout urls")
            downloadBatch(failedFirst, "$label-retry", concurrency, 0, failedFirst.size)
        } else {
            emptyList()
        }
        Log.d(
            TAG,
            "Warm $label done: targets=${targets.size} cached=$cached " +
                "warmed=${missing.size - failedFinal.size} failed=${failedFinal.size} " +
                "elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}"
        )
        return true
    }

    /**
     * Scarica [urls] con un pool fisso di [concurrency] worker (ognuno aspetta
     * il proprio download, quindi il parallelismo reale è esattamente quello).
     * Ritorna gli URL falliti o scaduti dopo [PER_REQUEST_TIMEOUT_MS].
     */
    private suspend fun downloadBatch(
        urls: List<String>,
        label: String,
        concurrency: Int,
        progressOffset: Int,
        progressTotal: Int
    ): List<String> {
        val imageLoader = context.imageLoader
        val failed = java.util.Collections.synchronizedList(mutableListOf<String>())
        val nextIndex = AtomicInteger(0)
        val done = AtomicInteger(progressOffset)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        coroutineScope {
            repeat(concurrency.coerceAtLeast(1)) {
                launch {
                    while (true) {
                        val index = nextIndex.getAndIncrement()
                        if (index >= urls.size) break
                        val url = urls[index]
                        val success = withTimeoutOrNull(PER_REQUEST_TIMEOUT_MS) {
                            try {
                                val key = WARM_MEMORY_KEY_PREFIX + url
                                val result = imageLoader.execute(
                                    ImageRequest.Builder(context)
                                        .data(url)
                                        .memoryCacheKey(key)
                                        .size(PREFETCH_WIDTH_PX, PREFETCH_HEIGHT_PX)
                                        .crossfade(false)
                                        .build()
                                )
                                // Libera subito la memoria: il file resta nella cache disco.
                                imageLoader.memoryCache?.remove(MemoryCache.Key(key))
                                if (result is ErrorResult) {
                                    val error = result.throwable
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    Log.d(TAG, "Warm image error url=$url ${error.message}")
                                    false
                                } else {
                                    true
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.d(TAG, "Warm image failed url=$url ${e.message}")
                                false
                            }
                        }
                        if (success == null) {
                            Log.d(TAG, "Warm image timeout url=$url")
                            failed.add(url)
                        } else if (!success) {
                            failed.add(url)
                        }
                        val completed = done.incrementAndGet()
                        if (completed % PROGRESS_LOG_STEP == 0 || completed == progressTotal) {
                            Log.d(
                                TAG,
                                "Warm $label progress $completed/$progressTotal failed=${failed.size} " +
                                    "elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}"
                            )
                        }
                    }
                }
            }
        }
        return failed.toList()
    }
}
