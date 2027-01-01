package org.fptn.vpn.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fptn.vpn.R
import org.fptn.vpn.ui.theme.AppTheme
import org.fptn.vpn.utils.isTv

internal sealed interface PhraseSearchState {
    data object Idle : PhraseSearchState
    data class Searching(val progress: Int) : PhraseSearchState
    data class Found(val lineNumber: Int) : PhraseSearchState
    data object NotFound : PhraseSearchState
}

/**
 * Search row shared by the small list editor and the paged multi-million-line
 * editor. The input is always visible; match navigation appears once a query is
 * entered. Arrows reuse the existing back icon (rotated for forward) so the
 * control stays compact on narrow phone dialogs and TV.
 */
@Composable
internal fun PhraseSearchControls(
    query: String,
    onQueryChange: (String) -> Unit,
    onFind: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    enabled: Boolean,
    searching: Boolean,
    statusText: String?,
    showMatchNavigation: Boolean,
    onSearchFieldBack: () -> Unit,
    searchFieldRequester: FocusRequester? = null,
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTv() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    val internalSearchFieldRequester = remember { FocusRequester() }
    val searchFieldFocusRequester = searchFieldRequester ?: internalSearchFieldRequester
    val clearFocusRequester = remember { FocusRequester() }
    val findFocusRequester = remember { FocusRequester() }
    val prevFocusRequester = remember { FocusRequester() }
    val nextFocusRequester = remember { FocusRequester() }
    var showKeyboardOnFocus by remember { mutableStateOf(!isTv) }
    var searchFieldFocused by remember { mutableStateOf(false) }
    var openingKeyboard by remember { mutableStateOf(false) }
    val canNavigate = enabled && query.isNotBlank()
    LaunchedEffect(isTv, searchFieldFocused) {
        if (isTv && searchFieldFocused && !openingKeyboard) {
            delay(80)
            keyboardController?.hide()
            delay(150)
            keyboardController?.hide()
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = stringResource(R.string.large_list_editor_search_hint),
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                    )
                },
                singleLine = true,
                enabled = enabled,
                textStyle = TextStyle(fontSize = 13.sp, lineHeight = 17.sp),
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Search,
                    showKeyboardOnFocus = showKeyboardOnFocus,
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { if (enabled && !searching && query.isNotBlank()) onFind() },
                ),
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = {
                                onQueryChange("")
                                runCatching { searchFieldFocusRequester.requestFocus() }
                            },
                            enabled = enabled,
                            modifier = Modifier
                                .focusRequester(clearFocusRequester)
                                .focusProperties {
                                    if (isTv) {
                                        right = findFocusRequester
                                    }
                                }
                                .tvFocusHighlight(circle = true),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_baseline_close_24),
                                contentDescription = stringResource(R.string.clear_button),
                                tint = if (enabled) AppTheme.colors.accent else AppTheme.colors.textPrimary.copy(alpha = 0.3f),
                            )
                        }
                    }
                } else null,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFieldFocusRequester)
                    .onFocusChanged { searchFieldFocused = it.isFocused }
                    .textFieldFocusKeys()
                    .tvTextFieldBackHandler(onSearchFieldBack)
                    .onPreviewKeyEvent { event ->
                        if (isTv && searchFieldFocused && event.type == KeyEventType.KeyDown &&
                            (event.key == Key.DirectionCenter || event.key == Key.Enter)
                        ) {
                            openingKeyboard = true
                            showKeyboardOnFocus = true
                            focusManager.clearFocus()
                            coroutineScope.launch {
                                delay(50)
                                runCatching { searchFieldFocusRequester.requestFocus() }
                                delay(300)
                                showKeyboardOnFocus = false
                                delay(500)
                                openingKeyboard = false
                            }
                            true
                        } else {
                            false
                        }
                    }
                    .focusProperties {
                        if (isTv && enabled && query.isNotBlank()) {
                            down = findFocusRequester
                        }
                    }
                    .tvFocusHighlight(cornerRadius = 8.dp),
            )
            Spacer(Modifier.width(4.dp))
            TextButton(
                onClick = { if (!searching) onFind() },
                enabled = enabled && query.isNotBlank(),
                modifier = Modifier
                    .focusRequester(findFocusRequester)
                    .focusProperties {
                        if (isTv) {
                            if (query.isNotEmpty()) {
                                left = clearFocusRequester
                            }
                            if (showMatchNavigation) {
                                down = nextFocusRequester
                            }
                        }
                    }
                    .tvFocusHighlight(cornerRadius = 20.dp),
            ) {
                Text(stringResource(R.string.large_list_editor_search_button))
            }
        }
        if (showMatchNavigation) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusText.orEmpty(),
                    color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { if (!searching) onPrev() },
                    enabled = canNavigate,
                    modifier = Modifier
                        .size(40.dp)
                        .focusRequester(prevFocusRequester)
                        .tvFocusHighlight(circle = true),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back_24),
                        contentDescription = stringResource(R.string.large_list_editor_search_prev),
                        tint = if (canNavigate) AppTheme.colors.accent else AppTheme.colors.textPrimary.copy(alpha = 0.3f),
                    )
                }
                IconButton(
                    onClick = { if (!searching) onNext() },
                    enabled = canNavigate,
                    modifier = Modifier
                        .size(40.dp)
                        .focusRequester(nextFocusRequester)
                        .tvFocusHighlight(circle = true),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back_24),
                        contentDescription = stringResource(R.string.large_list_editor_search_next),
                        tint = if (canNavigate) AppTheme.colors.accent else AppTheme.colors.textPrimary.copy(alpha = 0.3f),
                        modifier = Modifier.rotate(180f),
                    )
                }
            }
        }
    }
}

internal fun countNewlines(text: CharSequence, start: Int, end: Int): Int {
    val from = start.coerceIn(0, text.length)
    val to = end.coerceIn(from, text.length)
    var count = 0
    for (i in from until to) {
        if (text[i] == '\n') count++
    }
    return count
}

internal fun lineNumberAtOffset(text: CharSequence, offset: Int): Int =
    1 + countNewlines(text, 0, offset)

internal fun findNextOccurrence(text: String, query: String, from: Int): Int {
    if (query.isEmpty()) return -1
    return text.indexOf(query, from.coerceIn(0, text.length), ignoreCase = true)
}

internal fun findPrevOccurrence(text: String, query: String, before: Int): Int {
    if (query.isEmpty()) return -1
    val limit = before.coerceIn(0, text.length)
    var pos = 0
    var last = -1
    while (pos < limit) {
        val idx = text.indexOf(query, pos, ignoreCase = true)
        if (idx < 0 || idx >= limit) break
        last = idx
        pos = idx + query.length
    }
    return last
}

internal fun findFirstOccurrenceBefore(text: String, query: String, limit: Int): Int {
    if (query.isEmpty()) return -1
    val idx = text.indexOf(query, 0, ignoreCase = true)
    return if (idx >= 0 && idx < limit.coerceIn(0, text.length)) idx else -1
}

internal fun findLastOccurrenceFrom(text: String, query: String, from: Int): Int {
    if (query.isEmpty()) return -1
    var pos = from.coerceIn(0, text.length)
    var last = -1
    while (pos < text.length) {
        val idx = text.indexOf(query, pos, ignoreCase = true)
        if (idx < 0) break
        last = idx
        pos = idx + query.length
    }
    return last
}
