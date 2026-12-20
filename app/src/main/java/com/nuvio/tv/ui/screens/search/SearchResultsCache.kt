package com.nuvio.tv.ui.screens.search

import android.content.Context
import android.util.Log
import com.nuvio.tv.domain.model.CatalogRow
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

internal const val SEARCH_CACHE_SCHEMA = 2
internal const val SEARCH_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
internal const val SEARCH_CACHE_MAX_ENTRIES = 40

/**
 * Complete result of one search: the rows shown in the grid (already merged
 * from base, expansion and fallback queries) plus the TMDB intent that ranked
 * them. Reopening the same query restores both, so the grid never waits for
 * TMDB or the addons again.
 */
@Serializable
data class CachedSearchSnapshot(
    /**
     * 0 means the field was absent (files written before schema validation):
     * they are legacy and must be discarded, never treated as the current
     * schema. Writes always set [SEARCH_CACHE_SCHEMA] explicitly.
     */
    val schema: Int = 0,
    val key: String,
    val savedAtMs: Long,
    val intent: SearchIntent? = null,
    val rows: List<CatalogRow> = emptyList()
)

private val SEARCH_CACHE_JSON = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = true
}

/**
 * Persists the last searches on disk (one small JSON file per request key) and
 * keeps the hottest ones in memory. The key includes query, filters, enabled
 * catalogs and their versions, so changing any of those misses the cache
 * instead of showing stale results.
 */
@Singleton
class SearchResultsCache @Inject constructor(
    @ApplicationContext context: Context
) {
    private val store = SearchResultsCacheStore(
        directory = File(context.filesDir, "search_results_cache")
    )

    suspend fun get(key: String): CachedSearchSnapshot? = store.get(key)

    suspend fun put(key: String, intent: SearchIntent?, rows: List<CatalogRow>) {
        if (!store.put(key, intent, rows)) {
            Log.w("SearchResultsCache", "Failed to persist search cache keyHash=${key.hashCode()}")
        }
    }
}

/**
 * Pure file/in-memory store with no Android dependencies, so TTL and
 * round-trip behaviour can be unit-tested on the JVM.
 */
internal class SearchResultsCacheStore(
    private val directory: File,
    private val maxEntries: Int = SEARCH_CACHE_MAX_ENTRIES,
    private val ttlMs: Long = SEARCH_CACHE_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()
    private val memory = object : LinkedHashMap<String, CachedSearchSnapshot>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CachedSearchSnapshot>?
        ): Boolean = size > maxEntries
    }

    private fun List<CatalogRow>.hasRealItems(): Boolean =
        any { row -> row.items.any { !it.id.startsWith("__placeholder_") } }

    /**
     * Only complete, ranked searches are reusable. A snapshot without a
     * resolved TMDB intent used to be restored with the wrong textual order,
     * so both reads and writes reject it (including files from schema 1).
     */
    private fun isUsable(snapshot: CachedSearchSnapshot): Boolean =
        snapshot.schema == SEARCH_CACHE_SCHEMA &&
            snapshot.intent?.isResolved == true &&
            snapshot.rows.hasRealItems()

    private fun isFresh(snapshot: CachedSearchSnapshot): Boolean {
        if (!isUsable(snapshot)) return false
        val age = clock() - snapshot.savedAtMs
        return age in 0 until ttlMs
    }

    suspend fun get(key: String): CachedSearchSnapshot? {
        val fromMemory = synchronized(memory) {
            val cached = memory[key]
            if (cached != null && isFresh(cached)) {
                cached
            } else {
                if (cached != null) memory.remove(key)
                null
            }
        }
        if (fromMemory != null) return fromMemory

        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val second = synchronized(memory) {
                    val cached = memory[key]
                    if (cached != null && isFresh(cached)) {
                        cached
                    } else {
                        if (cached != null) memory.remove(key)
                        null
                    }
                }
                if (second != null) return@withLock second

                val file = fileFor(key)
                if (!file.isFile) return@withLock null
                val snapshot = runCatching {
                    SEARCH_CACHE_JSON.decodeFromString<CachedSearchSnapshot>(file.readText())
                }.getOrNull()
                if (snapshot == null || snapshot.key != key || !isFresh(snapshot)) {
                    runCatching { file.delete() }
                    return@withLock null
                }
                val now = clock()
                runCatching { file.setLastModified(now) }
                synchronized(memory) { memory[key] = snapshot }
                snapshot
            }
        }
    }

    suspend fun put(key: String, intent: SearchIntent?, rows: List<CatalogRow>): Boolean {
        if (intent?.isResolved != true || !rows.hasRealItems()) return false
        val snapshot = CachedSearchSnapshot(
            schema = SEARCH_CACHE_SCHEMA,
            key = key,
            savedAtMs = clock(),
            intent = intent,
            rows = rows
        )
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    if (!directory.exists()) directory.mkdirs()
                    val file = fileFor(key)
                    val tmp = File(directory, "${file.name}.tmp")
                    tmp.writeText(SEARCH_CACHE_JSON.encodeToString(snapshot))
                    if (file.exists() && !file.delete()) {
                        file.writeText(tmp.readText())
                        tmp.delete()
                    } else if (!tmp.renameTo(file)) {
                        file.writeText(tmp.readText())
                        tmp.delete()
                    }
                    runCatching { file.setLastModified(snapshot.savedAtMs) }
                    synchronized(memory) { memory[key] = snapshot }
                    pruneLocked()
                    true
                }.getOrDefault(false)
            }
        }
    }

    private fun pruneLocked() {
        val files = directory.listFiles { file ->
            file.isFile && file.name.endsWith(".json")
        }?.toList() ?: return
        if (files.size <= maxEntries) return
        files.sortedByDescending { it.lastModified() }
            .drop(maxEntries)
            .forEach { old -> runCatching { old.delete() } }
    }

    private fun fileFor(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xFF)
        }
        return File(directory, "$hash.json")
    }
}
