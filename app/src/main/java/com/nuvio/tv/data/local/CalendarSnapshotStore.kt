package com.nuvio.tv.data.local

import android.util.Log
import com.google.gson.Gson
import com.nuvio.tv.domain.model.CalendarItem
import com.nuvio.tv.domain.model.MetaPreview
import java.io.File
import java.time.LocalDate

/**
 * Snapshot persistente della lista principale del calendario (finestra Trakt
 * di 33 giorni, già filtrata, ordinata e arricchita con l'artwork degli
 * addon). Senza di esso ogni apertura della scheda Calendario ripete il
 * round-trip Trakt (~15-25s su una Stick): con lo snapshot la prima
 * emissione dipinge in pochi millisecondi e la rete scende in sottofondo
 * solo quando lo snapshot è scaduto.
 *
 * [windowStart] è la data (ISO) da cui partiva la finestra di 33 giorni al
 * momento del salvataggio: uno snapshot di ieri non copre la coda dei
 * prossimi giorni, quindi viene considerato scaduto e aggiornato.
 * [language] cattura la lingua TMDB usata dall'enrichment: un cambio di
 * lingua invalida lo snapshot invece di mostrare metadati vecchi.
 */
internal class CalendarSnapshotStore(
    private val file: File
) {
    internal data class Snapshot(
        /**
         * 0 = file scritto prima della validazione dello schema: va scartato,
         * mai trattato come snapshot corrente. Le scritture impostano sempre
         * [SCHEMA] esplicitamente.
         */
        val schema: Int = 0,
        val windowStart: String? = null,
        val language: String? = null,
        val savedAtMs: Long = 0L,
        /**
         * true quando la lista include già l'enrichment addon/esterno
         * (artwork completo). Un checkpoint salvato prima dell'enrichment ha
         * false: viene comunque servito subito, ma non blocca la rete, così
         * l'arricchimento può completarsi e sovrascriverlo.
         */
        val enriched: Boolean = false,
        val items: List<Entry> = emptyList()
    )

    internal data class Entry(
        val meta: MetaPreview? = null,
        val releaseDateIso: String? = null,
        val addonName: String = "Trakt",
        val notInCatalog: Boolean = false,
        val episodeLabel: String? = null
    )

    /** Snapshot valido, con la lista già convertita in [CalendarItem]. */
    internal data class Loaded(
        val windowStart: String,
        val savedAtMs: Long,
        /** false = checkpoint pre-enrichment: servire ma far ripartire la rete. */
        val enriched: Boolean,
        val items: List<CalendarItem>
    )

    companion object {
        private const val TAG = "CalendarSnapshotStore"
        private const val SCHEMA = 1
    }

    private val gson = Gson()

    @Volatile
    private var cached: Snapshot? = null

    fun load(language: String): Loaded? {
        cached?.let { snapshot ->
            if (snapshot.usable(language)) {
                // La conversione può esplodere (vedi catch qui sotto): non deve
                // mai propagarsi, altrimenti muore tutto il flusso del calendario.
                runCatching { snapshot.toItems() }.getOrNull()?.let { items ->
                    return Loaded(
                        windowStart = snapshot.windowStart.orEmpty(),
                        savedAtMs = snapshot.savedAtMs,
                        enriched = snapshot.enriched,
                        items = items
                    )
                }
                cached = null
            }
        }
        // Parsing E conversione sotto lo stesso try: con R8 la firma generica
        // di `items` può venire erasa, Gson restituisce LinkedTreeMap al posto
        // di Entry e il cast lancia ClassCastException. In quel caso si butta
        // via lo snapshot corrotto e il calendario riparte dai dati di rete,
        // invece di non comparire affatto.
        return try {
            if (!file.exists()) return null
            val snapshot = gson.fromJson(file.readText(), Snapshot::class.java)
                ?: return null
            if (!snapshot.usable(language)) return null
            val items = snapshot.toItems()
            cached = snapshot
            Loaded(
                windowStart = snapshot.windowStart.orEmpty(),
                savedAtMs = snapshot.savedAtMs,
                enriched = snapshot.enriched,
                items = items
            )
        } catch (e: Exception) {
            Log.w(TAG, "Calendar snapshot unreadable, deleting file: $e")
            cached = null
            runCatching { file.delete() }
            null
        }
    }

    /**
     * @param enriched false per il checkpoint pre-enrichment: la lista è
     * servita subito ma non blocca la rete, così l'arricchimento può
     * completarsi e sovrascriverla con [enriched]=true.
     */
    fun save(language: String, windowStart: String, items: List<CalendarItem>, enriched: Boolean) {
        try {
            val snapshot = Snapshot(
                schema = SCHEMA,
                windowStart = windowStart,
                language = language,
                savedAtMs = System.currentTimeMillis(),
                enriched = enriched,
                items = items.map { item ->
                    Entry(
                        meta = item.meta,
                        releaseDateIso = item.releaseDate?.toString(),
                        addonName = item.addonName,
                        notInCatalog = item.notInCatalog,
                        episodeLabel = item.episodeLabel
                    )
                }
            )
            file.parentFile?.mkdirs()
            file.writeText(gson.toJson(snapshot))
            cached = snapshot
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write calendar snapshot: ${e.message}")
        }
    }

    private fun Snapshot.usable(language: String): Boolean =
        schema == SCHEMA &&
            !windowStart.isNullOrBlank() &&
            this.language == language

    private fun Snapshot.toItems(): List<CalendarItem> = items.mapNotNull { entry ->
        val meta = entry.meta ?: return@mapNotNull null
        CalendarItem(
            meta = meta,
            releaseDate = entry.releaseDateIso?.let { iso ->
                runCatching { LocalDate.parse(iso) }.getOrNull()
            },
            addonName = entry.addonName,
            notInCatalog = entry.notInCatalog,
            episodeLabel = entry.episodeLabel
        )
    }
}
