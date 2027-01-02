package org.fptn.vpn.ui.perappvpn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elvishew.xlog.XLog
import org.fptn.vpn.R
import org.fptn.vpn.enums.PerAppSortMode
import org.fptn.vpn.enums.PerAppVpnMode
import org.fptn.vpn.ui.common.AppSwitch
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.BottomNavBar
import org.fptn.vpn.ui.common.HtmlLinkText
import org.fptn.vpn.ui.common.ShareDialog
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.textFieldFocusKeys
import org.fptn.vpn.ui.common.tvHideKeyboardOnFocus
import org.fptn.vpn.ui.common.tvTextFieldBackHandler
import org.fptn.vpn.ui.common.tvFocusHighlight
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fptn.vpn.ui.theme.AppTheme

private const val TAG = "PerAppVpnModeScreen"

/**
 * Compose port of the legacy `PerAppVpnModeActivity` / `settings_per_app_vpnmode_layout.xml`.
 * Reuses [PerAppVpnModeViewModel] unchanged; the search/sort/toggle logic that used to live in
 * `AppInfoListAdapter` is reproduced here since a RecyclerView adapter has no Compose analogue.
 */
@Composable
fun PerAppVpnModeScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
    viewModel: PerAppVpnModeViewModel = viewModel(),
) {
    val context = LocalContext.current
    val mode by viewModel.perAppVpnModeMutableLiveData.observeAsState(PerAppVpnMode.OFF)
    val sortMode by viewModel.perAppSortModeMutableLiveData.observeAsState(PerAppSortMode.ENABLED_FIRST)
    val apps by viewModel.appListMutableLiveData.observeAsState(emptyList())
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(viewModel.showSystemApps) }
    var showShareDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var focusedPackage by remember { mutableStateOf<String?>(null) }
    var pendingFocus by remember { mutableStateOf(false) }
    var pendingFocusNextPackage by remember { mutableStateOf<String?>(null) }
    var pendingFocusSlot by remember { mutableStateOf(0) }
    var pendingScrollIndex by remember { mutableStateOf<Int?>(null) }
    var pendingScrollOffset by remember { mutableStateOf(0) }
    var pendingKeyPackage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.loadInstalledApps(context.packageManager)
    }

    // derivedStateOf tracks the Compose-state isAllowed/isDisallowed flags read by isActive,
    // so toggling an app re-sorts the list immediately in ENABLED_FIRST mode. Every toggle,
    // touch or D-pad/keyboard, keeps the viewport in place instead of following the moved row
    // to the top of the list. When the toggle came from D-pad/keyboard, focus advances to the
    // next app (the row below the toggled one) so the user can keep moving down the list
    // without scrolling back up.
    val displayApps by remember(apps, mode, searchQuery, sortMode) {
        derivedStateOf {
            val filtered = apps.filter {
                searchQuery.isEmpty() || it.label.contains(searchQuery, ignoreCase = true)
            }
            when (sortMode) {
                PerAppSortMode.ALPHABETICAL -> filtered.sortedWith(appNameComparator)
                PerAppSortMode.ENABLED_FIRST -> filtered.sortedWith(
                    compareByDescending<AppInfo> { isActive(it, mode) }
                        .then(appNameComparator),
                )
            }
        }
    }

    LaunchedEffect(sortMode, showSystemApps) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(displayApps, pendingFocus, pendingScrollIndex) {
        val restoreIndex = pendingScrollIndex
        if (restoreIndex != null) {
            val targetIndex = restoreIndex.coerceIn(0, (displayApps.size - 1).coerceAtLeast(0))
            listState.scrollToItem(targetIndex, pendingScrollOffset)
        }
        if (pendingFocus) {
            val nextPackage = pendingFocusNextPackage
            repeat(3) {
                withFrameNanos { }
                val visibleItems = listState.layoutInfo.visibleItemsInfo
                val desiredIndex = if (nextPackage != null) {
                    displayApps.indexOfFirst { it.packageName == nextPackage }
                } else {
                    -1
                }
                val targetPackage = when {
                    nextPackage != null && visibleItems.any { it.key == nextPackage } -> nextPackage
                    desiredIndex >= 0 -> visibleItems.minByOrNull { kotlin.math.abs(it.index - desiredIndex) }?.key as? String
                    else -> visibleItems.getOrNull(pendingFocusSlot.coerceIn(0, (visibleItems.size - 1).coerceAtLeast(0)))
                        ?.key as? String
                }
                if (targetPackage != null) {
                    val requester = focusRequesters.getOrPut(targetPackage) { FocusRequester() }
                    if (runCatching { requester.requestFocus() }.isSuccess) {
                        pendingScrollIndex = null
                        pendingFocus = false
                        return@LaunchedEffect
                    }
                }
            }
        }
        pendingScrollIndex = null
        pendingFocus = false
    }

    LaunchedEffect(displayApps, pendingKeyPackage) {
        val targetPackage = pendingKeyPackage ?: return@LaunchedEffect
        val targetIndex = displayApps.indexOfFirst { it.packageName == targetPackage }
        if (targetIndex < 0) {
            pendingKeyPackage = null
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
            val requester = focusRequesters.getOrPut(targetPackage) { FocusRequester() }
            if (runCatching { requester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
        }
        pendingKeyPackage = null
    }

    fun onToggle(app: AppInfo) {
        pendingKeyPackage = null
        val hadFocus = focusedPackage == app.packageName
        val oldIndex = displayApps.indexOfFirst { it.packageName == app.packageName }
        val nextPackage = displayApps.drop(oldIndex + 1)
            .firstOrNull { !it.isForcedExcluded }
            ?.packageName
        val visibleItems = listState.layoutInfo.visibleItemsInfo
        val wasTopVisible = visibleItems.firstOrNull()?.key == app.packageName
        val visibleSlot = visibleItems.indexOfFirst { it.key == app.packageName }
        val topIndex = listState.firstVisibleItemIndex
        val topOffset = listState.firstVisibleItemScrollOffset
        when (mode) {
            PerAppVpnMode.ONLY_ALLOWED -> app.isAllowed = !app.isAllowed
            PerAppVpnMode.EXCEPT_DISALLOWED -> app.isDisallowed = !app.isDisallowed
            else -> Unit
        }
        viewModel.saveAppRule(app)
        if (sortMode == PerAppSortMode.ENABLED_FIRST && mode != PerAppVpnMode.OFF) {
            if (hadFocus) {
                pendingFocus = true
                pendingFocusNextPackage = nextPackage
                pendingFocusSlot = visibleSlot.coerceAtLeast(0)
            }
            if (wasTopVisible) {
                pendingScrollIndex = topIndex
                pendingScrollOffset = topOffset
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
        PerAppScrollColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.ic_per_app_vpn_mode),
                contentDescription = null,
                colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
                modifier = Modifier
                    .padding(top = 30.dp)
                    .size(80.dp),
            )
            Text(
                text = stringResource(R.string.per_app_vpn_settings_title),
                color = AppTheme.colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            HtmlLinkText(
                html = stringResource(R.string.settings_per_app_russian_notice),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                color = AppTheme.colors.textSecondary,
                fontSize = 12.sp,
            )

            // Per-app VPN method card
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.ic_logo_24),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
                        modifier = Modifier
                            .padding(start = 4.dp, end = 12.dp)
                            .size(32.dp),
                    )
                    Text(
                        text = stringResource(R.string.per_app_vpn_mode_title),
                        color = AppTheme.colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 22.sp,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 12.dp, top = 8.dp)
                        .selectableGroup(),
                ) {
                    PerAppVpnModeRadioRow(
                        label = stringResource(R.string.only_allowed_apps_mode_radio_button_label),
                        info = stringResource(R.string.only_allowed_radio_button_label_additional_info),
                        selected = mode == PerAppVpnMode.ONLY_ALLOWED,
                        onSelect = {
                            XLog.tag(TAG).i("Per-app VPN mode changed [mode=ONLY_ALLOWED]")
                            viewModel.setPerAppVpnMode(PerAppVpnMode.ONLY_ALLOWED)
                        },
                    )
                    PerAppVpnModeRadioRow(
                        label = stringResource(R.string.disallowed_apps_radio_button_label),
                        info = stringResource(R.string.disallowed_apps_radio_button_label_additional_info),
                        selected = mode == PerAppVpnMode.EXCEPT_DISALLOWED,
                        onSelect = {
                            XLog.tag(TAG).i("Per-app VPN mode changed [mode=EXCEPT_DISALLOWED]")
                            viewModel.setPerAppVpnMode(PerAppVpnMode.EXCEPT_DISALLOWED)
                        },
                    )
                }
            }

            // Select apps list card (legacy quirk: this is always shown, never hidden, in any mode)
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search_24),
                        contentDescription = null,
                        tint = AppTheme.colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = AppTheme.colors.textPrimary, fontSize = 14.sp, lineHeight = 17.sp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp)
                            .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler(onNavigateSettings)
                            .tvFocusHighlight(cornerRadius = 8.dp),
                        decorationBox = { inner ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    stringResource(R.string.search_apps_hint),
                                    color = AppTheme.colors.textSecondary,
                                    fontSize = 14.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                            inner()
                        },
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp)
                        .selectableGroup(),
                ) {
                    Text(
                        text = stringResource(R.string.per_app_sort_mode_title),
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    PerAppSortRadioRow(
                        label = stringResource(R.string.per_app_sort_alphabetical),
                        selected = sortMode == PerAppSortMode.ALPHABETICAL,
                        onSelect = {
                            XLog.tag(TAG).i("Per-app sort mode changed [sortMode=ALPHABETICAL]")
                            viewModel.setPerAppSortMode(PerAppSortMode.ALPHABETICAL)
                        },
                    )
                    PerAppSortRadioRow(
                        label = stringResource(R.string.per_app_sort_enabled_first),
                        selected = sortMode == PerAppSortMode.ENABLED_FIRST,
                        onSelect = {
                            XLog.tag(TAG).i("Per-app sort mode changed [sortMode=ENABLED_FIRST]")
                            viewModel.setPerAppSortMode(PerAppSortMode.ENABLED_FIRST)
                        },
                    )
                }
                val systemAppsSwitchInteractions = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                        .tvFocusHighlight(interactionSource = systemAppsSwitchInteractions, cornerRadius = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.show_system_apps_label),
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f),
                    )
                    AppSwitch(
                        checked = showSystemApps,
                        onCheckedChange = {
                            showSystemApps = it
                            viewModel.setShowSystemApps(it)
                        },
                        interactionSource = systemAppsSwitchInteractions,
                    )
                }

                if (apps.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(400.dp)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val direction = when (event.key) {
                                    Key.DirectionDown -> 1
                                    Key.DirectionUp -> -1
                                    else -> return@onPreviewKeyEvent false
                                }
                                val currentPackage = pendingKeyPackage ?: focusedPackage
                                    ?: return@onPreviewKeyEvent false
                                val currentIndex = displayApps.indexOfFirst { it.packageName == currentPackage }
                                if (currentIndex < 0) return@onPreviewKeyEvent false
                                val targetIndex = currentIndex + direction
                                if (targetIndex !in displayApps.indices) {
                                    return@onPreviewKeyEvent pendingKeyPackage != null
                                }
                                pendingKeyPackage = displayApps[targetIndex].packageName
                                true
                            },
                    ) {
                        items(displayApps, key = { it.packageName }) { app ->
                            val requester = focusRequesters.getOrPut(app.packageName) { FocusRequester() }
                            AppRow(
                                app = app,
                                mode = mode,
                                focusRequester = requester,
                                onFocusChanged = { isFocused ->
                                    if (isFocused) {
                                        focusedPackage = app.packageName
                                        if (pendingKeyPackage == app.packageName) {
                                            pendingKeyPackage = null
                                        }
                                    } else if (focusedPackage == app.packageName) {
                                        focusedPackage = null
                                    }
                                },
                                onToggle = { onToggle(app) },
                            )
                        }
                    }
                }
            }
        }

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

