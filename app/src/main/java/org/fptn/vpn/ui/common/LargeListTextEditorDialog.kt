package org.fptn.vpn.ui.common

import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fptn.vpn.R
import org.fptn.vpn.network.geo.GeoDataParser.CategoryInfo
import org.fptn.vpn.network.geo.GeoDataParser.DataType
import org.fptn.vpn.network.geo.GeoDataStore
import org.fptn.vpn.ui.theme.AppTheme
import org.fptn.vpn.utils.isTv
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.text.NumberFormat

private const val PAGE_LINES = 200

/**
 * Virtualized editor for multi-million-line domain/IP lists. The source file is
 * split into [PAGE_LINES]-line chunks; only the current chunk is held in a
 * Compose [TextFieldState], while edits are kept as chunk replacements and
 * streamed back to a temp file on save. Opening, paging and saving therefore
 * stay O(page size) in UI memory even for 2M+ lines.
 */
@Composable
fun LargeListTextEditorDialog(
    title: String,
    hint: String,
    sourceFile: File?,
    directiveKind: ListDirectiveKind,
    onSave: suspend (File) -> Boolean,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val dialogDensity = LocalDensity.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val coroutineScope = rememberCoroutineScope()
    val isTv = remember { context.isTv() }
    val configuration = LocalConfiguration.current
    val maxDialogContentHeight = (configuration.screenHeightDp * 0.6f).dp
    val hasHardwareKeyboard = configuration.keyboard != Configuration.KEYBOARD_NOKEYS
    val scrollControlEnabled = isTv || hasHardwareKeyboard
    val screenFocusManager = LocalFocusManager.current

    val pageTextState = remember { TextFieldState("") }
    val textScrollState = rememberScrollState()
    val fieldFocusRequester = remember { FocusRequester() }
    val scrollbarFocusRequester = remember { FocusRequester() }
    val outerScrollbarFocusRequester = remember { FocusRequester() }
    val jumpFieldFocusRequester = remember { FocusRequester() }
    val goFocusRequester = remember { FocusRequester() }
    val saveFocusRequester = remember { FocusRequester() }
    val editedChunks = remember { mutableStateMapOf<Int, String>() }
    val lineNumberLayoutProvider = remember { arrayOfNulls<() -> TextLayoutResult?>(1) }

    var index by remember { mutableStateOf<ChunkIndex?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentChunk by remember { mutableIntStateOf(0) }
    var chunkLoading by remember { mutableStateOf(false) }
    var loadedChunkText by remember { mutableStateOf("") }
    var jumpLineText by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveProgress by remember { mutableIntStateOf(0) }
    var saveError by remember { mutableStateOf(false) }
    var showKeyboardOnFocus by remember { mutableStateOf(!scrollControlEnabled) }
    var showJumpKeyboardOnFocus by remember { mutableStateOf(!scrollControlEnabled) }
    var jumpFieldFocused by remember { mutableStateOf(false) }
    var openingJumpKeyboard by remember { mutableStateOf(false) }
    var suppressSuggestions by remember { mutableStateOf(false) }
    var geositeCategories by remember { mutableStateOf<List<CategoryInfo>>(emptyList()) }
    var geoipCategories by remember { mutableStateOf<List<CategoryInfo>>(emptyList()) }
    var categoriesLoaded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var lastKnownPageText by remember { mutableStateOf("") }
    var searchState by remember { mutableStateOf<PhraseSearchState>(PhraseSearchState.Idle) }
    var currentMatch by remember { mutableStateOf<SearchMatch?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchGeneration by remember { mutableIntStateOf(0) }
    var initialFocusRequested by remember { mutableStateOf(false) }

    val inputTransformation = remember {
        InputTransformation {
            val newText = asCharSequence().toString()
            if (newText != lastKnownPageText) {
                lastKnownPageText = newText
                suppressSuggestions = false
                if (searchState !is PhraseSearchState.Idle || currentMatch != null) {
                    searchState = PhraseSearchState.Idle
                    currentMatch = null
                }
                searchGeneration++
                searchJob?.cancel()
                searchJob = null
            }
        }
    }

    LaunchedEffect(Unit) {
        screenFocusManager.clearFocus()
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
            geosite to geoip
        }
        geositeCategories = loaded.first
        geoipCategories = loaded.second
        categoriesLoaded = true
    }

    LaunchedEffect(sourceFile) {
        loading = true
        loadProgress = 0
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        searchQuery = ""
        currentMatch = null
        searchState = PhraseSearchState.Idle
        val built = withContext(Dispatchers.IO) {
            ChunkIndex.build(sourceFile) { percent ->
                mainHandler.post { loadProgress = percent }
            }
        }
        val firstText = withContext(Dispatchers.IO) { built.readChunk(0, sourceFile) }
        index = built
        loadedChunkText = firstText
        lastKnownPageText = firstText
        pageTextState.edit {
            replace(0, length, firstText)
            selection = TextRange(0)
        }
        currentChunk = 0
        loading = false
    }

    fun cancelSearch() {
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        if (searchState is PhraseSearchState.Searching) {
            searchState = PhraseSearchState.Idle
        }
    }

    fun commitCurrentPage() {
        if (loading || chunkLoading) return
        val currentText = pageTextState.text.toString()
        if (currentText == loadedChunkText) {
            editedChunks.remove(currentChunk)
        } else {
            editedChunks[currentChunk] = currentText
        }
    }

    fun loadChunk(target: Int, targetSelection: TextRange? = null, keepSearch: Boolean = false) {
        val currentIndex = index ?: return
        if (saving) return
        val clamped = target.coerceIn(0, currentIndex.chunkCount - 1)
        if (clamped == currentChunk && !chunkLoading && targetSelection == null) return
        if (!keepSearch) {
            cancelSearch()
            currentMatch = null
            searchState = PhraseSearchState.Idle
        }
        commitCurrentPage()
        currentChunk = clamped
        chunkLoading = true
        coroutineScope.launch {
            val text = editedChunks[clamped] ?: withContext(Dispatchers.IO) {
                currentIndex.readChunk(clamped, sourceFile)
            }
            loadedChunkText = text
            lastKnownPageText = text
            pageTextState.edit {
                replace(0, length, text)
                selection = targetSelection?.let { range ->
                    TextRange(
                        range.start.coerceIn(0, text.length),
                        range.end.coerceIn(0, text.length),
                    )
                } ?: TextRange(0)
            }
            runCatching { textScrollState.scrollTo(0) }
            chunkLoading = false
            if (targetSelection != null && !isTv) {
                runCatching { fieldFocusRequester.requestFocus() }
            }
        }
    }

    fun jumpToLine() {
        val currentIndex = index ?: return
        val targetLine = jumpLineText.trim().toIntOrNull()?.coerceAtLeast(1) ?: return
        val targetChunk = chunkForLine(currentIndex, targetLine, editedChunks)
        jumpLineText = ""
        loadChunk(targetChunk)
        if (isTv) {
            runCatching { jumpFieldFocusRequester.requestFocus() }
        }
    }

    fun startSearch(forward: Boolean, fromCurrentMatch: Boolean) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            cancelSearch()
            currentMatch = null
            searchState = PhraseSearchState.Idle
            return
        }
        val currentIndex = index ?: return
        if (loading || saving || chunkLoading) return
        cancelSearch()
        commitCurrentPage()
        val edits = editedChunks.toMap()
        val existing = currentMatch?.takeIf { it.query == query }
        val startChunk: Int
        val startOffset: Int
        if (fromCurrentMatch && existing != null) {
            startChunk = existing.chunk
            startOffset = if (forward) {
                existing.offsetInChunk + existing.length
            } else {
                existing.offsetInChunk
            }
        } else {
            startChunk = currentChunk
            val length = pageTextState.text.length
            startOffset = pageTextState.selection.start.coerceIn(0, length)
        }
        val generation = searchGeneration
        searchState = PhraseSearchState.Searching(0)
        val job = coroutineScope.launch {
            val match = withContext(Dispatchers.IO) {
                searchInChunks(
                    index = currentIndex,
                    sourceFile = sourceFile,
                    edits = edits,
                    query = query,
                    forward = forward,
                    startChunk = startChunk,
                    startOffset = startOffset,
                ) { percent ->
                    mainHandler.post {
                        if (searchGeneration == generation &&
                            searchState is PhraseSearchState.Searching
                        ) {
                            searchState = PhraseSearchState.Searching(percent)
                        }
                    }
                }
            }
            if (searchGeneration != generation) return@launch
            searchJob = null
            if (match != null) {
                currentMatch = match
                searchState = PhraseSearchState.Found(match.lineNumber)
                val selection = TextRange(
                    match.offsetInChunk,
                    match.offsetInChunk + match.length,
                )
                if (match.chunk == currentChunk) {
                    pageTextState.edit {
                        this.selection = selection
                    }
                    if (!isTv) {
                        runCatching { fieldFocusRequester.requestFocus() }
                    }
                } else {
                    loadChunk(match.chunk, selection, keepSearch = true)
                }
            } else {
                currentMatch = null
                searchState = PhraseSearchState.NotFound
            }
        }
        searchJob = job
    }

    fun save() {
        val currentIndex = index ?: return
        if (loading || saving || chunkLoading) return
        cancelSearch()
        commitCurrentPage()
        val edits = editedChunks.toMap()
        if (edits.isEmpty()) {
            onDismiss()
            return
        }
        saving = true
        saveError = false
        saveProgress = 0
        coroutineScope.launch {
            val tempFile = withContext(Dispatchers.IO) {
                val tmp = try {
                    File.createTempFile("large_list_editor_", ".tmp", context.cacheDir)
                } catch (e: IOException) {
                    null
                } ?: return@withContext null
                try {
                    writeEditedChunks(sourceFile, currentIndex, edits, tmp) { percent ->
                        mainHandler.post { saveProgress = percent }
                    }
                    tmp
                } catch (e: IOException) {
                    tmp.delete()
                    null
                }
            }
            if (tempFile == null) {
                saving = false
                saveError = true
                return@launch
            }
            val ok = withContext(Dispatchers.IO) {
                try {
                    onSave(tempFile)
                } catch (e: Exception) {
                    false
                } finally {
                    tempFile.delete()
                }
            }
            saving = false
            if (ok) {
                onSaved()
                onDismiss()
            } else {
                saveError = true
            }
        }
    }

    val scrollbarKeyModifier = Modifier.onPreviewKeyEvent { event ->
        if (!scrollControlEnabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val step = (textScrollState.viewportSize / 3).coerceAtLeast(1)
        when (event.key) {
            Key.DirectionUp -> {
                textScrollState.dispatchRawDelta(-step.toFloat())
                true
            }
            Key.DirectionDown -> {
                if (textScrollState.value >= textScrollState.maxValue) {
                    runCatching { jumpFieldFocusRequester.requestFocus() }
                } else {
                    textScrollState.dispatchRawDelta(step.toFloat())
                }
                true
            }
            Key.DirectionLeft -> {
                runCatching { fieldFocusRequester.requestFocus() }
                true
            }
            Key.DirectionRight -> {
                runCatching { outerScrollbarFocusRequester.requestFocus() }
                true
            }
            else -> false
        }
    }
    val enterScrollModeModifier = Modifier.onPreviewKeyEvent { event ->
        if (!scrollControlEnabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
        if (textScrollState.maxValue <= 0) return@onPreviewKeyEvent false
        val selection = pageTextState.selection
        if (selection.start != selection.end || selection.end != pageTextState.text.length) return@onPreviewKeyEvent false
        runCatching { scrollbarFocusRequester.requestFocus() }
        true
    }

    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = {
            if (!saving) {
                cancelSearch()
                onDismiss()
            }
        },
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(title, fontSize = 16.sp, lineHeight = 22.sp)
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                val dialogFocusManager = LocalFocusManager.current
                val dialogKeyboardController = LocalSoftwareKeyboardController.current
                LaunchedEffect(isTv, jumpFieldFocused) {
                    if (isTv && jumpFieldFocused && !openingJumpKeyboard) {
                        delay(80)
                        dialogKeyboardController?.hide()
                        delay(150)
                        dialogKeyboardController?.hide()
                    }
                }
                ScrollableDialogContent(
                    maxHeight = maxDialogContentHeight,
                    scrollbarFocusRequester = outerScrollbarFocusRequester,
                    scrollbarLeftFocusRequester = scrollbarFocusRequester,
                ) {
                    val countFormat = remember { NumberFormat.getIntegerInstance() }
                    val searchStatusText = when (val state = searchState) {
                        PhraseSearchState.Idle -> null
                        is PhraseSearchState.Searching -> if (state.progress > 0) {
                            "${stringResource(R.string.large_list_editor_searching)} ${state.progress}%"
                        } else {
                            stringResource(R.string.large_list_editor_searching)
                        }
                        is PhraseSearchState.Found -> stringResource(
                            R.string.large_list_editor_search_found,
                            countFormat.format(state.lineNumber.toLong()),
                        )
                        PhraseSearchState.NotFound -> stringResource(R.string.large_list_editor_search_not_found)
                    }
                    PhraseSearchControls(
                        query = searchQuery,
                        onQueryChange = { value ->
                            searchQuery = value.replace('\n', ' ').replace('\r', ' ')
                            cancelSearch()
                            currentMatch = null
                            searchState = PhraseSearchState.Idle
                        },
                        onFind = {
                            startSearch(
                                forward = true,
                                fromCurrentMatch = currentMatch?.query == searchQuery.trim(),
                            )
                        },
                        onPrev = {
                            startSearch(
                                forward = false,
                                fromCurrentMatch = currentMatch?.query == searchQuery.trim(),
                            )
                        },
                        onNext = {
                            startSearch(
                                forward = true,
                                fromCurrentMatch = currentMatch?.query == searchQuery.trim(),
                            )
                        },
                        enabled = !loading && !saving && index != null,
                        searching = searchState is PhraseSearchState.Searching,
                        statusText = searchStatusText,
                        showMatchNavigation = searchQuery.isNotBlank() ||
                            searchState !is PhraseSearchState.Idle,
                        onSearchFieldBack = {
                            if (!saving) {
                                cancelSearch()
                                onDismiss()
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    val currentIndex = index
                    if (loading || currentIndex == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (loadProgress > 0) {
                                    "${stringResource(R.string.large_list_editor_loading)} $loadProgress%"
                                } else {
                                    stringResource(R.string.large_list_editor_loading)
                                },
                                color = AppTheme.colors.textPrimary,
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = jumpLineText,
                                onValueChange = { value ->
                                    jumpLineText = value.filter { it.isDigit() }.take(9)
                                },
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.large_list_editor_jump_hint),
                                        fontSize = 13.sp,
                                        lineHeight = 17.sp,
                                    )
                                },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 13.sp, lineHeight = 17.sp),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    showKeyboardOnFocus = showJumpKeyboardOnFocus,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(jumpFieldFocusRequester)
                                    .onFocusChanged { jumpFieldFocused = it.isFocused }
                                    .textFieldFocusKeys()
                                    .tvTextFieldBackHandler {
                                        if (!saving) {
                                            cancelSearch()
                                            onDismiss()
                                        }
                                    }
                                    .onPreviewKeyEvent { event ->
                                        if (isTv && event.type == KeyEventType.KeyDown &&
                                            (event.key == Key.DirectionCenter || event.key == Key.Enter)
                                        ) {
                                            openingJumpKeyboard = true
                                            showJumpKeyboardOnFocus = true
                                            dialogFocusManager.clearFocus()
                                            coroutineScope.launch {
                                                delay(50)
                                                runCatching { jumpFieldFocusRequester.requestFocus() }
                                                delay(300)
                                                showJumpKeyboardOnFocus = false
                                                delay(500)
                                                openingJumpKeyboard = false
                                            }
                                            true
                                        } else if (isTv && event.type == KeyEventType.KeyDown &&
                                            event.key == Key.DirectionRight
                                        ) {
                                            runCatching { goFocusRequester.requestFocus() }
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    .tvFocusHighlight(cornerRadius = 8.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(
                                onClick = { if (!chunkLoading) jumpToLine() },
                                enabled = jumpLineText.isNotBlank() && !saving && !chunkLoading,
                                modifier = Modifier
                                    .focusRequester(goFocusRequester)
                                    .tvFocusHighlight(cornerRadius = 20.dp),
                            ) {
                                Text(stringResource(R.string.large_list_editor_jump_button))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val (rangeStart, rangeEnd) = lineRange(currentIndex, currentChunk, editedChunks)
                        val totalLines = (currentIndex.totalLines + editedChunks.entries.sumOf {
                            countLines(it.value) - currentIndex.chunkLineCounts[it.key]
                        }).coerceAtLeast(0)
                        Text(
                            text = stringResource(
                                R.string.large_list_editor_range,
                                countFormat.format(rangeStart.toLong()),
                                countFormat.format(rangeEnd.toLong()),
                                countFormat.format(totalLines.toLong()),
                            ),
                            color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                        val lastLineInPage = rangeStart + countNewlines(
                            pageTextState.text,
                            0,
                            pageTextState.text.length,
                        )
                        val maxLineNumber = maxOf(rangeEnd, lastLineInPage)
                        val maxLineDigits = maxLineNumber.coerceAtLeast(1).toString().length.coerceAtLeast(2)
                        val lineNumberStyle = TextStyle(
                            color = AppTheme.colors.textPrimary.copy(alpha = 0.55f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        val lineNumberDividerColor = AppTheme.colors.textPrimary.copy(alpha = 0.12f)
                        val lineNumberMeasurer = rememberTextMeasurer()
                        val lineNumberDensity = LocalDensity.current
                        val numberColumnWidth = remember(
                            maxLineDigits,
                            lineNumberStyle,
                            lineNumberMeasurer,
                            lineNumberDensity,
                        ) {
                            val widthPx = lineNumberMeasurer.measure(
                                text = "9".repeat(maxLineDigits),
                                style = lineNumberStyle,
                                density = lineNumberDensity,
                            ).size.width
                            with(lineNumberDensity) { widthPx.toDp() }
                        }
                        val gutterLeftPadding = 10.dp
                        val gutterRightPadding = 10.dp
                        val gutterWidth = gutterLeftPadding + numberColumnWidth + gutterRightPadding
                        val fieldContentPadding = OutlinedTextFieldDefaults.contentPadding(start = gutterWidth)
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                state = pageTextState,
                                placeholder = { Text(hint) },
                                lineLimits = TextFieldLineLimits.MultiLine(
                                    minHeightInLines = 6,
                                    maxHeightInLines = 10,
                                ),
                                scrollState = textScrollState,
                                inputTransformation = inputTransformation,
                                onTextLayout = { getResult -> lineNumberLayoutProvider[0] = getResult },
                                contentPadding = fieldContentPadding,
                                keyboardOptions = KeyboardOptions(showKeyboardOnFocus = showKeyboardOnFocus),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = if (isTv) 14.dp else 10.dp)
                                    .focusRequester(fieldFocusRequester)
                                    .textFieldFocusKeys(verticalArrows = false)
                                    .onPreviewKeyEvent { event ->
                                        if (!isTv || event.type != KeyEventType.KeyDown) {
                                            return@onPreviewKeyEvent false
                                        }
                                        val text = pageTextState.text
                                        val selection = pageTextState.selection
                                        when (event.key) {
                                            Key.DirectionUp -> {
                                                if (selection.collapsed &&
                                                    (selection.start <= 0 ||
                                                        text.lastIndexOf('\n', selection.start - 1) == -1)
                                                ) {
                                                    runCatching { jumpFieldFocusRequester.requestFocus() }
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            Key.DirectionDown -> {
                                                if (selection.collapsed &&
                                                    text.indexOf('\n', selection.end) == -1
                                                ) {
                                                    dialogFocusManager.moveFocus(FocusDirection.Down)
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            else -> false
                                        }
                                    }
                                    .tvFocusHighlight(cornerRadius = 8.dp)
                                    .then(enterScrollModeModifier),
                            )
                            Canvas(modifier = Modifier.matchParentSize()) {
                                val layoutResult = lineNumberLayoutProvider[0]?.invoke() ?: return@Canvas
                                val text = pageTextState.text
                                val scrollOffset = textScrollState.value
                                val topInset = fieldContentPadding.calculateTopPadding().toPx()
                                val bottomInset = fieldContentPadding.calculateBottomPadding().toPx()
                                clipRect(
                                    left = 0f,
                                    top = topInset,
                                    right = size.width,
                                    bottom = (size.height - bottomInset).coerceAtLeast(topInset),
                                ) {
                                    val dividerX = (gutterWidth - 4.dp).toPx()
                                    drawLine(
                                        color = lineNumberDividerColor,
                                        start = Offset(dividerX, 0f),
                                        end = Offset(dividerX, size.height),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                    val numberRightX = (gutterLeftPadding + numberColumnWidth).toPx()
                                    for (visualLine in 0 until layoutResult.lineCount) {
                                        val lineStart = layoutResult.getLineStart(visualLine)
                                        if (lineStart > 0 &&
                                            (lineStart > text.length || text[lineStart - 1] != '\n')
                                        ) {
                                            continue
                                        }
                                        val logicalLine = rangeStart + countNewlines(
                                            text,
                                            0,
                                            lineStart.coerceAtMost(text.length),
                                        )
                                        val numberLayout = lineNumberMeasurer.measure(
                                            text = logicalLine.toString(),
                                            style = lineNumberStyle,
                                            density = this,
                                        )
                                        val baseline = layoutResult.getLineBaseline(visualLine)
                                        val top = topInset - scrollOffset + baseline - numberLayout.firstBaseline
                                        drawText(
                                            textLayoutResult = numberLayout,
                                            topLeft = Offset(
                                                numberRightX - numberLayout.size.width,
                                                top,
                                            ),
                                        )
                                    }
                                }
                            }
                            Box(modifier = Modifier.matchParentSize()) {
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
                        val suggestions = if (directiveKind == ListDirectiveKind.NONE || suppressSuggestions) {
                            emptyList()
                        } else {
                            computeDirectiveSuggestions(
                                text = pageTextState.text,
                                selection = pageTextState.selection,
                                kind = directiveKind,
                                geositeCategories = geositeCategories,
                                geoipCategories = geoipCategories,
                                categoriesLoaded = categoriesLoaded,
                                context = context,
                            )
                        }
                        if (suggestions.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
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
                                            val token = currentToken(pageTextState.text, pageTextState.selection)
                                            if (replacement != null && token != null) {
                                                val cursor = token.start + replacement.length
                                                pageTextState.edit {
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
                        Spacer(Modifier.height(10.dp))
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { if (!chunkLoading) loadChunk(currentChunk - 1) },
                                enabled = currentChunk > 0 && !saving,
                                modifier = Modifier
                                    .weight(1f)
                                    .tvFocusHighlight(cornerRadius = 20.dp),
                            ) {
                                Text(stringResource(R.string.large_list_editor_prev))
                            }
                            TextButton(
                                onClick = { if (!chunkLoading) loadChunk(currentChunk + 1) },
                                enabled = currentChunk < currentIndex.chunkCount - 1 && !saving,
                                modifier = Modifier
                                    .weight(1f)
                                    .tvFocusHighlight(cornerRadius = 20.dp),
                            ) {
                                Text(stringResource(R.string.large_list_editor_next))
                            }
                        }
                        if (saving) {
                            Text(
                                text = if (saveProgress > 0) {
                                    "${stringResource(R.string.large_list_editor_saving)} $saveProgress%"
                                } else {
                                    stringResource(R.string.large_list_editor_saving)
                                },
                                color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        if (saveError) {
                            Text(
                                text = stringResource(R.string.large_list_editor_save_error),
                                color = AppTheme.colors.hint,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                if (isTv) {
                    LaunchedEffect(loading, isTv) {
                        if (!loading && index != null && !initialFocusRequested) {
                            delay(80)
                            runCatching { saveFocusRequester.requestFocus() }
                            initialFocusRequested = true
                        }
                    }
                }
                TextButton(
                    onClick = { save() },
                    enabled = !loading && !saving && !chunkLoading && index != null,
                    modifier = Modifier
                        .focusRequester(saveFocusRequester)
                        .tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(
                        if (saving) stringResource(R.string.large_list_editor_saving)
                        else stringResource(R.string.save_button)
                    )
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(
                    onClick = {
                        cancelSearch()
                        onDismiss()
                    },
                    enabled = !saving,
                    modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(stringResource(R.string.cancel_button))
                }
            }
        },
    )
}

private data class ChunkIndex(
    val chunkOffsets: LongArray,
    val chunkStartLines: IntArray,
    val chunkLineCounts: IntArray,
    val totalLines: Int,
    val fileLength: Long,
) {
    val chunkCount: Int get() = chunkOffsets.size

    fun readChunk(chunk: Int, file: File?): String {
        if (file == null || !file.exists() || fileLength <= 0L) return ""
        val start = chunkOffsets[chunk]
        val end = if (chunk + 1 < chunkCount) chunkOffsets[chunk + 1] else fileLength
        if (end <= start) return ""
        val length = (end - start).toInt()
        val bytes = ByteArray(length)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            raf.readFully(bytes)
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    companion object {
        fun build(file: File?, onProgress: (Int) -> Unit): ChunkIndex {
            if (file == null || !file.exists() || file.length() == 0L) {
                return ChunkIndex(
                    chunkOffsets = longArrayOf(0L),
                    chunkStartLines = intArrayOf(1),
                    chunkLineCounts = intArrayOf(0),
                    totalLines = 0,
                    fileLength = 0L,
                )
            }
            val length = file.length()
            val offsets = ArrayList<Long>()
            val startLines = ArrayList<Int>()
            val lineCounts = ArrayList<Int>()
            var startOffset = 0L
            var nextStartLine = 1
            var pos = 0L
            var linesInChunk = 0
            var newlineCount = 0
            var lastByte = -1
            var lastProgress = -1
            BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    for (i in 0 until read) {
                        val b = buffer[i].toInt() and 0xFF
                        lastByte = b
                        if (b == '\n'.code) {
                            newlineCount++
                            linesInChunk++
                            val nextPos = pos + i + 1
                            if (linesInChunk >= PAGE_LINES && nextPos < length) {
                                offsets.add(startOffset)
                                startLines.add(nextStartLine)
                                lineCounts.add(linesInChunk)
                                nextStartLine += linesInChunk
                                startOffset = nextPos
                                linesInChunk = 0
                            }
                        }
                    }
                    pos += read
                    val percent = ((pos * 100) / length).toInt().coerceIn(0, 100)
                    if (percent >= lastProgress + 5 || pos >= length) {
                        lastProgress = percent
                        onProgress(percent)
                    }
                }
            }
            if (lastByte != '\n'.code) {
                linesInChunk++
            }
            offsets.add(startOffset)
            startLines.add(nextStartLine)
            lineCounts.add(linesInChunk)
            val totalLines = newlineCount + if (lastByte == '\n'.code || lastByte == -1) 0 else 1
            return ChunkIndex(
                chunkOffsets = offsets.toLongArray(),
                chunkStartLines = startLines.toIntArray(),
                chunkLineCounts = lineCounts.toIntArray(),
                totalLines = totalLines,
                fileLength = length,
            )
        }
    }
}

private fun countLines(text: String): Int {
    if (text.isEmpty()) return 0
    var count = 0
    for (ch in text) {
        if (ch == '\n') count++
    }
    if (!text.endsWith('\n')) count++
    return count
}

private fun lineRange(index: ChunkIndex, chunk: Int, edits: Map<Int, String>): Pair<Int, Int> {
    var deltaBefore = 0
    for ((editedChunk, text) in edits) {
        if (editedChunk < chunk) {
            deltaBefore += countLines(text) - index.chunkLineCounts[editedChunk]
        }
    }
    val count = edits[chunk]?.let(::countLines) ?: index.chunkLineCounts[chunk]
    val start = (index.chunkStartLines[chunk] + deltaBefore).coerceAtLeast(1)
    val end = if (count > 0) start + count - 1 else start
    return start to end
}

private data class SearchMatch(
    val query: String,
    val chunk: Int,
    val offsetInChunk: Int,
    val length: Int,
    val lineNumber: Int,
)

private fun lineNumberForChunk(
    index: ChunkIndex,
    chunk: Int,
    lineInChunk: Int,
    edits: Map<Int, String>,
): Int {
    var deltaBefore = 0
    for ((editedChunk, text) in edits) {
        if (editedChunk < chunk) {
            deltaBefore += countLines(text) - index.chunkLineCounts[editedChunk]
        }
    }
    return (index.chunkStartLines[chunk] + deltaBefore + lineInChunk).coerceAtLeast(1)
}

/**
 * Streams the current effective content (edited chunks or the source file)
 * chunk by chunk. It never keeps more than one page and one match in memory,
 * searches case-insensitively, and wraps around so a phrase anywhere in a
 * multi-million-line list is reachable with Find / Prev / Next.
 */
private fun searchInChunks(
    index: ChunkIndex,
    sourceFile: File?,
    edits: Map<Int, String>,
    query: String,
    forward: Boolean,
    startChunk: Int,
    startOffset: Int,
    onProgress: (Int) -> Unit,
): SearchMatch? {
    if (query.isEmpty() || index.chunkCount <= 0) return null
    val chunkCount = index.chunkCount
    val firstChunk = startChunk.coerceIn(0, chunkCount - 1)
    var scanned = 0
    var lastProgress = -1
    fun reportProgress() {
        val percent = ((scanned * 100) / (chunkCount + 1)).coerceIn(0, 100)
        if (percent >= lastProgress + 5) {
            lastProgress = percent
            onProgress(percent)
        }
    }
    var reader: RandomAccessFile? = null
    try {
        reader = sourceFile?.takeIf { it.exists() && it.length() > 0L }?.let {
            RandomAccessFile(it, "r")
        }
        fun chunkText(chunk: Int): String {
            val edited = edits[chunk]
            if (edited != null) return edited
            val file = reader ?: return ""
            val start = index.chunkOffsets[chunk]
            val end = if (chunk + 1 < chunkCount) index.chunkOffsets[chunk + 1] else index.fileLength
            if (end <= start) return ""
            val bytes = ByteArray((end - start).toInt())
            file.seek(start)
            file.readFully(bytes)
            return String(bytes, StandardCharsets.UTF_8)
        }
        fun makeMatch(chunk: Int, text: String, offset: Int): SearchMatch {
            val lineInChunk = countNewlines(text, 0, offset)
            return SearchMatch(
                query = query,
                chunk = chunk,
                offsetInChunk = offset,
                length = query.length,
                lineNumber = lineNumberForChunk(index, chunk, lineInChunk, edits),
            )
        }
        if (forward) {
            for (chunk in firstChunk until chunkCount) {
                val text = chunkText(chunk)
                val from = if (chunk == firstChunk) startOffset.coerceIn(0, text.length) else 0
                val found = findNextOccurrence(text, query, from)
                scanned++
                reportProgress()
                if (found >= 0) return makeMatch(chunk, text, found)
            }
            for (chunk in 0..firstChunk) {
                val text = chunkText(chunk)
                val limit = if (chunk == firstChunk) startOffset.coerceIn(0, text.length) else text.length
                val found = findFirstOccurrenceBefore(text, query, limit)
                scanned++
                reportProgress()
                if (found >= 0) return makeMatch(chunk, text, found)
            }
        } else {
            for (chunk in firstChunk downTo 0) {
                val text = chunkText(chunk)
                val limit = if (chunk == firstChunk) startOffset.coerceIn(0, text.length) else text.length
                val found = findPrevOccurrence(text, query, limit)
                scanned++
                reportProgress()
                if (found >= 0) return makeMatch(chunk, text, found)
            }
            for (chunk in chunkCount - 1 downTo firstChunk) {
                val text = chunkText(chunk)
                val found = if (chunk == firstChunk) {
                    findLastOccurrenceFrom(text, query, startOffset.coerceIn(0, text.length))
                } else {
                    findPrevOccurrence(text, query, text.length)
                }
                scanned++
                reportProgress()
                if (found >= 0) return makeMatch(chunk, text, found)
            }
        }
        onProgress(100)
        return null
    } finally {
        runCatching { reader?.close() }
    }
}

private fun chunkForLine(index: ChunkIndex, line: Int, edits: Map<Int, String>): Int {
    var remaining = line - 1
    for (chunk in 0 until index.chunkCount) {
        val count = edits[chunk]?.let(::countLines) ?: index.chunkLineCounts[chunk]
        if (remaining < count || chunk == index.chunkCount - 1) {
            return chunk
        }
        remaining -= count
    }
    return 0
}

private fun writeEditedChunks(
    sourceFile: File?,
    index: ChunkIndex,
    edits: Map<Int, String>,
    outFile: File,
    onProgress: (Int) -> Unit,
) {
    val source = sourceFile?.takeIf { it.exists() && it.length() > 0L }
    val totalBytes = index.fileLength.coerceAtLeast(1L)
    BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
        var input: InputStream? = source?.let { BufferedInputStream(FileInputStream(it), 64 * 1024) }
        var copied = 0L
        var lastProgress = -1
        fun reportProgress() {
            val percent = ((copied * 100) / totalBytes).toInt().coerceIn(0, 100)
            if (percent >= lastProgress + 5 || copied >= index.fileLength) {
                lastProgress = percent
                onProgress(percent)
            }
        }
        fun copyTo(target: Long) {
            val stream = input ?: return
            val buffer = ByteArray(64 * 1024)
            while (copied < target) {
                val want = minOf(buffer.size.toLong(), target - copied).toInt()
                val read = stream.read(buffer, 0, want)
                if (read <= 0) break
                out.write(buffer, 0, read)
                copied += read
                reportProgress()
            }
        }
        fun skipTo(target: Long) {
            val stream = input ?: return
            while (copied < target) {
                val want = minOf(64 * 1024L, target - copied)
                val skipped = stream.skip(want)
                if (skipped > 0) {
                    copied += skipped
                } else {
                    if (stream.read() < 0) break
                    copied++
                }
                reportProgress()
            }
        }
        try {
            for (chunk in 0 until index.chunkCount) {
                val start = index.chunkOffsets[chunk]
                val end = if (chunk + 1 < index.chunkCount) index.chunkOffsets[chunk + 1] else index.fileLength
                val edited = edits[chunk]
                if (edited != null) {
                    copyTo(start)
                    out.write(edited.toByteArray(StandardCharsets.UTF_8))
                    skipTo(end)
                }
            }
            copyTo(index.fileLength)
        } finally {
            input?.close()
        }
    }
    onProgress(100)
}
