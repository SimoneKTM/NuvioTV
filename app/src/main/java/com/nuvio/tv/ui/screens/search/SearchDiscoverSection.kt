package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.components.EmptyScreenState
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizedContentType
import com.nuvio.tv.ui.util.localizedGenreLabel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Catalogo Completo": la schermata Discover riorganizzata per la TV.
 *
 * Tutte le sezioni usano dati già presenti nell'app:
 *  - i cataloghi degli addon installati (griglia, filtri, rail);
 *  - il genere "Documentario" dichiarato dai cataloghi;
 *  - le collezioni dell'utente;
 *  - la cronologia dei titoli visti.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun DiscoverSection(
    uiState: SearchUiState,
    posterCardStyle: PosterCardStyle,
    watchedMovieIds: Set<String> = emptySet(),
    watchedSeriesIds: Set<String> = emptySet(),
    collections: List<Collection> = emptyList(),
    showBuiltInHeader: Boolean = true,
    onNavigateToDetail: (String, String, String) -> Unit,
    onItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    onCreateCollection: () -> Unit = {},
    onEvent: (SearchEvent) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val discoverCatalogs = uiState.discoverCatalogs
    val selectedType = uiState.selectedDiscoverType
    val selectedCatalogKey = uiState.selectedDiscoverCatalogKey
    val selectedGenre = uiState.selectedDiscoverGenre
    val selectedCatalog = discoverCatalogs.find { it.key == selectedCatalogKey }
    val previewRails = uiState.discoverPreviewRails
    val results = uiState.discoverResults

    val newReleasesCatalog = remember(discoverCatalogs) {
        findNewReleasesCatalog(discoverCatalogs)
    }
    val documentaryTarget = remember(discoverCatalogs, selectedCatalogKey) {
        findDocumentaryTarget(discoverCatalogs, selectedCatalog)
    }
    val documentarySelected = selectedGenre?.let(::isDocumentaryGenre) == true
    val newReleasesSelected =
        selectedCatalog?.key == newReleasesCatalog?.key && selectedGenre == null
    val seriesSelected = !documentarySelected && !newReleasesSelected && selectedType == "tv"
    val moviesSelected = !documentarySelected && !newReleasesSelected && selectedType == "movie"

    val headerItemCount = 1
    val collectionRailItemIndex = headerItemCount + 2 + previewRails.size
    val yourCatalogItemIndex = collectionRailItemIndex + 1

    val gridState = rememberLazyGridState()
    val coroutineScope = rememberCoroutineScope()
    val heroFocusRequester = remember { FocusRequester() }
    val pillsFocusRequester = remember { FocusRequester() }
    val collectionsRailFocusRequester = remember { FocusRequester() }
    val resultsFocusRequester = remember { FocusRequester() }
    var firstResultFocusToken by remember { mutableStateOf(0) }
    var focusInside by remember { mutableStateOf(false) }
    var initialFocusDone by rememberSaveable { mutableStateOf(false) }

    // Primo fuoco sulla card in alto: chiedere subito il focus su una pillola
    // faceva scorrere la griglia e sparire il titolo. Il retry copre i primi
    // frame in cui la card non è ancora agganciata al focus system e sovrascrive
    // l'eventuale focus iniziale della sidebar.
    LaunchedEffect(Unit) {
        if (initialFocusDone) return@LaunchedEffect
        var attempt = 0
        while (attempt < 12 && !focusInside) {
            withFrameNanos { }
            runCatching { heroFocusRequester.requestFocus() }
            withFrameNanos { }
            attempt++
            if (!focusInside) delay(40)
        }
        if (focusInside) {
            initialFocusDone = true
        }
    }

    if (discoverCatalogs.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = NuvioTheme.spacing.xxxl),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            if (showBuiltInHeader) {
                CatalogHeader()
            } else {
                CatalogHeader(showSubtitle = false)
            }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (uiState.discoverInitialized) {
                    EmptyScreenState(
                        title = stringResource(R.string.discover_empty_no_content_title),
                        subtitle = stringResource(R.string.discover_empty_no_content_subtitle)
                    )
                } else {
                    LoadingIndicator()
                }
            }
        }
        return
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
            .onFocusChanged { focusInside = it.hasFocus }
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            CatalogHeader(showSubtitle = showBuiltInHeader)
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(156.dp),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
            ) {
                WatchedHeroCard(
                    modifier = Modifier.weight(1f),
                    movieCount = watchedMovieIds.size,
                    seriesCount = watchedSeriesIds.size,
                    recentWatched = uiState.discoverRecentWatched
                )
                CollectionsHeroCard(
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(heroFocusRequester)
                        .focusProperties { down = pillsFocusRequester },
                    collections = collections,
                    onClick = {
                        coroutineScope.launch {
                            runCatching {
                                gridState.animateScrollToItem(collectionRailItemIndex)
                            }
                            withFrameNanos { }
                            runCatching {
                                collectionsRailFocusRequester.requestFocus()
                            }
                        }
                    }
                )
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                Text(
                    text = stringResource(R.string.discover_filter_section),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextTertiary
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                    contentPadding = PaddingValues(vertical = NuvioTheme.spacing.xs)
                ) {
                    item {
                        DiscoverFilterPill(
                            modifier = Modifier.focusRequester(pillsFocusRequester),
                            label = stringResource(R.string.discover_filter_movies),
                            selected = moviesSelected,
                            onClick = { onEvent(SearchEvent.DiscoverTypeChanged("movie")) }
                        )
                    }
                    item {
                        DiscoverFilterPill(
                            label = stringResource(R.string.discover_filter_series),
                            selected = seriesSelected,
                            onClick = { onEvent(SearchEvent.DiscoverTypeChanged("tv")) }
                        )
                    }
                    if (documentaryTarget != null) {
                        item {
                            DiscoverFilterPill(
                                label = stringResource(R.string.discover_filter_documentaries),
                                selected = documentarySelected,
                                onClick = {
                                    if (selectedCatalogKey != documentaryTarget.first.key) {
                                        onEvent(
                                            SearchEvent.DiscoverCatalogChanged(
                                                documentaryTarget.first.key
                                            )
                                        )
                                    }
                                    onEvent(
                                        SearchEvent.DiscoverGenreChanged(documentaryTarget.second)
                                    )
                                }
                            )
                        }
                    }
                    if (newReleasesCatalog != null) {
                        item {
                            DiscoverFilterPill(
                                label = stringResource(R.string.discover_filter_new_releases),
                                selected = newReleasesSelected,
                                onClick = {
                                    if (selectedCatalogKey != newReleasesCatalog.key ||
                                        selectedGenre != null
                                    ) {
                                        onEvent(
                                            SearchEvent.DiscoverCatalogChanged(
                                                newReleasesCatalog.key
                                            )
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        previewRails.forEach { rail ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                DiscoverPreviewRailSection(
                    rail = rail,
                    posterCardStyle = posterCardStyle,
                    watchedMovieIds = watchedMovieIds,
                    watchedSeriesIds = watchedSeriesIds,
                    onNavigateToDetail = onNavigateToDetail,
                    onItemLongPress = onItemLongPress,
                    onSeeAll = {
                        onEvent(SearchEvent.DiscoverCatalogChanged(rail.catalogKey))
                        firstResultFocusToken++
                        coroutineScope.launch {
                            runCatching {
                                gridState.animateScrollToItem(yourCatalogItemIndex)
                            }
                        }
                    }
                )
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            CollectionsRailSection(
                collections = collections,
                catalogs = discoverCatalogs,
                focusRequester = collectionsRailFocusRequester,
                onCreateCollection = onCreateCollection,
                onOpenCollection = { catalogKey ->
                    onEvent(SearchEvent.DiscoverCatalogChanged(catalogKey))
                    firstResultFocusToken++
                    coroutineScope.launch {
                        runCatching {
                            gridState.animateScrollToItem(yourCatalogItemIndex)
                        }
                    }
                }
            )
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                Text(
                    text = stringResource(R.string.discover_your_catalog_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary
                )
                Text(
                    text = buildString {
                        append(selectedCatalog?.catalogName ?: stringResource(R.string.discover_select_catalog))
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
                        subtitle = stringResource(R.string.discover_empty_no_content_subtitle)
                    )
                }
            }

            else -> {
                itemsIndexed(
                    items = results,
                    key = { _, item -> "${item.apiType}:${item.id}" }
                ) { index, item ->
                    if (index == 0) {
                        LaunchedEffect(firstResultFocusToken, item.id) {
                            if (firstResultFocusToken > 0) {
                                withFrameNanos { }
                                runCatching { resultsFocusRequester.requestFocus() }
                            }
                        }
                    }

                    if (index >= results.size - 6 &&
                        uiState.discoverHasMore &&
                        uiState.pendingDiscoverResults.isEmpty() &&
                        !uiState.discoverLoadingMore
                    ) {
                        LaunchedEffect(results.size) {
                            onEvent(SearchEvent.LoadMoreDiscoverResults)
                        }
                    }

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
                        focusRequester = if (index == 0) resultsFocusRequester else null,
                        modifier = Modifier.width(posterCardStyle.width)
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
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CatalogHeader(showSubtitle: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
        Text(
            text = stringResource(R.string.discover_catalog_title),
            style = MaterialTheme.typography.headlineMedium,
            color = NuvioTheme.colors.TextPrimary
        )
        if (showSubtitle) {
            Text(
                text = stringResource(R.string.discover_catalog_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = NuvioTheme.colors.TextSecondary
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun WatchedHeroCard(
    modifier: Modifier = Modifier,
    movieCount: Int,
    seriesCount: Int,
    recentWatched: List<DiscoverRecentWatch>
) {
    val posters = remember(recentWatched) {
        recentWatched
            .mapNotNull { item -> item.poster?.takeIf { it.isNotBlank() } }
            .distinct()
            .take(4)
    }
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
        if (posters.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxSize().alpha(0.36f)) {
                posters.forEach { poster ->
                    AsyncImage(
                        model = poster,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            NuvioTheme.colors.Background.copy(alpha = 0.90f),
                            NuvioTheme.colors.Background.copy(alpha = 0.30f)
                        )
                    )
                )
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
    collections: List<Collection>,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val covers = remember(collections) {
        collections.flatMap { collection ->
            buildList {
                collection.backdropImageUrl
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::add)
                collection.folders.forEach { folder ->
                    folder.coverImageUrl
                        ?.takeIf { it.isNotBlank() }
                        ?.let(::add)
                }
            }
        }.distinct().take(3)
    }
    val emoji = remember(collections) {
        collections.firstNotNullOfOrNull { collection ->
            collection.folders.firstNotNullOfOrNull { folder ->
                folder.coverEmoji?.takeIf { it.isNotBlank() }
            }
        }
    }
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
            if (covers.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxSize().alpha(0.42f)) {
                    covers.forEach { cover ->
                        AsyncImage(
                            model = cover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            } else if (emoji != null) {
                Text(
                    text = emoji,
                    style = MaterialTheme.typography.displayMedium,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = NuvioTheme.spacing.xxl)
                        .alpha(0.28f)
                )
            }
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                        Text(
                            text = stringResource(R.string.discover_collections_card_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = NuvioTheme.colors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (collections.isEmpty()) {
                                stringResource(R.string.discover_collections_card_empty)
                            } else {
                                stringResource(
                                    R.string.discover_collections_card_count,
                                    collections.size
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = if (isFocused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.TextTertiary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DiscoverFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = if (selected) {
                NuvioTheme.colors.Secondary.copy(alpha = 0.20f)
            } else {
                NuvioTheme.colors.BackgroundCard
            },
            focusedContainerColor = if (selected) {
                NuvioTheme.colors.Secondary.copy(alpha = 0.30f)
            } else {
                NuvioTheme.colors.FocusBackground
            }
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(
                    NuvioTheme.spacing.hairline,
                    if (selected) {
                        NuvioTheme.colors.Secondary.copy(alpha = 0.70f)
                    } else {
                        NuvioTheme.colors.Border
                    }
                ),
                shape = shape
            ),
            focusedBorder = Border(
                border = BorderStroke(2.dp, NuvioTheme.colors.FocusRing),
                shape = shape
            )
        ),
        scale = CardDefaults.scale(focusedScale = 1.04f, pressedScale = 0.98f)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = NuvioTheme.spacing.xl,
                vertical = NuvioTheme.spacing.sm
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(NuvioTheme.colors.Secondary)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) {
                    NuvioTheme.colors.TextPrimary
                } else {
                    NuvioTheme.colors.TextSecondary
                }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DiscoverPreviewRailSection(
    rail: DiscoverRail,
    posterCardStyle: PosterCardStyle,
    watchedMovieIds: Set<String>,
    watchedSeriesIds: Set<String>,
    onNavigateToDetail: (String, String, String) -> Unit,
    onItemLongPress: (MetaPreview, String) -> Unit,
    onSeeAll: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)) {
                Text(
                    text = rail.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = localizedContentType(context, rail.type),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary
                )
            }
            RailSeeAllButton(onClick = onSeeAll)
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            contentPadding = PaddingValues(vertical = NuvioTheme.spacing.xs)
        ) {
            items(
                items = rail.items,
                key = { item -> "${item.apiType}:${item.id}" }
            ) { item ->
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
                    modifier = Modifier.width(posterCardStyle.width)
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RailSeeAllButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Card(
        onClick = onClick,
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.FocusBackground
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
        scale = CardDefaults.scale(focusedScale = 1.04f, pressedScale = 0.98f)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = NuvioTheme.spacing.md,
                vertical = NuvioTheme.spacing.xs
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.discover_rail_see_all),
                style = MaterialTheme.typography.labelLarge,
                color = NuvioTheme.colors.TextSecondary
            )
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = NuvioTheme.colors.TextSecondary
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CollectionsRailSection(
    collections: List<Collection>,
    catalogs: List<DiscoverCatalog>,
    onCreateCollection: () -> Unit,
    onOpenCollection: (String) -> Unit,
    focusRequester: FocusRequester? = null
) {
    val firstSelectableId = remember(collections, catalogs) {
        collections.firstOrNull { collection ->
            collection.toDiscoverCatalogKey(catalogs) != null
        }?.id
    }
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        Text(
            text = stringResource(R.string.discover_rail_collections_title),
            style = MaterialTheme.typography.headlineSmall,
            color = NuvioTheme.colors.TextPrimary
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            contentPadding = PaddingValues(vertical = NuvioTheme.spacing.xs)
        ) {
            if (collections.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .width(230.dp)
                            .height(132.dp)
                            .padding(end = NuvioTheme.spacing.lg),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = stringResource(R.string.discover_collections_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.TextSecondary,
                            maxLines = 3
                        )
                    }
                }
            } else {
                items(
                    items = collections,
                    key = { collection -> collection.id }
                ) { collection ->
                    val catalogKey = remember(collection, catalogs) {
                        collection.toDiscoverCatalogKey(catalogs)
                    }
                    CollectionRailTile(
                        collection = collection,
                        onClick = catalogKey?.let { key -> { onOpenCollection(key) } },
                        modifier = if (collection.id == firstSelectableId && focusRequester != null) {
                            Modifier.focusRequester(focusRequester)
                        } else {
                            Modifier
                        }
                    )
                }
            }

            item {
                AddCollectionTile(
                    modifier = if (firstSelectableId == null && focusRequester != null) {
                        Modifier.focusRequester(focusRequester)
                    } else {
                        Modifier
                    },
                    onClick = onCreateCollection
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CollectionRailTile(
    collection: Collection,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(NuvioTheme.radii.md)
    val tileModifier = modifier
        .width(230.dp)
        .height(132.dp)

    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = tileModifier,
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
            scale = CardDefaults.scale(focusedScale = 1.03f, pressedScale = 0.98f)
        ) {
            CollectionRailTileContent(collection, modifier = Modifier.fillMaxSize())
        }
    } else {
        Box(
            modifier = tileModifier
                .clip(shape)
                .background(NuvioTheme.colors.BackgroundCard)
                .border(
                    BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                    shape
                )
        ) {
            CollectionRailTileContent(collection, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun CollectionRailTileContent(
    collection: Collection,
    modifier: Modifier = Modifier
) {
    val cover = remember(collection) {
        collection.folders.firstNotNullOfOrNull { folder ->
            folder.coverImageUrl?.takeIf { it.isNotBlank() }
        } ?: collection.backdropImageUrl?.takeIf { it.isNotBlank() }
    }
    val emoji = remember(collection) {
        collection.folders.firstNotNullOfOrNull { folder ->
            folder.coverEmoji?.takeIf { it.isNotBlank() }
        }
    }

    Box(modifier = modifier) {
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (emoji != null) {
            Text(
                text = emoji,
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier
                    .align(Alignment.Center)
                    .alpha(0.40f)
            )
        } else {
            Text(
                text = collection.title.take(1).uppercase(),
                style = MaterialTheme.typography.displaySmall,
                color = NuvioTheme.colors.TextTertiary,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            NuvioTheme.colors.Background.copy(alpha = 0.92f)
                        )
                    )
                )
        )
        Text(
            text = collection.title,
            style = MaterialTheme.typography.titleSmall,
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(NuvioTheme.spacing.md)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AddCollectionTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(NuvioTheme.radii.md)
    Card(
        onClick = onClick,
        modifier = modifier
            .width(230.dp)
            .height(132.dp),
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.FocusBackground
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
        scale = CardDefaults.scale(focusedScale = 1.03f, pressedScale = 0.98f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(NuvioTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = NuvioTheme.colors.Secondary
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
            Text(
                text = stringResource(R.string.discover_rail_add_collection),
                style = MaterialTheme.typography.titleSmall,
                color = NuvioTheme.colors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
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
