package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.ui.util.recompositionHighlighter
import android.view.KeyEvent as AndroidKeyEvent

/**
 * Alphabet + digits laid out as the WuPlay-style 6x6 side keyboard.
 * First row a-f, last row 5-9-0, matching the reference app's native keyboard.
 */
private val KEYBOARD_ROWS: List<List<String>> = listOf(
    listOf("a", "b", "c", "d", "e", "f"),
    listOf("g", "h", "i", "j", "k", "l"),
    listOf("m", "n", "o", "p", "q", "r"),
    listOf("s", "t", "u", "v", "w", "x"),
    listOf("y", "z", "1", "2", "3", "4"),
    listOf("5", "6", "7", "8", "9", "0")
)

internal val SearchVirtualKeyboardKeySize = 34.dp
internal val SearchVirtualKeyboardKeyGap = 4.dp

/**
 * On-screen 6x6 side keyboard used while the search field is focused.
 * Every key is D-pad focusable; [firstKeyFocusRequester] targets the top-left key so the
 * search field can move focus down into the keyboard deterministically.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SearchVirtualKeyboard(
    onKey: (String) -> Unit,
    onSpace: () -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    firstKeyFocusRequester: FocusRequester,
    searchFieldFocusRequester: FocusRequester? = null,
    spaceKeyFocusRequester: FocusRequester? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onMoveToRecents: (() -> Unit)? = null,
    onMoveToResults: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val keys = remember { KEYBOARD_ROWS.flatten() }
    val firstKey = keys.first()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .focusGroup()
            .onFocusChanged { state ->
                onFocusChanged?.invoke(state.hasFocus || state.isFocused)
            }
            .recompositionHighlighter(),
        verticalArrangement = Arrangement.spacedBy(SearchVirtualKeyboardKeyGap)
    ) {
        // Plain rows, not a LazyVerticalGrid: the panel that hosts this keyboard is
        // itself vertically scrollable (540dp Fire TVs), and a lazy grid measured with
        // infinite height throws "Vertically scrollable component was measured with an
        // infinity maximum height constraints" even with userScrollEnabled = false.
        // The keyboard is a fixed 6x6 set of keys, so laziness bought nothing anyway.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .focusGroup()
                .dpadRepeatThrottle(),
            verticalArrangement = Arrangement.spacedBy(SearchVirtualKeyboardKeyGap)
        ) {
            KEYBOARD_ROWS.forEach { rowKeys ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SearchVirtualKeyboardKeyGap)
                ) {
                    rowKeys.forEach { label ->
                        val isLastColumn = KEYBOARD_ROWS.any { it.last() == label }
                        KeyCell(
                            label = label,
                            modifier = Modifier
                                .weight(1f)
                                .height(SearchVirtualKeyboardKeySize)
                                .then(
                                    if (label == firstKey) {
                                        Modifier.focusRequester(firstKeyFocusRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                                .then(
                                    if (searchFieldFocusRequester != null && KEYBOARD_ROWS.first().contains(label)) {
                                        Modifier.focusProperties { up = searchFieldFocusRequester }
                                    } else {
                                        Modifier
                                    }
                                )
                                .onPreviewKeyEvent { event ->
                                    if (event.nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN) {
                                        false
                                    } else {
                                        when {
                                            // DESTRA dall'ultima colonna: ingresso deterministico
                                            // nella prima card dei risultati (pannello chiuso subito).
                                            event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_RIGHT &&
                                                isLastColumn && onMoveToResults != null -> {
                                                onMoveToResults()
                                                true
                                            }
                                            event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN &&
                                                KEYBOARD_ROWS.last().contains(label) -> {
                                                // Move focus into the action row (space/backspace) first, so those
                                                // keys are reachable; the action row's own DPAD_DOWN handler then
                                                // continues to recents/results.
                                                val focused = if (spaceKeyFocusRequester != null) {
                                                    runCatching { spaceKeyFocusRequester.requestFocus() }.getOrDefault(false)
                                                } else {
                                                    false
                                                }
                                                if (focused) {
                                                    return@onPreviewKeyEvent true
                                                }
                                                if (onMoveToRecents != null) {
                                                    onMoveToRecents()
                                                } else if (onMoveToResults != null) {
                                                    onMoveToResults()
                                                } else {
                                                    return@onPreviewKeyEvent false
                                                }
                                                true
                                            }
                                            else -> false
                                        }
                                    }
                                }
                        ) {
                            onKey(label)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(SearchVirtualKeyboardKeyGap))

        // Action row: space + backspace, mirroring the reference layout's bottom strip.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN &&
                        event.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN
                    ) {
                        if (onMoveToRecents != null) {
                            onMoveToRecents()
                        } else if (onMoveToResults != null) {
                            onMoveToResults()
                        } else {
                            return@onPreviewKeyEvent false
                        }
                        true
                    } else {
                        false
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(SearchVirtualKeyboardKeyGap)
        ) {
            KeyCell(
                label = "",
                icon = Icons.Default.SpaceBar,
                modifier = Modifier
                    .weight(1f)
                    .height(SearchVirtualKeyboardKeySize)
                    .then(
                        if (spaceKeyFocusRequester != null) {
                            Modifier.focusRequester(spaceKeyFocusRequester)
                        } else {
                            Modifier
                        }
                    )
            ) {
                onSpace()
            }
            KeyCell(
                label = "",
                icon = Icons.Default.Backspace,
                modifier = Modifier
                    .width(SearchVirtualKeyboardKeySize * 2 + SearchVirtualKeyboardKeyGap)
                    .height(SearchVirtualKeyboardKeySize)
                    .then(
                        // DESTRA da backspace entra nella griglia sulla prima card.
                        if (onMoveToResults != null) {
                            Modifier.onPreviewKeyEvent { event ->
                                if (event.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                                    event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_RIGHT
                                ) {
                                    onMoveToResults()
                                    true
                                } else {
                                    false
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                onBackspace()
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun KeyCell(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val bgColor by animateColorAsState(
        targetValue = if (isFocused) NuvioTheme.colors.FocusBackground else NuvioTheme.colors.BackgroundCard,
        animationSpec = tween(120),
        label = "keyBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border,
        animationSpec = tween(120),
        label = "keyBorder"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (isFocused) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
        animationSpec = tween(120),
        label = "keyBorderWidth"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isFocused) NuvioTheme.colors.FocusContent else NuvioTheme.colors.TextPrimary,
        animationSpec = tween(120),
        label = "keyContent"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .focusable(interactionSource = interactionSource)
            .background(
                color = bgColor,
                shape = RoundedCornerShape(NuvioTheme.radii.md)
            )
            .border(
                width = borderWidth,
                color = borderColor,
                shape = RoundedCornerShape(NuvioTheme.radii.md)
            )
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action == AndroidKeyEvent.ACTION_UP &&
                    (event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                        event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
                        event.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label.ifBlank { "action" },
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = contentColor
            )
        }
    }
}
