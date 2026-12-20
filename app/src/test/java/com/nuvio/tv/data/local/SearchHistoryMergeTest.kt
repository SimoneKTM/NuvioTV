package com.nuvio.tv.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryMergeTest {

    @Test
    fun `longer query collapses only the shorter prefixes it supersedes`() {
        val current = listOf("dex", "dexte", "dexter", "tokyo")
        val merged = mergeRecentSearches(current, "dextr", maxItems = 8)

        // "dex" is a prefix of "dextr" and is superseded; "dexte" is not
        // (dextr != dexte) and stays, as does "dexter".
        assertEquals(listOf("dextr", "dexte", "dexter", "tokyo"), merged)
        // "dexter" is saved last, so it leads and supersedes "dexte" (its
        // prefix); "dextr" is not a prefix of "dexter" and must stay in
        // history alongside it.
        assertEquals(
            listOf("dexter", "dextr", "tokyo"),
            mergeRecentSearches(
                mergeRecentSearches(current, "dextr", maxItems = 8),
                "dexter",
                maxItems = 8
            )
        )
    }

    @Test
    fun `shorter query never deletes longer recent searches`() {
        val current = listOf("dexter", "dextr", "tokyo", "breaking bad", "anime")

        val withDe = mergeRecentSearches(current, "de", maxItems = 8)
        val withDex = mergeRecentSearches(withDe, "dex", maxItems = 8)
        val withDext = mergeRecentSearches(withDex, "dext", maxItems = 8)

        assertTrue("de" in withDe)
        assertTrue("dexter" in withDe)
        assertTrue("dextr" in withDe)
        assertTrue("dexter" in withDex)
        assertTrue("dextr" in withDex)
        assertTrue("dexter" in withDext)
        assertTrue("dextr" in withDext)
        assertEquals(
            listOf("dext", "dexter", "dextr", "tokyo", "breaking bad", "anime"),
            withDext
        )
    }

    @Test
    fun `typing dextr keeps both dextr and dexter in history`() {
        var history = listOf("dexter", "tokyo", "breaking bad", "anime")
        listOf("de", "dex", "dext", "dextr").forEach { prefix ->
            history = mergeRecentSearches(history, prefix, maxItems = 8)
        }
        assertEquals(
            listOf("dextr", "dexter", "tokyo", "breaking bad", "anime"),
            history
        )
    }

    @Test
    fun `exact case-insensitive duplicate moves to the top and limit holds`() {
        val current = listOf("Dexter", "tokyo", "dextr", "firefly")
        assertEquals(
            listOf("dexter", "tokyo", "dextr", "firefly"),
            mergeRecentSearches(current, "  dexter ", maxItems = 8)
        )
        assertEquals(
            listOf("new", "Dexter", "tokyo"),
            mergeRecentSearches(current, "new", maxItems = 3)
        )
    }
}
