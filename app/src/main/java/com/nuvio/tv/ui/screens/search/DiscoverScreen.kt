package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.screens.home.HeroBackdropState

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.ui.components.EmptyScreenState
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.screens.collection.CollectionEditorScreen
import com.nuvio.tv.ui.screens.collection.CollectionManagementViewModel
import kotlin.math.roundToInt

private val DISCOVER_SIDEBAR_COLLAPSED_CLEARANCE = 72.dp
private val DISCOVER_SIDEBAR_EXPANDED_CLEARANCE = 240.dp

@Composable
fun DiscoverScreen(
    viewModel: SearchViewModel = hiltViewModel(),
    showBuiltInHeader: Boolean = true,
    onNavigateToDetail: (String, String, String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val watchedMovieIds by viewModel.watchedMovieIds.collectAsState()
    val watchedSeriesIds by viewModel.watchedSeriesIds.collectAsState()
    val collectionViewModel: CollectionManagementViewModel = hiltViewModel()
    val collectionState by collectionViewModel.uiState.collectAsState()

    var showCollectionEditor by rememberSaveable { mutableStateOf(false) }
    var editorSession by rememberSaveable { mutableStateOf(0) }
    val editorFocusRequester = remember { FocusRequester() }
    val sidebarExpanded = LocalSidebarExpanded.current
    val sidebarInset by animateDpAsState(
        targetValue = if (sidebarExpanded) {
            DISCOVER_SIDEBAR_EXPANDED_CLEARANCE
        } else {
            DISCOVER_SIDEBAR_COLLAPSED_CLEARANCE
        },
        label = "discoverSidebarInset"
    )

    val posterCardStyle = remember(uiState.posterCardWidthDp, uiState.posterCardCornerRadiusDp) {
        val computedHeightDp = (uiState.posterCardWidthDp * 1.5f).roundToInt()
        PosterCardStyle(
            width = uiState.posterCardWidthDp.dp,
            height = computedHeightDp.dp,
            cornerRadius = uiState.posterCardCornerRadiusDp.dp,
            focusedBorderWidth = PosterCardDefaults.Style.focusedBorderWidth,
            focusedScale = PosterCardDefaults.Style.focusedScale
        )
    }

    LaunchedEffect(uiState.discoverLocation) {
        if (uiState.discoverLocation != DiscoverLocation.OFF) {
            viewModel.ensureDiscoverLoaded()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
    ) {
        if (showCollectionEditor) {
            BackHandler { showCollectionEditor = false }
            CollectionEditorScreen(
                viewModel = hiltViewModel(key = "discover_collection_editor_$editorSession"),
                modifier = Modifier.padding(start = sidebarInset),
                initialFocusRequester = editorFocusRequester,
                onBack = { showCollectionEditor = false }
            )
        } else if (uiState.discoverLocation == DiscoverLocation.OFF) {
            EmptyScreenState(
                title = stringResource(R.string.discover_disabled_title),
                subtitle = stringResource(R.string.discover_disabled_subtitle),
                icon = Icons.Default.Search
            )
        } else {
            DiscoverSection(
                uiState = uiState,
                posterCardStyle = posterCardStyle,
                watchedMovieIds = watchedMovieIds,
                watchedSeriesIds = watchedSeriesIds,
                collections = collectionState.collections,
                showBuiltInHeader = showBuiltInHeader,
                onNavigateToDetail = { itemId, itemType, addonBaseUrl ->
                    val clickedItem = uiState.discoverResults.firstOrNull { it.id == itemId }
                        ?: uiState.discoverPreviewRails.firstNotNullOfOrNull { rail ->
                            rail.items.firstOrNull { it.id == itemId }
                        }
                    HeroBackdropState.update(clickedItem?.backdropUrl)
                    onNavigateToDetail(itemId, itemType, addonBaseUrl)
                },
                onItemLongPress = { item, addonBaseUrl ->
                    viewModel.posterOptions.show(item, addonBaseUrl)
                },
                onCreateCollection = {
                    editorSession += 1
                    showCollectionEditor = true
                },
                onEvent = { viewModel.onEvent(it) },
                modifier = Modifier.padding(top = NuvioTheme.spacing.lg, start = sidebarInset)
            )
        }

        val posterOptionsState by viewModel.posterOptions.state.collectAsState()
        com.nuvio.tv.ui.components.posteroptions.PosterOptionsHost(
            state = posterOptionsState,
            controller = viewModel.posterOptions,
            onNavigateToDetail = { id, type, addonBaseUrl ->
                val clickedItem = uiState.discoverResults.firstOrNull { it.id == id }
                    ?: uiState.discoverPreviewRails.firstNotNullOfOrNull { rail ->
                        rail.items.firstOrNull { it.id == id }
                    }
                HeroBackdropState.update(clickedItem?.backdropUrl)
                onNavigateToDetail(id, type, addonBaseUrl)
            }
        )
    }
}
