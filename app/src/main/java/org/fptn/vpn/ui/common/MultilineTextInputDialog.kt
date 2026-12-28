package org.fptn.vpn.ui.common

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fptn.vpn.R
import org.fptn.vpn.network.geo.GeoDataParser.CategoryInfo
import org.fptn.vpn.network.geo.GeoDataParser.DataType
import org.fptn.vpn.network.geo.GeoDataStore
import org.fptn.vpn.ui.theme.Secondary
import org.fptn.vpn.ui.theme.White
import org.fptn.vpn.utils.isTv
import java.text.NumberFormat
import java.util.Locale

private val TOKEN_CLIPBOARD_PREFIXES = listOf("fptn:", "fptnb:")

/** Which geo import directives the edited list accepts. */
enum class ListDirectiveKind {
    NONE,
    DOMAIN,
    IP,
}

private data class TokenRange(val start: Int, val end: Int, val text: String)

private data class DirectiveSuggestion(
    val replacement: String?,
    val label: String,
    val detail: String?,
)

/**
 * The multi-line "edit a domain list" dialog shape shared by the split-tunnel and domain
 * blacklist settings (a plain multi-line text field, Save/Cancel), reproducing each legacy
 * `AlertDialog.Builder` with a custom `EditText` view exactly (6-10 visible lines, save on
 * positive button, dismiss-only on negative).
 *
 * When [directiveKind] is not [ListDirectiveKind.NONE], typing a geo directive
 * (`import_geosite:`, `import_geoip:`) or its value opens an inline
 * suggestion list: directive names first, then categories from the loaded geo files.
 */
