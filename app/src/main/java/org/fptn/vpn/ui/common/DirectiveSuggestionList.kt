package org.fptn.vpn.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.ui.theme.AppTheme

@Composable
internal fun DirectiveSuggestionRow(
    suggestion: DirectiveSuggestion,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectable = suggestion.replacement != null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusHighlight(cornerRadius = 8.dp)
            .clickable(enabled = selectable, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = suggestion.label,
            color = if (selectable) AppTheme.colors.textPrimary else AppTheme.colors.textPrimary.copy(alpha = 0.6f),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            fontWeight = if (suggestion.detail == null) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        suggestion.detail?.let { detail ->
            Text(
                text = detail,
                color = AppTheme.colors.textPrimary.copy(alpha = 0.6f),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
internal fun DirectiveSuggestionList(
    suggestions: List<DirectiveSuggestion>,
    onSuggestionClick: (DirectiveSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val focusRequesters = remember { mutableMapOf<Int, FocusRequester>() }
    var focusedIndex by remember { mutableStateOf<Int?>(null) }
    var pendingIndex by remember { mutableStateOf<Int?>(null) }
    val focusableIndices = remember(suggestions) {
        suggestions.indices.filter { suggestions[it].replacement != null }
    }

    LaunchedEffect(suggestions, pendingIndex) {
        val targetIndex = pendingIndex ?: return@LaunchedEffect
        if (targetIndex !in focusableIndices) {
            pendingIndex = null
            return@LaunchedEffect
        }
        val visibleItems = listState.layoutInfo.visibleItemsInfo
        if (visibleItems.none { it.index == targetIndex }) {
            val firstVisible = visibleItems.firstOrNull()?.index ?: listState.firstVisibleItemIndex
            val lastVisible = visibleItems.lastOrNull()?.index ?: firstVisible
            val visibleCount = (lastVisible - firstVisible + 1).coerceAtLeast(1)
            val desiredFirst = if (targetIndex > lastVisible) {
                (targetIndex - visibleCount + 1).coerceAtLeast(0)
            } else {
                targetIndex
            }
            listState.scrollToItem(desiredFirst)
        }
        repeat(3) {
            withFrameNanos { }
            val requester = focusRequesters.getOrPut(targetIndex) { FocusRequester() }
            if (runCatching { requester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
        }
        pendingIndex = null
    }

    LazyColumn(
        state = listState,
        modifier = modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val direction = when (event.key) {
                Key.DirectionDown -> 1
                Key.DirectionUp -> -1
                else -> return@onPreviewKeyEvent false
            }
            val currentIndex = pendingIndex ?: focusedIndex ?: return@onPreviewKeyEvent false
            val currentPosition = focusableIndices.indexOf(currentIndex)
            if (currentPosition < 0) return@onPreviewKeyEvent false
            val targetPosition = currentPosition + direction
            if (targetPosition !in focusableIndices.indices) {
                return@onPreviewKeyEvent pendingIndex != null
            }
            pendingIndex = focusableIndices[targetPosition]
            true
        },
    ) {
        itemsIndexed(suggestions) { index, suggestion ->
            val selectable = suggestion.replacement != null
            val requester = focusRequesters.getOrPut(index) { FocusRequester() }
            DirectiveSuggestionRow(
                suggestion = suggestion,
                onClick = { onSuggestionClick(suggestion) },
                modifier = if (selectable) {
                    Modifier
                        .focusRequester(requester)
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                focusedIndex = index
                                if (pendingIndex == index) {
                                    pendingIndex = null
                                }
                            } else if (focusedIndex == index) {
                                focusedIndex = null
                            }
                        }
                } else {
                    Modifier
                },
            )
        }
    }
}
