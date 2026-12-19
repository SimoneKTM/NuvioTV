package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultsRankingTest {

    @Test
    fun `exact title match ranks ahead of partial match`() {
        val exact = preview(id = "exact", name = "Dexter", rating = 6f)
        val partial = preview(id = "partial", name = "Dexter Discussion", rating = 9f)
        val ranked = rankSearchResults("dexter", listOf(partial, exact))
        assertEquals(listOf("exact", "partial"), ranked.map { it.id })
    }

    @Test
    fun `franchise sequels follow original in release order`() {
        val original = preview(id = "dexter", name = "Dexter", year = 2006, rating = 8.6f)
        val sequel = preview(id = "new-blood", name = "Dexter: New Blood", year = 2021, rating = 8.3f)
        val ranked = rankSearchResults("dexter", listOf(sequel, original))
        assertEquals(listOf("dexter", "new-blood"), ranked.map { it.id })
    }

    @Test
    fun `more popular franchise ranks before deep cut with same match quality`() {
        val popular = preview(id = "popular", name = "Breaking Bad", rating = 9.5f)
        val deepCut = preview(id = "deep", name = "Breaking In", rating = 5f)
        val ranked = rankSearchResults("breaking", listOf(deepCut, popular))
        assertEquals(listOf("popular", "deep"), ranked.map { it.id })
    }

    @Test
    fun `match quality dominates popularity`() {
        val exact = preview(id = "exact", name = "Moneyball", rating = 5f)
        val popularPartial = preview(id = "popular", name = "Moneyball Extra", rating = 9.9f)
        val ranked = rankSearchResults("moneyball", listOf(popularPartial, exact))
        assertEquals(listOf("exact", "popular"), ranked.map { it.id })
    }

    @Test
    fun `missing rating sorts after rated items within same family`() {
        val rated = preview(id = "rated", name = "The Wire", rating = 9.3f)
        val unrated = preview(id = "unrated", name = "The Wire Sessions", rating = null)
        val ranked = rankSearchResults("the wire", listOf(unrated, rated))
        assertEquals(listOf("rated", "unrated"), ranked.map { it.id })
    }

    @Test
    fun `single item list is returned unchanged`() {
        val only = preview(id = "only", name = "Heat")
        assertEquals(listOf("only"), rankSearchResults("heat", listOf(only)).map { it.id })
    }

    @Test
    fun `year and season suffixes do not break family grouping`() {
        val root = preview(id = "root", name = "Berlin", year = 2019, rating = 7f)
        val season = preview(id = "season", name = "Berlin Season 2", year = 2023, rating = 8f)
        val ranked = rankSearchResults("berlin", listOf(season, root))
        assertEquals(listOf("root", "season"), ranked.map { it.id })
    }

    @Test
    fun `empty query still groups families and orders by rating`() {
        val high = preview(id = "high", name = "Alpha", rating = 9f)
        val low = preview(id = "low", name = "Beta", rating = 3f)
        val ranked = rankSearchResults("", listOf(low, high))
        assertTrue(ranked.map { it.id }.indexOf("high") < ranked.map { it.id }.indexOf("low"))
    }

    @Test
    fun `seasons sort numerically before alphabetical fallback`() {
        val s1 = preview(id = "s1", name = "Berlin Station Season 1")
        val s2 = preview(id = "s2", name = "Berlin Station Season 2")
        val s10 = preview(id = "s10", name = "Berlin Station Season 10")
        val ranked = rankSearchResults("berlin station", listOf(s10, s1, s2))
        assertEquals(listOf("s1", "s2", "s10"), ranked.map { it.id })
    }

    @Test
    fun `contiguous phrase match ranks above scattered tokens`() {
        val phrase = searchMatchQuality("dark water", "The Dark Water Falls")
        val scattered = searchMatchQuality("dark water", "Water In The Dark")
        assertTrue(
            "expected phrase match ($phrase) before scattered match ($scattered)",
            phrase < scattered
        )
    }

    @Test
    fun `query ending with a season number promotes that season on top`() {
        val s1 = preview(id = "s1", name = "Dark Matter Season 1")
        val s2 = preview(id = "s2", name = "Dark Matter Season 2")
        val s3 = preview(id = "s3", name = "Dark Matter Season 3")
        val ranked = rankSearchResults("dark matter stagione 2", listOf(s3, s1, s2))
        assertEquals(listOf("s2", "s1", "s3"), ranked.map { it.id })
    }

    @Test
    fun `irrelevant season match does not beat relevant title matches`() {
        val s2 = preview(id = "s2", name = "Dark Matter Season 2")
        val s3 = preview(id = "s3", name = "Dark Matter Season 3")
        val other = preview(id = "other", name = "Bright City Season 2")
        val ranked = rankSearchResults("dark matter s2", listOf(other, s3, s2))
        assertEquals(listOf("s2", "s3"), ranked.map { it.id }.take(2))
        assertEquals("other", ranked.last().id)
    }

    @Test
    fun `season number survives a trailing year`() {
        assertEquals(2, searchSeasonNumber(preview(id = "x", name = "Berlin Station Season 2 (2020)")))
        assertEquals(4, searchSeasonNumber(preview(id = "y", name = "Some Show S04")))
    }

    @Test
    fun `popular spin-off group outranks older deep cuts under the same root word`() {
        // A result titled exactly "Tokyo" flattens every "Tokyo *" title into one
        // family: popularity of the branch must still decide, not the release year.
        val ranked = rankSearchResults(
            "tokyo",
            listOf(
                preview(id = "tokyo", name = "Tokyo", year = 2023, rating = 6.9f),
                preview(id = "mewmew", name = "Tokyo Mew Mew", year = 2002, rating = 6.4f),
                preview(id = "godfathers", name = "Tokyo Godfathers", year = 2003, rating = 8.0f),
                preview(id = "ghoul", name = "Tokyo Ghoul", year = 2014, rating = 8.6f),
                preview(id = "ghoul-re", name = "Tokyo Ghoul:re", year = 2018, rating = 7.4f),
                preview(id = "tr", name = "Tokyo Revengers", year = 2021, rating = 7.9f),
                preview(id = "tr-xmas", name = "Tokyo Revengers: Christmas Showdown", year = 2022, rating = 7.9f),
                preview(id = "tr-tenjiku", name = "Tokyo Revengers: Tenjiku-hen", year = 2023, rating = 8.0f),
                preview(id = "hotel", name = "Tokyo Hotel", year = 2020, rating = 4.8f),
                preview(id = "paradise", name = "Tokyo Paradise", year = 2019, rating = 5.2f)
            )
        ).map { it.id }
        val trPosition = ranked.indexOf("tr")
        assertTrue("Tokyo Revengers should rank near the top but was at $trPosition: $ranked", trPosition in 0..4)
        assertTrue("Tokyo Ghoul branch should lead: $ranked", ranked.indexOf("ghoul") < trPosition)
        assertTrue("deep cuts stay behind Tokyo Revengers: $ranked", ranked.indexOf("hotel") > trPosition)
        assertTrue("deep cuts stay behind Tokyo Revengers: $ranked", ranked.indexOf("paradise") > trPosition)
    }

    @Test
    fun `spin-offs keep release order inside their own franchise`() {
        // The bare root word "Tokyo" anchors the branch: every Tokyo Revengers
        // spin-off then groups under it and follows release order.
        val ranked = rankSearchResults(
            "tokyo revengers",
            listOf(
                preview(id = "tokyo", name = "Tokyo", year = 2023, rating = 6.9f),
                preview(id = "tr-tenjiku", name = "Tokyo Revengers: Tenjiku-hen", year = 2023, rating = 8.4f),
                preview(id = "tr-xmas", name = "Tokyo Revengers: Christmas Showdown", year = 2022, rating = 7.9f),
                preview(id = "tr", name = "Tokyo Revengers", year = 2021, rating = 7.9f)
            )
        ).map { it.id }
        assertEquals(listOf("tr", "tr-xmas", "tr-tenjiku"), ranked.take(3))
    }

    @Test
    fun `popular franchise outranks an older unrelated title with a worse rating`() {
        val ranked = rankSearchResults(
            "breaking",
            listOf(
                preview(id = "classic", name = "Breaking Classic", year = 1990, rating = 6.2f),
                preview(id = "bad", name = "Breaking Bad", year = 2008, rating = 9.5f),
                preview(id = "spinoff", name = "Better Call Saul", year = 2015, rating = 9.0f)
            )
        ).map { it.id }
        assertEquals("bad", ranked.first())
        assertTrue("deep cut stays behind: $ranked", ranked.indexOf("classic") > ranked.indexOf("bad"))
    }

    @Test
    fun `release stamp parses iso day-first and year-only dates`() {
        assertEquals(20210907L, searchReleaseStamp(preview(id = "iso", name = "Iso", released = "2021-09-07")))
        assertEquals(20210709L, searchReleaseStamp(preview(id = "df", name = "DayFirst", releaseInfo = "09/07/2021")))
        assertEquals(20190101L, searchReleaseStamp(preview(id = "y", name = "YearOnly", releaseInfo = "2019")))
        assertEquals(null, searchReleaseStamp(preview(id = "n", name = "None")))
    }

    @Test
    fun `release sort puts newest first and unknown dates last`() {
        val items = listOf(
            preview(id = "old", name = "Old", year = 1999),
            preview(id = "new", name = "New", released = "2024-12-25"),
            preview(id = "mid", name = "Mid", year = 2010),
            preview(id = "none", name = "None")
        )
        val ordered = orderSearchResults(SearchSortMode.RELEASE, items).map { it.id }
        assertEquals(listOf("new", "mid", "old", "none"), ordered)
    }

    @Test
    fun `rating sort puts highest rating first and unrated last`() {
        val items = listOf(
            preview(id = "low", name = "Low", rating = 5f),
            preview(id = "high", name = "High", rating = 8.5f),
            preview(id = "none", name = "None"),
            preview(id = "mid", name = "Mid", rating = 7f)
        )
        val ordered = orderSearchResults(SearchSortMode.RATING, items).map { it.id }
        assertEquals(listOf("high", "mid", "low", "none"), ordered)
    }

    @Test
    fun `popularity sort orders by match quality then votes and keeps relevance for ties`() {
        val mostVoted = preview(id = "most-voted", name = "Dexter Discussion", rating = 6f, votes = 900)
        val lessVoted = preview(id = "less-voted", name = "Dexter", rating = 9f, votes = 100)
        val unratedButVoted = preview(id = "voted-only", name = "Dexter Spinoff", rating = null, votes = 50)
        val tieA = preview(id = "tie-a", name = "Dexter B", rating = 8f, votes = null)
        val tieB = preview(id = "tie-b", name = "Dexter A", rating = 8f, votes = null)
        val ranked = rankSearchResults(
            "dexter",
            listOf(tieA, tieB, unratedButVoted, lessVoted, mostVoted)
        )
        val ordered = orderSearchResults(SearchSortMode.POPULARITY, ranked, "dexter").map { it.id }
        // La qualità del match batte la fama (titolo esatto anche con meno voti),
        // poi dentro il gruppo vincono i voti...
        assertEquals(listOf("less-voted", "most-voted", "voted-only"), ordered.take(3))
        // ...e gli item con la stessa popolarità mantengono l'ordine di
        // rilevanza calcolato da rankSearchResults (sort stabile).
        assertEquals(
            ranked.map { it.id }.filter { it == "tie-a" || it == "tie-b" },
            ordered.drop(3)
        )
    }

    @Test
    fun `intent alias resolves the 2023 Berlin series and not the 1999 namesake`() {
        val intent = intent(
            query = "berlino",
            primary = listOf(
                intentTitle(
                    name = "Berlino e i gioielli di Parigi",
                    votes = 739,
                    year = 2023,
                    aliases = listOf("Berlin")
                )
            ),
            related = listOf(intentTitle(name = "La casa di carta", votes = 19_858, year = 2017))
        )
        val alias2023 = preview(id = "alias-2023", name = "Berlin", year = 2023, votes = null)
        val namesake1999 = preview(id = "namesake-1999", name = "Berlin", year = 1999, votes = 30_000)
        val casa = preview(id = "casa", name = "La casa di carta", year = 2017)
        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            listOf(namesake1999, casa, alias2023),
            "berlino",
            intent
        ).map { it.id }
        assertEquals(listOf("alias-2023", "casa", "namesake-1999"), ordered)
    }

    @Test
    fun `intent groups order primary then franchise then textual matches`() {
        val intent = intent(
            query = "berlino",
            primary = listOf(
                intentTitle(name = "Berlino e i gioielli di Parigi", votes = 739, year = 2023),
                intentTitle(name = "Berlino e la Dama con l'ermellino", votes = 255, year = 2026)
            ),
            related = listOf(intentTitle(name = "La casa di carta", votes = 19_858, year = 2017)),
            fameByTitle = mapOf("il cielo sopra berlino" to 1_575)
        )
        val jewels = preview(id = "jewels", name = "Berlino e i gioielli di Parigi", year = 2023)
        val dama = preview(id = "dama", name = "Berlino e la Dama con l'ermellino", year = 2026)
        val casa = preview(id = "casa", name = "La casa di carta", year = 2017)
        val old = preview(id = "old", name = "Duello a Berlino", year = 1943, votes = 20_000)
        val sky = preview(id = "sky", name = "Il cielo sopra Berlino", year = 1987)
        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            listOf(old, casa, sky, dama, jewels),
            "berlino",
            intent
        ).map { it.id }
        // A (gioielli, dama) → B (casa di carta) → C (old textual matches).
        assertEquals(listOf("jewels", "dama", "casa", "old", "sky"), ordered)
    }

    @Test
    fun `textual band keeps an exact namesake above a more famous partial match`() {
        val intent = intent(
            query = "berlino",
            primary = listOf(intentTitle(name = "Berlino e i gioielli di Parigi", votes = 739, year = 2023)),
            related = listOf(intentTitle(name = "La casa di carta", votes = 19_858, year = 2017)),
            fameByTitle = mapOf("il cielo sopra berlino" to 1_575)
        )
        val namesake = preview(id = "99", name = "Berlino", year = 1999, votes = 3)
        val sky = preview(id = "sky", name = "Il cielo sopra Berlino", year = 1987)
        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            listOf(sky, namesake),
            "berlino",
            intent
        ).map { it.id }
        // Nessun match A/B: dentro C vince la qualità (titolo esatto) sulla fama.
        assertEquals(listOf("99", "sky"), ordered)
    }

    @Test
    fun `release and rating sorts stay rigid when an intent is resolved`() {
        val intent = intent(
            query = "berlino",
            primary = listOf(intentTitle(name = "Berlino e i gioielli di Parigi", votes = 739, year = 2023)),
            related = listOf(intentTitle(name = "La casa di carta", votes = 19_858, year = 2017))
        )
        val casa = preview(id = "casa", name = "La casa di carta", year = 2017, rating = 8.2f)
        val jewels = preview(id = "jewels", name = "Berlino e i gioielli di Parigi", year = 2023, rating = 7.1f)
        val old = preview(id = "old", name = "Duello a Berlino", year = 1943, rating = 8.0f)

        assertEquals(
            listOf("jewels", "casa", "old"),
            orderSearchResults(
                SearchSortMode.RELEASE,
                listOf(old, casa, jewels),
                "berlino",
                intent
            ).map { it.id }
        )
        assertEquals(
            listOf("casa", "old", "jewels"),
            orderSearchResults(
                SearchSortMode.RATING,
                listOf(jewels, old, casa),
                "berlino",
                intent
            ).map { it.id }
        )
    }

    @Test
    fun `popularity sort separates a title prefix from a word prefix`() {
        // "Berlino: codice rosso" inizia con la parola cercata: con i bucket
        // separati batte "Duello a Berlino" (solo prefisso di parola) anche
        // con molti meno voti — prima i due finivano nello stesso gruppo.
        val titlePrefix = preview(id = "code", name = "Berlino: codice rosso", year = 2025, votes = 3000)
        val wordPrefix = preview(id = "duello", name = "Duello a Berlino", year = 1943, votes = 20000)
        val ranked = rankSearchResults("berlino", listOf(wordPrefix, titlePrefix))
        assertEquals(
            listOf("code", "duello"),
            orderSearchResults(SearchSortMode.POPULARITY, ranked, "berlino").map { it.id }
        )
    }

    @Test
    fun `without intent an exact title still beats a more famous partial match`() {
        val exact = preview(id = "exact", name = "Dexter", rating = 6f, votes = 100)
        val partial = preview(id = "partial", name = "Dexter Discussion", rating = 9f, votes = 9_000)
        val ranked = rankSearchResults("dexter", listOf(partial, exact))
        assertEquals(
            listOf("exact", "partial"),
            orderSearchResults(SearchSortMode.POPULARITY, ranked, "dexter").map { it.id }
        )
    }

    @Test
    fun `without intent a title prefix beats a more famous contains match`() {
        val prefix = preview(id = "prefix", name = "Berlino: codice rosso", year = 2025, votes = 50)
        val contains = preview(id = "contains", name = "Il cielo sopra Berlino", year = 1987, votes = 20_000)
        val ranked = rankSearchResults("berlino", listOf(contains, prefix))
        assertEquals(
            listOf("prefix", "contains"),
            orderSearchResults(SearchSortMode.POPULARITY, ranked, "berlino").map { it.id }
        )
    }

    @Test
    fun `numbered sequels join the title branch but spin-offs do not`() {
        assertTrue(searchIsSameTitleBranch("ted", "ted"))
        assertTrue(searchIsSameTitleBranch("ted 2", "ted"))
        assertTrue(searchIsSameTitleBranch("ted part 2", "ted"))
        assertTrue(searchIsSameTitleBranch("mission impossible ii", "mission impossible"))
        assertFalse(searchIsSameTitleBranch("ted lasso", "ted"))
        assertFalse(searchIsSameTitleBranch("ted bundy", "ted"))
    }

    @Test
    fun `ted saga is chronological inside the primary block`() {
        val anchor = intentCandidate(72105, "movie", "Ted", 2012, 13_739, 0)
        val sequel = intentCandidate(214_756, "movie", "Ted 2", 2015, 8_337, 1)
        val series = intentCandidate(201_834, "tv", "ted", 2024, 800, 0)
        val lasso = intentCandidate(97_546, "tv", "Ted Lasso", 2020, 2_934, 1)
        val ordered = orderPrimarySaga(listOf(anchor, series, sequel, lasso), anchor)
        // 2012 → Ted 2 (2015) → ted (2024); Lasso is a different branch and stays behind.
        assertEquals(
            listOf("movie:72105", "movie:214756", "tv:201834", "tv:97546"),
            ordered.map { it.key }
        )
    }

    @Test
    fun `unknown 2004 namesake is excluded and does not disturb the Ted order`() {
        val intent = intent(
            query = "ted",
            primary = listOf(
                intentTitle("Ted", votes = 13_739, year = 2012, type = ContentType.MOVIE),
                intentTitle("Ted 2", votes = 8_337, year = 2015, type = ContentType.MOVIE),
                intentTitle("ted", votes = 800, year = 2024, type = ContentType.SERIES)
            )
        )
        val short2004 = preview(id = "ted-2004", name = "Ted", year = 2004)
        assertTrue(intent.isUnrelatedNamesake(short2004))
        assertFalse(intent.isUnrelatedNamesake(preview(id = "ted-2012", name = "Ted", year = 2012)))
        assertFalse(intent.isUnrelatedNamesake(preview(id = "ted-2024", name = "ted", year = 2024)))

        val items = listOf(
            short2004,
            preview(id = "ted-2024", name = "ted", year = 2024),
            preview(id = "ted-2012", name = "Ted", year = 2012, type = ContentType.MOVIE),
            preview(id = "ted-2-2015", name = "Ted 2", year = 2015, type = ContentType.MOVIE)
        )
        val visible = items.filterNot(intent::isUnrelatedNamesake)
        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            rankSearchResults("ted", visible),
            "ted",
            intent
        ).map { it.id }
        assertEquals(listOf("ted-2012", "ted-2-2015", "ted-2024"), ordered)
    }

    @Test
    fun `typo lookup keeps the corrected saga and drops misspelling noise`() {
        val intent = intent(
            query = "dextr",
            primary = listOf(intentTitle("Dexter", votes = 6_124, year = 2006)),
            related = listOf(
                intentTitle("Dexter: Original Sin", votes = 569, year = 2024),
                intentTitle("Dexter: Resurrection", votes = 821, year = 2025),
                intentTitle("Dexter: New Blood", votes = 1_785, year = 2021)
            ),
            typoAnchorTitle = "Dexter"
        )
        val items = listOf(
            preview(id = "dexter", name = "Dexter", year = 2006, votes = 6_124),
            preview(id = "original-sin", name = "Dexter: Original Sin", year = 2024),
            preview(id = "resurrection", name = "Dexter: Resurrection", year = 2025),
            preview(id = "new-blood", name = "Dexter: New Blood", year = 2021),
            preview(id = "dextra", name = "DEXTRA_1", year = 2025),
            preview(id = "dextrose", name = "DEXTROSE", year = 2025),
            preview(id = "heritage", name = "Heritage Minutes: Dextraze in the Congo", year = 2005),
            preview(id = "agency", name = "The Agency", year = 2017),
            preview(id = "brooklyn", name = "Brooklyn Nine-Nine", year = 2013),
            preview(id = "lab", name = "Dexter's Laboratory", year = 1995)
        )
        val visible = items.filterNot(intent::isOutsideTypoUniverse)
        assertEquals(
            listOf("dexter", "original-sin", "resurrection", "new-blood", "lab"),
            visible.map { it.id }
        )

        // New Blood scores quality 5 against the literal typo, but it belongs to
        // the resolved related block, so it must beat the DEXTRA_1 prefix hit.
        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            rankSearchResults("dextr", visible),
            "dextr",
            intent
        ).map { it.id }
        assertEquals(
            listOf("dexter", "original-sin", "resurrection", "new-blood", "lab"),
            ordered
        )
    }

    @Test
    fun `typo filter is inert when the query was not corrected`() {
        val intent = intent(
            query = "ted",
            primary = listOf(intentTitle("Ted", votes = 13_739, year = 2012, type = ContentType.MOVIE))
        )
        assertFalse(
            intent.isOutsideTypoUniverse(preview(id = "lasso", name = "Ted Lasso", year = 2020))
        )
    }

    @Test
    fun `fallback fetches the Ted saga when base catalogs failed`() {
        val intent = intent(
            query = "ted",
            primary = listOf(
                intentTitle("Ted", year = 2012, type = ContentType.MOVIE),
                intentTitle("Ted 2", year = 2015, type = ContentType.MOVIE),
                intentTitle("ted", year = 2024, type = ContentType.SERIES),
                intentTitle("Ted Bundy - Fascino criminale", year = 2019, type = ContentType.MOVIE),
                intentTitle("Ted Lasso", year = 2020, type = ContentType.SERIES)
            ),
            isDirectLookup = true
        )

        val titles = intent.fallbackTitles(
            expansionKeys = emptySet(),
            maxTitles = 4,
            isPresent = { false }
        )

        // The first four entries cover the whole saga: Ted 2012, Ted 2 2015
        // and ted 2024. Ted Lasso is popularity padding, not the saga.
        assertEquals(
            listOf("Ted", "Ted 2", "ted", "Ted Bundy - Fascino criminale"),
            titles.map { it.displayTitle }
        )
    }

    @Test
    fun `fallback skips titles already delivered or already scheduled`() {
        val intent = intent(
            query = "dextr",
            primary = listOf(intentTitle("Dexter", year = 2006)),
            related = listOf(
                intentTitle("Dexter: New Blood", year = 2021),
                intentTitle("Dexter: Resurrection", year = 2025)
            ),
            isDirectLookup = true
        )

        val titles = intent.fallbackTitles(
            expansionKeys = setOf("dexter new blood", "dexter resurrection"),
            maxTitles = 4,
            isPresent = { it.displayNormalized == "dexter" }
        )

        assertTrue(titles.isEmpty())
    }

    @Test
    fun `ted keeps its saga in primary while teddy and ted lasso fall to textual group`() {
        val intent = intent(
            query = "ted",
            primary = listOf(
                intentTitle("Ted", votes = 13_739, year = 2012, type = ContentType.MOVIE),
                intentTitle("Ted 2", votes = 8_337, year = 2015, type = ContentType.MOVIE),
                intentTitle("ted", votes = 800, year = 2024)
            )
        )
        val ted = preview(id = "ted-2012", name = "Ted", year = 2012, type = ContentType.MOVIE)
        val ted2 = preview(id = "ted-2", name = "Ted 2", year = 2015, type = ContentType.MOVIE)
        val series = preview(id = "ted-2024", name = "ted", year = 2024)
        val teddy = preview(id = "teddy", name = "Teddy", year = 2024)
        val lasso = preview(id = "lasso", name = "Ted Lasso", year = 2020)

        assertEquals(SEARCH_GROUP_PRIMARY, intent.groupOf(ted))
        assertEquals(SEARCH_GROUP_PRIMARY, intent.groupOf(ted2))
        assertEquals(SEARCH_GROUP_PRIMARY, intent.groupOf(series))
        // Prefix hits are good textual matches (D), not titles the user means.
        assertEquals(SEARCH_GROUP_TEXT, intent.groupOf(teddy))
        assertEquals(SEARCH_GROUP_TEXT, intent.groupOf(lasso))

        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            listOf(teddy, lasso, series, ted2, ted),
            "ted",
            intent
        ).map { it.id }
        assertEquals(listOf("ted-2012", "ted-2", "ted-2024"), ordered.take(3))
        assertEquals(setOf("teddy", "lasso"), ordered.drop(3).toSet())
    }

    @Test
    fun `same cast or director group ranks between franchise and textual matches`() {
        val intent = intent(
            query = "ted",
            primary = listOf(
                intentTitle("Ted", votes = 13_739, year = 2012, type = ContentType.MOVIE)
            ),
            sameCastOrCrew = listOf(
                intentTitle(
                    "A Million Ways to Die in the West",
                    votes = 3_121,
                    year = 2014,
                    type = ContentType.MOVIE
                )
            )
        )
        val ted = preview(id = "ted", name = "Ted", year = 2012, type = ContentType.MOVIE)
        val castWork = preview(
            id = "million",
            name = "A Million Ways to Die in the West",
            year = 2014,
            type = ContentType.MOVIE
        )
        val teddy = preview(id = "teddy", name = "Teddy", year = 2024)
        val weak = preview(id = "office", name = "The Office", year = 2005)

        assertEquals(SEARCH_GROUP_PRIMARY, intent.groupOf(ted))
        // Same cast/creator even though the title has nothing to do with "ted".
        assertEquals(SEARCH_GROUP_CAST_CREW, intent.groupOf(castWork))
        assertEquals(SEARCH_GROUP_TEXT, intent.groupOf(teddy))
        assertEquals(SEARCH_GROUP_WEAK, intent.groupOf(weak))

        val ordered = orderSearchResults(
            SearchSortMode.POPULARITY,
            listOf(weak, teddy, castWork, ted),
            "ted",
            intent
        ).map { it.id }
        assertEquals(listOf("ted", "million", "teddy", "office"), ordered)
    }

    @Test
    fun `fallback includes same cast or crew titles`() {
        val intent = intent(
            query = "ted",
            primary = listOf(intentTitle("Ted", year = 2012, type = ContentType.MOVIE)),
            related = listOf(intentTitle("Ted 2", year = 2015, type = ContentType.MOVIE)),
            sameCastOrCrew = listOf(
                intentTitle(
                    "A Million Ways to Die in the West",
                    year = 2014,
                    type = ContentType.MOVIE
                )
            ),
            isDirectLookup = true
        )

        val titles = intent.fallbackTitles(
            expansionKeys = emptySet(),
            maxTitles = 4,
            isPresent = { false }
        )

        assertEquals(
            listOf("Ted", "Ted 2", "A Million Ways to Die in the West"),
            titles.map { it.displayTitle }
        )
    }

    @Test
    fun `same cast alias matches a shortened addon title with the right year`() {
        val intent = intent(
            query = "ted",
            primary = listOf(intentTitle("ted", votes = 800, year = 2024)),
            sameCastOrCrew = listOf(
                intentTitle(
                    "ted: the animated series",
                    votes = 3,
                    year = 2026,
                    aliases = listOf("ted")
                )
            )
        )
        val animated = preview(id = "ted-2026", name = "ted", year = 2026)
        val wrongYear = preview(id = "ted-2025", name = "ted", year = 2025)
        val castWork = intent.sameCastOrCrew.first()

        // The shortened name is the same as the 2024 primary series: the loose
        // saga match keeps it in A (and the cast alias stops the namesake
        // filter from hiding it). If the addon used the full title instead, the
        // same work would land in C.
        assertEquals(SEARCH_GROUP_PRIMARY, intent.groupOf(animated))
        assertFalse(intent.isUnrelatedNamesake(animated))
        assertTrue(
            castWork.matchesNormalized(
                searchNormalizeTitle("ted"),
                animated,
                strict = true,
                itemYears = searchReleaseYears(animated)
            )
        )

        // A different year is not the same work: the alias does not match and
        // the item is filtered as an unrelated namesake of the 2024 series.
        assertFalse(
            castWork.matchesNormalized(
                searchNormalizeTitle("ted"),
                wrongYear,
                strict = true,
                itemYears = searchReleaseYears(wrongYear)
            )
        )
        assertTrue(intent.isUnrelatedNamesake(wrongYear))
    }

    @Test
    fun `confirmed saga continuations lead group D before more famous textual matches`() {
        val intent = intent(
            query = "la casa di",
            primary = listOf(intentTitle("La casa di carta", votes = 19873, year = 2017)),
            sameSaga = listOf(
                intentTitle("La casa di carta: Il fenomeno", votes = 1095, year = 2020, type = ContentType.MOVIE),
                intentTitle("La casa di carta: Corea", votes = 738, year = 2022)
            )
        )
        val anchor = preview(id = "carta", name = "La casa di carta", year = 2017, votes = 19873)
        val jack = preview(
            id = "jack",
            name = "La casa di Jack",
            year = 2018,
            votes = 3238,
            type = ContentType.MOVIE
        )
        val phenomenon = preview(
            id = "fenomeno",
            name = "La casa di carta: Il fenomeno",
            year = 2020,
            votes = 1095,
            type = ContentType.MOVIE
        )
        val korea = preview(id = "corea", name = "La casa di carta: Corea", year = 2022, votes = 738)

        val ordered = orderSearchResults(
            mode = SearchSortMode.POPULARITY,
            items = listOf(jack, korea, phenomenon, anchor),
            query = "la casa di",
            intent = intent
        )

        // A first, then the two confirmed continuations (more famous first),
        // then Jack: without the saga tie-break his 3238 votes would win D.
        assertEquals(listOf("carta", "fenomeno", "corea", "jack"), ordered.map { it.id })
    }

    @Test
    fun `title continuation needs the full anchor plus a real subtitle separator`() {
        assertTrue(searchIsTitleContinuation("La casa di carta", "La casa di carta: Corea"))
        assertTrue(searchIsTitleContinuation("La casa di carta", "La casa di carta: Il fenomeno"))
        assertTrue(searchIsTitleContinuation("La casa di carta", "La casa di carta - Corea"))
        // Shape alone is not proof: the same pattern matches unrelated namesakes.
        assertTrue(searchIsTitleContinuation("Wanted", "Wanted - Vivo o morto"))
        assertFalse(searchIsTitleContinuation("La casa di carta", "La casa di Jack"))
        assertFalse(searchIsTitleContinuation("House", "House of Cards"))
        assertFalse(searchIsTitleContinuation("Dexter", "Dexter's Laboratory"))
        assertFalse(searchIsTitleContinuation("Ant", "Ant-Man"))
    }

    @Test
    fun `confirmed saga proof rejects same genre namesakes`() {
        val anchor = SagaMetadata(
            networkIds = setOf(213),
            companyIds = setOf(100783),
            originalTitleKey = "la casa de papel"
        )
        val korea = SagaMetadata(
            networkIds = setOf(213),
            companyIds = setOf(11, 12, 13),
            originalTitleKey = "corea"
        )
        val phenomenon = SagaMetadata(companyIds = setOf(100783))
        val wanted = SagaMetadata(
            companyIds = setOf(33),
            originalTitleKey = "wanted dead or alive"
        )
        val taken = SagaMetadata(
            companyIds = setOf(34),
            originalTitleKey = "taken the search for sophie parker"
        )

        // Corea passes via Netflix, Il fenomeno via Vancouver Media.
        assertTrue(hasConfirmedSagaProof(anchor, korea))
        assertTrue(hasConfirmedSagaProof(anchor, phenomenon))
        // Same type/genre is not enough: different studio and original title.
        assertFalse(hasConfirmedSagaProof(anchor, wanted))
        assertFalse(hasConfirmedSagaProof(anchor, taken))
    }

    @Test
    fun `confirmed saga continuation leads weak band on a typo query`() {
        val intent = intent(
            query = "dextr",
            primary = listOf(intentTitle("Dexter", votes = 6130, year = 2006)),
            related = listOf(intentTitle("Dexter: New Blood", votes = 3000, year = 2021)),
            sameCastOrCrew = listOf(intentTitle("Friends", votes = 9000, year = 1994)),
            sameSaga = listOf(intentTitle("Dexter: Early Cuts", votes = 44, year = 2009)),
            typoAnchorTitle = "Dexter",
            isDirectLookup = true
        )
        val anchor = preview(id = "dexter", name = "Dexter", year = 2006, votes = 6130)
        val newBlood = preview(id = "new-blood", name = "Dexter: New Blood", year = 2021, votes = 3000)
        val friends = preview(id = "friends", name = "Friends", year = 1994, votes = 9000, type = ContentType.SERIES)
        val laboratory = preview(
            id = "laboratory",
            name = "Dexter's Laboratory",
            year = 1996,
            votes = 4500
        )
        val darkDefender = preview(
            id = "dark-defender",
            name = "Dexter: The Dark Defender",
            year = 2007,
            votes = 120
        )
        val earlyCuts = preview(
            id = "early-cuts",
            name = "Dexter: Early Cuts",
            year = 2009,
            votes = 44
        )

        val ordered = orderSearchResults(
            mode = SearchSortMode.POPULARITY,
            items = listOf(laboratory, darkDefender, earlyCuts, friends, newBlood, anchor),
            query = "dextr",
            intent = intent
        )

        // A, B, C keep their bands; Early Cuts (confirmed saga, in E because of
        // the typo) leads the weak matches ahead of the far more famous
        // "Dexter's Laboratory" and "Dexter: The Dark Defender".
        assertEquals(
            listOf("dexter", "new-blood", "friends", "early-cuts", "laboratory", "dark-defender"),
            ordered.map { it.id }
        )
    }

    private fun intentCandidate(
        id: Int,
        mediaType: String,
        title: String,
        year: Int?,
        votes: Int,
        quality: Int
    ): IntentCandidate = IntentCandidate(
        tmdbId = id,
        mediaType = mediaType,
        title = title,
        originalTitle = null,
        year = year,
        votes = votes,
        quality = quality
    )

    private fun intent(
        query: String,
        primary: List<SearchIntentTitle> = emptyList(),
        related: List<SearchIntentTitle> = emptyList(),
        sameCastOrCrew: List<SearchIntentTitle> = emptyList(),
        sameSaga: List<SearchIntentTitle> = emptyList(),
        fameByTitle: Map<String, Int> = emptyMap(),
        typoAnchorTitle: String? = null,
        isDirectLookup: Boolean = false
    ): SearchIntent = SearchIntent(
        query = query,
        primary = primary,
        related = related,
        sameCastOrCrew = sameCastOrCrew,
        sameSaga = sameSaga,
        expansionQueries = emptyList(),
        fameByTitle = fameByTitle,
        typoAnchorTitle = typoAnchorTitle,
        isDirectLookup = isDirectLookup
    )

    private fun intentTitle(
        name: String,
        votes: Int = 0,
        year: Int? = null,
        type: ContentType = ContentType.SERIES,
        aliases: List<String> = emptyList()
    ): SearchIntentTitle = SearchIntentTitle(
        displayTitle = name,
        displayNormalized = searchNormalizeTitle(name),
        aliases = aliases.map { searchNormalizeTitle(it) },
        year = year,
        type = type,
        fame = votes
    )

    private fun preview(
        id: String,
        name: String,
        rating: Float? = null,
        year: Int? = null,
        released: String? = null,
        releaseInfo: String? = null,
        votes: Int? = null,
        type: ContentType = ContentType.SERIES
    ): MetaPreview = MetaPreview(
        id = id,
        type = type,
        name = name,
        poster = "https://img.test/$id.jpg",
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = releaseInfo ?: year?.toString(),
        imdbRating = rating,
        genres = emptyList(),
        released = released ?: year?.let { "$it-01-01" },
        voteCount = votes
    )
}
