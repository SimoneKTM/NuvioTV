package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.LocalFocusPrimeRail
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.components.EmptyScreenState
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizedContentType
import com.nuvio.tv.ui.util.localizedGenreLabel

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.FilterChipDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

private val DISCOVER_TYPE_ORDER = listOf("movie", "tv", "anime", "altro")

/**
 * "Catalogo Completo": la schermata Scopri con la veste del prototipo.
 * In alto le due card (visioni e raccolte personali), poi la scelta
 * Film / Serie TV e l'elenco di tutti i cataloghi reali di quel tipo.
 * Il Genere resta disponibile come filtro secondario sopra la griglia.
 */
@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverSection(
    uiState: SearchUiState,
    posterCardStyle: PosterCardStyle,
    watchedMovieIds: Set<String> = emptySet(),
    watchedSeriesIds: Set<String> = emptySet(),
    showBuiltInHeader: Boolean = true,
    onNavigateToDetail: (String, String, String) -> Unit,
    onItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    onOpenLibrary: () -> Unit = {},
    onEvent: (SearchEvent) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val discoverCatalogs = uiState.discoverCatalogs
    val selectedType = uiState.selectedDiscoverType
    val selectedCatalogKey = uiState.selectedDiscoverCatalogKey
    val selectedGenre = uiState.selectedDiscoverGenre
    val results = uiState.discoverResults
    val context = LocalContext.current
    // Ingresso nel rail da Scopri: come nella griglia di Cerca, SINISTRA
    // dalla prima colonna (o dalla card Raccolte Personali) aggancia il rail.
    val focusPrimeRail = LocalFocusPrimeRail.current

    val availableTypes = remember(discoverCatalogs) {
        discoverCatalogs
            .map { it.type }
            .distinct()
            .sortedBy { type ->
                DISCOVER_TYPE_ORDER.indexOf(type).let { if (it >= 0) it else Int.MAX_VALUE }
            }
    }
    val catalogsForType = remember(discoverCatalogs, selectedType) {
        discoverCatalogs.filter { it.type == selectedType }
    }
    val selectedCatalog = discoverCatalogs.find { it.key == selectedCatalogKey }
    val availableGenres = uiState.discoverAvailableGenres
    val duplicatedCatalogNames = remember(catalogsForType) {
        catalogsForType
            .groupingBy { it.catalogName }
            .eachCount()
            .filterValues { count -> count > 1 }
            .keys
    }

    val gridState = rememberLazyGridState()
    val collectionsFocusRequester = remember { FocusRequester() }
    val firstTypeFocusRequester = remember { FocusRequester() }
    var collectionsFocused by remember { mutableStateOf(false) }
    // Header della griglia: hero (0), filtro tipo (1), cataloghi (2),
    // generi (3, solo se presenti), sottotitolo catalogo (3 o 4), poi i risultati.
    val resultsStartIndex = if (availableGenres.isNotEmpty()) 5 else 4

    // Frecce direzionali esplicite per le pillole: il focus search geometrico
    // salta le righe "corte" dei FlowRow (Crunchyroll, la riga Famiglia...,
    // la riga Film TV...) quando la pillola di partenza è spostata a destra.
    val typeKeys = availableTypes
    val typeFocusRequesters = remember(availableTypes) {
        availableTypes.mapIndexed { index, type ->
            type to if (index == 0) firstTypeFocusRequester else FocusRequester()
        }.toMap()
    }
    val typeBounds = remember(availableTypes) { mutableMapOf<String, Rect>() }
    val catalogKeys = remember(catalogsForType) { catalogsForType.map { it.key } }
    val catalogFocusRequesters = remember(catalogsForType) {
        catalogsForType.associate { it.key to FocusRequester() }
    }
    val catalogBounds = remember(catalogsForType) { mutableMapOf<String, Rect>() }
    val genreOptions = remember(availableGenres) { listOf<String?>(null) + availableGenres }
    val genreKeys = remember(genreOptions) { genreOptions.indices.map { it.toString() } }
    val genreFocusRequesters = remember(genreOptions) {
        genreOptions.indices.associate { it.toString() to FocusRequester() }
    }
    val genreBounds = remember(genreOptions) { mutableMapOf<String, Rect>() }

    // Il primo fuoco va sulla card "Raccolte Personali": è l'unico elemento
    // interattivo della riga in alto e da lì si scende su Film / Serie TV.
    // Se la griglia riparte da una posizione salvata più in basso, la card in
    // cima non è composta e il focus non può agganciarla: prima si torna in cima.
    LaunchedEffect(Unit) {
        runCatching { gridState.scrollToItem(0) }
        var attempt = 0
        while (attempt < 30 && !collectionsFocused) {
            withFrameNanos { }
            val requested = runCatching { collectionsFocusRequester.requestFocus() }
                .getOrDefault(false)
            withFrameNanos { }
            if (requested || collectionsFocused) break
            attempt++
            delay(40)
        }
    }

    // Un solo effetto sorveglia il fondo della griglia: prima ogni card vicina
    // al fondo lanciava il proprio LoadMore nello stesso frame, moltiplicando
    // le richieste per la stessa pagina.
    LaunchedEffect(
        gridState,
        results.size,
        uiState.discoverHasMore,
        uiState.discoverLoadingMore,
        uiState.discoverLoadMoreError
    ) {
        if (results.isEmpty() || !uiState.discoverHasMore || uiState.discoverLoadingMore ||
            uiState.discoverLoadMoreError
        ) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val layoutInfo = gridState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            layoutInfo.totalItemsCount > 0 &&
                lastVisibleIndex >= layoutInfo.totalItemsCount - 6
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd) {
                    onEvent(SearchEvent.LoadMoreDiscoverResults)
                }
            }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = posterCardStyle.width),
        state = gridState,
        contentPadding = PaddingValues(
            start = NuvioTheme.spacing.xxxl,
            end = NuvioTheme.spacing.xxxl,
            top = NuvioTheme.spacing.sm,
            bottom = 96.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
        modifier = modifier
            .fillMaxSize()
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
            ) {
                WatchedHeroCard(
                    modifier = Modifier.weight(1.9f),
                    movieCount = watchedMovieIds.size,
                    seriesCount = watchedSeriesIds.size
                )
                CollectionsHeroCard(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (focusPrimeRail != null) {
                                // SINISTRA dalla card (la card a sinistra non è
                                // focusabile) entra nel rail sulla lente di Cerca.
                                Modifier.onPreviewKeyEvent { keyEvent ->
                                    if (keyEvent.type == KeyEventType.KeyDown &&
                                        keyEvent.key == Key.DirectionLeft
                                    ) {
                                        focusPrimeRail()
                                        true
                                    } else {
                                        false
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                        .focusRequester(collectionsFocusRequester)
                        .onFocusChanged { collectionsFocused = it.isFocused }
                        .then(
                            if (availableTypes.isNotEmpty()) {
                                // Dal telecomando, GIÙ dalla card deve portare alle
                                // pillole Film / Serie TV, non ai cataloghi più in basso.
                                Modifier.focusProperties { down = firstTypeFocusRequester }
                            } else {
                                Modifier
                            }
                        ),
                    onClick = onOpenLibrary
                )
            }
        }

        if (discoverCatalogs.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (uiState.discoverInitialized) {
                        EmptyScreenState(
                            title = stringResource(R.string.discover_empty_no_content_title),
                            subtitle = stringResource(R.string.discover_empty_no_content_subtitle),
                            icon = Icons.Default.Explore
                        )
                    } else {
                        LoadingIndicator()
                    }
                }
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                    Text(
                        text = stringResource(R.string.discover_filter_section),
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.colors.TextTertiary
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        availableTypes.forEach { type ->
                            val key = type
                            DiscoverChoiceChip(
                                label = localizedContentType(context, type),
                                selected = type == selectedType,
                                onClick = { onEvent(SearchEvent.DiscoverTypeChanged(type)) },
                                modifier = Modifier
                                    .focusRequester(typeFocusRequesters.getValue(key))
                                    .onGloballyPositioned { typeBounds[key] = it.boundsInWindow() }
                                    .onPreviewKeyEvent { keyEvent ->
                                        handleChipKey(
                                            keyEvent = keyEvent,
                                            currentKey = key,
                                            keys = typeKeys,
                                            bounds = typeBounds,
                                            requesters = typeFocusRequesters,
                                            onUpBoundary = {
                                                runCatching { collectionsFocusRequester.requestFocus() }
                                                    .getOrDefault(false)
                                            },
                                            onDownBoundary = { rect ->
                                                if (catalogKeys.isNotEmpty()) {
                                                    focusChipRowEdge(
                                                        fromRect = rect,
                                                        keys = catalogKeys,
                                                        bounds = catalogBounds,
                                                        requesters = catalogFocusRequesters,
                                                        lastRow = false
                                                    )
                                                } else if (genreKeys.isNotEmpty()) {
                                                    focusChipRowEdge(
                                                        fromRect = rect,
                                                        keys = genreKeys,
                                                        bounds = genreBounds,
                                                        requesters = genreFocusRequesters,
                                                        lastRow = false
                                                    )
                                                } else {
                                                    false
                                                }
                                            }
                                        )
                                    }
                            )
                        }
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.discover_catalog_list_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = NuvioTheme.colors.TextTertiary
                        )
                        Text(
                            text = stringResource(
                                R.string.discover_catalog_list_count,
                                catalogsForType.size
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = NuvioTheme.colors.TextTertiary
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                    ) {
                        catalogsForType.forEach { catalog ->
                            val key = catalog.key
                            DiscoverCatalogChip(
                                label = if (catalog.catalogName in duplicatedCatalogNames) {
                                    "${catalog.catalogName} · ${catalog.addonName}"
                                } else {
                                    catalog.catalogName
                                },
                                selected = catalog.key == selectedCatalogKey,
                                onClick = {
                                    onEvent(SearchEvent.DiscoverCatalogChanged(catalog.key))
                                },
                                modifier = Modifier
                                    .focusRequester(catalogFocusRequesters.getValue(key))
                                    .onGloballyPositioned { catalogBounds[key] = it.boundsInWindow() }
                                    .onPreviewKeyEvent { keyEvent ->
                                        handleChipKey(
                                            keyEvent = keyEvent,
                                            currentKey = key,
                                            keys = catalogKeys,
                                            bounds = catalogBounds,
                                            requesters = catalogFocusRequesters,
                                            onUpBoundary = { rect ->
                                                if (typeKeys.isNotEmpty()) {
                                                    focusChipRowEdge(
                                                        fromRect = rect,
                                                        keys = typeKeys,
                                                        bounds = typeBounds,
                                                        requesters = typeFocusRequesters,
                                                        lastRow = false
                                                    )
                                                } else {
                                                    false
                                                }
                                            },
                                            onDownBoundary = { rect ->
                                                if (genreKeys.isNotEmpty()) {
                                                    focusChipRowEdge(
                                                        fromRect = rect,
                                                        keys = genreKeys,
                                                        bounds = genreBounds,
                                                        requesters = genreFocusRequesters,
                                                        lastRow = false
                                                    )
                                                } else {
                                                    false
                                                }
                                            }
                                        )
                                    }
                            )
                        }
                    }
                }
            }

            if (availableGenres.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                        Text(
                            text = stringResource(R.string.discover_filter_genre),
                            style = MaterialTheme.typography.labelLarge,
                            color = NuvioTheme.colors.TextTertiary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                        ) {
                            genreOptions.forEachIndexed { index, genre ->
                                val key = index.toString()
                                DiscoverChoiceChip(
                                    label = if (genre == null) {
                                        stringResource(R.string.discover_genre_all)
                                    } else {
                                        localizedGenreLabel(context, genre)
                                    },
                                    selected = selectedGenre == genre,
                                    onClick = {
                                        onEvent(SearchEvent.DiscoverGenreChanged(genre))
                                    },
                                    modifier = Modifier
                                        .focusRequester(genreFocusRequesters.getValue(key))
                                        .onGloballyPositioned { genreBounds[key] = it.boundsInWindow() }
                                        .onPreviewKeyEvent { keyEvent ->
                                            handleChipKey(
                                                keyEvent = keyEvent,
                                                currentKey = key,
                                                keys = genreKeys,
                                                bounds = genreBounds,
                                                requesters = genreFocusRequesters,
                                                onUpBoundary = { rect ->
                                                    if (catalogKeys.isNotEmpty()) {
                                                        focusChipRowEdge(
                                                            fromRect = rect,
                                                            keys = catalogKeys,
                                                            bounds = catalogBounds,
                                                            requesters = catalogFocusRequesters,
                                                            lastRow = true
                                                        )
                                                    } else if (typeKeys.isNotEmpty()) {
                                                        focusChipRowEdge(
                                                            fromRect = rect,
                                                            keys = typeKeys,
                                                            bounds = typeBounds,
                                                            requesters = typeFocusRequesters,
                                                            lastRow = true
                                                        )
                                                    } else {
                                                        false
                                                    }
                                                },
                                                onDownBoundary = { false }
                                            )
                                        }
                                )
                            }
                        }
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = buildString {
                        append(
                            selectedCatalog?.catalogName
                                ?: stringResource(R.string.discover_select_catalog)
                        )
                        append(" · ")
                        if (selectedGenre != null) {
                            append(localizedGenreLabel(context, selectedGenre))
                        } else {
                            append(localizedContentType(context, selectedType))
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary
                )
            }

            when {
                uiState.discoverLoading && results.isEmpty() -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(240.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            LoadingIndicator()
                        }
                    }
                }

                results.isEmpty() && !uiState.discoverLoading -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyScreenState(
                            title = stringResource(R.string.discover_empty_no_content_title),
                            subtitle = stringResource(R.string.discover_empty_no_content_subtitle),
                            icon = Icons.Default.Explore
                        )
                    }
                }

                else -> {
                    itemsIndexed(
                        items = results,
                        key = { _, item -> "${item.apiType}:${item.id}" }
                    ) { index, item ->
                        val gridIndex = resultsStartIndex + index
                        var cardWindowRect by remember { mutableStateOf(Rect.Zero) }
                        GridContentCard(
                            item = item,
                            onClick = {
                                onNavigateToDetail(
                                    item.id,
                                    item.apiType,
                                    item.sourceAddonBaseUrl ?: ""
                                )
                            },
                            onLongPress = {
                                onItemLongPress(item, item.sourceAddonBaseUrl ?: "")
                            },
                            posterCardStyle = posterCardStyle,
                            isWatched = item.isWatchedIn(watchedMovieIds, watchedSeriesIds),
                            modifier = Modifier
                                .width(posterCardStyle.width)
                                .onGloballyPositioned { cardWindowRect = it.boundsInWindow() }
                                .onPreviewKeyEvent { keyEvent ->
                                    if (keyEvent.type != KeyEventType.KeyDown) {
                                        return@onPreviewKeyEvent false
                                    }
                                    when (keyEvent.key) {
                                        Key.DirectionLeft -> {
                                            // Come nella griglia di Cerca: SINISTRA
                                            // dalla prima colonna entra nel rail sulla
                                            // lente; nelle altre colonne resta il
                                            // normale spostamento geometrico.
                                            val primeRail = focusPrimeRail
                                            if (primeRail == null) {
                                                false
                                            } else {
                                                val itemInfo = gridState.layoutInfo
                                                    .visibleItemsInfo
                                                    .firstOrNull { it.index == gridIndex }
                                                val hasLeftSibling = itemInfo != null &&
                                                    gridState.layoutInfo.visibleItemsInfo.any { other ->
                                                        other.index != gridIndex &&
                                                            other.offset.y == itemInfo.offset.y &&
                                                            other.offset.x < itemInfo.offset.x
                                                    }
                                                if (itemInfo != null && !hasLeftSibling) {
                                                    primeRail()
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                        }
                                        Key.DirectionUp -> {
                                            // Dalla prima riga di risultati SU va
                                            // sull'ultima riga di pillole (Film TV /
                                            // Thriller / Western, o Crunchyroll se non
                                            // ci sono generi), senza saltarla.
                                            val visible = gridState.layoutInfo.visibleItemsInfo
                                            val itemInfo = visible.firstOrNull { it.index == gridIndex }
                                            if (itemInfo == null) {
                                                false
                                            } else {
                                                val columns = visible.count { other ->
                                                    other.index >= resultsStartIndex &&
                                                        other.offset.y == itemInfo.offset.y
                                                }
                                                val firstResultsRow = columns > 0 &&
                                                    gridIndex - columns < resultsStartIndex
                                                if (!firstResultsRow) {
                                                    false
                                                } else {
                                                    val useGenres = genreKeys.isNotEmpty()
                                                    val targetKeys =
                                                        if (useGenres) genreKeys else catalogKeys
                                                    val targetBounds =
                                                        if (useGenres) genreBounds else catalogBounds
                                                    val targetRequesters =
                                                        if (useGenres) genreFocusRequesters else catalogFocusRequesters
                                                    if (targetKeys.isEmpty() || cardWindowRect == Rect.Zero) {
                                                        false
                                                    } else {
                                                        focusChipRowEdge(
                                                            fromRect = cardWindowRect,
                                                            keys = targetKeys,
                                                            bounds = targetBounds,
                                                            requesters = targetRequesters,
                                                            lastRow = true
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        else -> false
                                    }
                                }
                        )
                    }

                    if (uiState.discoverLoadingMore) {
                        item {
                            Box(
                                modifier = Modifier
                                    .width(posterCardStyle.width)
                                    .height(posterCardStyle.height),
                                contentAlignment = Alignment.Center
                            ) {
                                LoadingIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }

                    if (uiState.discoverLoadMoreError) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.discover_load_more_error),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NuvioTheme.colors.TextTertiary
                                )
                                DiscoverChoiceChip(
                                    label = stringResource(R.string.action_retry),
                                    selected = false,
                                    onClick = {
                                        onEvent(SearchEvent.RetryDiscoverLoadMore)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun WatchedHeroCard(
    modifier: Modifier = Modifier,
    movieCount: Int,
    seriesCount: Int
) {
    val shape = RoundedCornerShape(20.dp)
    val total = movieCount + seriesCount

    Box(
        modifier = modifier
            .height(156.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        NuvioTheme.colors.Secondary.copy(alpha = 0.34f),
                        NuvioTheme.colors.BackgroundCard
                    )
                )
            )
    ) {
        Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = NuvioTheme.spacing.xxl)
                .size(84.dp)
                .alpha(0.10f),
            tint = NuvioTheme.colors.TextPrimary
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(NuvioTheme.spacing.xl),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = NuvioTheme.colors.Secondary
                )
                Text(
                    text = stringResource(R.string.discover_watched_card_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                Text(
                    text = stringResource(R.string.discover_watched_card_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (total == 0) {
                        stringResource(R.string.discover_watched_card_empty)
                    } else {
                        stringResource(
                            R.string.discover_watched_card_stats,
                            movieCount,
                            seriesCount
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CollectionsHeroCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)

    Card(
        onClick = onClick,
        modifier = modifier
            .height(156.dp)
            .onFocusChanged { isFocused = it.isFocused },
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                shape = shape
            ),
            focusedBorder = Border(
                border = BorderStroke(2.dp, NuvioTheme.colors.FocusRing),
                shape = shape
            )
        ),
        scale = CardDefaults.scale(focusedScale = 1.01f, pressedScale = 0.99f)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                NuvioTheme.colors.Background.copy(alpha = 0.90f),
                                NuvioTheme.colors.Background.copy(alpha = 0.32f)
                            )
                        )
                    )
            )
            Icon(
                imageVector = Icons.Default.Collections,
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = NuvioTheme.spacing.lg, end = NuvioTheme.spacing.xl)
                    .size(64.dp)
                    .alpha(if (isFocused) 0.22f else 0.10f),
                tint = NuvioTheme.colors.Secondary
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(NuvioTheme.spacing.xl),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                ) {
                    Icon(
                        imageVector = Icons.Default.Collections,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = NuvioTheme.colors.Secondary
                    )
                    Text(
                        text = stringResource(R.string.discover_collections_card_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                    Text(
                        text = stringResource(R.string.discover_collections_card_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.discover_collections_card_action),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
            }
        }
    }
}

private fun KeyEvent.chipDirection(): FocusDirection? = when (key) {
    Key.DirectionLeft -> FocusDirection.Left
    Key.DirectionRight -> FocusDirection.Right
    Key.DirectionUp -> FocusDirection.Up
    Key.DirectionDown -> FocusDirection.Down
    else -> null
}

/** Raggruppa le pillole misurate in righe visive ordinate da sinistra a destra. */
private fun <K> chipRows(keys: List<K>, bounds: Map<K, Rect>): List<List<K>> {
    val measured = keys.mapNotNull { key -> bounds[key]?.let { key to it } }
    if (measured.isEmpty()) return emptyList()
    val sorted = measured.sortedWith(compareBy({ it.second.top }, { it.second.left }))
    val rows = mutableListOf<MutableList<K>>()
    var rowTop = Float.NaN
    var rowHeight = 0f
    for ((key, rect) in sorted) {
        if (rows.isEmpty() || kotlin.math.abs(rect.top - rowTop) > rowHeight / 2f) {
            rows.add(mutableListOf(key))
            rowTop = rect.top
            rowHeight = rect.height
        } else {
            rows.last().add(key)
            rowHeight = maxOf(rowHeight, rect.height)
        }
    }
    return rows.map { row -> row.sortedBy { bounds[it]?.left ?: Float.MAX_VALUE } }
}

private fun <K> nearestKeyInRow(row: List<K>, from: Rect, bounds: Map<K, Rect>): K? {
    val targetX = from.center.x
    return row.minByOrNull { key ->
        kotlin.math.abs((bounds[key]?.center?.x ?: targetX) - targetX)
    }
}

private fun <K> requestChipFocus(key: K?, requesters: Map<K, FocusRequester>): Boolean {
    if (key == null) return false
    val requester = requesters[key] ?: return false
    return runCatching { requester.requestFocus() }.getOrDefault(false)
}

/**
 * Sposta il focus di una pillola nella direzione indicata restando nel gruppo
 * (tipo, cataloghi o generi). Su/giù scelgono la riga immediatamente adiacente
 * (anche se "corta", come Crunchyroll o Film TV/Thriller/Western) e la pillola
 * più vicina in orizzontale; destra/sinistra scorrono in ordine di lettura.
 */
private fun <K> moveChipFocus(
    currentKey: K,
    direction: FocusDirection,
    keys: List<K>,
    bounds: Map<K, Rect>,
    requesters: Map<K, FocusRequester>
): Boolean {
    val rows = chipRows(keys, bounds)
    val rowIndex = rows.indexOfFirst { it.contains(currentKey) }
    if (rowIndex < 0) return false
    val row = rows[rowIndex]
    val columnIndex = row.indexOf(currentKey)
    val currentRect = bounds[currentKey] ?: return false
    val target = when (direction) {
        FocusDirection.Left -> when {
            columnIndex > 0 -> row[columnIndex - 1]
            rowIndex > 0 -> rows[rowIndex - 1].last()
            else -> null
        }
        FocusDirection.Right -> when {
            columnIndex < row.lastIndex -> row[columnIndex + 1]
            rowIndex < rows.lastIndex -> rows[rowIndex + 1].first()
            else -> null
        }
        FocusDirection.Up -> if (rowIndex > 0) {
            nearestKeyInRow(rows[rowIndex - 1], currentRect, bounds)
        } else {
            null
        }
        FocusDirection.Down -> if (rowIndex < rows.lastIndex) {
            nearestKeyInRow(rows[rowIndex + 1], currentRect, bounds)
        } else {
            null
        }
        else -> null
    }
    return requestChipFocus(target, requesters)
}

private fun <K> focusChipRowEdge(
    fromRect: Rect,
    keys: List<K>,
    bounds: Map<K, Rect>,
    requesters: Map<K, FocusRequester>,
    lastRow: Boolean
): Boolean {
    val rows = chipRows(keys, bounds)
    val row = if (lastRow) rows.lastOrNull() else rows.firstOrNull()
    val target = row?.let { nearestKeyInRow(it, fromRect, bounds) }
    return requestChipFocus(target, requesters)
}

private fun <K> isLastChipInReadingOrder(
    key: K,
    keys: List<K>,
    bounds: Map<K, Rect>
): Boolean = chipRows(keys, bounds).lastOrNull()?.lastOrNull() == key

/**
 * Gestisce le frecce su una pillola. Ai bordi del gruppo chiama i callback
 * (es. giù dall'ultima riga di cataloghi passa alla prima riga di generi).
 * SINISTRA sulla prima pillola in assoluto non viene consumata, così il focus
 * search può entrare nel rail; DESTRA sull'ultima viene consumata per evitare
 * salti imprevedibili.
 */
private fun <K> handleChipKey(
    keyEvent: KeyEvent,
    currentKey: K,
    keys: List<K>,
    bounds: Map<K, Rect>,
    requesters: Map<K, FocusRequester>,
    onUpBoundary: (Rect) -> Boolean,
    onDownBoundary: (Rect) -> Boolean
): Boolean {
    if (keyEvent.type != KeyEventType.KeyDown) return false
    val direction = keyEvent.chipDirection() ?: return false
    val rect = bounds[currentKey] ?: return false
    return when (direction) {
        FocusDirection.Left -> moveChipFocus(currentKey, direction, keys, bounds, requesters)
        FocusDirection.Right -> {
            moveChipFocus(currentKey, direction, keys, bounds, requesters) ||
                isLastChipInReadingOrder(currentKey, keys, bounds)
        }
        FocusDirection.Up -> {
            moveChipFocus(currentKey, direction, keys, bounds, requesters) ||
                onUpBoundary(rect)
        }
        FocusDirection.Down -> {
            moveChipFocus(currentKey, direction, keys, bounds, requesters) ||
                onDownBoundary(rect)
        }
        else -> false
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DiscoverChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val chipShape = RoundedCornerShape(NuvioTheme.radii.full)

    DiscoverChipFocusRing(focused = focused) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            modifier = modifier.onFocusChanged { focused = it.isFocused },
            colors = FilterChipDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                focusedContainerColor = NuvioTheme.colors.BackgroundCard,
                selectedContainerColor = NuvioTheme.colors.Secondary,
                focusedSelectedContainerColor = NuvioTheme.colors.Secondary,
                contentColor = NuvioTheme.colors.TextSecondary,
                focusedContentColor = NuvioTheme.colors.TextPrimary,
                selectedContentColor = NuvioTheme.colors.OnSecondary,
                focusedSelectedContentColor = NuvioTheme.colors.OnSecondary
            ),
            border = FilterChipDefaults.border(
                border = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                    shape = chipShape
                ),
                focusedBorder = Border.None,
                selectedBorder = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Secondary),
                    shape = chipShape
                ),
                focusedSelectedBorder = Border.None
            ),
            shape = FilterChipDefaults.shape(shape = chipShape)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = if (focused || selected) {
                            NuvioTheme.colors.OnSecondary
                        } else {
                            NuvioTheme.colors.TextSecondary
                        },
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DiscoverCatalogChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val chipShape = RoundedCornerShape(NuvioTheme.radii.full)

    DiscoverChipFocusRing(focused = focused) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            modifier = modifier
                .widthIn(max = 360.dp)
                .onFocusChanged { focused = it.isFocused },
            colors = FilterChipDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                focusedContainerColor = NuvioTheme.colors.BackgroundCard,
                selectedContainerColor = NuvioTheme.colors.Secondary,
                focusedSelectedContainerColor = NuvioTheme.colors.Secondary,
                contentColor = NuvioTheme.colors.TextPrimary,
                focusedContentColor = NuvioTheme.colors.TextPrimary,
                selectedContentColor = NuvioTheme.colors.OnSecondary,
                focusedSelectedContentColor = NuvioTheme.colors.OnSecondary
            ),
            border = FilterChipDefaults.border(
                border = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                    shape = chipShape
                ),
                focusedBorder = Border.None,
                selectedBorder = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Secondary),
                    shape = chipShape
                ),
                focusedSelectedBorder = Border.None
            ),
            shape = FilterChipDefaults.shape(shape = chipShape)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = if (focused || selected) {
                            NuvioTheme.colors.OnSecondary
                        } else {
                            NuvioTheme.colors.TextSecondary
                        },
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Anello di focus esterno alle pillole (tipo, cataloghi, generi): il bordo
 * interno da solo non si distingue quando la pillola è già selezionata e ha
 * lo stesso riempimento accent (es. tema White: bianco su bianco).
 * L'anello bianco resta staccato dal riempimento da uno spiraglio scuro,
 * così il focus è visibile sia su selezionati sia su non selezionati.
 */
@Composable
private fun DiscoverChipFocusRing(
    focused: Boolean,
    content: @Composable () -> Unit
) {
    val ringColor = NuvioTheme.colors.FocusRing
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        label = "discoverChipFocusScale"
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                if (!focused) return@drawBehind
                val stroke = 3.dp.toPx()
                val gap = 3.dp.toPx()
                val inset = gap + stroke / 2f
                drawRoundRect(
                    color = ringColor,
                    topLeft = Offset(-inset, -inset),
                    size = Size(size.width + inset * 2f, size.height + inset * 2f),
                    cornerRadius = CornerRadius(size.height / 2f + inset),
                    style = Stroke(width = stroke)
                )
            },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

private fun MetaPreview.isWatchedIn(
    watchedMovieIds: Set<String>,
    watchedSeriesIds: Set<String>
): Boolean {
    val isSeries = apiType.equals("series", ignoreCase = true) ||
        apiType.equals("tv", ignoreCase = true) ||
        apiType.equals("anime", ignoreCase = true)
    return if (isSeries) id in watchedSeriesIds else id in watchedMovieIds
}