// TV's default BringIntoViewSpec pivots focused children to 30% of their container. With the app
// list nested in a vertically scrolling page, focusing a row also scrolls the page toward its top.
// Minimal scrolling keeps the page still and only moves the list when focus leaves its viewport.
private val perAppBringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailingEdge = offset + size
        return when {
            offset >= 0f && trailingEdge <= containerSize -> 0f
            offset < 0f && trailingEdge > containerSize -> 0f
            kotlin.math.abs(offset) < kotlin.math.abs(trailingEdge - containerSize) -> offset
            else -> trailingEdge - containerSize
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PerAppScrollColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides perAppBringIntoViewSpec) {
        Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

private val appNameComparator: Comparator<AppInfo> =
    compareBy<AppInfo> { it.label.lowercase() }
        .thenBy { it.label }
        .thenBy { it.packageName }

private fun isActive(app: AppInfo, mode: PerAppVpnMode): Boolean = when {
    app.isForcedExcluded -> mode == PerAppVpnMode.EXCEPT_DISALLOWED
    mode == PerAppVpnMode.ONLY_ALLOWED -> app.isAllowed
    mode == PerAppVpnMode.EXCEPT_DISALLOWED -> app.isDisallowed
    else -> false
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .padding(10.dp),
        content = { content() },
    )
}

