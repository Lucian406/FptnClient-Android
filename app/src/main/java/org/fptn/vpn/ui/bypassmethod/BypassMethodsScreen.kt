package org.fptn.vpn.ui.bypassmethod

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elvishew.xlog.XLog
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import org.fptn.vpn.R
import org.fptn.vpn.database.entity.ServerEntity
import org.fptn.vpn.enums.BypassCensorshipMethod
import org.fptn.vpn.enums.ConnectionStrategy
import org.fptn.vpn.enums.SniSpoofingMode
import org.fptn.vpn.services.snichecker.SniCheckerService
import org.fptn.vpn.services.snichecker.SniCheckerServiceState
import org.fptn.vpn.services.snichecker.SniImportError
import org.fptn.vpn.services.tile.FptnTileService
import org.fptn.vpn.ui.common.BottomNavBar
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.LegacyPillButton
import org.fptn.vpn.ui.common.LegacySpinner
import org.fptn.vpn.ui.common.ShareDialog
import org.fptn.vpn.ui.common.SniImportErrorDialog
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.rememberSniFilePicker
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.ui.home.HomeActivityViewModel
import org.fptn.vpn.ui.theme.AppTheme

private const val TAG = "BypassMethodsScreen"

/**
 * Compose port of the legacy `BypassMethodsActivity` / `settings_bypass_methods_layout.xml`.
 * Reuses [BypassMethodsViewModel] unchanged, including its `SniCheckerService` binding
 * contract; the bind/unbind timing (on start/stop, not just once) is reproduced with a
 * [LifecycleEventObserver] instead of `onStart`/`onStop` overrides.
 */
