package org.fptn.vpn.ui.logs

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.first
import org.fptn.vpn.R
import org.fptn.vpn.utils.startShareChooserSafely
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.tvTextFieldBackHandler
import org.fptn.vpn.ui.common.BottomNavBar
import org.fptn.vpn.ui.common.LegacyPillButton
import org.fptn.vpn.ui.common.ShareDialog
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.textFieldFocusKeys
import org.fptn.vpn.ui.common.tvFocusHighlight
import java.io.File
import org.fptn.vpn.ui.theme.AppTheme

// Scroll-position thresholds (px) for the pager triggers with a plain scrollable Column:
// near the top pages in older history, near the bottom picks up appended lines.
// 150px is roughly a dozen 12sp monospace log lines.
private const val LOAD_MORE_SCROLL_PX = 150
private const val AT_BOTTOM_SCROLL_PX = 150

/**
 * Compose port of the legacy `LogsActivity` / `logs_layout.xml`, extended into a `kubectl logs`
 * style pager: opens on the newest lines, scrolling up fetches further history a page at a time,
 * and scrolling back down to the end picks up whatever was appended since (see [LogsViewModel]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LogsScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
    viewModel: LogsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiStateLiveData.observeAsState(LogsUiState.Loading)
    var showShareDialog by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    val textFieldState = remember { TextFieldState() }
    var previousLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var didInitialScroll by remember { mutableStateOf(false) }
    // Snapshot of scrollState.maxValue taken right before a prepend; used afterwards to keep
    // the viewport anchored at the same lines while older content is inserted above.
    var prePrependMaxValue by remember { mutableStateOf(-1) }

    val content = uiState as? LogsUiState.Content

    LaunchedEffect(content?.lines) {
        val lines = content?.lines ?: return@LaunchedEffect
        val newText = lines.joinToString("\n")
        if (textFieldState.text.isEmpty()) {
            textFieldState.setTextAndPlaceCursorAtEnd(newText)
        } else if (lines.size > previousLines.size && lines.takeLast(previousLines.size) == previousLines) {
            val prefix = lines.take(lines.size - previousLines.size).joinToString("\n") + "\n"
            textFieldState.edit { replace(0, 0, prefix) }
        } else if (lines.size > previousLines.size && lines.take(previousLines.size) == previousLines) {
            val suffix = "\n" + lines.takeLast(lines.size - previousLines.size).joinToString("\n")
            val oldLength = textFieldState.text.length
            textFieldState.edit { replace(oldLength, oldLength, suffix) }
        } else if (newText != textFieldState.text.toString()) {
            val oldSelection = textFieldState.selection
            val oldLength = textFieldState.text.length
            textFieldState.edit {
                replace(0, oldLength, newText)
                selection = TextRange(
                    oldSelection.start.coerceIn(0, newText.length),
                    oldSelection.end.coerceIn(0, newText.length),
                )
            }
        }
        previousLines = lines
    }

    LaunchedEffect(content?.lines) {
        val lines = content?.lines ?: return@LaunchedEffect
        if (!didInitialScroll && lines.isNotEmpty()) {
            // Wait for the first layout pass, then open on the newest lines.
            snapshotFlow { scrollState.maxValue > 0 }.first { it }
            scrollState.scrollTo(scrollState.maxValue)
            didInitialScroll = true
        } else if (prePrependMaxValue >= 0) {
            // Older lines were inserted above the viewport: wait until the layout has picked
            // them up (maxValue grows past the captured value), then scroll down by the grown
            // height so the user keeps looking at the same lines instead of being teleported.
            snapshotFlow { scrollState.maxValue }.first { it > prePrependMaxValue }
            val delta = scrollState.maxValue - prePrependMaxValue
            if (delta > 0) {
                scrollState.scrollTo(scrollState.value + delta)
            }
            prePrependMaxValue = -1
        }
    }

    // Scrolled near the top: page in older history. Reads the ViewModel's live state directly
    // (rather than closing over `content`) since this effect is launched once and then loops.
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.value <= LOAD_MORE_SCROLL_PX }.collect { nearTop ->
            if (!nearTop || !didInitialScroll) return@collect
            val current = viewModel.uiStateLiveData.value as? LogsUiState.Content ?: return@collect
            if (current.hasMoreBefore && !current.loadingOlder) {
                prePrependMaxValue = scrollState.maxValue
                viewModel.loadOlder()
            }
        }
    }

    // Scrolled to the end: check for anything appended to the file since it was last read.
    LaunchedEffect(scrollState) {
        snapshotFlow {
            val max = scrollState.maxValue
            // max == 0: content shorter than the viewport — everything is visible, so it
            // counts as "at bottom" (matches the old LazyColumn behaviour for short files).
            max == 0 || max - scrollState.value <= AT_BOTTOM_SCROLL_PX
        }.collect { atBottom ->
            if (atBottom && viewModel.uiStateLiveData.value is LogsUiState.Content) {
                viewModel.loadNewer()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .legacyDrawableBackground(R.drawable.application_background)
            // Excludes the bottom side deliberately: BottomNavBar consumes the navigation-bar
            // inset itself so its background reaches the real screen edge instead of floating
            // above it with the screen background showing through underneath (see
            // BottomNavBar's window insets listener).
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_baseline_note_24),
            contentDescription = null,
            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 30.dp)
                .size(80.dp),
        )

        Text(
            text = stringResource(R.string.logs),
            color = AppTheme.colors.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 10.dp, bottom = 8.dp),
        )

        val centeredModifier = Modifier.weight(1f)
        when (val state = uiState) {
            LogsUiState.Loading -> CenteredMessage(centeredModifier) { CircularProgressIndicator(color = AppTheme.colors.textPrimary) }
            LogsUiState.NoLogsDirectory ->
                CenteredMessage(centeredModifier) { PlaceholderText(stringResource(R.string.logs_error_no_directory)) }
            LogsUiState.NoLogFiles ->
                CenteredMessage(centeredModifier) { PlaceholderText(stringResource(R.string.logs_error_no_files)) }
            is LogsUiState.ReadError ->
                CenteredMessage(centeredModifier) {
                    PlaceholderText(stringResource(R.string.logs_error_read_failed, state.message ?: ""))
                }
            is LogsUiState.Content ->
                if (state.lines.isEmpty()) {
                    CenteredMessage(centeredModifier) { PlaceholderText(stringResource(R.string.logs_error_empty_file)) }
                } else {
                    val defaultToolbar = LocalTextToolbar.current
                    val toastingToolbar = remember(defaultToolbar) {
                        ToastOnCopyTextToolbar(defaultToolbar) {
                            Toast.makeText(context, R.string.logs_copied, Toast.LENGTH_SHORT).show()
                        }
                    }
                    // Logs are technical content. Their font size must remain fixed and must not depend
                    // on either the system fontScale or our custom fontScale override in Experimental Settings.
                    // Override LocalDensity with fontScale = 1f.
                    val logsDensity = LocalDensity.current
                    val logsDensityFixed = Density(
                        density = logsDensity.density,
                        fontScale = 1f,
                    )

                    CompositionLocalProvider(
                        LocalTextToolbar provides toastingToolbar,
                        LocalDensity provides logsDensityFixed,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .clipToBounds()
                                .padding(horizontal = 12.dp, vertical = 28.dp),
                        ) {
                            BasicTextField(
                                state = textFieldState,
                                readOnly = true,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 4.dp)
                                    .textFieldFocusKeys(verticalArrows = false)
                                    .tvTextFieldBackHandler()
                                    .tvFocusHighlight(cornerRadius = 8.dp),
                                keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
                                textStyle = TextStyle(
                                    color = AppTheme.colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 16.sp,
                                ),
                                cursorBrush = SolidColor(Color.Transparent),
                                scrollState = scrollState,
                            )
                            if (state.loadingOlder) {
                                CircularProgressIndicator(
                                    color = AppTheme.colors.textPrimary,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 4.dp)
                                        .size(16.dp),
                                )
                            }
                        }
                    }
                }
        }

        LegacyPillButton(
            text = stringResource(R.string.send_log_file),
            backgroundDrawable = R.drawable.round_back_secondary_100,
            textColor = AppTheme.colors.onAccent,
            onClick = { sendLogFile(context, content?.file) },
            enabled = content?.file != null,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        BottomNavBar(
            isHomeScreen = false,
            isSettingsScreen = false,
            onNavigateHome = onNavigateHome,
            onNavigateSettings = onNavigateSettings,
            onShare = { showShareDialog = true },
        )
    }

    // Same stale-focus story as the other screens (see ClearFocusAfterDialog): closing any of
    // this screen's dialogs on a phone with a hardware keyboard must not reveal screen focus
    // as a yellow highlight nobody navigated to. TV skips the cleanup.
    ClearFocusAfterDialog(
        dialogOpen = showShareDialog,
    )

    if (showShareDialog) {
        ShareDialog(onDismiss = { showShareDialog = false })
    }
}

/**
 * Delegates to the platform [TextToolbar] so text selection/copy keeps its normal behavior,
 * but fires [onCopy] after the selected text is actually copied to the clipboard.
 */
private class ToastOnCopyTextToolbar(
    private val delegate: TextToolbar,
    private val onCopy: () -> Unit,
) : TextToolbar {
    override val status: TextToolbarStatus get() = delegate.status

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        delegate.showMenu(
            rect = rect,
            onCopyRequested = onCopyRequested?.let {
                {
                    it()
                    onCopy()
                }
            },
            onPasteRequested = null,
            onCutRequested = null,
            onSelectAllRequested = onSelectAllRequested,
        )
    }

    override fun hide() = delegate.hide()
}

@Composable
private fun CenteredMessage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PlaceholderText(text: String) {
    Text(
        text = text,
        color = AppTheme.colors.textPrimary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
}

private fun sendLogFile(context: Context, file: File?) {
    if (file == null) {
        Toast.makeText(context, R.string.logs_empty, Toast.LENGTH_SHORT).show()
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startShareChooserSafely(Intent.createChooser(intent, context.getString(R.string.send_log_file)))
}
