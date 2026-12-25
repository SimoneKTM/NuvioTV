package com.nuvio.tv.core.sync

import android.content.Context
import android.util.Log
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.domain.repository.CatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Precarica su disco le immagini delle prime pagine Home (poster, sfondi, loghi)
 * appena i cataloghi sono caldati: quando la Home parte le card trovano già i file
 * nella cache disco di Coil e lo scroll non scarica più niente.
 *
 * La richiesta parte a 300x450 px (decodifica piccola): la cache disco di Coil è
 * indicizzata dall'URL, quindi la successiva richiesta della card (qualsiasi taglia)
 * trova il file già scaricato.
 */
@Singleton
class HomeImagePreloader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalogRepository: CatalogRepository
) {
    companion object {
        private const val TAG = "HomeImagePreloader"
        private const val ITEMS_PER_ROW = 12
        // 180 decodes x 4 concurrent workers produced 43-58 MB of throwaway bitmap
        // allocations per GC cycle on the Fire TV Stick (logcat: "Background concurrent
        // copying GC freed 1009536(58MB)"). Halved both: warm-up still fills the disk
        // cache for the first paint, but with half the peak transient memory and far
        // less CPU contention against the UI thread.
        private const val MAX_IMAGES = 120
        private const val CONCURRENCY = 2
        // Un singolo host lento non deve bloccare tutta la coda (OkHttp ha
        // readTimeout 30s, più del budget del gate di avvio): oltre questa
        // soglia la richiesta di warm-up viene saltata e la card la caricherà
        // normalmente quando serve.
        private const val PER_REQUEST_TIMEOUT_MS = 8_000L
        private const val PREFETCH_WIDTH_PX = 300
        private const val PREFETCH_HEIGHT_PX = 450
        private const val WARM_MEMORY_KEY_PREFIX = "warm_"
    }

    /**
     * Scarica tutte le immagini delle prime pagine. Ritorna false solo se le righe
     * non sono ancora pronte (la fase viene riprovata); se il warm-up cataloghi è
     * finito senza righe non c'è nulla da fare e ritorna true.
     */
    suspend fun warmImages(concurrency: Int = CONCURRENCY): Boolean = withContext(Dispatchers.IO) {
        val rows = catalogRepository.firstPageRows()
        if (rows.isEmpty()) {
            return@withContext catalogRepository.warmComplete.value
        }

        val urls = LinkedHashSet<String>()
        rowLoop@ for (row in rows) {
            for (item in row.items.take(ITEMS_PER_ROW)) {
                item.poster?.takeIf { it.isNotBlank() }?.let { urls.add(it) }
                item.background?.takeIf { it.isNotBlank() }?.let { urls.add(it) }
                item.landscapePoster?.takeIf { it.isNotBlank() }?.let { urls.add(it) }
                item.logo?.takeIf { it.isNotBlank() }?.let { urls.add(it) }
                if (urls.size >= MAX_IMAGES) break@rowLoop
            }
        }
        if (urls.isEmpty()) return@withContext true
        warmTargets(urls.toList(), "catalog", concurrency)
    }

    /**
     * Scarica su disco un set mirato di URL. Usato in modalità graduale per la
     * riga "Ultimi uscite", che ha priorità assoluta sulle immagini di catalogo:
     * la prima riga che l'utente apre dopo la home deve essere già pronta.
     */
    suspend fun warmUrls(
        urls: Collection<String>,
        label: String,
        concurrency: Int = CONCURRENCY
    ): Boolean = withContext(Dispatchers.IO) {
        val targets = urls.filter { it.isNotBlank() }.distinct().take(MAX_IMAGES)
        if (targets.isEmpty()) return@withContext true
        warmTargets(targets, label, concurrency)
    }

    private suspend fun warmTargets(
        targets: List<String>,
        label: String,
        concurrency: Int
    ): Boolean {
        val imageLoader = context.imageLoader
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        val timedOut = java.util.concurrent.atomic.AtomicInteger(0)
        coroutineScope {
            targets.map { url ->
                async {
                    semaphore.withPermit {
                        val completed = withTimeoutOrNull(PER_REQUEST_TIMEOUT_MS) {
                            try {
                                val key = WARM_MEMORY_KEY_PREFIX + url
                                imageLoader.execute(
                                    ImageRequest.Builder(context)
                                        .data(url)
                                        .memoryCacheKey(key)
                                        .size(PREFETCH_WIDTH_PX, PREFETCH_HEIGHT_PX)
                                        .crossfade(false)
                                        .build()
                                )
                                // Libera subito la memoria: il file resta nella cache disco.
                                imageLoader.memoryCache?.remove(MemoryCache.Key(key))
                                true
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.d(TAG, "Warm image failed url=$url ${e.message}")
                                false
                            }
                        }
                        if (completed == null) {
                            timedOut.incrementAndGet()
                            Log.d(TAG, "Warm image timeout url=$url")
                        }
                    }
                }
            }.awaitAll()
        }
        Log.d(TAG, "Warmed ${targets.size - timedOut.get()}/${targets.size} $label images (timeouts=${timedOut.get()})")
        return true
    }
}
