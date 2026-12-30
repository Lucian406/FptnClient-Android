package org.fptn.vpn.ui.common

import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fptn.vpn.R
import org.fptn.vpn.network.geo.GeoDataParser.CategoryInfo
import org.fptn.vpn.network.geo.GeoDataParser.DataType
import org.fptn.vpn.network.geo.GeoDataStore
import org.fptn.vpn.utils.isTv
import java.text.NumberFormat
import java.util.Locale
import org.fptn.vpn.ui.theme.AppTheme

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
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    val isTv = remember { context.isTv() }
    val fieldFocusRequester = remember { FocusRequester() }
    val firstButtonFocusRequester = remember { FocusRequester() }
    val scrollbarFocusRequester = remember { FocusRequester() }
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
    val configuration = LocalConfiguration.current
    val maxDialogContentHeight = (configuration.screenHeightDp * 0.6f).dp
    val hasHardwareKeyboard = configuration.keyboard != Configuration.KEYBOARD_NOKEYS
    val scrollControlEnabled = isTv || hasHardwareKeyboard
    var showKeyboardOnFocus by remember { mutableStateOf(!scrollControlEnabled) }
    val scrollbarKeyModifier = Modifier.onPreviewKeyEvent { event ->
        if (!scrollControlEnabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val step = (textScrollState.viewportSize / 3).coerceAtLeast(1)
        when (event.key) {
            Key.DirectionUp -> {
                textScrollState.dispatchRawDelta(-step.toFloat())
                true
            }
            Key.DirectionDown -> {
                textScrollState.dispatchRawDelta(step.toFloat())
                true
            }
            Key.DirectionLeft -> {
                runCatching { fieldFocusRequester.requestFocus() }
                true
            }
            Key.DirectionRight -> true
            else -> false
        }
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
                val dialogFocusManager = LocalFocusManager.current
                // Remote/hardware keyboard: Right at the end of the text enters scroll mode by
                // moving focus to the scrollbar; Up/Down then scroll the text and Left returns
                // to the field. The scrollbar is a real focus target so the yellow focus
                // highlight shows where the remote is, while touch users keep dragging the
                // thumb directly.
                val enterScrollModeModifier = Modifier.onPreviewKeyEvent { event ->
                    if (!scrollControlEnabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (isTv && (event.key == Key.DirectionCenter || event.key == Key.Enter)) {
                        showKeyboardOnFocus = true
                        dialogFocusManager.clearFocus()
                        coroutineScope.launch {
                            delay(50)
                            runCatching { fieldFocusRequester.requestFocus() }
                            delay(300)
                            showKeyboardOnFocus = false
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                    if (textScrollState.maxValue <= 0) return@onPreviewKeyEvent false
                    val selection = textFieldState.selection
                    if (selection.start != selection.end || selection.end != text.length) return@onPreviewKeyEvent false
                    runCatching { scrollbarFocusRequester.requestFocus() }
                    true
                }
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
                                    keyboardOptions = KeyboardOptions(showKeyboardOnFocus = showKeyboardOnFocus),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = if (isTv) 14.dp else 10.dp)
                                        .focusRequester(fieldFocusRequester)
                                        .textFieldFocusKeys(verticalArrows = true)
                                        .tvFocusHighlight(cornerRadius = 8.dp)
                                        .then(enterScrollModeModifier),
                                )
                                Box(
                                    modifier = Modifier.matchParentSize(),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .fillMaxHeight()
                                            .padding(vertical = 8.dp)
                                            .width(if (isTv) 14.dp else 10.dp)
                                            .tvFocusHighlight(
                                                cornerRadius = 4.dp,
                                                requester = scrollbarFocusRequester,
                                            )
                                            .then(scrollbarKeyModifier)
                                            .focusable(enabled = scrollControlEnabled),
                                    ) {
                                        VerticalScrollbar(
                                            scrollState = textScrollState,
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .fillMaxHeight(),
                                        )
                                    }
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
                                    modifier = (if (isTv) Modifier.focusRequester(firstButtonFocusRequester) else Modifier)
                                        .tvFocusHighlight(circle = true),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_content_paste_24),
                                        contentDescription = stringResource(R.string.paste_button),
                                        tint = AppTheme.colors.accent,
                                    )
                                }
                                IconButton(
                                    onClick = { textFieldState.clearText() },
                                    modifier = Modifier.tvFocusHighlight(circle = true),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_baseline_close_24),
                                        contentDescription = stringResource(R.string.clear_button),
                                        tint = AppTheme.colors.accent,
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
                                    keyboardOptions = KeyboardOptions(showKeyboardOnFocus = showKeyboardOnFocus),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = if (isTv) 14.dp else 10.dp)
                                        .focusRequester(fieldFocusRequester)
                                        .textFieldFocusKeys(verticalArrows = false)
                                        .tvFocusHighlight(cornerRadius = 8.dp)
                                        .then(enterScrollModeModifier),
                                )
                                Box(
                                    modifier = Modifier.matchParentSize(),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .fillMaxHeight()
                                            .padding(vertical = 8.dp)
                                            .width(if (isTv) 14.dp else 10.dp)
                                            .tvFocusHighlight(
                                                cornerRadius = 4.dp,
                                                requester = scrollbarFocusRequester,
                                            )
                                            .then(scrollbarKeyModifier)
                                            .focusable(enabled = scrollControlEnabled),
                                    ) {
                                        VerticalScrollbar(
                                            scrollState = textScrollState,
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .fillMaxHeight(),
                                        )
                                    }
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
                        TextButton(onClick = onImportFromFile, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                            Text(stringResource(R.string.token_import_from_file))
                        }
                    }
                    TextButton(
                        onClick = {
                            onSave(text)
                            onDismiss()
                        },
                        modifier = (if (isTv && !showPasteClearIcons) Modifier.focusRequester(firstButtonFocusRequester) else Modifier)
                            .tvFocusHighlight(cornerRadius = 20.dp),
                    ) {
                        Text(stringResource(R.string.save_button))
                    }
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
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