@Composable
fun MultilineTextInputDialog(
    title: String,
    hint: String,
    initialText: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    onImportFromFile: (() -> Unit)? = null,
    importedText: String? = null,
    // When true (token dialog): show paste/clear buttons below the field, end-aligned.
    // When false (domain list dialog): no buttons, original behavior.
    showPasteClearIcons: Boolean = false,
    directiveKind: ListDirectiveKind = ListDirectiveKind.NONE,
) {
    val context = LocalContext.current
    val textFieldState = remember { TextFieldState(initialText) }
    val textScrollState = rememberScrollState()
    val text = textFieldState.text.toString()

    var geositeCategories by remember { mutableStateOf<List<CategoryInfo>>(emptyList()) }
    var geoipCategories by remember { mutableStateOf<List<CategoryInfo>>(emptyList()) }
    var categoriesLoaded by remember { mutableStateOf(false) }
    var suppressSuggestions by remember { mutableStateOf(false) }
    val inputTransformation = remember {
        InputTransformation {
            suppressSuggestions = false
        }
    }
    LaunchedEffect(directiveKind) {
        if (directiveKind == ListDirectiveKind.NONE) {
            categoriesLoaded = true
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            val geosite: List<CategoryInfo> = if (directiveKind == ListDirectiveKind.DOMAIN) {
                GeoDataStore.getCategories(context, DataType.GEOSITE)
            } else {
                emptyList()
            }
            val geoip: List<CategoryInfo> = if (directiveKind == ListDirectiveKind.IP) {
                GeoDataStore.getCategories(context, DataType.GEOIP)
            } else {
                emptyList()
            }
            Pair(geosite, geoip)
        }
        geositeCategories = loaded.first
        geoipCategories = loaded.second
        categoriesLoaded = true
    }

    // With a hardware keyboard (emulator, phones with a physical keyboard) focus can leak
    // out of a Compose Dialog: an unhandled Enter/Enter-like key reaches the window behind
    // the dialog, lands on its first focusable row and paints the yellow TV highlight there.
    // Two guards: clear whatever focus the underlying screen still holds when the dialog
    // opens (this composable's body runs in the SCREEN's composition, so LocalFocusManager
    // here is the screen's manager), and auto-focus the text field itself on non-TV so
    // keyboard events stay inside the dialog. On TV the field is not auto-focused — a
    // focused multiline field would trap the D-pad — the first button is focused instead.
    val screenFocusManager = LocalFocusManager.current
    val isTv = remember { context.isTv() }
    val fieldFocusRequester = remember { FocusRequester() }
    val firstButtonFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        screenFocusManager.clearFocus()
    }

    LaunchedEffect(importedText) {
        if (importedText != null) {
            textFieldState.setTextAndPlaceCursorAtEnd(importedText)
        }
    }

    fun onPaste() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clipText: String? = try {
            clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.text?.toString()?.trim()
        } catch (e: Exception) {
            null  // DeadObjectException / SecurityException — silent no-op
        }
        if (clipText != null && TOKEN_CLIPBOARD_PREFIXES.any { clipText.startsWith(it) }) {
            textFieldState.setTextAndPlaceCursorAtEnd(clipText)
        }
    }

    val suggestions = if (showPasteClearIcons || directiveKind == ListDirectiveKind.NONE || suppressSuggestions) {
        emptyList()
    } else {
        computeDirectiveSuggestions(
            text = text,
            selection = textFieldState.selection,
            kind = directiveKind,
            geositeCategories = geositeCategories,
            geoipCategories = geoipCategories,
            categoriesLoaded = categoriesLoaded,
            context = context,
        )
    }

    val dialogDensity = LocalDensity.current
    val maxDialogContentHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    // TV remote: when the multiline field is focused and the IME is closed, D-pad up/down
    // scrolls the text instead of opening the keyboard. At the bottom, D-pad down moves
    // focus to the first dialog button so the rest of the dialog stays reachable. While
    // geo suggestions are visible, D-pad down keeps its normal focus-traversal role.
    val tvScrollKeyModifier = Modifier.onPreviewKeyEvent { event ->
        if (!isTv || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (event.key != Key.DirectionUp && event.key != Key.DirectionDown) return@onPreviewKeyEvent false
        if (suggestions.isNotEmpty()) return@onPreviewKeyEvent false
        val max = textScrollState.maxValue
        if (max <= 0) return@onPreviewKeyEvent false
        val step = (textScrollState.viewportSize / 3).coerceAtLeast(1)
        if (event.key == Key.DirectionDown) {
            if (textScrollState.value >= max) {
                runCatching { firstButtonFocusRequester.requestFocus() }
            } else {
                textScrollState.dispatchRawDelta(step.toFloat())
            }
        } else if (textScrollState.value > 0) {
            textScrollState.dispatchRawDelta(-step.toFloat())
        }
        true
    }
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(title, fontSize = 16.sp, lineHeight = 22.sp)
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                ScrollableDialogContent(maxHeight = maxDialogContentHeight) {
                    if (showPasteClearIcons) {
                        // Token mode: OutlinedTextField + paste/clear buttons below, end-aligned.
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    state = textFieldState,
                                    placeholder = { Text(hint) },
                                    lineLimits = TextFieldLineLimits.MultiLine(
                                        minHeightInLines = 6,
                                        maxHeightInLines = 10,
                                    ),
                                    scrollState = textScrollState,
                                    inputTransformation = inputTransformation,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 10.dp)
                                        .focusRequester(fieldFocusRequester)
                                        .then(tvScrollKeyModifier),
                                )
                                Box(
                                    modifier = Modifier.matchParentSize(),
                                ) {
                                    VerticalScrollbar(
                                        scrollState = textScrollState,
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .fillMaxHeight()
                                            .padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = { onPaste() },
                                    modifier = if (isTv) Modifier.focusRequester(firstButtonFocusRequester) else Modifier,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_content_paste_24),
                                        contentDescription = stringResource(R.string.paste_button),
                                        tint = Secondary,
                                    )
                                }
                                IconButton(onClick = { textFieldState.clearText() }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_baseline_close_24),
                                        contentDescription = stringResource(R.string.clear_button),
                                        tint = Secondary,
                                    )
                                }
                            }
                        }
                    } else {
                        // Default mode: plain OutlinedTextField (domain lists, etc.) plus an
                        // inline suggestion list while a geo directive is being typed.
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    state = textFieldState,
                                    placeholder = { Text(hint) },
                                    lineLimits = TextFieldLineLimits.MultiLine(
                                        minHeightInLines = 6,
                                        maxHeightInLines = 10,
                                    ),
                                    scrollState = textScrollState,
                                    inputTransformation = inputTransformation,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 10.dp)
                                        .focusRequester(fieldFocusRequester)
                                        .then(tvScrollKeyModifier),
                                )
                                Box(
                                    modifier = Modifier.matchParentSize(),
                                ) {
                                    VerticalScrollbar(
                                        scrollState = textScrollState,
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .fillMaxHeight()
                                            .padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
                                    )
                                }
                            }
                            if (suggestions.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .background(
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            shape = RoundedCornerShape(8.dp),
                                        )
                                        .padding(vertical = 4.dp),
                                ) {
                                    items(suggestions) { suggestion ->
                                        DirectiveSuggestionRow(
                                            suggestion = suggestion,
                                            onClick = {
                                                val replacement = suggestion.replacement
                                                val token = currentToken(text, textFieldState.selection)
                                                if (replacement != null && token != null) {
                                                    val cursor = token.start + replacement.length
                                                    textFieldState.edit {
                                                        replace(token.start, token.end, replacement)
                                                        selection = TextRange(cursor)
                                                    }
                                                    suppressSuggestions = true
                                                    runCatching { fieldFocusRequester.requestFocus() }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    LaunchedEffect(Unit) {
                        if (isTv) {
                            runCatching { firstButtonFocusRequester.requestFocus() }
                        } else {
                            fieldFocusRequester.requestFocus()
                        }
                    }
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Row {
                    if (onImportFromFile != null) {
                        TextButton(onClick = onImportFromFile) {
                            Text(stringResource(R.string.token_import_from_file))
                        }
                    }
                    TextButton(
                        onClick = {
                            onSave(text)
                            onDismiss()
                        },
                        modifier = if (isTv && !showPasteClearIcons) Modifier.focusRequester(firstButtonFocusRequester) else Modifier,
                    ) {
                        Text(stringResource(R.string.save_button))
                    }
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel_button))
                }
            }
        },
    )
}