@Composable
private fun PerAppVpnModeRadioRow(label: String, info: String, selected: Boolean, onSelect: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(cornerRadius = 12.dp)
            .selectable(selected = selected, onClick = onSelect)
            .padding(top = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onSelect)
            Text(
                text = label,
                fontSize = 14.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.colors.textPrimary,
            )
        }
        Text(
            text = info,
            color = AppTheme.colors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(start = 30.dp),
        )
    }
}

@Composable
private fun PerAppSortRadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(cornerRadius = 12.dp)
            .selectable(selected = selected, onClick = onSelect)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(
            text = label,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            color = AppTheme.colors.textPrimary,
        )
    }
}

@Composable
private fun AppRow(
    app: AppInfo,
    mode: PerAppVpnMode,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onToggle: () -> Unit,
) {
    val forcedExcluded = app.isForcedExcluded
    val checked = isActive(app, mode)
    val switchInteractions = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, key1 = app.packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(app.packageName)
                    .toBitmapCompat().asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp)
            .tvFocusHighlight(interactionSource = switchInteractions, cornerRadius = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Image(
                bitmap = icon!!,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
            )
        } else {
            Spacer(modifier = Modifier.size(32.dp))
        }
        Text(
            text = app.label,
            color = if (forcedExcluded) AppTheme.colors.accent else AppTheme.colors.textPrimary,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        AppSwitch(
            checked = checked,
            onCheckedChange = { onToggle() },
            enabled = !forcedExcluded,
            interactionSource = switchInteractions,
            modifier = Modifier
                .focusRequester(focusRequester)
                .onFocusChanged { onFocusChanged(it.isFocused) },
        )
    }
}

private fun Drawable.toBitmapCompat(): Bitmap {
    if (this is BitmapDrawable && bitmap != null) return bitmap
    val width = intrinsicWidth.coerceAtLeast(1)
    val height = intrinsicHeight.coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap
}
