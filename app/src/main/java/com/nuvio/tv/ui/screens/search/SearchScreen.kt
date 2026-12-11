package com.nuvio.tv.ui.screens.search

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.FilterChipDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.LocalFocusPrimeRail
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.data.remote.mood.MoodChip
import com.nuvio.tv.data.remote.mood.MoodFilters
import com.nuvio.tv.data.remote.mood.MoodResult
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.ui.components.DropdownOption
import com.nuvio.tv.ui.components.DropdownPicker
import com.nuvio.tv.ui.components.EmptyScreenState
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.components.rememberShimmerBrush
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.ui.util.recompositionHighlighter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Width of the WuPlay-style left panel: a 6-key row (6 * key size) plus key gaps and
 * screen padding, so keys keep the reference app's proportions. */
private val SEARCH_LEFT_PANEL_WIDTH =
    SearchVirtualKeyboardKeySize * 6 + NuvioTheme.spacing.xs * 5 + NuvioTheme.spacing.lg * 2

/** How many retries (50ms apart) for the initial focus grab before giving up. */
private const val MAX_INITIAL_FOCUS_ATTEMPTS = 20

/** Start inset of the search banner while the glass sidebar panel is open: the
 *  panel spans ≈14dp…254dp, so without this the first button ("Scopri") would
 *  be half-covered by the glass. */
private val SIDEBAR_PANEL_CLEARANCE = 240.dp

/** Start inset of the search banner with the icon rail collapsed: 48dp (xxxl)
 *  let the black rail overlap the first button ("Scopri" half-covered), so the
 *  row shifts a bit further right while staying aligned with the page. */
private val SIDEBAR_COLLAPSED_CLEARANCE = 72.dp

/** Maximum recent-search entries shown under the virtual keyboard. */
private const val PANEL_RECENT_SEARCH_LIMIT = 3

