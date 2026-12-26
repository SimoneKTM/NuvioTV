package com.nuvio.tv.domain.repository

import com.nuvio.tv.domain.model.CalendarItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface CalendarRepository {
    fun getCalendarItems(): Flow<List<CalendarItem>>
    fun getMonthReleaseItems(): Flow<List<CalendarItem>>
    fun warmUp()

    /**
     * True quando la verifica di avvio di entrambe le liste (calendario
     * principale e riga "Ultime Uscite") è terminata, inclusi gli eventuali
     * aggiornamenti/enrichment necessari. Il gate di avvio attende questo
     * stato prima di mostrare la Home.
     */
    val warmComplete: StateFlow<Boolean>

    /**
     * Item correnti della riga "Ultime Uscite" (calendario mese + prossimi
     * giorni) per il precaricamento delle immagini durante l'avvio.
     */
    fun cachedMonthReleaseItems(): List<CalendarItem>

    /**
     * Item correnti del calendario principale (33 giorni, già filtrati e
     * arricchiti) per il precaricamento di poster e visual hero durante
     * l'avvio.
     */
    fun cachedCalendarItems(): List<CalendarItem>
}