@Composable
fun BypassMethodsScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
    viewModel: BypassMethodsViewModel = viewModel(),
    homeViewModel: HomeActivityViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val bypassMethod by viewModel.bypassCensorshipMethodMutableLiveData.observeAsState(BypassCensorshipMethod.TLS_OBFUSCATION)
    val connectionStrategy by viewModel.connectionStrategyMutableLiveData.observeAsState(ConnectionStrategy.DUAL_TUNNEL)
    val sniSpoofingMode by viewModel.sniSpoofingModeMutableLiveData.observeAsState(SniSpoofingMode.SNI)
    val currentSni by viewModel.sniMutableLiveData.observeAsState("")
    val sniCount by viewModel.sniCountLiveData.observeAsState(0)
    val sniImporting by viewModel.sniImportingLiveData.observeAsState(false)
    val sniImportResult by viewModel.sniImportResultLiveData.observeAsState()
    val serviceState by viewModel.serviceState.observeAsState(SniCheckerServiceState.INACTIVE)
    val currentCheckingSni by viewModel.currentCheckingSniInfo.observeAsState("")
    val currentProgress by viewModel.currentProgress.observeAsState(android.util.Pair(0, 1))
    val selectedCheckingServer by viewModel.selectedServer.observeAsState(ServerEntity.AUTO)
    val foundedSni by viewModel.foundedSniEvent.observeAsState()
    // Live server list from the same ping loop the home screen's dropdown uses.
    val liveServers by homeViewModel.serverDtoListLiveData.observeAsState()

    var showShareDialog by remember { mutableStateOf(false) }
    var autoSelectServers by remember { mutableStateOf<List<ServerEntity>?>(null) }
    var showEditSniDialog by remember { mutableStateOf(false) }
    var sniImportError by remember { mutableStateOf<SniImportError?>(null) }

    // Loads the bundled default SNI lists only when the table is still empty: a list loaded
    // from a .txt/.sni file must survive re-entering the screen (reset brings defaults back).
    LaunchedEffect(Unit) {
        viewModel.loadDefaultSniIfEmpty()
    }

    // .txt/.sni file picker for the SNI auto-select list: one site per line. The picked
    // document is streamed into the SNI store on a background thread; the result arrives
    // via sniImportResultLiveData below.
    val launchSniFilePicker = rememberSniFilePicker(
        onFilePicked = { uri ->
            viewModel.importSniFile(uri)
        },
        onError = { error ->
            if (error != SniImportError.CANCELLED) {
                sniImportError = error
            }
        },
    )

    LaunchedEffect(sniImportResult) {
        val result = sniImportResult ?: return@LaunchedEffect
        if (result.error == null) {
            Toast.makeText(
                context,
                context.getString(R.string.sni_loaded_from_file, result.count),
                Toast.LENGTH_SHORT,
            ).show()
        } else if (result.error != SniImportError.CANCELLED) {
            sniImportError = result.error
        }
        viewModel.clearSniImportResult()
    }

    LaunchedEffect(foundedSni) {
        foundedSni?.let { sni ->
            Toast.makeText(context, "Found SNI: $sni", Toast.LENGTH_LONG).show()
        }
    }

    // Bind/unbind SniCheckerService on start/stop, exactly like the legacy Activity's
    // onStart/onStop overrides.
    val currentViewModel = rememberUpdatedState(viewModel)
    DisposableEffect(lifecycleOwner) {
        var connection: ServiceConnection? = null
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                            val binder = service as SniCheckerService.LocalBinder
                            currentViewModel.value.subscribeService(binder.service)
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            currentViewModel.value.unsubscribe()
                        }
                    }
                    connection = conn
                    SniCheckerService.bindService(context, conn)
                }

                Lifecycle.Event.ON_STOP -> {
                    connection?.let {
                        try {
                            context.unbindService(it)
                        } catch (e: Exception) {
                            XLog.tag(TAG).e("Error unbinding SNI checker service: %s", e.message)
                        }
                    }
                    connection = null
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            connection?.let {
                try {
                    context.unbindService(it)
                } catch (e: Exception) {
                    XLog.tag(TAG).e("Error unbinding SNI checker service: %s", e.message)
                }
            }
        }
    }

    fun onAutoSelectClicked() {
        if (viewModel.serviceState.value != SniCheckerServiceState.INACTIVE) {
            return
        }
        if (FptnTileService.getServiceStateMutableLiveData().value?.isActiveState == true) {
            Toast.makeText(context, R.string.cannot_start_sni_check_vpn_active, Toast.LENGTH_SHORT).show()
            onNavigateHome()
            return
        }
        Futures.addCallback(
            viewModel.getAllServers(),
            object : FutureCallback<List<ServerEntity>> {
                override fun onSuccess(result: List<ServerEntity>) {
                    autoSelectServers = result
                }

                override fun onFailure(t: Throwable) {
                    XLog.tag(TAG).e("Failed to load server list for SNI auto-select: %s", t.message)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    val showSniSection = bypassMethod == BypassCensorshipMethod.SNI_REALITY
    // While SNI auto-select is actively scanning, keep the user on this screen — navigating
    // away would lose sight of the running scan, and a fresh launch already reopens here too
    // (see SplashScreen's `sniActive` routing). Blocks both the bottom nav (below) and the
    // system back gesture — the NavHost's back stack can otherwise hold earlier screens
    // reached via the reverse-bridge, since those don't `popUpTo` the way Splash's routing
    // does. A PAUSED scan is not running: the user may leave it (the notification keeps the
    // Continue / Stop actions) and come back to it later.
    val sniCheckingActive = serviceState == SniCheckerServiceState.ACTIVE
    val sniCheckingPaused = serviceState == SniCheckerServiceState.PAUSED
    val sniCheckingInProgress = serviceState != SniCheckerServiceState.INACTIVE
    BackHandler(enabled = sniCheckingActive) {}

    // While checking is in progress, scroll down to the scan card so the user lands on it
    // straight away instead of having to scroll past everything above the SNI section —
    // whether that's opening the screen fresh (Splash already routes here while active) or
    // just switching away and back while a scan keeps running.
    val scrollState = rememberScrollState()
    var autoScanCardOffsetPx by remember { mutableIntStateOf(0) }
    var scrolledToActiveScan by remember { mutableStateOf(false) }
    LaunchedEffect(sniCheckingInProgress, autoScanCardOffsetPx) {
        if (sniCheckingInProgress && autoScanCardOffsetPx > 0 && !scrolledToActiveScan) {
            scrolledToActiveScan = true
            scrollState.animateScrollTo(autoScanCardOffsetPx)
        } else if (!sniCheckingInProgress) {
            scrolledToActiveScan = false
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
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_logo_24),
                contentDescription = null,
                colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
                modifier = Modifier
                    .padding(top = 30.dp)
                    .size(80.dp),
            )
            Text(
                text = stringResource(R.string.bypass_methods_title),
                color = AppTheme.colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
                modifier = Modifier.padding(top = 10.dp),
            )

            // Connection strategy card
            BypassCard {
                CardHeader(stringResource(R.string.connection_strategy_title))
                LegacySpinner(
                    items = ConnectionStrategy.entries,
                    selected = connectionStrategy,
                    label = { connectionStrategyLabel(it) },
                    onSelect = {
                        XLog.tag(TAG).i("Connection strategy selected [strategy=%s]", it)
                        viewModel.setConnectionStrategy(it)
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    enabled = !sniCheckingInProgress,
                )
            }

            // Bypass method card
            BypassCard {
                CardHeader(stringResource(R.string.bypass_methods_title))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 12.dp)
                        .selectableGroup(),
                ) {
                    BypassMethodRadioRow(
                        label = stringResource(R.string.tls_handshake_obfuscation_radio_button_label),
                        selected = bypassMethod == BypassCensorshipMethod.TLS_OBFUSCATION,
                        onSelect = {
                            XLog.tag(TAG).i("Bypass method selected [method=TLS_OBFUSCATION]")
                            viewModel.setBypassMethod(BypassCensorshipMethod.TLS_OBFUSCATION)
                        },
                        enabled = !sniCheckingInProgress,
                    )
                    BypassMethodRadioRow(
                        label = stringResource(R.string.sni_reality_radio_button_label),
                        selected = bypassMethod == BypassCensorshipMethod.SNI_REALITY,
                        onSelect = {
                            XLog.tag(TAG).i("Bypass method selected [method=SNI_REALITY]")
                            viewModel.setBypassMethod(BypassCensorshipMethod.SNI_REALITY)
                        },
                        enabled = !sniCheckingInProgress,
                    )
                }
                if (showSniSection) {
                    LegacySpinner(
                        items = SniSpoofingMode.entries,
                        selected = sniSpoofingMode,
                        label = { sniSpoofingModeLabel(it) },
                        onSelect = { viewModel.setSniSpoofingMode(it) },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        enabled = !sniCheckingInProgress,
                    )
                }
            }

            if (showSniSection) {
                // SNI settings card
                BypassCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusHighlight(cornerRadius = 12.dp)
                            .clickable(enabled = !sniCheckingInProgress) { showEditSniDialog = true },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_baseline_your_servers_24),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .size(32.dp),
                        )
                        Text(text = stringResource(R.string.your_current_sni), color = AppTheme.colors.textPrimary)
                        Text(
                            text = currentSni,
                            color = AppTheme.colors.textPrimary,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp),
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_outline_arrow_forward_ios_16),
                            contentDescription = null,
                            tint = AppTheme.colors.textPrimary,
                        )
                    }
                    Text(
                        text = stringResource(R.string.sni_text_description),
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(start = 10.dp, top = 4.dp, end = 10.dp, bottom = 5.dp),
                    )
                }

                // SNI autoscan card
                BypassCard(
                    modifier = Modifier.onGloballyPositioned { coordinates ->
                        autoScanCardOffsetPx = coordinates.positionInParent().y.toInt()
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, top = 10.dp, end = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_sql_server_24),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(28.dp),
                        )
                        Text(text = stringResource(R.string.auto_sni_label), color = AppTheme.colors.textPrimary)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.loaded_sni_label),
                            color = AppTheme.colors.textPrimary,
                            lineHeight = 22.sp,
                            modifier = Modifier.padding(end = 5.dp),
                        )
                        Text(text = sniCount.toString(), color = AppTheme.colors.textPrimary, lineHeight = 22.sp)
                    }

                    // Load the SNI list from a .txt/.sni file (one site per line) or reset it
                    // back to the bundled defaults. Disabled while a scan is running or paused.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        LegacyPillButton(
                            text = stringResource(R.string.load_sni_from_file),
                            backgroundDrawable = R.drawable.round_back_secondary_100,
                            textColor = AppTheme.colors.onAccent,
                            bold = true,
                            contentPadding = 10.dp,
                            enabled = !sniCheckingInProgress && !sniImporting,
                            onClick = launchSniFilePicker,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LegacyPillButton(
                            text = stringResource(R.string.delete_loaded_sni),
                            backgroundDrawable = R.drawable.round_back_secondary_cancel_100,
                            textColor = AppTheme.colors.onAccent,
                            bold = true,
                            contentPadding = 10.dp,
                            enabled = !sniCheckingInProgress && !sniImporting,
                            onClick = { viewModel.resetToDefaultSni() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = stringResource(
                            if (sniImporting) R.string.sni_importing else R.string.sni_file_format_hint,
                        ),
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 4.dp),
                    )

                    if (sniCheckingInProgress) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                            ) {
                                Text(text = stringResource(R.string.server_label), color = AppTheme.colors.textPrimary, lineHeight = 22.sp)
                                Text(
                                    text = selectedCheckingServer.serverInfo,
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.weight(1f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                            ) {
                                Text(text = stringResource(R.string.checking_current_sni), color = AppTheme.colors.textPrimary, lineHeight = 22.sp)
                                Text(
                                    text = currentCheckingSni,
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.weight(1f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LinearProgressIndicator(
                                    progress = {
                                        if (currentProgress.second > 0) {
                                            currentProgress.first.toFloat() / currentProgress.second.toFloat()
                                        } else {
                                            0f
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp),
                                )
                                Text(
                                    text = "${currentProgress.first}/${currentProgress.second}",
                                    color = AppTheme.colors.textPrimary,
                                    lineHeight = 22.sp,
                                )
                            }
                            if (sniCheckingPaused) {
                                Text(
                                    text = stringResource(R.string.sni_checking_paused_label),
                                    color = AppTheme.colors.hint,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }

                    if (sniCheckingInProgress) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                        ) {
                            LegacyPillButton(
                                text = stringResource(
                                    if (sniCheckingPaused) {
                                        R.string.resume_sni_checking_button_label
                                    } else {
                                        R.string.pause_sni_checking_button_label
                                    },
                                ),
                                backgroundDrawable = R.drawable.round_back_secondary_100,
                                textColor = AppTheme.colors.onAccent,
                                bold = true,
                                contentPadding = 10.dp,
                                onClick = {
                                    if (sniCheckingPaused) {
                                        SniCheckerService.resumeChecking(context)
                                    } else {
                                        SniCheckerService.pauseChecking(context)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            LegacyPillButton(
                                text = stringResource(R.string.stop_sni_checking_short_button_label),
                                backgroundDrawable = R.drawable.round_back_secondary_cancel_100,
                                textColor = AppTheme.colors.onAccent,
                                bold = true,
                                contentPadding = 10.dp,
                                onClick = { SniCheckerService.stopChecking(context) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp)
                                .legacyDrawableBackground(R.drawable.round_back_secondary_cancel_100)
                                .then(
                                    if (sniCount > 0 && !sniImporting) {
                                        Modifier.tvFocusHighlight()
                                            .clickable { onAutoSelectClicked() }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.auto_select_sni),
                                color = AppTheme.colors.onAccent,
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.Center),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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
            homeEnabled = !sniCheckingActive,
            settingsEnabled = !sniCheckingActive,
        )
    }

    // Dialog windows keep the screen's focus alive underneath them; closing a dialog with a
    // hardware keyboard attached then reveals that stale focus as a yellow highlight on a row
    // nobody navigated to. Drop the focus and re-arm the highlight gate when the last dialog
    // leaves composition (phones only — see ClearFocusAfterDialog).
    ClearFocusAfterDialog(
        dialogOpen = autoSelectServers != null || showEditSniDialog || showShareDialog || sniImportError != null,
    )

    // The home screen's ping loop is paused while this screen is in front, so run the same
    // loop here while the auto-select dialog is open: its server list then refreshes with
    // live pings exactly like the home dropdown does.
    val autoSelectOpen = autoSelectServers != null
    DisposableEffect(autoSelectOpen) {
        if (autoSelectOpen) {
            homeViewModel.refreshServerListFromDB()
            homeViewModel.startCheckingPing()
        }
        onDispose {
            if (autoSelectOpen) {
                homeViewModel.stopCheckingPing()
            }
        }
    }

    autoSelectServers?.let { baseServers ->
        // The live list is in the home dropdown's display order (favorites first, AUTO at
        // the head); this dialog keeps the original server order, so swap in the live
        // entities by id to pick up their fresh ping values.
        val liveById = liveServers.orEmpty().associateBy { it.id }
        val servers = baseServers.map { base -> liveById[base.id] ?: base }
        AutoSelectSniDialog(
            servers = servers,
            onCancel = { autoSelectServers = null },
            onStart = { server, resetChecked ->
                XLog.tag(TAG).i(
                    "Starting SNI auto-select [server=%s, resetChecked=%b]",
                    server.serverInfo,
                    resetChecked,
                )
                SniCheckerService.startChecking(context, server, resetChecked, bypassMethod)
                autoSelectServers = null
            },
        )
    }

    if (showEditSniDialog) {
        EditSniDialog(
            initialSni = viewModel.currentSni.orEmpty(),
            suggestions = remember { loadSniSuggestions(context) },
            onSave = {
                XLog.tag(TAG).i("SNI edit saved [sni=%s]", it)
                viewModel.validateAndSetSni(it)
            },
            onResetDefault = {
                XLog.tag(TAG).i("SNI reset to default")
                viewModel.resetToDefault()
            },
            onDismiss = { showEditSniDialog = false },
        )
    }

    if (showShareDialog) {
        ShareDialog(onDismiss = { showShareDialog = false })
    }

    SniImportErrorDialog(
        error = sniImportError,
        onDismiss = { sniImportError = null },
    )
}

@Composable
private fun BypassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .padding(10.dp),
        content = { content() },
    )
}

@Composable
private fun CardHeader(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.ic_logo_24),
            contentDescription = null,
            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
            modifier = Modifier
                .padding(start = 4.dp, end = 12.dp)
                .size(32.dp),
        )
        Text(text = title, color = AppTheme.colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 22.sp)
    }
}

@Composable
private fun BypassMethodRadioRow(label: String, selected: Boolean, onSelect: () -> Unit, enabled: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(cornerRadius = 12.dp)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect)
            .padding(top = 1.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect, enabled = enabled)
        Text(text = label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.colors.textPrimary)
    }
}