@Composable
private fun DirectiveSuggestionRow(
    suggestion: DirectiveSuggestion,
    onClick: () -> Unit,
) {
    val selectable = suggestion.replacement != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(cornerRadius = 8.dp)
            .clickable(enabled = selectable, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = suggestion.label,
            color = if (selectable) White else White.copy(alpha = 0.6f),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            fontWeight = if (suggestion.detail == null) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        suggestion.detail?.let { detail ->
            Text(
                text = detail,
                color = White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

private fun currentToken(text: String, selection: TextRange): TokenRange? {
    val cursor = selection.start.coerceIn(0, text.length)
    var start = cursor
    while (start > 0 && text[start - 1] != '\n' && text[start - 1] != ',') {
        start--
    }
    var end = cursor
    while (end < text.length && text[end] != '\n' && text[end] != ',') {
        end++
    }
    var tokenStart = start
    while (tokenStart < end && text[tokenStart].isWhitespace()) {
        tokenStart++
    }
    var tokenEnd = end
    while (tokenEnd > tokenStart && text[tokenEnd - 1].isWhitespace()) {
        tokenEnd--
    }
    if (tokenStart >= tokenEnd) {
        return null
    }
    return TokenRange(tokenStart, tokenEnd, text.substring(tokenStart, tokenEnd))
}

private fun computeDirectiveSuggestions(
    text: String,
    selection: TextRange,
    kind: ListDirectiveKind,
    geositeCategories: List<CategoryInfo>,
    geoipCategories: List<CategoryInfo>,
    categoriesLoaded: Boolean,
    context: Context,
): List<DirectiveSuggestion> {
    if (kind == ListDirectiveKind.NONE || !GeoDataStore.isActive(context)) {
        return emptyList()
    }
    val token = currentToken(text, selection) ?: return emptyList()
    val lower = token.text.lowercase(Locale.ROOT)
    val prefixes = when (kind) {
        ListDirectiveKind.DOMAIN -> listOf("import_geosite:")
        ListDirectiveKind.IP -> listOf("import_geoip:")
        ListDirectiveKind.NONE -> emptyList()
    }
    for (prefix in prefixes) {
        if (lower.startsWith(prefix)) {
            val query = token.text.substring(prefix.length).trim()
            return when (prefix) {
                "import_geosite:" -> categorySuggestions(
                    prefix, query, geositeCategories, categoriesLoaded, context,
                )
                "import_geoip:" -> categorySuggestions(
                    prefix, query, geoipCategories, categoriesLoaded, context,
                )
                else -> emptyList()
            }
        }
    }
    if (lower.startsWith("import")) {
        return prefixes
            .filter { it.startsWith(lower) }
            .map { DirectiveSuggestion(replacement = it, label = it, detail = null) }
    }
    return emptyList()
}

private fun categorySuggestions(
    prefix: String,
    query: String,
    categories: List<CategoryInfo>,
    categoriesLoaded: Boolean,
    context: Context,
): List<DirectiveSuggestion> {
    if (!categoriesLoaded) {
        return listOf(
            DirectiveSuggestion(
                replacement = null,
                label = context.getString(R.string.geo_data_checking),
                detail = null,
            )
        )
    }
    if (categories.isEmpty()) {
        return listOf(
            DirectiveSuggestion(
                replacement = null,
                label = context.getString(R.string.geo_directive_no_categories),
                detail = null,
            )
        )
    }
    val q = query.lowercase(Locale.ROOT)
    val format = NumberFormat.getIntegerInstance()
    return categories.asSequence()
        .filter { q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) }
        .sortedWith(
            compareBy<CategoryInfo> {
                if (q.isNotEmpty() && it.name.lowercase(Locale.ROOT).startsWith(q)) 0 else 1
            }.thenBy { it.name }
        )
        .map {
            DirectiveSuggestion(
                replacement = prefix + it.name,
                label = it.name,
                detail = format.format(it.recordCount.toLong()),
            )
        }
        .toList()
}