/** One cell of the merged single results grid, carrying the addon that produced it. */
private data class SearchGridEntry(
    val item: MetaPreview,
    val addonBaseUrl: String
) {
    fun key(): String = "${item.apiType}:${item.id}"

    /** True when this copy carries better metadata than [other] (same key). */
    fun isRicherThan(other: SearchGridEntry): Boolean {
        val poster = !item.poster.isNullOrBlank()
        val otherPoster = !other.item.poster.isNullOrBlank()
        if (poster != otherPoster) return poster
        return (item.imdbRating ?: -1f) > (other.item.imdbRating ?: -1f)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel = hiltViewModel(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onNavigateToSeeAll: (catalogId: String, addonId: String, type: String) -> Unit = { _, _, _ -> },
    onOpenDiscover: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val watchedMovieIds by viewModel.watchedMovieIds.collectAsState()
    val watchedSeriesIds by viewModel.watchedSeriesIds.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val strVoiceNoSpeech = stringResource(R.string.search_voice_no_speech)
    val strVoiceMicPermission = stringResource(R.string.search_voice_mic_permission)
    val strVoiceFailed = stringResource(R.string.search_voice_failed)
    val strVoiceUnavailable = stringResource(R.string.search_voice_unavailable)
    val voiceFocusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }
    // MainActivity transfers focus to this requester when entering Search.
    // A screen-local requester left the global request with nowhere to land.
    val discoverFocusRequester = LocalContentFocusRequester.current
    val focusPrimeRail = LocalFocusPrimeRail.current
    val recentFirstItemFocusRequester = remember { FocusRequester() }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    var isRecentSearchSectionFocused by remember { mutableStateOf(false) }
    var focusResults by remember { mutableStateOf(false) }
    var pendingFocusMoveToResultsQuery by remember { mutableStateOf<String?>(null) }
    var pendingFocusMoveSawSearching by remember { mutableStateOf(false) }
    var pendingFocusMoveHadExistingSearchRows by remember { mutableStateOf(false) }
    var isVoiceListening by remember { mutableStateOf(false) }
    var voiceRmsLevel by remember { mutableStateOf(0f) }
    var discoverFocusedItemIndex by rememberSaveable { mutableStateOf(0) }
    var restoreDiscoverFocus by rememberSaveable { mutableStateOf(false) }
    var pendingDiscoverRestoreOnResume by rememberSaveable { mutableStateOf(false) }
    val restoringSearchFocus = remember { mutableStateOf(viewModel.hasSavedSearchFocus) }
    val didRestoreSearchFocus = remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val onVoiceQueryResultState = rememberUpdatedState<(String) -> Unit> { recognized ->
        if (recognized.isNotBlank()) {
            viewModel.onEvent(SearchEvent.QueryChanged(recognized))
            viewModel.onEvent(SearchEvent.SubmitSearch)
            focusResults = false
            pendingFocusMoveToResultsQuery = recognized
            pendingFocusMoveSawSearching = false
            pendingFocusMoveHadExistingSearchRows =
                uiState.submittedQuery.trim().length >= MIN_SEARCH_QUERY_LENGTH &&
                    uiState.catalogRows.any { it.items.isNotEmpty() }
        } else {
            Toast.makeText(context, strVoiceNoSpeech, Toast.LENGTH_SHORT).show()
        }
    }
    // SpeechRecognizer availability + creation are synchronous binder calls
    // into system_server: doing them in the first composition froze search
    // for over a second. Defer until the screen has painted.
    var isVoiceSearchAvailable by remember { mutableStateOf(false) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    LaunchedEffect(context) {
        delay(600)
        val available = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        isVoiceSearchAvailable = available
        if (available) {
            speechRecognizer = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        }
    }
    val buildRecognizeIntent: () -> Intent = {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
    }
    val hasRecordAudioPermission by remember(context) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var recordAudioPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val requestAudioPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        recordAudioPermissionGranted = granted
        if (granted) {
            isVoiceListening = true
            runCatching {
                speechRecognizer?.cancel()
                speechRecognizer?.startListening(buildRecognizeIntent())
            }.onFailure {
                isVoiceListening = false
                Toast.makeText(context, strVoiceUnavailable, Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, strVoiceMicPermission, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(hasRecordAudioPermission) {
        recordAudioPermissionGranted = hasRecordAudioPermission
    }
    DisposableEffect(speechRecognizer) {
        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                // Normalize RMS dB to 0..1 range. Typical values: -2 (silence) to 10 (loud).
                voiceRmsLevel = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onError(error: Int) {
                isVoiceListening = false
                voiceRmsLevel = 0f
                Log.w("SearchScreen", "Voice recognition error: $error")
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        Toast.makeText(context, strVoiceNoSpeech, Toast.LENGTH_SHORT).show()
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_CLIENT -> Unit
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        Toast.makeText(context, strVoiceMicPermission, Toast.LENGTH_SHORT).show()
                    else ->
                        Toast.makeText(context, strVoiceFailed, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResults(results: Bundle?) {
                isVoiceListening = false
                voiceRmsLevel = 0f
                val recognized = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                    .trim()
                onVoiceQueryResultState.value(recognized)
            }

            override fun onPartialResults(partialResults: Bundle?) = Unit
        }

        speechRecognizer?.setRecognitionListener(listener)
        onDispose {
            speechRecognizer?.setRecognitionListener(null)
            speechRecognizer?.destroy()
        }
    }
    val topInputFocusRequester = remember { searchFocusRequester }
    val launchVoiceSearch: () -> Unit = {
        val recognizer = speechRecognizer
        if (!isVoiceSearchAvailable || recognizer == null) {
            Toast.makeText(context, strVoiceUnavailable, Toast.LENGTH_SHORT).show()
        } else if (!recordAudioPermissionGranted) {
            requestAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            isVoiceListening = true
            runCatching {
                recognizer.cancel()
                recognizer.startListening(buildRecognizeIntent())
            }.onFailure {
                isVoiceListening = false
                Toast.makeText(context, strVoiceUnavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Same poster size as Home/Discover so decode and memory-cache keys match.
    val posterCardStyle = remember(uiState.posterCardWidthDp, uiState.posterCardCornerRadiusDp) {
        PosterCardStyle(
            width = uiState.posterCardWidthDp.dp,
            height = (uiState.posterCardWidthDp * 1.5f).roundToInt().dp,
            cornerRadius = uiState.posterCardCornerRadiusDp.dp,
            focusedBorderWidth = PosterCardDefaults.Style.focusedBorderWidth,
            focusedScale = PosterCardDefaults.Style.focusedScale
        )
    }

    val trimmedQuery = remember(uiState.query) { uiState.query.trim() }
    val trimmedSubmittedQuery = remember(uiState.submittedQuery) { uiState.submittedQuery.trim() }

    // Focus restore bookkeeping for the results grid â€” mirrors ClassicHomeContent pattern so
    // the grid keeps focus when placeholderâ†’real data transitions.
    var lastFocusedGridItemIndex by remember { mutableIntStateOf(-1) }
    val keyboardFirstKeyFocusRequester = remember { FocusRequester() }
    val resultsFirstItemFocusRequester = remember { FocusRequester() }
    val moodToolbarFirstFocusRequester = remember { FocusRequester() }
    var isKeyboardFocusActive by remember { mutableStateOf(false) }
    val keyboardSpaceKeyFocusRequester = remember { FocusRequester() }
    // How the merged grid is ordered: relevance/popularity (default), newest release, or rating.
    var sortMode by rememberSaveable { mutableStateOf(SearchSortMode.POPULARITY) }
    var sortExpanded by remember { mutableStateOf(false) }

    // The left input panel (search bar + virtual keyboard + recents) collapses while focus is
    // on the results grid, giving the posters the full width (4 -> 6 columns transition).
    val focusManager = LocalFocusManager.current
    // Pannello sinistro (barra + tastiera + recenti) già attivo all'ingresso:
    // la colonna sinistra resta piena anche quando il focus è su "Scopri".
    // Il focus iniziale non è toccato qui — lo garantisce l'override ON_RESUME
    // in MainActivity, quindi la tastiera è solo visibilità, non ruba il focus.
    var inputAreaActive by remember { mutableStateOf(true) }
    var pendingKeyboardFocus by remember { mutableStateOf(false) }
    var inputAreaHideJob by remember { mutableStateOf<Job?>(null) }
    // Focus can bounce for a frame while the grid re-lays out (4 <-> 6 columns
    // when the panel collapses). Hiding the panel immediately made the keyboard
    // blink away and back on every result update, so only collapse once the
    // input area has really been idle; showing it is always immediate.
    val showInputArea: () -> Unit = {
        inputAreaHideJob?.cancel()
        inputAreaHideJob = null
        inputAreaActive = true
    }
    val scheduleInputAreaHide: (Long) -> Unit = { hideDelayMs ->
        inputAreaHideJob?.cancel()
        inputAreaHideJob = coroutineScope.launch {
            delay(hideDelayMs)
            if (
                !pendingKeyboardFocus &&
                !isSearchFieldFocused &&
                !isKeyboardFocusActive &&
                !isRecentSearchSectionFocused
            ) {
                inputAreaActive = false
            }
        }
    }
    LaunchedEffect(inputAreaActive, pendingKeyboardFocus) {
        if (inputAreaActive && pendingKeyboardFocus) {
            delay(50)
            val focused = runCatching { keyboardFirstKeyFocusRequester.requestFocus() }.getOrDefault(false)
            if (!focused) {
                focusManager.moveFocus(FocusDirection.Down)
                scheduleInputAreaHide(120L)
            }
            pendingKeyboardFocus = false
        }
    }

    // Moves focus from the top input row down into the virtual keyboard, falling back to
    // native traversal if the explicit request fails (e.g. key not composed yet). Also used
    // by the search field's click handler, so it first brings the collapsed keyboard panel
    // back (inputAreaActive = true) before requesting focus on its first key.
    val requestKeyboardFocus: () -> Unit = {
        showInputArea()
        coroutineScope.launch {
            repeat(2) { withFrameNanos { } }
            delay(50)
            val focused = runCatching { keyboardFirstKeyFocusRequester.requestFocus() }.getOrDefault(false)
            if (!focused) {
                focusManager.moveFocus(FocusDirection.Down)
            }
        }
    }

    // Recent searches shown under the keyboard, live-filtered by the typed query.
    val panelRecentSearches = remember(uiState.recentSearches, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            uiState.recentSearches.take(PANEL_RECENT_SEARCH_LIMIT)
        } else {
            uiState.recentSearches
                .filter { it.contains(trimmedQuery, ignoreCase = true) }
                .take(PANEL_RECENT_SEARCH_LIMIT)
        }
    }

    // Single mixed grid of every result (movies + series): best title match first,
    // popular franchises ahead of deep cuts, sequels after their original in release
    // order â€” then re-ordered by the selected sort mode (release / rating) when chosen.
    // Ranking is O(nÂ²) with several regex passes per comparison: run it off the
    // UI thread or each addon batch freezes the search screen on slow sticks.
    val mergedResults by produceState(
        initialValue = emptyList<SearchGridEntry>(),
        uiState.catalogRows,
        uiState.searchIntent,
        trimmedQuery,
        sortMode
    ) {
        value = withContext(Dispatchers.Default) {
            val entries = uiState.catalogRows
                .flatMap { row -> row.items.map { SearchGridEntry(it, row.addonBaseUrl) } }
                .filter { !it.item.id.startsWith("__placeholder_") }
                .filter { entry ->
                    // Drop hits with no artwork at all: the card has nothing to render.
                    // Poster-only is enough (Anime/TVDB catalogs often have no backdrop).
                    val item = entry.item
                    !item.poster.isNullOrBlank() ||
                        !item.background.isNullOrBlank() ||
                        !item.landscapePoster.isNullOrBlank()
                }
            // Same title from several addons: keep the richest duplicate so ranking
            // sees the copy with poster/rating instead of the first addon's order.
            val entryByKey = LinkedHashMap<String, SearchGridEntry>(entries.size)
            entries.forEach { entry ->
                val key = entry.key()
                val current = entryByKey[key]
                when (current) {
                    null -> entryByKey[key] = entry
                    else -> {
                        val winner = if (entry.isRicherThan(current)) entry else current
                        val loser = if (entry.isRicherThan(current)) current else entry
                        // Poster copy wins the card, but never drop the other copy's
                        // rating: popularity drives the ranking of the merged grid.
                        entryByKey[key] = if (winner.item.imdbRating == null && loser.item.imdbRating != null) {
                            winner.copy(item = winner.item.copy(imdbRating = loser.item.imdbRating))
                        } else {
                            winner
                        }
                    }
                }
            }
            val ordered = orderSearchResults(
                sortMode,
                rankSearchResults(trimmedQuery, entryByKey.values.map { it.item }),
                trimmedQuery,
                uiState.searchIntent
            ).mapNotNull { item -> entryByKey["${item.apiType}:${item.id}"] }
            ordered
        }
    }

    val hasPendingUnsubmittedQuery = remember(trimmedQuery, trimmedSubmittedQuery) {
        trimmedQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
            trimmedQuery != trimmedSubmittedQuery
    }

    // Il servizio semantico fornisce solo titoli candidati; le card mostrate
    // restano sempre quelle dei cataloghi installati. L'ordine semantico passa
    // davanti ai risultati testuali senza nasconderli: la barra è unica e ibrida.
    val visibleMoodEntries = remember(
        uiState.moodCandidateTitles,
        uiState.moodResults,
        uiState.moodFilters,
        uiState.moodHasSearched,
        trimmedSubmittedQuery,
        mergedResults
    ) {
        val rankedTitles = (uiState.moodResults.map { it.title } + uiState.moodCandidateTitles)
            .distinctBy(::searchNormalizeTitle)
        val candidateRanks = rankedTitles.mapIndexed { index, title ->
            searchNormalizeTitle(title) to index
        }.toMap()
        // La corrispondenza esatta del titolo digitato resta davanti a tutto.
        val queryKey = searchNormalizeTitle(trimmedSubmittedQuery)
        val queryMatches = mergedResults.filter {
            queryKey.isNotBlank() && searchNormalizeTitle(it.item.name) == queryKey
        }
        val candidateMatches = mergedResults.mapNotNull { entry ->
            candidateRanks[searchNormalizeTitle(entry.item.name)]?.let { rank -> rank to entry }
        }.sortedBy { it.first }.map { it.second }
        val ordered = (queryMatches + candidateMatches).distinctBy { it.key() }
        if (ordered.isNotEmpty()) {
            ordered
        } else if (uiState.moodHasSearched && uiState.moodFilters.activeCount > 0) {
            // I filtri della UI vincono sul testo: senza candidati che li
            // rispettino non si ripiega sui risultati testuali non filtrati.
            emptyList()
        } else {
            mergedResults
        }
    }
    val displayResults = remember(
        visibleMoodEntries,
        mergedResults,
        uiState.moodHasSearched,
        uiState.moodFilters.activeCount
    ) {
        when {
            !uiState.moodHasSearched -> mergedResults
            uiState.moodFilters.activeCount > 0 -> visibleMoodEntries
            else -> {
                val semanticKeys = visibleMoodEntries.map { it.key() }.toSet()
                visibleMoodEntries + mergedResults.filterNot { it.key() in semanticKeys }
            }
        }
    }
    val activeResultsFocusRequester = if (displayResults.isNotEmpty()) {
        resultsFirstItemFocusRequester
    } else {
        null
    }
    val canMoveToResults = displayResults.isNotEmpty() &&
        (trimmedSubmittedQuery.length >= MIN_SEARCH_QUERY_LENGTH || uiState.moodHasSearched)

    LaunchedEffect(uiState.moodNotice) {
        val notice = uiState.moodNotice ?: return@LaunchedEffect
        Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
        viewModel.onEvent(SearchEvent.MoodNoticeShown)
    }
    val submitCurrentQuery: (String) -> Unit = { submittedQuery ->
        viewModel.onEvent(SearchEvent.SubmitSearch)
        focusResults = false
        if (submittedQuery.length >= MIN_SEARCH_QUERY_LENGTH) {
            pendingFocusMoveToResultsQuery = submittedQuery
            pendingFocusMoveSawSearching = false
            pendingFocusMoveHadExistingSearchRows =
                trimmedSubmittedQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
                    uiState.catalogRows.any { row -> row.items.isNotEmpty() }
        } else {
            pendingFocusMoveToResultsQuery = null
            pendingFocusMoveSawSearching = false
            pendingFocusMoveHadExistingSearchRows = false
        }
    }
    val handleQueryChanged: (String) -> Unit = { nextQuery ->
        val previousQuery = uiState.query.trim()
        val trimmedNextQuery = nextQuery.trim()
        val selectedSuggestion = trimmedNextQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
            trimmedNextQuery != trimmedSubmittedQuery &&
            uiState.suggestions.any { it.equals(trimmedNextQuery, ignoreCase = true) } &&
            trimmedNextQuery.startsWith(previousQuery, ignoreCase = true) &&
            trimmedNextQuery.length - previousQuery.length > 1

        focusResults = false
        pendingFocusMoveToResultsQuery = null
        pendingFocusMoveSawSearching = false
        pendingFocusMoveHadExistingSearchRows = false
        viewModel.onEvent(SearchEvent.QueryChanged(nextQuery))
        if (selectedSuggestion) {
            submitCurrentQuery(trimmedNextQuery)
        }
    }
    val submitRecentSearch: (String) -> Unit = { recentQuery ->
        val trimmedRecentQuery = recentQuery.trim()
        if (trimmedRecentQuery.isNotEmpty()) {
            viewModel.onEvent(SearchEvent.QueryChanged(trimmedRecentQuery))
            submitCurrentQuery(trimmedRecentQuery)
        }
    }

    LaunchedEffect(
        pendingFocusMoveToResultsQuery,
        pendingFocusMoveSawSearching,
        pendingFocusMoveHadExistingSearchRows,
        uiState.isSearching,
        uiState.submittedQuery,
        canMoveToResults
    ) {
        val pendingQuery = pendingFocusMoveToResultsQuery ?: return@LaunchedEffect
        val currentSubmittedQuery = uiState.submittedQuery.trim()
        if (currentSubmittedQuery != pendingQuery) return@LaunchedEffect

        if (uiState.isSearching) {
            pendingFocusMoveSawSearching = true
            return@LaunchedEffect
        }

        val shouldRequireSeenSearching = pendingFocusMoveHadExistingSearchRows
        if ((shouldRequireSeenSearching && !pendingFocusMoveSawSearching) || !canMoveToResults) {
            return@LaunchedEffect
        }

        // Use explicit first-item focus for deterministic landing on row 1 / column 1.
        delay(80)
        focusResults = true
        pendingFocusMoveToResultsQuery = null
        pendingFocusMoveSawSearching = false
        pendingFocusMoveHadExistingSearchRows = false
    }

    LaunchedEffect(topInputFocusRequester, uiState.discoverLocation) {
        if (viewModel.hasSavedSearchFocus) return@LaunchedEffect
        val initialTarget = if (uiState.discoverLocation == DiscoverLocation.IN_SEARCH) {
            discoverFocusRequester
        } else {
            topInputFocusRequester
        }
        var attempt = 0
        while (attempt < MAX_INITIAL_FOCUS_ATTEMPTS) {
            repeat(2) { withFrameNanos { } }
            val focused = runCatching { initialTarget.requestFocus() }.getOrDefault(false)
            if (focused) break
            attempt++
            delay(50)
        }
    }

    LaunchedEffect(Unit) {
        if (viewModel.hasSavedSearchFocus) {
            // The results grid is expected to restore focus itself. If it never shows up
            // (e.g. empty state), fall back to the search field so the D-pad stays usable.
            delay(600)
            if (restoringSearchFocus.value) {
                runCatching { topInputFocusRequester.requestFocus() }
                restoringSearchFocus.value = false
                viewModel.hasSavedSearchFocus = false
            }
        }
    }

    // Push search suggestions to the native keyboard suggestion bar
    LaunchedEffect(uiState.suggestions) {
        val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            ?: return@LaunchedEffect
        val completions = uiState.suggestions.mapIndexed { index, name ->
            CompletionInfo(index.toLong(), index, name)
        }.toTypedArray()
        imm.displayCompletions(view, completions)
    }

    var isScreenActive by remember { mutableStateOf(true) }
    val latestPendingDiscoverRestore by rememberUpdatedState(pendingDiscoverRestoreOnResume)
    val latestShouldKeepSearchFocus by rememberUpdatedState(
        focusResults || uiState.isSearching || isVoiceListening
    )
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isScreenActive = true
                if (latestPendingDiscoverRestore) {
                    restoreDiscoverFocus = true
                    pendingDiscoverRestoreOnResume = false
                } else if (viewModel.hasSavedSearchFocus || didRestoreSearchFocus.value) {
                    // Returning from details â€” don't steal focus, the results grid already
                    // restored it or will restore it via its focused item index.
                    didRestoreSearchFocus.value = false
                } else if (!latestShouldKeepSearchFocus) {
                    coroutineScope.launch {
                        repeat(2) { withFrameNanos { } }
                        // Il primo punto della pagina è "Scopri" (quando
                        // visibile), non la barra: puntare al campo qui
                        // sovrascriveva il focus iniziale dopo ~2 frame e
                        // apriva subito la tastiera.
                        val resumeTarget = if (uiState.discoverLocation == DiscoverLocation.IN_SEARCH) {
                            discoverFocusRequester
                        } else {
                            searchFocusRequester
                        }
                        runCatching { resumeTarget.requestFocus() }
                    }
                }
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                isScreenActive = false
                keyboardController?.hide()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // Sfondo opaco: durante la transizione a nero non deve
            // trasparire la schermata precedente (Home/Libreria).
            .background(NuvioTheme.colors.Background)
            .recompositionHighlighter()
    ) {
        // Full-width search banner: always visible, spanning the whole page, with the clear
        // (X) button at the far end. Only the keyboard + recents panel below collapses.
        // Con il pannello laterale aperto (LEFT dai contenuti) il vetro coprirebbe
        // il primo pulsante della riga: "Scopri" resta tagliato a metà. La riga
        // scivola a destra finché il pannello è aperto e torna al posto da sola.
        val bannerStartInset by animateDpAsState(
            targetValue = if (LocalSidebarExpanded.current) {
                SIDEBAR_PANEL_CLEARANCE
            } else {
                // Rail icone chiuso: 48dp non bastava, "Scopri" veniva coperto
                // dal nero della barra laterale. 72dp tiene la riga dentro la
                // zona visibile pur restando allineata al resto della pagina.
                SIDEBAR_COLLAPSED_CLEARANCE
            },
            label = "searchBannerStartInset"
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .zIndex(1f)
                .padding(
                    start = bannerStartInset,
                    end = NuvioTheme.spacing.xxxl,
                    top = NuvioTheme.spacing.lg,
                    bottom = NuvioTheme.spacing.lg
                ),
            contentAlignment = Alignment.Center
        ) {
            SearchInputField(
                query = uiState.query,
                canMoveToResults = canMoveToResults,
                moodFiltersActiveCount = uiState.moodFilters.activeCount,
                onOpenMoodFilters = {
                    viewModel.onEvent(SearchEvent.MoodFiltersPanelChanged(true))
                },
                voiceFocusRequester = if (isVoiceSearchAvailable) voiceFocusRequester else null,
                searchFocusRequester = searchFocusRequester,
                onSearchFieldFocusChanged = { focused ->
                    isSearchFieldFocused = focused
                    if (focused) showInputArea()
                },
                onQueryChanged = handleQueryChanged,
                onSubmit = {
                    submitCurrentQuery(uiState.query.trim())
                },
                // Microfono rimosso su richiesta dell'utente: nella riga resta
                // solo il pulsante "Scopri".
                showVoiceSearch = false,
                isVoiceListening = isVoiceListening,
                voiceRmsLevel = voiceRmsLevel,
                onVoiceSearch = launchVoiceSearch,
                discoverFocusRequester = discoverFocusRequester,
                onMoveToResults = { focusResults = true },
                onMoveToKeyboard = requestKeyboardFocus,
                onOpenDiscover = onOpenDiscover,
                showDiscoverButton = uiState.discoverLocation == DiscoverLocation.IN_SEARCH,
                sortMode = sortMode,
                sortExpanded = sortExpanded,
                onSortExpandedChange = { sortExpanded = it },
                onSelectSort = { sortMode = it },
                isScreenActive = isScreenActive
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        // Left: WuPlay-style virtual keyboard panel, always laid out even when it is collapsed
        // so the field keeps a stable home for focus restoration.
        AnimatedVisibility(
            visible = inputAreaActive,
            enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
            exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    // La larghezza comprende anche lo spazio del rail: senza
                    // questo extra i tasti venivano compressi (32dp invece di
                    // 38dp) e la colonna sinistra sembrava incollata al bordo.
                    .width(SEARCH_LEFT_PANEL_WIDTH + SIDEBAR_COLLAPSED_CLEARANCE)
                    .fillMaxHeight()
                    .clipToBounds()
                    .padding(
                        start = SIDEBAR_COLLAPSED_CLEARANCE,
                        top = NuvioTheme.spacing.lg,
                        bottom = NuvioTheme.spacing.lg
                    )
            ) {
                // La tastiera resta FISSA in cima al pannello. Solo le ricerche
                // recenti scorrono sotto di essa quando non ci stanno: prima era
                // l'intero pannello a scorrere e i tasti finivano sotto la barra
                // di ricerca (sovrapposizione in alto a sinistra).
                SearchVirtualKeyboard(
                    onKey = { key -> handleQueryChanged(uiState.query + key) },
                    onSpace = { handleQueryChanged(uiState.query + " ") },
                    onBackspace = { handleQueryChanged(uiState.query.dropLast(1)) },
                    onEnter = {
                        submitCurrentQuery(uiState.query.trim())
                        focusResults = true
                    },
                    firstKeyFocusRequester = keyboardFirstKeyFocusRequester,
                    searchFieldFocusRequester = searchFocusRequester,
                    // Only bind the right-arrow target while the grid is actually composed:
                    // an unattached FocusRequester fails the move silently (or worse).
                    resultsFocusRequester = activeResultsFocusRequester,
                    spaceKeyFocusRequester = keyboardSpaceKeyFocusRequester,
                    onFocusChanged = { focused ->
                        isKeyboardFocusActive = focused
                        if (focused) showInputArea()
                    },
                    onMoveToRecents = if (panelRecentSearches.isNotEmpty()) {
                        { runCatching { recentFirstItemFocusRequester.requestFocus() } }
                    } else {
                        null
                    },
                    onMoveToResults = if (activeResultsFocusRequester != null) {
                        { focusResults = true }
                    } else {
                        null
                    }
                )

                if (panelRecentSearches.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))
                    // Regione dedicata: scorre solo questa, mai la tastiera.
                    // Il peso massimo è lo spazio rimasto sotto i tasti.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clipToBounds()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                        ) {
                            RecentSearchesPanel(
                                recentSearches = panelRecentSearches,
                                onSearchSelected = submitRecentSearch,
                                onSectionFocusChanged = { focused ->
                                    isRecentSearchSectionFocused = focused
                                    if (focused) showInputArea()
                                },
                                firstItemFocusRequester = recentFirstItemFocusRequester,
                                resultsFocusRequester = activeResultsFocusRequester,
                                onSubmit = {
                                    submitCurrentQuery(uiState.query.trim())
                                    focusResults = true
                                }
                            )
                            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxl))
                        }
                    }
                }
            }
        }

        // Right: results area. The left panel slides away while the grid holds focus, so the
        // posters expand from ~4 to ~6 per row without changing their size.
        val savedResultsScroll = remember(viewModel.hasSavedSearchFocus) {
            if (viewModel.hasSavedSearchFocus) viewModel.savedResultsScrollPosition else null
        }
        val resultsGridState = rememberLazyGridState(
            initialFirstVisibleItemIndex = savedResultsScroll?.first ?: 0,
            initialFirstVisibleItemScrollOffset = savedResultsScroll?.second ?: 0
        )
        // A new query or sort order always starts from the first result. The grid
        // keeps its first visible index across data changes; with the on-screen
        // keyboard narrowing a row from 6 to 4 columns, that stale index used to
        // hide the first row (the intended titles) above the viewport.
        var lastGridOrigin by remember {
            mutableStateOf(uiState.submittedQuery.trim() to sortMode)
        }
        var pendingGridTopReset by remember { mutableStateOf(false) }
        LaunchedEffect(uiState.submittedQuery, sortMode) {
            val origin = uiState.submittedQuery.trim() to sortMode
            if (origin == lastGridOrigin) return@LaunchedEffect
            lastGridOrigin = origin
            // Changing what is shown invalidates the focus/scroll saved for the
            // query we came back from.
            viewModel.hasSavedSearchFocus = false
            restoringSearchFocus.value = false
            pendingGridTopReset = true
            runCatching { resultsGridState.scrollToItem(0) }
        }
        LaunchedEffect(displayResults, pendingGridTopReset) {
            if (pendingGridTopReset && displayResults.isNotEmpty()) {
                runCatching { resultsGridState.scrollToItem(0) }
                pendingGridTopReset = false
            }
        }
        // Intent/franchise resolution arrives after the first textual hits and can
        // prepend a better title (e.g. the upcoming "Tokyo Revengers" before the
        // 2021 series). LazyGrid keeps the previously visible item pinned by key,
        // so the new row 1 stayed hidden until focus entered the grid. While the
        // user is still in the input area, follow the list and keep row 1 visible;
        // while browsing results, leave the viewport where it is.
        val firstResultKey = displayResults.firstOrNull()?.key()
        var lastFirstResultKey by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(firstResultKey, inputAreaActive) {
            if (firstResultKey == null) {
                lastFirstResultKey = null
                return@LaunchedEffect
            }
            val firstChanged = firstResultKey != lastFirstResultKey
            lastFirstResultKey = firstResultKey
            if (firstChanged && inputAreaActive && !restoringSearchFocus.value) {
                runCatching { resultsGridState.scrollToItem(0) }
            }
        }
        // Skeleton only while there is nothing real to show. Once any hit arrives the grid
        // takes over even if slower catalogs are still loading (footer covers the rest).
        val showGhostSkeleton = (hasPendingUnsubmittedQuery || uiState.isSearching || uiState.moodLoading) &&
            displayResults.isEmpty()

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clipToBounds()
                .recompositionHighlighter()
        ) {
            val showMoodToolbar = uiState.moodHasSearched ||
                uiState.moodFilters.activeCount > 0 ||
                uiState.moodChips.isNotEmpty()
            Column(modifier = Modifier.fillMaxSize()) {
                if (showMoodToolbar) {
                    MoodToolbar(
                        chips = uiState.moodChips,
                        discovery = uiState.moodDiscovery,
                        resultCount = displayResults.size,
                        semanticQuery = uiState.moodSemanticQuery,
                        startPadding = if (inputAreaActive) {
                            NuvioTheme.spacing.lg
                        } else {
                            SIDEBAR_COLLAPSED_CLEARANCE
                        },
                        onRemoveChip = { chip ->
                            viewModel.onEvent(SearchEvent.RemoveMoodChip(chip))
                        },
                        onDiscoveryChange = { value ->
                            viewModel.onEvent(SearchEvent.MoodDiscoveryChanged(value))
                        },
                        firstFocusRequester = moodToolbarFirstFocusRequester,
                        resultsFocusRequester = resultsFirstItemFocusRequester,
                        onUpToSearch = {
                            runCatching { searchFocusRequester.requestFocus() }
                        }
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    when {
                        displayResults.isNotEmpty() -> {
                            SingleSearchResultsGrid(
                                entries = displayResults,
                                gridState = resultsGridState,
                                posterCardStyle = posterCardStyle,
                                showPosterLabels = uiState.posterLabelsEnabled,
                                isItemWatched = { item ->
                                    val isSeries = item.apiType.equals("series", ignoreCase = true) ||
                                        item.apiType.equals("tv", ignoreCase = true)
                                    if (isSeries) item.id in watchedSeriesIds else item.id in watchedMovieIds
                                },
                                entryFocusRequester = resultsFirstItemFocusRequester,
                                restorerFocusedIndex = if (restoringSearchFocus.value) viewModel.savedFocusItemIndex else -1,
                                focusedItemIndex = when {
                                    restoringSearchFocus.value -> viewModel.savedFocusItemIndex
                                    focusResults -> 0
                                    else -> -1
                                },
                                onItemFocused = { itemIndex ->
                                    if (focusResults) {
                                        focusResults = false
                                    }
                                    if (restoringSearchFocus.value) {
                                        restoringSearchFocus.value = false
                                        didRestoreSearchFocus.value = true
                                        viewModel.hasSavedSearchFocus = false
                                    }
                                    // User manually navigated to a result: cancel any
                                    // pending auto-focus so it doesn't steal focus later.
                                    pendingFocusMoveToResultsQuery = null
                                    lastFocusedGridItemIndex = itemIndex
                                    // The keyboard slides away while the results hold
                                    // focus. Debounced so a focus bounce during the
                                    // column re-layout cannot make it blink.
                                    scheduleInputAreaHide(140L)
                                },
                                onItemClick = { id, type, addonBaseUrl ->
                                    // Save focus state to ViewModel before navigating
                                    viewModel.savedFocusItemIndex = lastFocusedGridItemIndex.coerceAtLeast(0)
                                    viewModel.savedResultsScrollPosition =
                                        resultsGridState.firstVisibleItemIndex to resultsGridState.firstVisibleItemScrollOffset
                                    viewModel.hasSavedSearchFocus = true
                                    val clickedItem = uiState.catalogRows
                                        .flatMap { it.items }
                                        .firstOrNull { it.id == id }
                                    HeroBackdropState.update(clickedItem?.backdropUrl)
                                    onNavigateToDetail(id, type, addonBaseUrl)
                                },
                                onItemLongPress = { item, addonBaseUrl ->
                                    // I titoli arrivati dal servizio semantico aprono il
                                    // feedback; gli altri restano sul menu poster.
                                    val moodResult = uiState.moodResults.firstOrNull {
                                        searchNormalizeTitle(it.title) == searchNormalizeTitle(item.name)
                                    }
                                    if (moodResult != null) {
                                        viewModel.onEvent(
                                            SearchEvent.MoodFeedbackRequested(moodResult)
                                        )
                                    } else {
                                        viewModel.posterOptions.show(item, addonBaseUrl)
                                    }
                                },
                                onFirstColumnLeftPress = {
                                    if (focusPrimeRail?.invoke() != true) {
                                        showInputArea()
                                        pendingKeyboardFocus = true
                                    }
                                },
                                onFirstRowUpPress = {
                                    // Con la striscia semantica visibile, su dalla
                                    // prima riga porta ai chip/slider; altrimenti
                                    // direttamente al campo di ricerca.
                                    val movedToToolbar = showMoodToolbar && runCatching {
                                        moodToolbarFirstFocusRequester.requestFocus()
                                    }.getOrDefault(false)
                                    if (!movedToToolbar) {
                                        runCatching { searchFocusRequester.requestFocus() }
                                    }
                                },
                                showLoadingFooter = uiState.isSearching ||
                                    hasPendingUnsubmittedQuery ||
                                    uiState.moodLoading,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        showGhostSkeleton -> {
                            SearchResultsSkeletonGrid(
                                posterCardStyle = posterCardStyle,
                                modifier = Modifier
                            )
                        }

                        trimmedQuery.length < MIN_SEARCH_QUERY_LENGTH &&
                            !uiState.isSearching &&
                            !uiState.moodHasSearched -> {
                            EmptyScreenState(
                                title = stringResource(R.string.search_start_title),
                                subtitle = stringResource(R.string.search_start_subtitle),
                                icon = Icons.Default.Search
                            )
                        }

                        uiState.error != null -> {
                            ErrorState(
                                message = uiState.error ?: stringResource(R.string.search_error_failed),
                                onRetry = { viewModel.onEvent(SearchEvent.Retry) },
                                retryFocusRequester = resultsFirstItemFocusRequester
                            )
                        }

                        uiState.moodError != null -> {
                            ErrorState(
                                message = uiState.moodError
                                    ?: stringResource(R.string.search_mood_error_generic),
                                onRetry = { viewModel.onEvent(SearchEvent.MoodRetry) },
                                retryFocusRequester = resultsFirstItemFocusRequester
                            )
                        }

                        (hasPendingUnsubmittedQuery || uiState.isSearching || uiState.moodLoading) -> {
                            SearchResultsSkeletonGrid(
                                posterCardStyle = posterCardStyle,
                                modifier = Modifier
                            )
                        }

                        else -> {
                            EmptyScreenState(
                                title = stringResource(R.string.search_no_results_title),
                                subtitle = stringResource(R.string.search_no_results_subtitle),
                                icon = Icons.Default.Search
                            )
                        }
                    }
                }
            }
        }
        }
    }

    if (uiState.moodFiltersPanelVisible) {
        MoodFiltersDialog(
            initialFilters = uiState.moodFilters,
            onDismiss = { viewModel.onEvent(SearchEvent.MoodFiltersPanelChanged(false)) },
            onApply = { filters ->
                viewModel.onEvent(SearchEvent.MoodFiltersChanged(filters))
                viewModel.onEvent(SearchEvent.MoodFiltersPanelChanged(false))
            }
        )
    }

    val feedbackResult = uiState.moodFeedbackTitle
    if (feedbackResult != null) {
        MoodFeedbackDialog(
            result = feedbackResult,
            onAction = { status ->
                viewModel.onEvent(SearchEvent.MoodFeedback(feedbackResult, status))
            },
            onDismiss = { viewModel.onEvent(SearchEvent.MoodFeedbackRequested(null)) }
        )
    }

    val posterOptionsState by viewModel.posterOptions.state.collectAsState()
    com.nuvio.tv.ui.components.posteroptions.PosterOptionsHost(
        state = posterOptionsState,
        controller = viewModel.posterOptions,
        onNavigateToDetail = { id, type, addonBaseUrl ->
            val clickedItem = uiState.catalogRows
                .flatMap { it.items }
                .firstOrNull { it.id == id }
                ?: uiState.discoverResults.firstOrNull { it.id == id }
            HeroBackdropState.update(clickedItem?.backdropUrl)
            onNavigateToDetail(id, type, addonBaseUrl)
        }
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchInputField(
    query: String,
    canMoveToResults: Boolean,
    moodFiltersActiveCount: Int,
    onOpenMoodFilters: () -> Unit,
    voiceFocusRequester: FocusRequester?,
    searchFocusRequester: FocusRequester,
    onSearchFieldFocusChanged: (Boolean) -> Unit,
    onQueryChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    showVoiceSearch: Boolean,
    isVoiceListening: Boolean,
    voiceRmsLevel: Float,
    onVoiceSearch: () -> Unit,
    discoverFocusRequester: FocusRequester,
    onMoveToResults: () -> Unit,
    onMoveToKeyboard: (() -> Unit)?,
    onOpenDiscover: () -> Unit,
    showDiscoverButton: Boolean,
    sortMode: SearchSortMode,
    sortExpanded: Boolean,
    onSortExpandedChange: (Boolean) -> Unit,
    onSelectSort: (SearchSortMode) -> Unit,
    isScreenActive: Boolean = true
) {
    var isDiscoverButtonFocused by remember { mutableStateOf(false) }
    var isFiltersButtonFocused by remember { mutableStateOf(false) }
    var isVoiceButtonFocused by remember { mutableStateOf(false) }
    var isClearButtonFocused by remember { mutableStateOf(false) }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    val fieldShape = RoundedCornerShape(NuvioTheme.radii.md)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDiscoverButton) {
            IconButton(
                onClick = onOpenDiscover,
                modifier = Modifier
                    .focusRequester(discoverFocusRequester)
                    .onFocusChanged { isDiscoverButtonFocused = it.isFocused }
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                            keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                            onMoveToKeyboard != null
                        ) {
                            onMoveToKeyboard()
                            true
                        } else {
                            false
                        }
                    }
                    .size(NuvioTheme.spacing.xxl)
                    .border(
                        width = if (isDiscoverButtonFocused) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
                        color = if (isDiscoverButtonFocused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border,
                        shape = fieldShape
                    )
                    .background(
                        color = NuvioTheme.colors.BackgroundCard,
                        shape = fieldShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Explore,
                    contentDescription = stringResource(R.string.cd_open_discover),
                    tint = NuvioTheme.colors.TextPrimary
                )
            }
        }

        if (showVoiceSearch) {
            IconButton(
                onClick = onVoiceSearch,
                modifier = Modifier
                    .then(
                        if (voiceFocusRequester != null) {
                            Modifier.focusRequester(voiceFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                    .onFocusChanged { isVoiceButtonFocused = it.isFocused }
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                            keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                            onMoveToKeyboard != null
                        ) {
                            onMoveToKeyboard()
                            true
                        } else {
                            false
                        }
                    }
                    // Stacco netto dal pulsante "Scopri" a sinistra: con lo
                    // spacing della Row (md) i due riquadri quasi si toccavano.
                    .padding(start = NuvioTheme.spacing.xl)
                    .size(NuvioTheme.spacing.xxl)
                    .border(
                        width = if (isVoiceButtonFocused || isVoiceListening) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
                        color = if (isVoiceListening) NuvioTheme.colors.Secondary else if (isVoiceButtonFocused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border,
                        shape = fieldShape
                    )
                    .background(
                        color = if (isVoiceListening) NuvioTheme.colors.Secondary.copy(alpha = 0.15f) else NuvioTheme.colors.BackgroundCard,
                        shape = fieldShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = stringResource(R.string.cd_voice_search),
                    tint = if (isVoiceListening) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextPrimary
                )
            }
        }

        // Display-only field: the virtual keyboard is the only input method, so no IME is
        // ever shown (and the FireStick's native keyboard never pops up).
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .focusRequester(searchFocusRequester)
                .focusProperties {
                    canFocus = isScreenActive
                }
                .onFocusChanged { focusState ->
                    isSearchFieldFocused = focusState.isFocused
                    onSearchFieldFocusChanged(focusState.isFocused)
                }
                // Pointer clicks (mouse / air-mouse / touch) on the field open the in-app
                // virtual keyboard, instead of being ignored like a non-interactive Box.
                .fillMaxSize()
                .clickable { onMoveToKeyboard?.invoke() }
                .pointerInput(onMoveToKeyboard) {
                    detectTapGestures { onMoveToKeyboard?.invoke() }
                }
                .onPreviewKeyEvent { keyEvent ->
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_DPAD_CENTER -> {
                            if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                onSubmit()
                            }
                            return@onPreviewKeyEvent true
                        }

                        // Down from the field goes straight to the results when there
                        // are any ("direttamente sotto il campo"); only the empty
                        // state falls back to the keyboard.
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (canMoveToResults) {
                                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                    onMoveToResults()
                                }
                                return@onPreviewKeyEvent true
                            }
                            if (onMoveToKeyboard != null) {
                                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                    onMoveToKeyboard()
                                }
                                return@onPreviewKeyEvent true
                            }
                        }

                        // Scopri sits in the same row, left of the field: up jumps
                        // there directly instead of wrapping around to the results.
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                if (runCatching { discoverFocusRequester.requestFocus() }
                                        .getOrDefault(false)
                                ) {
                                    return@onPreviewKeyEvent true
                                }
                                if (canMoveToResults) {
                                    onMoveToResults()
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                    }
                    false
                }
                .background(
                    color = NuvioTheme.colors.BackgroundCard,
                    shape = fieldShape
                )
                .border(
                    width = if (isSearchFieldFocused) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
                    color = if (isSearchFieldFocused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border,
                    shape = fieldShape
                )
        ) {
            Text(
                text = if (query.isEmpty()) {
                    stringResource(R.string.search_hybrid_placeholder)
                } else {
                    query
                },
                style = androidx.tv.material3.MaterialTheme.typography.titleMedium,
                color = if (query.isEmpty()) NuvioTheme.colors.TextTertiary else NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }

        if (query.isNotEmpty()) {
            IconButton(
                onClick = { onQueryChanged("") },
                modifier = Modifier
                    .onFocusChanged { isClearButtonFocused = it.isFocused }
                    .size(NuvioTheme.spacing.xxl)
                    .border(
                        width = if (isClearButtonFocused) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
                        color = if (isClearButtonFocused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border,
                        shape = fieldShape
                    )
                    .background(
                        color = NuvioTheme.colors.BackgroundCard,
                        shape = fieldShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_clear_search),
                    tint = NuvioTheme.colors.TextPrimary
                )
            }
        }

        IconButton(
            onClick = onOpenMoodFilters,
            modifier = Modifier
                .onFocusChanged { isFiltersButtonFocused = it.isFocused }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                        keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                        onMoveToKeyboard != null
                    ) {
                        onMoveToKeyboard()
                        true
                    } else {
                        false
                    }
                }
                .size(NuvioTheme.spacing.xxl)
                .border(
                    width = if (isFiltersButtonFocused || moodFiltersActiveCount > 0) {
                        NuvioTheme.spacing.xxs
                    } else {
                        NuvioTheme.spacing.hairline
                    },
                    color = if (isFiltersButtonFocused) {
                        NuvioTheme.colors.FocusRing
                    } else if (moodFiltersActiveCount > 0) {
                        NuvioTheme.colors.Secondary
                    } else {
                        NuvioTheme.colors.Border
                    },
                    shape = fieldShape
                )
                .background(
                    color = if (moodFiltersActiveCount > 0) {
                        NuvioTheme.colors.Secondary.copy(alpha = 0.18f)
                    } else {
                        NuvioTheme.colors.BackgroundCard
                    },
                    shape = fieldShape
                )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
            ) {
                Icon(
                    imageVector = Icons.Default.FilterList,
                    contentDescription = stringResource(R.string.search_mood_filters),
                    tint = if (moodFiltersActiveCount > 0) {
                        NuvioTheme.colors.Secondary
                    } else {
                        NuvioTheme.colors.TextPrimary
                    },
                    modifier = Modifier.size(18.dp)
                )
                if (moodFiltersActiveCount > 0) {
                    Text(
                        text = moodFiltersActiveCount.toString(),
                        style = androidx.tv.material3.MaterialTheme.typography.labelMedium,
                        color = NuvioTheme.colors.Secondary
                    )
                }
            }
        }

        // Sort menu: same dropdown the Library uses, parked at the end of the bar so it
        // never sits on top of the results grid (the old chip row did).
        DropdownPicker(
            modifier = Modifier
                .width(180.dp)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                        return@onPreviewKeyEvent false
                    }
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        // Same contract as the field: up = Scopri, down = results.
                        KeyEvent.KEYCODE_DPAD_UP ->
                            runCatching { discoverFocusRequester.requestFocus() }
                                .getOrDefault(false)

                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (canMoveToResults) {
                                onMoveToResults()
                                true
                            } else {
                                // No results yet: let the default search find the
                                // keyboard / empty state below.
                                false
                            }
                        }

                        else -> false
                    }
                },
            title = stringResource(R.string.search_sort_title),
            value = stringResource(sortMode.labelRes),
            selectedValue = sortMode.name,
            expanded = sortExpanded,
            options = SearchSortMode.entries.map {
                DropdownOption(stringResource(it.labelRes), it.name)
            },
            onExpandedChange = onSortExpandedChange,
            onSelect = { option ->
                SearchSortMode.entries.firstOrNull { it.name == option.value }
                    ?.let(onSelectSort)
                onSortExpandedChange(false)
            }
        )
    }
}

