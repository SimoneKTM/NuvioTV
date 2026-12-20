package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds [query] on top of [current] keeping at most [maxItems] entries.
 *
 * Prefix collapsing is deliberately one-way: saving a longer query drops the
 * shorter prefixes it supersedes ("dex" -> "dextr" removes "dex"), while saving
 * a shorter query NEVER drops longer history entries ("de" must not delete
 * "dexter" or "dextr"). Exact case-insensitive duplicates are still replaced.
 */
internal fun mergeRecentSearches(
    current: List<String>,
    query: String,
    maxItems: Int
): List<String> {
    val normalized = query.trim()
    val limit = maxItems.coerceAtLeast(1)
    if (normalized.isEmpty()) return current.take(limit)
    val cleaned = current.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .toList()
    return buildList {
        add(normalized)
        cleaned.forEach { existing ->
            val duplicate = existing.equals(normalized, ignoreCase = true)
            val supersededPrefix = normalized.startsWith(existing, ignoreCase = true)
            if (!duplicate && !supersededPrefix) add(existing)
        }
    }.take(limit)
}

@Singleton
class SearchHistoryDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "search_history"
        private const val DEFAULT_MAX_RECENT_SEARCHES = 8
    }

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private val gson = Gson()
    private val recentSearchesKey = stringPreferencesKey("recent_searches")

    val recentSearches: Flow<List<String>> = profileManager.activeProfileId.flatMapLatest { profileId ->
        factory.get(profileId, FEATURE).data.map { prefs ->
            parseRecentSearches(prefs[recentSearchesKey])
        }
    }

    suspend fun saveRecentSearch(query: String, maxItems: Int = DEFAULT_MAX_RECENT_SEARCHES) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        val limit = maxItems.coerceAtLeast(1)

        // Read-modify-write inside edit(): DataStore serializes concurrent edits, so
        // two finished runs can no longer interleave and clone entries. Only longer
        // queries collapse the shorter prefixes they supersede; a short query must
        // never erase a longer recent search ("de" used to delete "dexter"/"dextr").
        store().edit { prefs ->
            val current = parseRecentSearches(prefs[recentSearchesKey])
            val updated = mergeRecentSearches(current, normalized, limit)
            prefs[recentSearchesKey] = gson.toJson(updated)
        }
    }

    suspend fun clearRecentSearches() {
        store().edit { prefs ->
            prefs.remove(recentSearchesKey)
        }
    }

    private fun parseRecentSearches(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            val parsed = gson.fromJson<List<String>>(raw, type).orEmpty()
            normalizeRecentSearches(parsed)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun normalizeRecentSearches(items: List<String>): List<String> {
        val seen = linkedSetOf<String>()
        return items.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { value -> seen.add(value.lowercase()) }
            .toList()
    }
}
