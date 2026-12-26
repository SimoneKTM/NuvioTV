package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.perf.FluidModeState
import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.AnimeTvdbSettingsDataStore
import com.nuvio.tv.data.local.CalendarSnapshotStore
import com.nuvio.tv.data.local.LatestReleaseMonthStore
import com.nuvio.tv.data.local.MDBListSettingsDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.TvdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktCalendarMediaItemDto
import com.nuvio.tv.data.tvdb.TvdbMetadataService
import com.nuvio.tv.domain.model.CalendarItem
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MDBListSettings
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.domain.repository.CalendarRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.trakt.traktBestBackdropUrl
import com.nuvio.tv.core.trakt.traktBestLogoUrl
import com.nuvio.tv.core.trakt.traktBestPosterUrl
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class CalendarRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val traktApi: TraktApi,
    private val fluidModeState: FluidModeState,
    private val metaRepository: MetaRepository,
    private val tmdbService: TmdbService,
    private val tmdbMetadataService: TmdbMetadataService,
    private val mdbListRepository: MDBListRepository,
    private val tvdbMetadataService: TvdbMetadataService,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val mdbListSettingsDataStore: MDBListSettingsDataStore,
    private val tvdbSettingsDataStore: TvdbSettingsDataStore,
    @param:Named("anime_tmdb") private val animeTmdbSettingsDataStore: TmdbSettingsDataStore,
    @param:Named("anime_mdblist") private val animeMdbListSettingsDataStore: MDBListSettingsDataStore,
    private val animeTvdbSettingsDataStore: AnimeTvdbSettingsDataStore,
    @param:Named("extra_tmdb") private val extraTmdbSettingsDataStore: TmdbSettingsDataStore,
    @param:Named("extra_mdblist") private val extraMdbListSettingsDataStore: MDBListSettingsDataStore,
    private val extraTvdbSettingsDataStore: com.nuvio.tv.data.local.ExtraTvdbSettingsDataStore,
    private val itemSourcePreferences: com.nuvio.tv.data.local.ItemSourcePreferences
) : CalendarRepository {

    companion object {
        private const val TAG = "CalendarRepo"
        // Anime-first race + Home/Extra backup + external TMDB/MDBList/TVDB.
        private const val ADDON_ENRICHMENT_TIMEOUT_MS = 20_000L
        private const val ADDON_ENRICHMENT_CONCURRENCY = 4
        private const val EXTERNAL_ENRICHMENT_TIMEOUT_MS = 10_000L
        // Trakt calendars documented maximum is 33 days.
        private const val TRAKT_MAX_DAYS = 33
        // Massimo tempo d'attesa di un fetch avviato da un altro flusso
        // quando non ci sono ancora dati locali da mostrare.
        private const val IN_FLIGHT_WAIT_MS = 60_000L

        // How long a successful shared calendar fetch may be reused by another
        // caller that starts right after it finished (warmUp vs Home's observer).
        private const val CALENDAR_FETCH_REUSE_MS = 15_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cachedItems = MutableStateFlow<List<CalendarItem>>(emptyList())
    private val cachedMonthItems = MutableStateFlow<List<CalendarItem>>(emptyList())
    private val _warmComplete = MutableStateFlow(false)
    override val warmComplete: StateFlow<Boolean> = _warmComplete

    // Snapshot su disco della riga "Ultime Uscite" (vedi getMonthReleaseItems):
    // cache permanente della lista già shaping+enriched, dipinta in pochi
    // millisecondi all'avvio e verificata con delta prima della Home.
    private val monthSnapshotStore = LatestReleaseMonthStore(
        File(context.filesDir, "latest_release_month.json")
    )
    // Snapshot su disco della lista principale (33 giorni): cache permanente
    // della lista già filtrata, ordinata e arricchita.
    private val calendarSnapshotStore = CalendarSnapshotStore(
        File(context.filesDir, "calendar_snapshot.json")
    )
    // true = il contenuto in memoria include già l'artwork completo
    // (addon/TMDB/MDBList/TVDB). false = checkpoint pre-enrichment da
    // completare (viene servito subito ma la verifica riprende).
    @Volatile
    private var calendarEnriched = false
    @Volatile
    private var monthEnriched = false
    // Verifica di avvio già completata in questa sessione: riaperture di
    // Home/Calendario non tornano in rete finché il processo resta vivo.
    // All'avvio del processo successivo si verifica di nuovo (delta).
    @Volatile
    private var calendarVerifiedThisSession = false
    @Volatile
    private var monthVerifiedThisSession = false
    // true mentre un flusso sta già verificando/arricchendo: gli altri si
    // limitano a servire i dati disponibili invece di ripetere il round-trip
    // Trakt (al boot Home, "Ultime Uscite" e Calendario partono insieme).
    private val calendarFetchInFlight = AtomicBoolean(false)
    private val monthFetchInFlight = AtomicBoolean(false)
    // Tick incrementato quando la verifica in corso finisce: chi aspettava
    // (es. riapertura scheda dopo la finestra di avvio) si risveglia e
    // rilegge la cache aggiornata.
    private val calendarVerifyTick = MutableStateFlow(0L)
    private val monthVerifyTick = MutableStateFlow(0L)
    // Attempted-once set (like LibraryRepositoryImpl.enrichedAddonIds) so we
    // don't re-query addons for items that already succeeded or failed.
    private val enrichedAddonIds = ConcurrentHashMap.newKeySet<String>()
    private var warmUpJob: Job? = null

    // Startup fires warmUp() and Home's observeLatestReleases() together, and both
    // used to run the identical 33-day Trakt calendar request back to back (up to
    // four per cold start). Single-flight the request and reuse a fresh success.
    private val calendarFetchMutex = Mutex()
    private var calendarFetch: Deferred<CalendarFetchResult>? = null
    private var calendarFetchCompletedAtMs = 0L

    @Volatile
    private var lastCalendarResult: CalendarFetchResult? = null

    private data class CalendarFetchResult(
        val success: Boolean,
        val items: List<TraktCalendarMediaItemDto>
    )

    override fun warmUp() {
        if (warmUpJob != null) return
        _warmComplete.value = false
        warmUpJob = scope.launch {
            try {
                // Verifica all'avvio di entrambe le liste in parallelo: quando
                // entrambe hanno finito (delta applicato + enrichment dei soli
                // nuovi/cambiati, oppure zero lavoro se identiche) il gate di
                // avvio può mostrare la Home già completa.
                coroutineScope {
                    launch { getCalendarItems().collect { } }
                    launch { getMonthReleaseItems().collect { } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "warmUp failed: ${e.message}")
            } finally {
                _warmComplete.value = true
            }
        }
    }

    override fun cachedCalendarItems(): List<CalendarItem> = cachedItems.value

    override fun cachedMonthReleaseItems(): List<CalendarItem> {
        val today = LocalDate.now()
        return buildLatestReleaseItems(
            monthItems = cachedMonthItems.value,
            calendarItems = cachedItems.value,
            monthStart = today.withDayOfMonth(1),
            today = today
        )
    }

    /**
     * Single-flight wrapper around the identical "last N days" calendar request:
     * concurrent callers join the in-flight call and a fresh success is reused for
     * [CALENDAR_FETCH_REUSE_MS], so a cold start issues one request, not four.
     */
    private suspend fun fetchCalendarShared(startDate: String, days: Int): CalendarFetchResult {
        if (!fluidModeState.isEnabled()) {
            // Classic: every caller issues its own request, like the build before
            // the speed-ups (Fluid Mode is what deduplicates them).
            return performCalendarFetch(startDate, days)
        }

        // Fast path: join the in-flight request, or reuse a very recent success
        // (startup fires warmUp() and Home's observer back to back).
        val inFlight = calendarFetch
        if (inFlight != null && inFlight.isActive) return inFlight.await()
        lastCalendarResult?.let { result ->
            if (result.success && System.currentTimeMillis() - calendarFetchCompletedAtMs < CALENDAR_FETCH_REUSE_MS) {
                return result
            }
        }

        val deferred = calendarFetchMutex.withLock {
            val current = calendarFetch
            if (current != null && current.isActive) {
                current
            } else {
                lastCalendarResult?.let { result ->
                    if (result.success &&
                        System.currentTimeMillis() - calendarFetchCompletedAtMs < CALENDAR_FETCH_REUSE_MS
                    ) {
                        return result
                    }
                }
                scope.async {
                    performCalendarFetch(startDate, days).also { result ->
                        if (result.success) {
                            lastCalendarResult = result
                            calendarFetchCompletedAtMs = System.currentTimeMillis()
                        }
                    }
                }.also { calendarFetch = it }
            }
        }
        return deferred.await()
    }

    private suspend fun performCalendarFetch(startDate: String, days: Int): CalendarFetchResult =
        try {
            val response = traktApi.getCalendarMedia(
                target = "all",
                startDate = startDate,
                days = days,
                extended = "full"
            )
            if (response.isSuccessful) {
                CalendarFetchResult(success = true, items = response.body().orEmpty())
            } else {
                Log.w(TAG, "Trakt calendar media failed: ${response.code()} ${response.message()}")
                CalendarFetchResult(success = false, items = emptyList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch Trakt calendar media", e)
            CalendarFetchResult(success = false, items = emptyList())
        }

    override fun getCalendarItems(): Flow<List<CalendarItem>> = flow {
        val today = LocalDate.now()
        val todayStr = today.format(DateTimeFormatter.ISO_LOCAL_DATE)
        var lastEmitted: List<CalendarItem>? = null

        // 1. Cache permanente: memoria, poi disco. Si dipinge sempre subito,
        //    senza scadenze né round-trip di rete.
        val memory = cachedItems.value
        if (memory.isNotEmpty()) {
            emit(memory)
            lastEmitted = memory
        } else {
            val language = currentSnapshotLanguage()
            val snapshot = runCatching { calendarSnapshotStore.load(language) }.getOrNull()
            if (snapshot != null) {
                val windowed = snapshot.items.filter { item ->
                    val date = item.releaseDate ?: return@filter false
                    // Stesso filtro della rete: gli item scaduti di uno
                    // snapshot vecchio non devono restare in vista.
                    !date.isBefore(today.minusDays(1))
                }
                if (windowed.isNotEmpty()) {
                    cachedItems.value = windowed
                    calendarEnriched = snapshot.enriched
                    emit(windowed)
                    lastEmitted = windowed
                    Log.d(
                        TAG,
                        "Calendar snapshot loaded from disk windowStart=${snapshot.windowStart} " +
                            "items=${windowed.size} enriched=${snapshot.enriched} " +
                            "ageMs=${System.currentTimeMillis() - snapshot.savedAtMs}"
                    )
                }
            }
        }

        // 2. Verifica già completata in questa sessione: nessun'altra rete.
        //    Riaprire Home/Calendario serve solo la cache permanente.
        if (calendarVerifiedThisSession) return@flow

        // 3. Un altro flusso sta verificando in questo momento: con dati
        //    locali si serve subito la cache; senza dati si attende l'esito.
        if (!calendarFetchInFlight.compareAndSet(false, true)) {
            val tick = calendarVerifyTick.value
            val finished = withTimeoutOrNull(IN_FLIGHT_WAIT_MS) {
                calendarVerifyTick.first { it != tick }
            } != null
            if (lastEmitted == null || finished) {
                val current = cachedItems.value
                if (current.isNotEmpty() && current != lastEmitted) emit(current)
            }
            return@flow
        }

        // 4. Questa raccolta esegue la verifica di avvio: fetch fresco, poi
        //    confronto con la cache.
        //    - lista identica  → ZERO lavoro (nessuna riscrittura, nessun save)
        //    - lista diversa   → delta con riuso artwork per gli item invariati
        //      ed enrichment solo per i nuovi/cambiati, commit atomico.
        try {
            if (calendarVerifiedThisSession) {
                val current = cachedItems.value
                if (current.isNotEmpty() && current != lastEmitted) emit(current)
                return@flow
            }

            val allItems = mutableListOf<CalendarItem>()
            var fetchFailed = false
            try {
                // extended=full returns images on /calendars/*/media (fullimages
                // returns none). Trakt image URLs are scheme-less media.trakt.tv
                // paths — traktBest* helpers normalize them to https.
                val fetch = fetchCalendarShared(startDate = todayStr, days = TRAKT_MAX_DAYS)
                if (fetch.success) {
                    Log.d(TAG, "Trakt calendar media: ${fetch.items.size} items")
                    for (item in fetch.items) {
                        item.toCalendarItem()?.let { allItems.add(it) }
                    }
                } else {
                    fetchFailed = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fetchFailed = true
                Log.e(TAG, "Failed to fetch Trakt calendar media", e)
            }

            if (fetchFailed) {
                // Keep whatever cache the UI is already showing instead of
                // overwriting it with an empty list. La verifica non viene
                // marcata: un accesso successivo può riprovare.
                Log.w(TAG, "Trakt calendar media failed — keeping cache items=${cachedItems.value.size}")
                if (cachedItems.value.isNotEmpty()) return@flow
                throw IllegalStateException("Trakt calendar request failed")
            }

            val filteredItems = distinctCalendarItems(
                allItems.filter { item ->
                    val date = item.releaseDate ?: return@filter false
                    // Trakt dates are UTC; keep yesterday-UTC items so Italian
                    // evenings around midnight are not dropped.
                    !date.isBefore(today.minusDays(1))
                }
            ).sortedWith(compareBy({ it.releaseDate }, { it.meta.name.lowercase() }, { it.episodeLabel ?: "" }, { it.meta.id }))

            Log.d(TAG, "Calendar: ${filteredItems.size} items after filtering (${allItems.size} raw)")

            val previous = cachedItems.value
            val previousEnriched = calendarEnriched
            val unchanged = previous.isNotEmpty() && previousEnriched &&
                previous.map { calendarBaseKey(it) } == filteredItems.map { calendarBaseKey(it) }
            if (unchanged) {
                Log.d(TAG, "Calendar delta unchanged items=${filteredItems.size} — zero work")
                calendarVerifiedThisSession = true
                return@flow
            }

            // Delta: riuso dell'artwork già arricchito per gli item con la
            // stessa firma (id + data + episodio); enrichment addon/esterno
            // solo per i nuovi o cambiati. Commit atomico in un colpo solo.
            val previousByKey = if (previousEnriched) previous.associateBy { calendarBaseKey(it) } else emptyMap()
            val reusedKeys = HashSet<String>()
            val merged = filteredItems.map { raw ->
                val key = calendarBaseKey(raw)
                val prev = previousByKey[key]
                if (prev != null) {
                    reusedKeys.add(key)
                    mergeCalendarDeltaArtwork(raw, prev)
                } else raw
            }
            Log.d(TAG, "Calendar delta applied items=${merged.size} reused=${reusedKeys.size} toEnrich=${merged.size - reusedKeys.size}")
            cachedItems.value = merged
            calendarEnriched = false
            emit(merged)
            lastEmitted = merged

            // Checkpoint solo quando non esiste ancora uno snapshot completo
            // (primo avvio/cache vuota o checkpoint precedente): altrimenti si
            // preserva lo snapshot vecchio finché l'enrichment non finisce.
            val checkpointLanguage = currentSnapshotLanguage()
            if (!previousEnriched) {
                runCatching {
                    calendarSnapshotStore.save(checkpointLanguage, todayStr, merged, enriched = false)
                }.onFailure {
                    Log.w(TAG, "Calendar checkpoint save failed: ${it.message}")
                }
                Log.d(TAG, "Calendar checkpoint saved language=$checkpointLanguage windowStart=$todayStr items=${merged.size}")
            }

            // Addon metadata only — same source as Library / Home / Anime / Extra.
            // Uses MetaRepository's shared addonMetaCache so data already saved
            // while browsing other tabs is returned instantly. Then external
            // TMDB/MDBList/TVDB like the Anime tab (Trakt still owns dates).
            val addonEnrichedItems = enrichItemsWithAddonData(merged, skipKeys = reusedKeys)
            cachedItems.value = addonEnrichedItems
            calendarEnriched = true
            calendarVerifiedThisSession = true
            emit(addonEnrichedItems)

            // Snapshot su disco della lista arricchita: base permanente e
            // termine di confronto del prossimo avvio. language cattura la
            // lingua TMDB usata dall'enrichment: un cambio di lingua lo
            // invalida invece di mostrare metadati vecchi.
            val snapshotLanguage = currentSnapshotLanguage()
            runCatching {
                calendarSnapshotStore.save(snapshotLanguage, todayStr, addonEnrichedItems, enriched = true)
            }.onFailure {
                Log.w(TAG, "Calendar snapshot save failed: ${it.message}")
            }
            Log.d(TAG, "Calendar snapshot saved language=$snapshotLanguage windowStart=$todayStr items=${addonEnrichedItems.size}")
        } finally {
            calendarFetchInFlight.set(false)
            calendarVerifyTick.update { it + 1 }
        }
    }.flowOn(Dispatchers.IO)

    /** Lingua TMDB corrente, per chiave dello snapshot del calendario. */
    private suspend fun currentSnapshotLanguage(): String = runCatching {
        tmdbSettingsDataStore.settings.first().language
    }.getOrDefault("")

    override fun getMonthReleaseItems(): Flow<List<CalendarItem>> = flow {
        val today = LocalDate.now()
        val monthStart = today.withDayOfMonth(1)
        val monthKey = monthStart.toString()
        var lastEmitted: List<CalendarItem>? = null

        // 1. Cache permanente: memoria, poi disco. La riga viene dipinta
        //    subito (calendario mese + prossimi giorni già noti).
        if (cachedMonthItems.value.isEmpty()) {
            monthSnapshotStore.load(monthKey)?.let { snapshot ->
                if (snapshot.items.isNotEmpty()) {
                    cachedMonthItems.value = snapshot.items
                    monthEnriched = snapshot.enriched
                    Log.d(
                        TAG,
                        "Month snapshot loaded from disk monthKey=$monthKey items=${snapshot.items.size} " +
                            "enriched=${snapshot.enriched} ageMs=${System.currentTimeMillis() - snapshot.savedAtMs}"
                    )
                }
            }
        }
        if (cachedMonthItems.value.isNotEmpty()) {
            val row = buildLatestReleaseItems(
                monthItems = cachedMonthItems.value,
                calendarItems = cachedItems.value,
                monthStart = monthStart,
                today = today
            )
            if (row.isNotEmpty()) {
                lastEmitted = row
                emit(row)
            }
        }

        // 2. Verifica di avvio della riga (una sola volta per sessione):
        //    fetch del mese, confronto con la cache, zero lavoro se identica.
        if (!monthVerifiedThisSession) {
            val owned = monthFetchInFlight.compareAndSet(false, true)
            if (!owned) {
                // Un altro flusso sta verificando: si attende il suo esito per
                // emettere la riga aggiornata (la cache è già stata emessa).
                if (monthFetchInFlight.get()) {
                    val tick = monthVerifyTick.value
                    val finished = withTimeoutOrNull(IN_FLIGHT_WAIT_MS) {
                        monthVerifyTick.first { it != tick }
                    } != null
                    if (!finished) return@flow
                }
            } else {
                try {
                    if (!monthVerifiedThisSession) {
                        val rawMonth = try {
                            fetchMonthItems(monthStart)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Month releases fetch failed: ${e.message}")
                            emptyList()
                        }
                        if (rawMonth.isEmpty()) {
                            Log.w(TAG, "Month calendar empty/failed monthKey=$monthKey — keeping cache items=${cachedMonthItems.value.size}")
                            return@flow
                        }

                        // Shaping 25 passati + 30 futuri calcolato sui nuovi
                        // dati: è esattamente ciò che la riga mostra, quindi il
                        // confronto con lo snapshot salvato (stesso shaping) è
                        // immediato e costa pochi confronti di stringhe.
                        val shapedNew = buildLatestReleaseItems(rawMonth, emptyList(), monthStart, today)
                        val previous = cachedMonthItems.value
                        val previousEnriched = monthEnriched
                        val unchanged = previous.isNotEmpty() && previousEnriched &&
                            previous.map { calendarBaseKey(it) } == shapedNew.map { calendarBaseKey(it) }
                        if (unchanged) {
                            Log.d(TAG, "Month delta unchanged monthKey=$monthKey items=${shapedNew.size} — zero work")
                            monthVerifiedThisSession = true
                        } else {
                            // Delta: riuso artwork per gli item già presenti
                            // con la stessa firma, enrichment solo per i nuovi
                            // o cambiati (la riga mostra max 55 item, non tutto
                            // il mese da 1300+).
                            val previousByKey = if (previousEnriched) previous.associateBy { calendarBaseKey(it) } else emptyMap()
                            val reusedKeys = HashSet<String>()
                            val merged = shapedNew.map { raw ->
                                val key = calendarBaseKey(raw)
                                val prev = previousByKey[key]
                                if (prev != null) {
                                    reusedKeys.add(key)
                                    mergeCalendarDeltaArtwork(raw, prev)
                                } else raw
                            }
                            cachedMonthItems.value = merged
                            monthEnriched = false
                            Log.d(
                                TAG,
                                "Month delta applied monthKey=$monthKey items=${merged.size} " +
                                    "reused=${reusedKeys.size} toEnrich=${merged.size - reusedKeys.size}"
                            )

                            // Checkpoint pre-enrichment solo se non c'era già
                            // uno snapshot completo (primo avvio/cache vuota).
                            if (!previousEnriched) {
                                runCatching {
                                    monthSnapshotStore.save(monthKey, merged, enriched = false)
                                }.onFailure {
                                    Log.w(TAG, "Month checkpoint save failed: ${it.message}")
                                }
                                Log.d(TAG, "Month checkpoint saved monthKey=$monthKey items=${merged.size}")
                            }

                            val enriched = enrichItemsWithAddonData(merged, skipKeys = reusedKeys)
                            cachedMonthItems.value = enriched
                            monthEnriched = true
                            monthVerifiedThisSession = true
                            runCatching {
                                monthSnapshotStore.save(monthKey, enriched, enriched = true)
                            }.onFailure {
                                Log.w(TAG, "Month snapshot save failed: ${it.message}")
                            }
                            Log.d(TAG, "Month snapshot saved monthKey=$monthKey enriched=true items=${enriched.size}")
                        }
                    }
                } finally {
                    monthFetchInFlight.set(false)
                    monthVerifyTick.update { it + 1 }
                }
            }
        }

        // 3. La riga unisce anche i prossimi giorni dal calendario principale.
        //    Se il calendario non è ancora stato verificato in questa sessione
        //    (può succedere se il gate è scaduto prima), si partecipa alla sua
        //    verifica per emettere la riga definitiva appena disponibile.
        val rowAfterVerify = buildLatestReleaseItems(
            monthItems = cachedMonthItems.value,
            calendarItems = cachedItems.value,
            monthStart = monthStart,
            today = today
        )
        if (rowAfterVerify.isNotEmpty() && rowAfterVerify != lastEmitted) {
            lastEmitted = rowAfterVerify
            emit(rowAfterVerify)
        }
        if (!calendarVerifiedThisSession) {
            getCalendarItems().collect { calendarItems ->
                val row = buildLatestReleaseItems(
                    monthItems = cachedMonthItems.value,
                    calendarItems = calendarItems,
                    monthStart = monthStart,
                    today = today
                )
                if (row.isNotEmpty() && row != lastEmitted) {
                    lastEmitted = row
                    emit(row)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun fetchMonthItems(monthStart: LocalDate): List<CalendarItem> {
        val response = traktApi.getCalendarMedia(
            target = "all",
            startDate = monthStart.format(DateTimeFormatter.ISO_LOCAL_DATE),
            days = TRAKT_MAX_DAYS,
            extended = "full"
        )
        if (!response.isSuccessful) {
            Log.w(TAG, "Trakt month calendar failed: ${response.code()} ${response.message()}")
            return emptyList()
        }
        val items = response.body().orEmpty().mapNotNull { it.toCalendarItem(monthStart) }
        val filtered = distinctCalendarItems(items)
            .sortedWith(compareBy({ it.releaseDate }, { it.meta.name.lowercase() }, { it.episodeLabel ?: "" }, { it.meta.id }))
        Log.d(TAG, "Month calendar: ${filtered.size} items from $monthStart")
        return filtered
    }

    private suspend fun enrichItemsWithAddonData(
        items: List<CalendarItem>,
        skipKeys: Set<String> = emptySet()
    ): List<CalendarItem> {
        // Attempt every item once (not gated on "missing fields") so addon
        // metadata is the primary source, matching Library/Collections behavior.
        // enrichedAddonIds previene lavoro ripetuto tra le emissioni; skipKeys
        // esclude gli item il cui artwork è già stato riusato dal delta.
        val pending = items.filter { calendarBaseKey(it) !in skipKeys && it.meta.id !in enrichedAddonIds }
        if (pending.isEmpty()) {
            Log.d(TAG, "All items already enriched or reused, skipping")
            return items
        }
        Log.d(TAG, "Addon enrichment: ${pending.size}/${items.size} items (primary source)")
        val semaphore = Semaphore(ADDON_ENRICHMENT_CONCURRENCY)
        return coroutineScope {
            items.map { item ->
                async {
                    if (calendarBaseKey(item) in skipKeys || item.meta.id in enrichedAddonIds) return@async item
                    semaphore.withPermit {
                        try {
                            val enriched = resolveAddonMetaForItem(item)
                            // Mark only when enrichment added artwork, a source
                            // URL, or a rating — a no-op stays eligible so
                            // letter-cards can still pick up images later.
                            if (enriched !== item) {
                                val gained = enriched.meta.poster != item.meta.poster ||
                                    enriched.meta.background != item.meta.background ||
                                    enriched.meta.logo != item.meta.logo ||
                                    enriched.meta.imdbRating != item.meta.imdbRating ||
                                    !enriched.meta.sourceAddonBaseUrl.isNullOrBlank()
                                if (gained || enriched.notInCatalog) {
                                    enrichedAddonIds.add(item.meta.id)
                                }
                            }
                            enriched
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Addon enrichment failed for ${item.meta.name}: ${e.message}")
                            item
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun resolveAddonMetaForItem(item: CalendarItem): CalendarItem {
        val candidates = buildAddonIdCandidates(item.meta.id, item.meta.rawType)
        if (candidates.isEmpty()) return applyExternalEnrichment(item, MetaRepository.META_NAMESPACE_HOME)
        val rawNumericId = extractRawNumericId(item.meta.id)

        // Library-style per-item memory: if this title was already opened from
        // Home/Anime, enrich it with the very same addon first (4 seasons, not
        // the generic 1 from an unrelated pool hit). Keys are namespaced per
        // pool (A1): each namespace query prefers its own remembered source so
        // a Home entry can no longer steer the Anime query (wrong attribution).
        val memoryBaseKeys = (
            candidates.flatMap { (candidateType, candidateId) ->
                com.nuvio.tv.data.local.ItemSourcePreferences.keysFor(candidateType, candidateId)
            } + com.nuvio.tv.data.local.ItemSourcePreferences.keysFor(
                item.meta.rawType, item.meta.id
            )
            ).distinct()
        val rememberedFor: suspend (String) -> String? = { namespace ->
            runCatching {
                itemSourcePreferences.get(
                    com.nuvio.tv.data.local.ItemSourcePreferences.readKeys(
                        listOf(namespace), memoryBaseKeys
                    )
                )
            }.getOrNull()
        }

        // Anime first (same as the Anime tab), then Home/Extra. A hit with
        // artwork or a source URL wins immediately so Detail opens with the
        // Anime layout for anime-sourced titles (4 seasons, not the generic 1).
        val animeWinner = queryNamespace(
            namespace = MetaRepository.META_NAMESPACE_ANIME,
            candidates = candidates,
            item = item,
            rawNumericId = rawNumericId,
            preferredSource = rememberedFor(MetaRepository.META_NAMESPACE_ANIME),
            requireStrongFields = true
        )
        if (animeWinner != null) {
            return applyExternalEnrichment(
                mergeAddonMeta(item, animeWinner, MetaRepository.META_NAMESPACE_ANIME),
                MetaRepository.META_NAMESPACE_ANIME
            )
        }

        val fallbackNamespaces = listOf(
            MetaRepository.META_NAMESPACE_HOME,
            MetaRepository.META_NAMESPACE_EXTRA
        )
        var bestNamespace: String? = null
        var bestMeta: Meta? = null
        var bestScore = -1

        for (namespace in fallbackNamespaces) {
            val result = queryNamespace(
                namespace = namespace,
                candidates = candidates,
                item = item,
                rawNumericId = rawNumericId,
                preferredSource = rememberedFor(namespace),
                requireStrongFields = false
            ) ?: continue
            val score = metaRichnessScore(result)
            if (score > bestScore) {
                bestScore = score
                bestNamespace = namespace
                bestMeta = result
            }
        }

        val winner = bestMeta
        val afterAddon = if (winner != null) {
            mergeAddonMeta(item, winner, bestNamespace ?: MetaRepository.META_NAMESPACE_HOME)
        } else {
            // No tab knows this title: keep Trakt data and flag the card.
            item.copy(notInCatalog = true)
        }
        return applyExternalEnrichment(afterAddon, bestNamespace ?: MetaRepository.META_NAMESPACE_HOME)
    }

    private suspend fun queryNamespace(
        namespace: String,
        candidates: List<Pair<String, String>>,
        item: CalendarItem,
        rawNumericId: String?,
        preferredSource: String?,
        requireStrongFields: Boolean
    ): Meta? {
        for ((candidateType, candidateId) in candidates) {
            val result = withTimeoutOrNull(ADDON_ENRICHMENT_TIMEOUT_MS) {
                metaRepository.getMetaFromAllAddons(
                    type = candidateType,
                    id = candidateId,
                    sourceAddonBaseUrl = preferredSource ?: item.meta.sourceAddonBaseUrl,
                    rawId = rawNumericId,
                    namespace = namespace,
                    preferAnimeAddons = namespace == MetaRepository.META_NAMESPACE_ANIME
                ).first { it !is NetworkResult.Loading }
            } ?: continue

            if (result is NetworkResult.Success) {
                val meta = result.data
                if (!requireStrongFields || hasStrongAddonFields(meta)) {
                    return meta
                }
            }
        }
        return null
    }

    private fun hasStrongAddonFields(meta: Meta): Boolean {
        return !meta.poster.isNullOrBlank() ||
            !meta.background.isNullOrBlank() ||
            !meta.logo.isNullOrBlank() ||
            !meta.sourceAddonBaseUrl.isNullOrBlank()
    }

    /**
     * External posters/ratings like the Anime tab (TMDB + MDBList + TVDB).
     * Never touches [CalendarItem.releaseDate] (Trakt owns dates) and never
     * overwrites a non-blank description (Trakt series overview or episode
     * label "S1E5").
     * Uses the settings of the pool that won (anime/extra/home) so each tab's
     * TMDB/MDBList/TVDB toggles stay independent.
     */
    private suspend fun applyExternalEnrichment(
        item: CalendarItem,
        namespace: String
    ): CalendarItem = withContext(Dispatchers.IO) {
        val tmdbSettings = when (namespace) {
            MetaRepository.META_NAMESPACE_ANIME -> animeTmdbSettingsDataStore.settings.first()
            MetaRepository.META_NAMESPACE_EXTRA -> extraTmdbSettingsDataStore.settings.first()
            else -> tmdbSettingsDataStore.settings.first()
        }
        val mdbSettings = when (namespace) {
            MetaRepository.META_NAMESPACE_ANIME -> animeMdbListSettingsDataStore.settings.first()
            MetaRepository.META_NAMESPACE_EXTRA -> extraMdbListSettingsDataStore.settings.first()
            else -> mdbListSettingsDataStore.settings.first()
        }
        val tvdbSettings = when (namespace) {
            MetaRepository.META_NAMESPACE_ANIME -> animeTvdbSettingsDataStore.settings.first()
            MetaRepository.META_NAMESPACE_EXTRA -> extraTvdbSettingsDataStore.settings.first()
            else -> tvdbSettingsDataStore.settings.first()
        }
        val tvdbEnabled = tvdbSettings.enabled && tvdbSettings.hasApiKey
        if (!tmdbSettings.enabled &&
            !(mdbSettings.enabled && mdbSettings.apiKey.isNotBlank()) &&
            !tvdbEnabled
        ) {
            return@withContext item
        }

        val (enrichment, mdbRating) = fetchExternalEnrichment(
            itemId = item.meta.id,
            itemType = item.meta.apiType,
            contentType = item.meta.type,
            tmdbSettings = tmdbSettings,
            mdbSettings = mdbSettings
        )
        var meta = applyTmdbToCalendarPreview(
            meta = item.meta,
            enrichment = enrichment,
            settings = tmdbSettings
        ).let { m ->
            if (mdbRating != null) m.copy(imdbRating = mdbRating.toFloat()) else m
        }
        // TVDB fills blanks after TMDB (TMDB wins). Movies return null.
        if (tvdbEnabled && item.meta.apiType in listOf("series", "tv")) {
            val tvdbPreview = runCatching {
                withTimeoutOrNull(EXTERNAL_ENRICHMENT_TIMEOUT_MS) {
                    tvdbMetadataService.enrichPreview(
                        itemId = item.meta.id,
                        name = item.meta.name,
                        apiType = item.meta.apiType,
                        settings = tvdbSettings
                    )
                }
            }.getOrNull()
            // applyPreviewToItem only fills blank description/background.
            meta = tvdbMetadataService.applyPreviewToItem(meta, tvdbPreview)
        }
        if (meta != item.meta) {
            Log.d(
                TAG,
                "External enriched ($namespace): ${item.meta.name} " +
                    "poster=${meta.poster != item.meta.poster} " +
                    "bg=${meta.background != item.meta.background} " +
                    "logo=${meta.logo != item.meta.logo} " +
                    "rating=${meta.imdbRating != item.meta.imdbRating}"
            )
        }
        item.copy(meta = meta)
    }

    private suspend fun fetchExternalEnrichment(
        itemId: String,
        itemType: String,
        contentType: ContentType,
        tmdbSettings: TmdbSettings,
        mdbSettings: MDBListSettings
    ): Pair<TmdbEnrichment?, Double?> {
        val tmdbEnabled = tmdbSettings.enabled
        val mdbEnabled = mdbSettings.enabled && mdbSettings.apiKey.isNotBlank()
        if (!tmdbEnabled && !mdbEnabled) return null to null

        val tmdbEnrichment = if (tmdbEnabled) {
            val tmdbId = runCatching {
                withTimeoutOrNull(EXTERNAL_ENRICHMENT_TIMEOUT_MS) {
                    tmdbService.ensureTmdbId(itemId, itemType)
                }
            }.getOrNull()
            if (tmdbId != null) {
                runCatching {
                    withTimeoutOrNull(EXTERNAL_ENRICHMENT_TIMEOUT_MS) {
                        tmdbMetadataService.fetchEnrichment(
                            tmdbId = tmdbId,
                            contentType = contentType,
                            language = tmdbSettings.language
                        )
                    }
                }.getOrNull()
            } else {
                null
            }
        } else {
            null
        }

        val mdbRating = if (mdbEnabled) {
            runCatching {
                withTimeoutOrNull(EXTERNAL_ENRICHMENT_TIMEOUT_MS) {
                    mdbListRepository.getImdbRatingForItemWithSettings(itemId, itemType, mdbSettings)
                }
            }.getOrNull()
        } else {
            null
        }

        return tmdbEnrichment to mdbRating
    }

    private fun applyTmdbToCalendarPreview(
        meta: MetaPreview,
        enrichment: TmdbEnrichment?,
        settings: TmdbSettings
    ): MetaPreview {
        var enriched = meta
        if (enrichment == null) return enriched
        if (settings.useArtwork) {
            enriched = enriched.copy(
                background = enrichment.backdrop ?: enriched.background,
                logo = enrichment.logo ?: enriched.logo,
                poster = enrichment.poster ?: enriched.poster
            )
        }
        if (settings.useBasicInfo) {
            // Never replace Trakt's episode label / overview when present.
            enriched = enriched.copy(
                description = enriched.description ?: enrichment.description,
                genres = if (enrichment.genres.isNotEmpty()) enrichment.genres else enriched.genres
            )
        }
        if (settings.useDetails) {
            enriched = enriched.copy(
                runtime = enrichment.runtimeMinutes?.toString() ?: enriched.runtime,
                status = enrichment.status ?: enriched.status,
                ageRating = enrichment.ageRating ?: enriched.ageRating,
                country = enrichment.countries?.joinToString(", ") ?: enriched.country,
                language = enrichment.language ?: enriched.language
            )
        }
        if (settings.useReleaseDates) {
            // Year only — CalendarItem.releaseDate stays Trakt-owned.
            enriched = enriched.copy(
                releaseInfo = enrichment.releaseInfo ?: enriched.releaseInfo
            )
        }
        return enriched
    }

    private fun metaRichnessScore(meta: Meta): Int {
        var score = 0
        if (!meta.poster.isNullOrBlank()) score++
        if (!meta.background.isNullOrBlank()) score++
        if (!meta.logo.isNullOrBlank()) score++
        if (!meta.sourceAddonBaseUrl.isNullOrBlank()) score++
        if (meta.genres.isNotEmpty()) score++
        if (meta.imdbRating != null) score++
        if (!meta.releaseInfo.isNullOrBlank()) score++
        return score
    }

    private fun mergeAddonMeta(
        item: CalendarItem,
        addonMeta: Meta,
        namespace: String
    ): CalendarItem {
        // Addon is the primary source: prefer its values when present.
        // Description keeps Trakt's series overview (or the "S1E5" episode
        // label fallback) when set — it is calendar context addons don't
        // provide. releaseDate is never copied here (Trakt owns the dates).
        val updatedMeta = item.meta.copy(
            name = addonMeta.name.ifBlank { item.meta.name },
            poster = addonMeta.poster ?: item.meta.poster,
            background = addonMeta.background ?: item.meta.background,
            logo = addonMeta.logo ?: item.meta.logo,
            landscapePoster = addonMeta.landscapePoster ?: item.meta.landscapePoster,
            description = item.meta.description ?: addonMeta.description,
            imdbRating = addonMeta.imdbRating ?: item.meta.imdbRating,
            genres = if (addonMeta.genres.isNotEmpty()) addonMeta.genres else item.meta.genres,
            releaseInfo = addonMeta.releaseInfo ?: item.meta.releaseInfo,
            runtime = addonMeta.runtime ?: item.meta.runtime,
            status = addonMeta.status ?: item.meta.status,
            ageRating = addonMeta.ageRating ?: item.meta.ageRating,
            language = addonMeta.language ?: item.meta.language,
            country = addonMeta.country ?: item.meta.country,
            sourceAddonBaseUrl = addonMeta.sourceAddonBaseUrl ?: item.meta.sourceAddonBaseUrl
        )
        if (updatedMeta != item.meta) {
            Log.d(
                TAG,
                "Addon enriched ($namespace): ${item.meta.name} " +
                    "name=${updatedMeta.name != item.meta.name} " +
                    "poster=${updatedMeta.poster != item.meta.poster} " +
                    "bg=${updatedMeta.background != item.meta.background} " +
                    "logo=${updatedMeta.logo != item.meta.logo}"
            )
        }
        return item.copy(meta = updatedMeta)
    }

    private fun extractRawNumericId(metaId: String): String? {
        val raw = metaId.trim()
        val numericId = when {
            raw.startsWith("tmdb_tv_", ignoreCase = true) ->
                raw.removePrefix("tmdb_tv_").removePrefix("tmdb_Tv_")
            raw.startsWith("tmdb_movie_", ignoreCase = true) ->
                raw.removePrefix("tmdb_movie_").removePrefix("tmdb_Movie_")
            raw.startsWith("tmdb:", ignoreCase = true) ->
                raw.substringAfter(':', missingDelimiterValue = "").substringBefore(':')
            else -> null
        }
        return numericId?.takeIf { it.all { c -> c.isDigit() } }
    }

    /**
     * Prefer IMDB (best addon compatibility), then TMDB, then Trakt.
     * Bare numeric fallbacks are avoided so addons can resolve the title.
     */
    private fun buildContentId(
        imdb: String?,
        tmdb: Int?,
        trakt: Int?,
        kind: String
    ): String {
        val imdbId = imdb?.trim()?.takeIf { it.isNotBlank() }
        if (imdbId != null) return imdbId
        if (tmdb != null) return "tmdb_${kind}_$tmdb"
        return "trakt_${kind}_${trakt ?: 0}"
    }

    private fun TraktCalendarMediaItemDto.toCalendarItem(
        minDate: LocalDate = LocalDate.now(ZoneOffset.UTC).minusDays(1)
    ): CalendarItem? {
        val movie = movie
        if (movie != null) {
            val id = buildContentId(
                imdb = movie.ids?.imdb,
                tmdb = movie.ids?.tmdb,
                trakt = movie.ids?.trakt,
                kind = "movie"
            )
            val releaseDate = parseDate(released)
            // Keep undated items only when we have a title; drop dates before
            // the caller's floor (yesterday-UTC for the regular calendar,
            // month start for the month-releases fetch).
            if (releaseDate != null && releaseDate.isBefore(minDate)) {
                return null
            }

            val images = movie.images
            return CalendarItem(
                meta = MetaPreview(
                    id = id,
                    type = ContentType.MOVIE,
                    rawType = "movie",
                    name = movie.title ?: "",
                    poster = images.traktBestPosterUrl(),
                    posterShape = PosterShape.POSTER,
                    background = images.traktBestBackdropUrl(),
                    logo = images.traktBestLogoUrl(),
                    description = movie.overview,
                    releaseInfo = movie.year?.toString(),
                    imdbRating = movie.rating?.toFloat(),
                    genres = movie.genres.orEmpty(),
                    imdbId = movie.ids?.imdb,
                    sourceAddonBaseUrl = null
                ),
                releaseDate = releaseDate
            )
        }

        val show = show
        val episode = episode
        if (show != null) {
            val id = buildContentId(
                imdb = show.ids?.imdb,
                tmdb = show.ids?.tmdb,
                trakt = show.ids?.trakt,
                kind = "tv"
            )
            val airDate = parseDate(firstAired ?: episode?.firstAired)
            if (airDate != null && airDate.isBefore(minDate)) {
                return null
            }

            val episodeLabel = if (episode != null) {
                val season = episode.season ?: 0
                val number = episode.number ?: 0
                "S${season}E$number"
            } else null

            val images = show.images
            return CalendarItem(
                meta = MetaPreview(
                    id = id,
                    type = ContentType.SERIES,
                    rawType = "tv",
                    name = show.title ?: "",
                    poster = images.traktBestPosterUrl(),
                    posterShape = PosterShape.POSTER,
                    background = images.traktBestBackdropUrl(),
                    logo = images.traktBestLogoUrl(),
                    description = show.overview?.takeIf { it.isNotBlank() } ?: episodeLabel,
                    releaseInfo = show.year?.toString(),
                    imdbRating = show.rating?.toFloat(),
                    genres = show.genres.orEmpty(),
                    imdbId = show.ids?.imdb,
                    sourceAddonBaseUrl = null
                ),
                releaseDate = airDate,
                episodeLabel = episodeLabel
            )
        }

        return null
    }

    private fun parseDate(dateStr: String?): LocalDate? {
        if (dateStr.isNullOrBlank()) return null
        val raw = dateStr.trim()
        // Full timestamp (Trakt UTC) → local calendar date so Italian evenings
        // around midnight keep the correct release day.
        if (raw.length > 10 && (raw.contains('T') || raw.endsWith('Z'))) {
            val normalized = when {
                raw.endsWith("Z") || raw.contains('+') -> raw
                else -> raw + "Z"
            }
            runCatching {
                Instant.parse(normalized)
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate()
            }.getOrNull()?.let { return it }
        }
        return runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
    }
}

/**
 * One card per title per calendar day: same-day episodes of the same show
 * (binge drops, Trakt multi-episode rows) collapse to a single entry so the
 * calendar never shows visually identical duplicates.
 */
internal fun distinctCalendarItems(items: List<CalendarItem>): List<CalendarItem> =
    items.distinctBy { "${it.meta.id}:${it.releaseDate}" }

/**
 * Firma stabile di un item del calendario per il confronto delta tra il fetch
 * fresco (Trakt) e la cache arricchita: solo i campi di proprietà Trakt
 * (id, data di uscita, etichetta episodio), che l'enrichment non modifica.
 * Una nuova serie cambia l'id; un nuovo episodio cambia data/etichetta.
 */
internal fun calendarBaseKey(item: CalendarItem): String =
    "${item.meta.id}|${item.releaseDate ?: ""}|${item.episodeLabel ?: ""}"

/**
 * Delta del calendario: l'item nuovo (dati Trakt freschi) riusa l'artwork già
 * arricchito dell'item con la stessa firma, così non viene richiesto di nuovo
 * ad addon/TMDB/MDBList/TVDB. I campi posseduti da Trakt restano quelli nuovi.
 */
private fun mergeCalendarDeltaArtwork(item: CalendarItem, previous: CalendarItem): CalendarItem {
    val prev = previous.meta
    val meta = item.meta
    return item.copy(
        meta = meta.copy(
            poster = prev.poster ?: meta.poster,
            background = prev.background ?: meta.background,
            logo = prev.logo ?: meta.logo,
            landscapePoster = prev.landscapePoster ?: meta.landscapePoster,
            description = meta.description ?: prev.description,
            imdbRating = meta.imdbRating ?: prev.imdbRating,
            genres = if (meta.genres.isNotEmpty()) meta.genres else prev.genres,
            runtime = meta.runtime ?: prev.runtime,
            status = meta.status ?: prev.status,
            ageRating = meta.ageRating ?: prev.ageRating,
            language = meta.language ?: prev.language,
            country = meta.country ?: prev.country,
            releaseInfo = meta.releaseInfo ?: prev.releaseInfo,
            sourceAddonBaseUrl = prev.sourceAddonBaseUrl ?: meta.sourceAddonBaseUrl
        ),
        addonName = if (previous.addonName.isNotBlank() && previous.addonName != "Trakt") {
            previous.addonName
        } else {
            item.addonName
        },
        notInCatalog = previous.notInCatalog
    )
}