private val SearchSortMode.labelRes: Int
    get() = when (this) {
        SearchSortMode.POPULARITY -> R.string.search_sort_popularity
        SearchSortMode.RELEASE -> R.string.search_sort_release
        SearchSortMode.RATING -> R.string.search_sort_rating
    }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RecentSearchesPanel(
    recentSearches: List<String>,
    onSearchSelected: (String) -> Unit,
    onSectionFocusChanged: (Boolean) -> Unit,
    firstItemFocusRequester: FocusRequester,
    resultsFocusRequester: FocusRequester? = null,
    onSubmit: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .focusGroup()
            .onFocusChanged { state ->
                onSectionFocusChanged(state.hasFocus || state.isFocused)
            },
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.search_recent_title),
            style = androidx.tv.material3.MaterialTheme.typography.titleSmall,
            color = NuvioTheme.colors.TextPrimary
        )

        recentSearches.forEachIndexed { index, recentQuery ->
            val isLast = index == recentSearches.lastIndex
            Button(
                onClick = { onSearchSelected(recentQuery) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .then(
                        if (index == 0) {
                            Modifier.focusRequester(firstItemFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                    .then(
                        // Right from a recent search jumps straight into the results grid,
                        // same as the virtual keyboard's last column.
                        if (resultsFocusRequester != null) {
                            Modifier.focusProperties { right = resultsFocusRequester }
                        } else {
                            Modifier
                        }
                    )
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && isLast) {
                            if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                onSubmit()
                            }
                            true
                        } else {
                            false
                        }
                    },
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                    focusedContainerColor = NuvioTheme.colors.FocusBackground,
                    focusedContentColor = NuvioTheme.colors.Primary
                ),
                shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md))
            ) {
                Text(
                    text = recentQuery,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(
    ExperimentalTvMaterial3Api::class,
    ExperimentalComposeUiApi::class
)
@Composable
private fun SingleSearchResultsGrid(
    entries: List<SearchGridEntry>,
    gridState: LazyGridState,
    onItemClick: (String, String, String) -> Unit,
    modifier: Modifier = Modifier,
    posterCardStyle: PosterCardStyle = PosterCardDefaults.Style,
    showPosterLabels: Boolean = true,
    isItemWatched: (MetaPreview) -> Boolean = { false },
    onItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    focusedItemIndex: Int = -1,
    restorerFocusedIndex: Int = -1,
    onItemFocused: (itemIndex: Int) -> Unit = {},
    entryFocusRequester: FocusRequester? = null,
    onFirstColumnLeftPress: () -> Unit = {},
    onFirstRowUpPress: () -> Unit = {},
    showLoadingFooter: Boolean = false,
    interactive: Boolean = true
) {
    val itemFocusRequestersByKey = remember { mutableMapOf<String, FocusRequester>() }
    var lastRequestedFocusItemKey by remember { mutableStateOf<String?>(null) }
    var lastFocusedItemIndex by remember { mutableIntStateOf(-1) }

    val latestOnItemClick by rememberUpdatedState(onItemClick)
    val latestOnItemLongPress by rememberUpdatedState(onItemLongPress)
    val latestIsItemWatched by rememberUpdatedState(isItemWatched)
    val latestOnItemFocused by rememberUpdatedState(onItemFocused)
    val latestOnFirstColumnLeftPress by rememberUpdatedState(onFirstColumnLeftPress)
    val latestOnFirstRowUpPress by rememberUpdatedState(onFirstRowUpPress)

    LaunchedEffect(entries) {
        val validKeys = entries.mapTo(mutableSetOf()) { it.key() }
        itemFocusRequestersByKey.keys.retainAll(validKeys)
        if (lastRequestedFocusItemKey !in validKeys) {
            lastRequestedFocusItemKey = null
        }
        // A shorter result set (new query, dropped duplicates) can leave the last
        // focused index pointing past the end of the list: entry target and
        // focus restorer would then aim at a card that no longer exists.
        if (lastFocusedItemIndex >= entries.size) {
            lastFocusedItemIndex = -1
        }
    }

    // Restore focus from saved state when focusedItemIndex is set.
    LaunchedEffect(focusedItemIndex, entries) {
        if (!interactive) return@LaunchedEffect
        if (focusedItemIndex >= 0 && focusedItemIndex < entries.size) {
            val targetKey = entries[focusedItemIndex].key()
            if (lastRequestedFocusItemKey == targetKey) return@LaunchedEffect
            val requester = itemFocusRequestersByKey.getOrPut(targetKey) { FocusRequester() }
            repeat(2) { withFrameNanos { } }
            var focused = runCatching { requester.requestFocus() }.isSuccess
            if (!focused) {
                // The grid can be restored further down the list, leaving the
                // target card uncomposed: scroll it into view and retry instead
                // of leaving focus stuck on the keyboard.
                runCatching { gridState.scrollToItem(focusedItemIndex) }
                repeat(2) { withFrameNanos { } }
                focused = runCatching { requester.requestFocus() }.isSuccess
            }
            if (focused) {
                lastRequestedFocusItemKey = targetKey
            }
        } else {
            lastRequestedFocusItemKey = null
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(start = SIDEBAR_COLLAPSED_CLEARANCE, end = NuvioTheme.spacing.xxxl)
    ) {
        val horizontalSpacing = NuvioTheme.spacing.md
        val verticalSpacing = NuvioTheme.spacing.md
        val columns = run {
            val cols = (maxWidth + horizontalSpacing) /
                (posterCardStyle.width + horizontalSpacing)
            cols.toInt().coerceAtLeast(1)
        }
        // The keyboard's right-arrow FocusRequester lives on exactly one card. If
        // that card is off screen (restored scroll position, shorter result set)
        // the requester is never attached and the move fails silently, so aim it
        // at a card that is on screen right now.
        val visibleIndices = gridState.layoutInfo.visibleItemsInfo.map { it.index }
        val entryTargetIndex = (if (lastFocusedItemIndex >= 0 && lastFocusedItemIndex in visibleIndices) {
            lastFocusedItemIndex
        } else {
            visibleIndices.firstOrNull() ?: 0
        }).coerceIn(0, (entries.size - 1).coerceAtLeast(0))

        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            modifier = Modifier
                .fillMaxSize()
                .focusGroup()
                .dpadRepeatThrottle()
                .focusRestorer {
                    if (!interactive) {
                        FocusRequester.Default
                    } else {
                        val idx = if (lastFocusedItemIndex >= 0) lastFocusedItemIndex else restorerFocusedIndex
                        val validIdx = idx.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
                        entries.getOrNull(validIdx)
                            ?.let { itemFocusRequestersByKey.getOrPut(it.key()) { FocusRequester() } }
                            ?: FocusRequester.Default
                    }
                },
            contentPadding = PaddingValues(top = NuvioTheme.spacing.xxl, bottom = NuvioTheme.spacing.xxl),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing)
        ) {
            gridItemsIndexed(
                items = entries,
                key = { index, entry -> entry.key() },
                contentType = { _, entry -> entry.item.apiType }
            ) { index, entry ->
                val isFirstColumn = index % columns == 0
                val isEntryTarget = interactive && entryFocusRequester != null &&
                    index == entryTargetIndex
                val cardFocusRequester = if (interactive) {
                    remember(entry.key()) {
                        itemFocusRequestersByKey.getOrPut(entry.key()) { FocusRequester() }
                    }
                } else {
                    null
                }

                GridContentCard(
                    item = entry.item,
                    onClick = {
                        if (interactive) latestOnItemClick(entry.item.id, entry.item.apiType, entry.addonBaseUrl)
                    },
                    posterCardStyle = posterCardStyle,
                    showLabel = showPosterLabels,
                    isWatched = latestIsItemWatched(entry.item),
                    focusRequester = cardFocusRequester,
                    // The keyboard/recents right-arrow target must live on the focusable
                    // Card: attaching it to the outer Column never receives focus.
                    extraFocusRequester = if (isEntryTarget) entryFocusRequester else null,
                    // Posters streaming in during live search: no fade-in animation, the
                    // per-frame invalidations jank the Fire TV while the grid fills up.
                    imageCrossfade = false,
                    onLongPress = {
                        if (interactive) latestOnItemLongPress(entry.item, entry.addonBaseUrl)
                    },
                    onFocused = {
                        if (interactive) {
                            if (lastFocusedItemIndex != index) {
                                lastFocusedItemIndex = index
                                latestOnItemFocused(index)
                            }
                        }
                    },
                    modifier = Modifier.then(
                        if (interactive && (isFirstColumn || index < columns)) {
                            Modifier.onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                                    return@onPreviewKeyEvent false
                                }
                                when (keyEvent.nativeKeyEvent.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                                        if (isFirstColumn) {
                                            latestOnFirstColumnLeftPress()
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    // With the left panel collapsed the Scopri button
                                    // overlaps the first column, so geometry sends an
                                    // up-press from the first row there. The field is
                                    // what's laid out directly above the results, so
                                    // route the first row's up-press to it instead.
                                    KeyEvent.KEYCODE_DPAD_UP -> {
                                        if (index < columns) {
                                            latestOnFirstRowUpPress()
                                            true
                                        } else {
                                            false
                                        }
                                    }

                                    else -> false
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
                )
            }

            if (showLoadingFooter) {
                item(key = "search_loading_more") {
                    // One shared brush: per-item shimmer brushes create an
                    // infinite transition each, invalidating every frame.
                    val shimmerBrush = rememberShimmerBrush()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = NuvioTheme.spacing.lg),
                        horizontalArrangement = Arrangement.spacedBy(horizontalSpacing)
                    ) {
                        repeat(4) {
                            GhostPosterCard(
                                posterCardStyle = posterCardStyle,
                                shimmerBrush = shimmerBrush
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Non-focusable ghost poster shown while more search results are on the way. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodToolbar(
    chips: List<MoodChip>,
    discovery: Float,
    resultCount: Int,
    semanticQuery: String,
    startPadding: Dp,
    onRemoveChip: (MoodChip) -> Unit,
    onDiscoveryChange: (Float) -> Unit,
    firstFocusRequester: FocusRequester,
    resultsFocusRequester: FocusRequester,
    onUpToSearch: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // Con la tastiera visibile il pannello sinistro copre già il rail;
            // quando il pannello collassa la striscia deve arretrare della stessa
            // clearance della griglia, altrimenti le etichette finiscono sotto
            // la sidebar (prima si vedeva solo la "a" di "Scoperta").
            .padding(start = startPadding, end = NuvioTheme.spacing.lg)
            .padding(bottom = NuvioTheme.spacing.xs),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .onPreviewKeyEvent { event ->
                        // Prima riga della striscia: su torna al campo di ricerca.
                        if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_UP &&
                            event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN
                        ) {
                            onUpToSearch()
                            true
                        } else {
                            false
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                chips.forEachIndexed { index, chip ->
                    Button(
                        onClick = { onRemoveChip(chip) },
                        modifier = if (index == 0) {
                            Modifier.focusRequester(firstFocusRequester)
                        } else {
                            Modifier
                        },
                        colors = ButtonDefaults.colors(
                            containerColor = NuvioTheme.colors.BackgroundCard,
                            contentColor = NuvioTheme.colors.TextPrimary,
                            focusedContainerColor = NuvioTheme.colors.FocusBackground,
                            focusedContentColor = NuvioTheme.colors.Primary
                        ),
                        shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.sm))
                    ) {
                        Text(
                            text = "${chip.label}: ${chip.display}  ✕",
                            style = androidx.tv.material3.MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.search_mood_count, resultCount),
                style = androidx.tv.material3.MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextSecondary
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.search_mood_discovery),
                style = androidx.tv.material3.MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextSecondary
            )
            Text(
                text = stringResource(R.string.search_mood_discovery_popular),
                style = androidx.tv.material3.MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextTertiary
            )
            Slider(
                value = discovery,
                onValueChange = onDiscoveryChange,
                valueRange = 0f..1f,
                steps = 9,
                modifier = Modifier
                    .width(200.dp)
                    .then(
                        if (chips.isEmpty()) {
                            Modifier.focusRequester(firstFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                    .focusProperties { down = resultsFocusRequester }
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                            return@onPreviewKeyEvent false
                        }
                        when (event.nativeKeyEvent.keyCode) {
                            // Senza chip la prima riga è questa: su torna al campo.
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                if (chips.isEmpty()) {
                                    onUpToSearch()
                                    true
                                } else {
                                    false
                                }
                            }
                            // Il componente Slider TV consuma il DOWN per decrementare
                            // il valore, quindi il focusProperties non entrerebbe mai in
                            // gioco: intercettiamo il tasto in preview e spostiamo il
                            // focus sui risultati (o su Riprova, se la griglia è in errore).
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                runCatching { resultsFocusRequester.requestFocus() }
                                true
                            }
                            else -> false
                        }
                    }
            )
            Text(
                text = stringResource(R.string.search_mood_discovery_hidden),
                style = androidx.tv.material3.MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextTertiary
            )
            if (semanticQuery.isNotBlank()) {
                Text(
                    text = stringResource(R.string.search_mood_semantic, semanticQuery),
                    style = androidx.tv.material3.MaterialTheme.typography.labelSmall,
                    color = NuvioTheme.colors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

private enum class MoodFilterCategory(
    val titleRes: Int,
    val icon: ImageVector
) {
    TYPE(R.string.search_mood_filter_type, Icons.Default.Tune),
    GENRES(R.string.search_mood_filter_genres, Icons.Default.Category),
    YEARS(R.string.search_mood_filter_years, Icons.Default.CalendarMonth),
    RUNTIME(R.string.search_mood_filter_runtime, Icons.Default.Schedule),
    PROVIDERS(R.string.search_mood_filter_providers, Icons.Default.Tv),
    STATUS(R.string.search_mood_filter_status, Icons.Default.PlayCircleOutline),
    COUNTRY(R.string.search_mood_filter_country, Icons.Default.Public),
    CAST(R.string.search_mood_filter_cast, Icons.Default.Person),
    EXCLUDE(R.string.search_mood_filter_exclude, Icons.Default.Block);

    val hintRes: Int
        get() = when (this) {
            TYPE -> R.string.search_mood_filter_type_hint
            GENRES -> R.string.search_mood_filter_genres_hint
            YEARS -> R.string.search_mood_filter_years_hint
            RUNTIME -> R.string.search_mood_filter_runtime_hint
            PROVIDERS -> R.string.search_mood_filter_providers_hint
            STATUS -> R.string.search_mood_filter_status_hint
            COUNTRY -> R.string.search_mood_filter_country_hint
            CAST -> R.string.search_mood_filter_cast_note
            EXCLUDE -> R.string.search_mood_filter_exclude_hint
        }
}

private fun MoodFilters.countFor(category: MoodFilterCategory): Int = when (category) {
    MoodFilterCategory.TYPE -> mediaTypes.size
    MoodFilterCategory.GENRES -> genres.size
    MoodFilterCategory.YEARS -> if (yearMin != null || yearMax != null) 1 else 0
    MoodFilterCategory.RUNTIME -> if (runtimeMin != null || runtimeMax != null) 1 else 0
    MoodFilterCategory.PROVIDERS -> providers.size
    MoodFilterCategory.STATUS -> seriesStatus.size
    MoodFilterCategory.COUNTRY -> if (country.isNullOrBlank()) 0 else 1
    MoodFilterCategory.CAST -> cast.size
    MoodFilterCategory.EXCLUDE -> excludeTags.size
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val chipShape = RoundedCornerShape(NuvioTheme.radii.full)
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        colors = FilterChipDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.Secondary,
            selectedContainerColor = NuvioTheme.colors.Secondary,
            focusedSelectedContainerColor = NuvioTheme.colors.Secondary,
            contentColor = NuvioTheme.colors.TextSecondary,
            focusedContentColor = NuvioTheme.colors.OnSecondary,
            selectedContentColor = NuvioTheme.colors.OnSecondary,
            focusedSelectedContentColor = NuvioTheme.colors.OnSecondary
        ),
        border = FilterChipDefaults.border(
            border = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                shape = chipShape
            ),
            focusedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.FocusRing),
                shape = chipShape
            ),
            selectedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Secondary),
                shape = chipShape
            ),
            focusedSelectedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.FocusRing),
                shape = chipShape
            )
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
                style = androidx.tv.material3.MaterialTheme.typography.labelLarge,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodTypeChoiceCard(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(NuvioTheme.radii.lg)
    Box(
        modifier = modifier
            .height(96.dp)
            .onFocusChanged { focused = it.isFocused }
    ) {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.colors(
                containerColor = if (selected) {
                    NuvioTheme.colors.Secondary.copy(alpha = 0.12f)
                } else {
                    NuvioTheme.colors.BackgroundCard
                },
                focusedContainerColor = NuvioTheme.colors.FocusBackground
            ),
            border = CardDefaults.border(
                border = if (selected) {
                    Border(
                        border = BorderStroke(
                            NuvioTheme.spacing.hairline,
                            NuvioTheme.colors.Secondary.copy(alpha = 0.55f)
                        ),
                        shape = shape
                    )
                } else {
                    Border(
                        border = BorderStroke(
                            NuvioTheme.spacing.hairline,
                            NuvioTheme.colors.Border.copy(alpha = 0.7f)
                        ),
                        shape = shape
                    )
                },
                focusedBorder = Border(
                    border = BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.FocusRing),
                    shape = shape
                )
            ),
            shape = CardDefaults.shape(shape),
            scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(NuvioTheme.radii.full))
                        .background(
                            if (selected || focused) {
                                NuvioTheme.colors.Secondary.copy(alpha = 0.14f)
                            } else {
                                NuvioTheme.colors.BackgroundElevated
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = when {
                            focused -> NuvioTheme.colors.TextPrimary
                            selected -> NuvioTheme.colors.Secondary
                            else -> NuvioTheme.colors.TextSecondary
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                Text(
                    text = label,
                    style = androidx.tv.material3.MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = when {
                        focused -> NuvioTheme.colors.TextPrimary
                        selected -> NuvioTheme.colors.TextPrimary
                        else -> NuvioTheme.colors.TextSecondary
                    },
                    maxLines = 1
                )
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(NuvioTheme.spacing.sm)
                    .size(20.dp)
                    .clip(RoundedCornerShape(NuvioTheme.radii.full))
                    .background(NuvioTheme.colors.Secondary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = NuvioTheme.colors.OnSecondary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodFilterRailItem(
    category: MoodFilterCategory,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(NuvioTheme.radii.md)
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .onFocusChanged { focused = it.isFocused },
        colors = CardDefaults.colors(
            containerColor = if (selected) {
                NuvioTheme.colors.Secondary.copy(alpha = 0.12f)
            } else {
                Color.Transparent
            },
            focusedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        border = CardDefaults.border(
            border = if (selected) {
                Border(
                    border = BorderStroke(
                        NuvioTheme.spacing.hairline,
                        NuvioTheme.colors.Secondary.copy(alpha = 0.35f)
                    ),
                    shape = shape
                )
            } else {
                Border.None
            },
            focusedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.FocusRing),
                shape = shape
            )
        ),
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NuvioTheme.spacing.sm, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(15.dp)
                    .clip(RoundedCornerShape(NuvioTheme.radii.full))
                    .background(if (selected) NuvioTheme.colors.Secondary else Color.Transparent)
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
            Icon(
                imageVector = category.icon,
                contentDescription = null,
                tint = when {
                    focused -> NuvioTheme.colors.TextPrimary
                    selected -> NuvioTheme.colors.Secondary
                    else -> NuvioTheme.colors.TextSecondary
                },
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
            Text(
                text = stringResource(category.titleRes),
                style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = if (focused || selected) {
                    NuvioTheme.colors.TextPrimary
                } else {
                    NuvioTheme.colors.TextSecondary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (count > 0) {
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.xs))
                Box(
                    modifier = Modifier
                        .heightIn(min = 19.dp)
                        .widthIn(min = 21.dp)
                        .clip(RoundedCornerShape(NuvioTheme.radii.full))
                        .background(
                            if (focused) {
                                NuvioTheme.colors.Secondary
                            } else {
                                NuvioTheme.colors.Secondary.copy(alpha = 0.16f)
                            }
                        )
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = count.toString(),
                        style = androidx.tv.material3.MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (focused) {
                            NuvioTheme.colors.OnSecondary
                        } else {
                            NuvioTheme.colors.Secondary
                        }
                    )
                }
            }
        }
    }
}

private data class MoodRangePreset(val min: Int?, val max: Int?, val labelRes: Int)

private val MOOD_RUNTIME_PRESETS = listOf(
    MoodRangePreset(null, 90, R.string.search_mood_runtime_short),
    MoodRangePreset(90, 120, R.string.search_mood_runtime_medium),
    MoodRangePreset(120, 150, R.string.search_mood_runtime_long),
    MoodRangePreset(150, null, R.string.search_mood_runtime_very_long)
)

private val MOOD_YEAR_PRESETS = listOf(
    MoodRangePreset(2020, null, R.string.search_mood_years_2020),
    MoodRangePreset(2010, 2019, R.string.search_mood_years_2010),
    MoodRangePreset(2000, 2009, R.string.search_mood_years_2000),
    MoodRangePreset(1990, 1999, R.string.search_mood_years_1990)
)

private val MOOD_GENRES = listOf(
    "Azione", "Avventura", "Animazione", "Commedia", "Crime", "Documentario",
    "Dramma", "Famiglia", "Fantasy", "Guerra", "Horror", "Mistero", "Musica",
    "Romantico", "Fantascienza", "Storia", "Thriller", "Western"
)

private val MOOD_PROVIDERS = listOf(
    "netflix" to "Netflix",
    "amazon prime video" to "Prime Video",
    "disney plus" to "Disney+",
    "now tv" to "NOW",
    "rai play" to "RaiPlay",
    "mediaset infinity" to "Infinity",
    "apple tv plus" to "Apple TV+",
    "paramount plus" to "Paramount+",
    "max" to "Max",
    "crunchyroll" to "Crunchyroll",
    "timvision" to "TIMVISION"
)

private val MOOD_STATUSES = listOf(
    "Returning Series" to R.string.search_mood_status_ongoing,
    "Ended" to R.string.search_mood_status_ended,
    "In Production" to R.string.search_mood_status_production
)

private val MOOD_COUNTRIES = listOf(
    "IT" to R.string.search_mood_country_it,
    "US" to R.string.search_mood_country_us,
    "GB" to R.string.search_mood_country_gb,
    "FR" to R.string.search_mood_country_fr,
    "DE" to R.string.search_mood_country_de,
    "ES" to R.string.search_mood_country_es
)

private val MOOD_EXCLUDES = listOf(
    "violenza" to R.string.search_mood_exclude_violence,
    "sesso" to R.string.search_mood_exclude_sex,
    "droga" to R.string.search_mood_exclude_drugs
)

private fun toggleValue(values: List<String>, value: String): List<String> =
    if (value in values) values - value else values + value

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MoodFiltersDialog(
    initialFilters: MoodFilters,
    onDismiss: () -> Unit,
    onApply: (MoodFilters) -> Unit
) {
    var draft by remember(initialFilters) { mutableStateOf(initialFilters) }
    var castText by remember(initialFilters) {
        mutableStateOf(initialFilters.cast.joinToString(", "))
    }
    var selectedCategoryName by rememberSaveable { mutableStateOf(MoodFilterCategory.TYPE.name) }
    val selectedCategory = MoodFilterCategory.entries
        .firstOrNull { it.name == selectedCategoryName }
        ?: MoodFilterCategory.TYPE
    val firstSectionFocus = remember { FocusRequester() }
    val contentFirstFocus = remember { FocusRequester() }
    val contentScrollState = rememberScrollState()
    val bodyHeight = (LocalConfiguration.current.screenHeightDp.dp - 210.dp)
        .coerceIn(240.dp, 330.dp)
    val activeCount = draft.activeCount

    LaunchedEffect(Unit) {
        delay(120)
        runCatching { firstSectionFocus.requestFocus() }
    }
    LaunchedEffect(selectedCategory) {
        contentScrollState.scrollTo(0)
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = "",
        width = 860.dp,
        usePlatformDefaultWidth = false,
        containerBrush = Brush.verticalGradient(
            listOf(NuvioTheme.colors.BackgroundElevated, NuvioTheme.colors.Background)
        ),
        containerBorderColor = NuvioTheme.colors.Border.copy(alpha = 0.85f),
        contentPadding = NuvioTheme.spacing.lg,
        contentSpacing = NuvioTheme.spacing.sm,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                NuvioTheme.colors.Secondary.copy(alpha = 0.07f),
                                Color.Transparent
                            )
                        )
                    )
            )
        },
        header = { MoodFiltersHeader(activeCount = activeCount) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(bodyHeight)
        ) {
            Column(
                modifier = Modifier
                    .width(236.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(NuvioTheme.radii.lg))
                    .background(NuvioTheme.colors.BackgroundCard.copy(alpha = 0.55f))
                    .border(
                        width = NuvioTheme.spacing.hairline,
                        color = NuvioTheme.colors.Border.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(NuvioTheme.radii.lg)
                    )
                    .padding(vertical = 6.dp, horizontal = 6.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
            ) {
                MoodFilterCategory.entries.forEach { category ->
                    MoodFilterRailItem(
                        category = category,
                        count = draft.countFor(category),
                        selected = category == selectedCategory,
                        onClick = { selectedCategoryName = category.name },
                        modifier = Modifier
                            .then(
                                if (category == MoodFilterCategory.TYPE) {
                                    Modifier.focusRequester(firstSectionFocus)
                                } else {
                                    Modifier
                                }
                            )
                            .focusProperties { right = contentFirstFocus }
                    )
                }
            }

            Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
            Box(
                modifier = Modifier
                    .width(NuvioTheme.spacing.hairline)
                    .fillMaxHeight()
                    .background(NuvioTheme.colors.Border.copy(alpha = 0.55f))
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(contentScrollState)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(NuvioTheme.radii.md))
                            .background(NuvioTheme.colors.Secondary.copy(alpha = 0.10f))
                            .border(
                                width = NuvioTheme.spacing.hairline,
                                color = NuvioTheme.colors.Secondary.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(NuvioTheme.radii.md)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = selectedCategory.icon,
                            contentDescription = null,
                            tint = NuvioTheme.colors.Secondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(selectedCategory.titleRes),
                            style = androidx.tv.material3.MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = NuvioTheme.colors.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(selectedCategory.hintRes),
                            style = androidx.tv.material3.MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                    val sectionCount = draft.countFor(selectedCategory)
                    if (sectionCount > 0) {
                        Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                        Box(
                            modifier = Modifier
                                .heightIn(min = 24.dp)
                                .widthIn(min = 26.dp)
                                .clip(RoundedCornerShape(NuvioTheme.radii.full))
                                .background(NuvioTheme.colors.Secondary)
                                .padding(horizontal = NuvioTheme.spacing.sm),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = sectionCount.toString(),
                                style = androidx.tv.material3.MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = NuvioTheme.colors.OnSecondary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

                when (selectedCategory) {
                    MoodFilterCategory.TYPE -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                        ) {
                            MoodTypeChoiceCard(
                                label = stringResource(R.string.search_mood_filter_all),
                                icon = Icons.Default.Tune,
                                selected = draft.mediaTypes.isEmpty(),
                                onClick = { draft = draft.copy(mediaTypes = emptyList()) },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(contentFirstFocus)
                            )
                            MoodTypeChoiceCard(
                                label = stringResource(R.string.search_mood_filter_movies),
                                icon = Icons.Default.Movie,
                                selected = draft.mediaTypes == listOf("movie"),
                                onClick = { draft = draft.copy(mediaTypes = listOf("movie")) },
                                modifier = Modifier.weight(1f)
                            )
                            MoodTypeChoiceCard(
                                label = stringResource(R.string.search_mood_filter_series),
                                icon = Icons.Default.Tv,
                                selected = draft.mediaTypes == listOf("tv"),
                                onClick = { draft = draft.copy(mediaTypes = listOf("tv")) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    MoodFilterCategory.GENRES -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_GENRES.forEachIndexed { index, genre ->
                                MoodFilterChip(
                                    label = genre,
                                    selected = genre in draft.genres,
                                    onClick = {
                                        draft = draft.copy(genres = toggleValue(draft.genres, genre))
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }

                    MoodFilterCategory.YEARS -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_YEAR_PRESETS.forEachIndexed { index, preset ->
                                val selected =
                                    draft.yearMin == preset.min && draft.yearMax == preset.max
                                MoodFilterChip(
                                    label = stringResource(preset.labelRes),
                                    selected = selected,
                                    onClick = {
                                        draft = if (selected) {
                                            draft.copy(yearMin = null, yearMax = null)
                                        } else {
                                            draft.copy(yearMin = preset.min, yearMax = preset.max)
                                        }
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }

                    MoodFilterCategory.RUNTIME -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_RUNTIME_PRESETS.forEachIndexed { index, preset ->
                                val selected =
                                    draft.runtimeMin == preset.min && draft.runtimeMax == preset.max
                                MoodFilterChip(
                                    label = stringResource(preset.labelRes),
                                    selected = selected,
                                    onClick = {
                                        draft = if (selected) {
                                            draft.copy(runtimeMin = null, runtimeMax = null)
                                        } else {
                                            draft.copy(
                                                runtimeMin = preset.min,
                                                runtimeMax = preset.max
                                            )
                                        }
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }

                    MoodFilterCategory.PROVIDERS -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_PROVIDERS.forEachIndexed { index, (value, label) ->
                                MoodFilterChip(
                                    label = label,
                                    selected = value in draft.providers,
                                    onClick = {
                                        draft = draft.copy(
                                            providers = toggleValue(draft.providers, value)
                                        )
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }

                    MoodFilterCategory.STATUS -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_STATUSES.forEachIndexed { index, (value, labelRes) ->
                                MoodFilterChip(
                                    label = stringResource(labelRes),
                                    selected = value in draft.seriesStatus,
                                    onClick = {
                                        draft = draft.copy(
                                            seriesStatus = toggleValue(draft.seriesStatus, value)
                                        )
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }

                    MoodFilterCategory.COUNTRY -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_COUNTRIES.forEachIndexed { index, (value, labelRes) ->
                                MoodFilterChip(
                                    label = stringResource(labelRes),
                                    selected = draft.country == value,
                                    onClick = {
                                        draft = draft.copy(
                                            country = if (draft.country == value) null else value
                                        )
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }

                    MoodFilterCategory.CAST -> {
                        var castFocused by remember { mutableStateOf(false) }
                        val fieldShape = RoundedCornerShape(NuvioTheme.radii.md)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .background(NuvioTheme.colors.Field, fieldShape)
                                .border(
                                    width = if (castFocused) {
                                        NuvioTheme.spacing.xxs
                                    } else {
                                        NuvioTheme.spacing.hairline
                                    },
                                    color = if (castFocused) {
                                        NuvioTheme.colors.FocusRing
                                    } else {
                                        NuvioTheme.colors.Border
                                    },
                                    shape = fieldShape
                                )
                                .padding(
                                    horizontal = NuvioTheme.spacing.lg,
                                    vertical = NuvioTheme.spacing.md
                                ),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (castText.isBlank()) {
                                Text(
                                    text = stringResource(R.string.search_mood_filter_cast_hint),
                                    style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                                    color = NuvioTheme.colors.TextTertiary
                                )
                            }
                            BasicTextField(
                                value = castText,
                                onValueChange = { value ->
                                    castText = value
                                    draft = draft.copy(
                                        cast = value.split(",")
                                            .map { it.trim() }
                                            .filter { it.isNotEmpty() }
                                    )
                                },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = NuvioTheme.colors.TextPrimary,
                                    fontSize = 16.sp
                                ),
                                cursorBrush = SolidColor(NuvioTheme.colors.Secondary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(contentFirstFocus)
                                    .onFocusChanged { castFocused = it.isFocused }
                            )
                        }
                    }

                    MoodFilterCategory.EXCLUDE -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            MOOD_EXCLUDES.forEachIndexed { index, (value, labelRes) ->
                                MoodFilterChip(
                                    label = stringResource(labelRes),
                                    selected = value in draft.excludeTags,
                                    onClick = {
                                        draft = draft.copy(
                                            excludeTags = toggleValue(draft.excludeTags, value)
                                        )
                                    },
                                    modifier = if (index == 0) {
                                        Modifier.focusRequester(contentFirstFocus)
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(NuvioTheme.spacing.hairline)
                .background(NuvioTheme.colors.Border.copy(alpha = 0.6f))
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(NuvioTheme.radii.full))
                        .background(
                            if (activeCount > 0) {
                                NuvioTheme.colors.Secondary
                            } else {
                                NuvioTheme.colors.TextTertiary
                            }
                        )
                )
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                Text(
                    text = if (activeCount == 0) {
                        stringResource(R.string.search_mood_filters_summary_empty)
                    } else {
                        pluralStringResource(
                            R.plurals.search_mood_filters_summary_plural,
                            activeCount,
                            activeCount
                        )
                    },
                    style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                    color = if (activeCount > 0) {
                        NuvioTheme.colors.TextPrimary
                    } else {
                        NuvioTheme.colors.TextSecondary
                    }
                )
            }
            MoodFilterFooterButton(
                label = stringResource(R.string.search_mood_filter_reset),
                enabled = activeCount > 0,
                onClick = {
                    draft = MoodFilters()
                    castText = ""
                }
            )
            MoodFilterFooterButton(
                label = stringResource(R.string.search_mood_filter_close),
                onClick = onDismiss
            )
            MoodFilterFooterButton(
                label = stringResource(R.string.search_mood_filter_apply),
                primary = true,
                leadingIcon = Icons.Default.Check,
                onClick = { onApply(draft) }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodFiltersHeader(activeCount: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(NuvioTheme.radii.lg))
                .background(NuvioTheme.colors.Secondary.copy(alpha = 0.10f))
                .border(
                    width = NuvioTheme.spacing.hairline,
                    color = NuvioTheme.colors.Secondary.copy(alpha = 0.26f),
                    shape = RoundedCornerShape(NuvioTheme.radii.lg)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                tint = NuvioTheme.colors.Secondary,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.search_mood_filters_title),
                style = androidx.tv.material3.MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.search_mood_filters_subtitle),
                style = androidx.tv.material3.MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (activeCount > 0) {
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(NuvioTheme.radii.full))
                    .background(NuvioTheme.colors.Secondary.copy(alpha = 0.10f))
                    .border(
                        width = NuvioTheme.spacing.hairline,
                        color = NuvioTheme.colors.Secondary.copy(alpha = 0.30f),
                        shape = RoundedCornerShape(NuvioTheme.radii.full)
                    )
                    .padding(horizontal = NuvioTheme.spacing.md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(NuvioTheme.radii.full))
                        .background(NuvioTheme.colors.Secondary)
                )
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                Text(
                    text = pluralStringResource(
                        R.plurals.search_mood_filters_summary_plural,
                        activeCount,
                        activeCount
                    ),
                    style = androidx.tv.material3.MaterialTheme.typography.labelMedium,
                    color = NuvioTheme.colors.TextPrimary
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodFilterFooterButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null
) {
    val shape = RoundedCornerShape(NuvioTheme.radii.md)
    val contentColor = if (primary) {
        NuvioTheme.colors.OnSecondary
    } else {
        NuvioTheme.colors.TextPrimary
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .height(42.dp)
            .widthIn(min = if (primary) 132.dp else 104.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) {
                NuvioTheme.colors.Secondary
            } else {
                NuvioTheme.colors.BackgroundCard
            },
            contentColor = contentColor,
            focusedContainerColor = if (primary) {
                NuvioTheme.colors.Secondary
            } else {
                NuvioTheme.colors.FocusBackground
            },
            focusedContentColor = if (primary) {
                NuvioTheme.colors.OnSecondary
            } else {
                NuvioTheme.colors.Primary
            },
            disabledContainerColor = NuvioTheme.colors.DisabledContainer,
            disabledContentColor = NuvioTheme.colors.DisabledContent
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(
                    NuvioTheme.spacing.hairline,
                    if (primary) {
                        Color.Transparent
                    } else {
                        NuvioTheme.colors.Border.copy(alpha = 0.8f)
                    }
                ),
                shape = shape
            ),
            focusedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.FocusRing),
                shape = shape
            ),
            disabledBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.DisabledBorder),
                shape = shape
            )
        ),
        shape = ButtonDefaults.shape(shape),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.lg)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
        }
        Text(
            text = label,
            style = androidx.tv.material3.MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodFeedbackDialog(
    result: MoodResult,
    onAction: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val firstActionFocus = remember { FocusRequester() }
    LaunchedEffect(result.id) {
        delay(120)
        runCatching { firstActionFocus.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 420.dp, max = 560.dp)
                .background(
                    color = NuvioTheme.colors.BackgroundElevated,
                    shape = RoundedCornerShape(NuvioTheme.radii.lg)
                )
                .border(
                    width = NuvioTheme.spacing.hairline,
                    color = NuvioTheme.colors.Border,
                    shape = RoundedCornerShape(NuvioTheme.radii.lg)
                )
                .padding(NuvioTheme.spacing.xl),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Text(
                text = result.title,
                style = androidx.tv.material3.MaterialTheme.typography.titleLarge,
                color = NuvioTheme.colors.TextPrimary
            )
            if (result.reason.isNotBlank()) {
                Text(
                    text = stringResource(R.string.search_mood_reason, result.reason),
                    style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
            Text(
                text = stringResource(R.string.search_mood_feedback_title),
                style = androidx.tv.material3.MaterialTheme.typography.labelLarge,
                color = NuvioTheme.colors.TextTertiary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
            ) {
                MoodFeedbackButton(
                    label = stringResource(R.string.search_mood_feedback_like),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(firstActionFocus),
                    onClick = { onAction("liked") }
                )
                MoodFeedbackButton(
                    label = stringResource(R.string.search_mood_feedback_dislike),
                    modifier = Modifier.weight(1f),
                    onClick = { onAction("disliked") }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
            ) {
                MoodFeedbackButton(
                    label = stringResource(R.string.search_mood_feedback_skip),
                    modifier = Modifier.weight(1f),
                    onClick = { onAction("skipped") }
                )
                MoodFeedbackButton(
                    label = stringResource(R.string.search_mood_feedback_seen),
                    modifier = Modifier.weight(1f),
                    onClick = { onAction("seen") }
                )
            }
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                    focusedContainerColor = NuvioTheme.colors.FocusBackground,
                    focusedContentColor = NuvioTheme.colors.Primary
                ),
                shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.sm)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.search_mood_filter_close))
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoodFeedbackButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.Primary
        ),
        shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.sm)),
        modifier = modifier
    ) {
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Converte un risultato Ispirazione nella card usata dalla griglia di ricerca. */
private fun MoodResult.toSearchGridEntry(): SearchGridEntry {
    val id = detailId.ifBlank { "tmdb:$mediaType:$tmdbId" }
    val isSeries = mediaType.equals("tv", ignoreCase = true) ||
        mediaType.equals("series", ignoreCase = true)
    return SearchGridEntry(
        item = MetaPreview(
            id = id,
            type = if (isSeries) ContentType.SERIES else ContentType.MOVIE,
            rawType = if (isSeries) "series" else "movie",
            name = title,
            poster = posterUrl,
            posterShape = PosterShape.POSTER,
            background = backdropUrl,
            logo = null,
            description = overview.takeIf { it.isNotBlank() },
            releaseInfo = year?.toString(),
            imdbRating = voteAverage.takeIf { it > 0.0 }?.toFloat(),
            genres = genres,
            runtime = (runtimeMinutes ?: episodeRuntimeMinutes)?.let { "$it min" },
            status = status,
            imdbId = imdbId
        ),
        addonBaseUrl = ""
    )
}

@Composable
private fun GhostPosterCard(
    posterCardStyle: PosterCardStyle, shimmerBrush: Brush) {
    Box(
        modifier = Modifier
            .width(posterCardStyle.width)
            .height(posterCardStyle.height)
            .background(shimmerBrush, shape = RoundedCornerShape(posterCardStyle.cornerRadius))
    )
}

/** Loading skeleton for the search results area: a couple of rows of shimmer ghost posters. */
@Composable
private fun SearchResultsSkeletonGrid(
    posterCardStyle: PosterCardStyle,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(start = SIDEBAR_COLLAPSED_CLEARANCE, end = NuvioTheme.spacing.xxxl)
    ) {
        val horizontalSpacing = NuvioTheme.spacing.md
        val columns = run {
            val cols = (maxWidth + horizontalSpacing) /
                (posterCardStyle.width + horizontalSpacing)
            cols.toInt().coerceAtLeast(1)
        }

        // One shared brush for the whole skeleton: a brush per item spins up an
        // infinite transition each, so every ghost card invalidated every frame.
        val shimmerBrush = rememberShimmerBrush()

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = NuvioTheme.spacing.xxl, bottom = NuvioTheme.spacing.xxl),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            items(columns * 2) {
                GhostPosterCard(
                    posterCardStyle = posterCardStyle,
                    shimmerBrush = shimmerBrush
                )
            }
        }
    }
}