@Composable
private fun connectionStrategyLabel(strategy: ConnectionStrategy): String = when (strategy) {
    ConnectionStrategy.DUAL_TUNNEL -> stringResource(R.string.connection_strategy_dual)
    ConnectionStrategy.ROLLING_TUNNEL -> stringResource(R.string.connection_strategy_rolling)
    ConnectionStrategy.TRIPLE_TUNNEL -> stringResource(R.string.connection_strategy_triple)
}

@Composable
private fun sniSpoofingModeLabel(mode: SniSpoofingMode): String = when (mode) {
    SniSpoofingMode.SNI -> stringResource(R.string.sni)
    SniSpoofingMode.SNI_REALITY_CHROME_149 -> stringResource(R.string.sni_reality_radio_button_label_chrome_149)
    SniSpoofingMode.SNI_REALITY_CHROME_148 -> stringResource(R.string.sni_reality_radio_button_label_chrome_148)
    SniSpoofingMode.SNI_REALITY_CHROME_147 -> stringResource(R.string.sni_reality_radio_button_label_chrome_147)
    SniSpoofingMode.SNI_REALITY_CHROME_146 -> stringResource(R.string.sni_reality_radio_button_label_chrome_146)
    SniSpoofingMode.SNI_REALITY_CHROME_145 -> stringResource(R.string.sni_reality_radio_button_label_chrome_145)
    SniSpoofingMode.SNI_REALITY_FIREFOX_151 -> stringResource(R.string.sni_reality_radio_button_label_firefox_151)
    SniSpoofingMode.SNI_REALITY_FIREFOX_150 -> stringResource(R.string.sni_reality_radio_button_label_firefox_150)
    SniSpoofingMode.SNI_REALITY_FIREFOX_149 -> stringResource(R.string.sni_reality_radio_button_label_firefox_149)
    SniSpoofingMode.SNI_REALITY_YANDEX_26_4 -> stringResource(R.string.sni_reality_radio_button_label_yandex_26_4)
    SniSpoofingMode.SNI_REALITY_YANDEX_26_3 -> stringResource(R.string.sni_reality_radio_button_label_yandex_26_3)
    SniSpoofingMode.SNI_REALITY_YANDEX_25 -> stringResource(R.string.sni_reality_radio_button_label_yandex_25)
    SniSpoofingMode.SNI_REALITY_YANDEX_24 -> stringResource(R.string.sni_reality_radio_button_label_yandex_24)
    SniSpoofingMode.SNI_REALITY_SAFARI_26_5 -> stringResource(R.string.sni_reality_radio_button_label_safari_26_5)
    SniSpoofingMode.SNI_REALITY_SAFARI_26_4 -> stringResource(R.string.sni_reality_radio_button_label_safari_26_4)
}
