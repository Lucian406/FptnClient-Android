package org.fptn.vpn.ui.experimentalsettings

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import org.fptn.vpn.utils.isTv
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elvishew.xlog.XLog
import org.fptn.vpn.R
import org.fptn.vpn.core.common.Constants
import org.fptn.vpn.enums.ConnectionState
import org.fptn.vpn.enums.DomainCheckStrategy
import org.fptn.vpn.enums.GeoAutoUpdateMode
import org.fptn.vpn.enums.GeoSourceMode
import org.fptn.vpn.enums.ModePriority
import org.fptn.vpn.services.tile.FptnTileService
import org.fptn.vpn.services.vpn.FptnService
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.DialogFocusRestore
import org.fptn.vpn.ui.common.BottomNavBar
import org.fptn.vpn.ui.common.LegacySpinner
import org.fptn.vpn.ui.common.LinkifiedText
import org.fptn.vpn.ui.common.ShareDialog
import org.fptn.vpn.ui.common.findActivity
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.ui.theme.White
import org.fptn.vpn.ui.theme.Yellow
import org.fptn.vpn.network.DnsLinkResolver
import org.fptn.vpn.network.DomainListStore
import org.fptn.vpn.network.IndexPrebuilder
import org.fptn.vpn.network.geo.GeoDataParser.DataType
import org.fptn.vpn.network.geo.GeoDataStore
import org.fptn.vpn.network.iprouting.IpRoutingStore
import org.fptn.vpn.utils.SharedPrefUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import org.fptn.vpn.ui.common.ShareButtonState
import org.fptn.vpn.ui.theme.FontScaleState
import java.net.Inet6Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
private const val TAG = "ExperimentalSettingsScreen"
private val ATTEMPTS_COUNT_VALUES = intArrayOf(5, 15, 35, Int.MAX_VALUE)
private val FALLBACK_THRESHOLD_VALUES = intArrayOf(3, 6, 10, 15)
private val FONT_SCALE_LABELS = arrayOf("0.85×", "1.0×", "1.1×", "1.2×")

/**
 * Compose port of the legacy `ExperimentalSettingsActivity` / `experimental_settings_layout.xml`.
 * No ViewModel existed here either — every switch/seekbar reads its initial value from
 * `SharedPrefUtils` once and writes back on change, reproduced the same way with local
 * `remember` state instead of View fields.
 */
@Composable
fun ExperimentalSettingsScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
) {
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    var showShareDialog by remember { mutableStateOf(false) }

    var killSwitchEnabled by remember { mutableStateOf(SharedPrefUtils.getKillSwitchEnabled(context)) }
    var killSwitchOnNetworkChange by remember { mutableStateOf(SharedPrefUtils.getKillSwitchOnNetworkChangeEnabled(context)) }
    val initialCustomDnsVpnEnabled = remember { SharedPrefUtils.getCustomDnsVpnEnabled(context) }
    var customDnsVpnEnabled by remember { mutableStateOf(initialCustomDnsVpnEnabled) }
    var customDnsIpv4Enabled by remember {
        mutableStateOf(initialCustomDnsVpnEnabled && SharedPrefUtils.getCustomDnsIpv4Enabled(context))
    }
    var customDnsIpv4Input by remember { mutableStateOf(SharedPrefUtils.getCustomDnsIpv4(context)) }
    var customDnsIpv6Enabled by remember {
        mutableStateOf(initialCustomDnsVpnEnabled && SharedPrefUtils.getCustomDnsIpv6Enabled(context))
    }
    var customDnsIpv6Input by remember { mutableStateOf(SharedPrefUtils.getCustomDnsIpv6(context)) }
    val customDnsIpv4Valid = customDnsIpv4Input.isEmpty() || isValidIpv4Address(customDnsIpv4Input)
    val customDnsIpv6Valid = customDnsIpv6Input.isEmpty() || isValidIpv6Address(customDnsIpv6Input)
    var dnsLinkInput by remember { mutableStateOf("") }
    var dnsLinkLoading by remember { mutableStateOf(false) }
    var dnsLinkError by remember { mutableStateOf<Int?>(null) }
    var dnsLinkIpv4 by remember { mutableStateOf<List<String>>(emptyList()) }
    var dnsLinkIpv6 by remember { mutableStateOf<List<String>>(emptyList()) }
    var dnsLinkHost by remember { mutableStateOf<String?>(null) }
    var dnsLinkUpdatedAt by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    var geoEnabled by remember { mutableStateOf(GeoDataStore.isEnabled(context)) }
    var geoSourceMode by remember { mutableStateOf(GeoDataStore.getSourceMode(context)) }
    var geoipLocalName by remember { mutableStateOf(GeoDataStore.getLocalFileName(context, DataType.GEOIP)) }
    var geositeLocalName by remember { mutableStateOf(GeoDataStore.getLocalFileName(context, DataType.GEOSITE)) }
    var geoImportingType by remember { mutableStateOf<DataType?>(null) }
    var geoipUrlInput by remember { mutableStateOf(GeoDataStore.getGeoipUrl(context)) }
    var geositeUrlInput by remember { mutableStateOf(GeoDataStore.getGeositeUrl(context)) }
    var geoAutoUpdateMode by remember { mutableStateOf(GeoDataStore.getAutoUpdateMode(context)) }
    var geoStatus by remember { mutableStateOf<GeoDataStore.GeoStatus?>(null) }
    var geoUpdating by remember { mutableStateOf(false) }
    var geoUpdateProgress by remember { mutableStateOf(-1) }
    var geoUpdateError by remember { mutableStateOf<String?>(null) }
    val geoipPickerFocusRequester = remember { FocusRequester() }
    val geositePickerFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        geoStatus = withContext(Dispatchers.IO) { GeoDataStore.getStatus(context) }
    }
    var showSpeedInNotification by remember { mutableStateOf(SharedPrefUtils.getShowSpeedInNotification(context)) }
    var showTrafficInNotification by remember { mutableStateOf(SharedPrefUtils.getShowTrafficInNotification(context)) }
    var showTrafficChart by remember { mutableStateOf(SharedPrefUtils.getShowTrafficChart(context)) }
    var allowLandscape by remember { mutableStateOf(SharedPrefUtils.getAllowLandscape(context)) }
    var adBlockEnabled by remember { mutableStateOf(SharedPrefUtils.getAdBlockEnabled(context)) }
    var reconnectOnChangeNetworkType by remember { mutableStateOf(SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(context)) }
    var reconnectOnChangeIp by remember { mutableStateOf(SharedPrefUtils.getReconnectOnChangeIPEnabled(context)) }
    var attemptsCountProgress by remember { mutableFloatStateOf(initialAttemptsCountProgress(context)) }
    var delayBetweenProgress by remember { mutableFloatStateOf((SharedPrefUtils.getDelayBetweenReconnect(context) - 1).toFloat()) }
    var resetServerAfterDisconnect by remember { mutableStateOf(SharedPrefUtils.getResetSelectedServerEnabled(context)) }
    var resetServerAfterDisconnectOnException by remember { mutableStateOf(SharedPrefUtils.getResetSelectedServerOnExceptionEnabled(context)) }
    var favoritesEnabled by remember { mutableStateOf(SharedPrefUtils.getFavoritesEnabled(context)) }
    var autoFavoritesEnabled by remember { mutableStateOf(SharedPrefUtils.getAutoFavoritesEnabled(context)) }
    var autoFallbackFavoritesEnabled by remember { mutableStateOf(SharedPrefUtils.getAutoFallbackFavoritesEnabled(context)) }
    var connectFailedHelpEnabled by remember { mutableStateOf(SharedPrefUtils.getConnectFailedHelpEnabled(context)) }
    var autoFallbackEnabled by remember { mutableStateOf(SharedPrefUtils.getAutoFallbackEnabled(context)) }
    var fallbackThresholdProgress by remember { mutableFloatStateOf(initialFallbackThresholdProgress(context)) }
    var tileButtonEnabled by remember { mutableStateOf(true) }
    var tileButtonUsedUp by remember { mutableStateOf(false) }

    var useSystemFontSize by remember { mutableStateOf(FontScaleState.useSystem) }
    var fontScaleProgress by remember { mutableFloatStateOf(FontScaleState.index.toFloat()) }
    var autoStartOnBoot by remember { mutableStateOf(SharedPrefUtils.getAutoStartOnBoot(context)) }

    fun resetToDefault() {
        killSwitchEnabled = false
        killSwitchOnNetworkChange = false
        customDnsVpnEnabled = false
        customDnsIpv4Enabled = false
        customDnsIpv4Input = ""
        customDnsIpv6Enabled = false
        customDnsIpv6Input = ""
        dnsLinkInput = ""
        dnsLinkLoading = false
        dnsLinkError = null
        dnsLinkIpv4 = emptyList()
        dnsLinkIpv6 = emptyList()
        dnsLinkHost = null
        dnsLinkUpdatedAt = null
        geoEnabled = true
        geoSourceMode = GeoSourceMode.ONLINE
        geoipLocalName = null
        geositeLocalName = null
        geoImportingType = null
        geoipUrlInput = GeoDataStore.DEFAULT_GEOIP_URL
        geositeUrlInput = GeoDataStore.DEFAULT_GEOSITE_URL
        geoAutoUpdateMode = GeoAutoUpdateMode.NEVER
        geoUpdateError = null
        showSpeedInNotification = false
        showTrafficInNotification = false
        showTrafficChart = true
        adBlockEnabled = true
        reconnectOnChangeNetworkType = true
        reconnectOnChangeIp = true
        attemptsCountProgress = 2f
        delayBetweenProgress = 0f
        resetServerAfterDisconnect = true
        resetServerAfterDisconnectOnException = false
        connectFailedHelpEnabled = true
        autoFallbackEnabled = true
        autoFallbackFavoritesEnabled = false
        fallbackThresholdProgress = 3f
        useSystemFontSize = true
        fontScaleProgress = Constants.FONT_SCALE_DEFAULT_INDEX.toFloat()
        // Synchronize global state — instant re-render
        FontScaleState.setUseSystem(context, true)
        FontScaleState.setIndex(context, Constants.FONT_SCALE_DEFAULT_INDEX)

        SharedPrefUtils.saveKillSwitchEnabled(context, false)
        SharedPrefUtils.saveKillSwitchOnNetworkChangeEnabled(context, false)
        SharedPrefUtils.saveCustomDnsVpnEnabled(context, false)
        SharedPrefUtils.saveCustomDnsIpv4Enabled(context, false)
        SharedPrefUtils.saveCustomDnsIpv4(context, "")
        SharedPrefUtils.saveCustomDnsIpv6Enabled(context, false)
        SharedPrefUtils.saveCustomDnsIpv6(context, "")
        GeoDataStore.resetSettings(context)
        SharedPrefUtils.saveShowSpeedInNotification(context, false)
        SharedPrefUtils.saveShowTrafficInNotification(context, false)
        SharedPrefUtils.saveShowTrafficChart(context, true)
        SharedPrefUtils.saveAdBlockEnabled(context, true)
        SharedPrefUtils.saveBlacklistModeEnabled(context, false)
        SharedPrefUtils.saveBlacklistDomainsRulesEnabled(context, false)
        DomainListStore.resetToDefault(context, DomainListStore.ListId.BLACKLIST)
        SharedPrefUtils.saveIpRoutingBlockedEnabled(context, false)
        SharedPrefUtils.saveModePriority(context, ModePriority.BLACKLIST)
        SharedPrefUtils.saveDomainCheckStrategy(context, DomainCheckStrategy.DOMAIN_THEN_IP)
        IpRoutingStore.clear(context, IpRoutingStore.ListId.BLOCKED)
        SharedPrefUtils.saveSplitTunnelModeEnabled(context, true)
        SharedPrefUtils.saveSplitTunnelDomainsRulesEnabled(context, true)
        SharedPrefUtils.saveIpRoutingDirectEnabled(context, true)
        SharedPrefUtils.saveUdpBlockVpnEnabled(context, false)
        SharedPrefUtils.saveUdpBlockSplitTunnelEnabled(context, false)
        SharedPrefUtils.saveReconnectOnChangeNetworkTypeEnabled(context, true)
        SharedPrefUtils.saveReconnectOnChangeIPEnabled(context, true)
        SharedPrefUtils.saveReconnectAttemptsCount(context, ATTEMPTS_COUNT_VALUES[2])
        SharedPrefUtils.saveDelayBetweenReconnect(context, 1)
        SharedPrefUtils.saveResetSelectedServerEnabled(context, true)
        SharedPrefUtils.saveResetSelectedServerOnExceptionEnabled(context, false)
        SharedPrefUtils.saveConnectFailedHelpEnabled(context, true)
        SharedPrefUtils.saveAutoFallbackEnabled(context, true)
        SharedPrefUtils.saveAutoFallbackThreshold(context, FALLBACK_THRESHOLD_VALUES[3])
        SharedPrefUtils.saveFavoritesEnabled(context, false)
        SharedPrefUtils.saveAutoFavoritesEnabled(context, false)
        SharedPrefUtils.saveAutoFallbackFavoritesEnabled(context, false)

        autoStartOnBoot = false
        SharedPrefUtils.saveAutoStartOnBoot(context, false)

        ShareButtonState.set(context, false)

        XLog.tag(TAG).i("Experimental settings reset to default")
        Toast.makeText(context, R.string.reset_to_default_success, Toast.LENGTH_SHORT).show()
    }

    fun requestQuickSettingsTile() {
        val statusBarManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(StatusBarManager::class.java) ?: return
        } else {
            TODO("VERSION.SDK_INT < Q")
        }
        tileButtonEnabled = false
        try {
            val componentName = ComponentName(context, FptnTileService::class.java)
            val label = context.getString(R.string.app_name)
            val icon = Icon.createWithResource(context, R.drawable.ic_logo)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                statusBarManager.requestAddTileService(
                    componentName,
                    label,
                    icon,
                    context.mainExecutor,
                ) { resultCode ->
                    when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                            XLog.tag(TAG).i("Quick settings tile already present")
                            Toast.makeText(context, R.string.tile_already_added, Toast.LENGTH_SHORT).show()
                            tileButtonUsedUp = true
                        }
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                            XLog.tag(TAG).i("Quick settings tile added successfully")
                            Toast.makeText(context, R.string.tile_added_successfully, Toast.LENGTH_SHORT).show()
                            tileButtonUsedUp = true
                        }
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {
                            XLog.tag(TAG).w("Quick settings tile request was declined")
                            tileButtonEnabled = true
                        }
                        else -> {
                            XLog.tag(TAG).w("Quick settings tile request returned unexpected result [code=%d]", resultCode)
                            tileButtonEnabled = true
                        }
                    }
                }
            }
        } catch (e: Exception) {
            XLog.tag(TAG).e("Failed to request quick settings tile addition: %s", e.message)
            Toast.makeText(context, R.string.tile_addition_failed, Toast.LENGTH_SHORT).show()
            tileButtonEnabled = true
        }
    }

    fun resolveDnsLink() {
        val input = dnsLinkInput.trim()
        if (input.isEmpty()) {
            dnsLinkError = R.string.dns_link_error_empty
            return
        }
        dnsLinkLoading = true
        dnsLinkError = null
        scope.launch {
            val outcome = withTimeoutOrNull(5000L) {
                withContext(Dispatchers.IO) { DnsLinkResolver.resolve(input) }
            }
            dnsLinkLoading = false
            when (outcome) {
                null -> dnsLinkError = R.string.dns_link_error_timeout
                is DnsLinkResolver.Outcome.Success -> {
                    dnsLinkIpv4 = outcome.result.ipv4
                    dnsLinkIpv6 = outcome.result.ipv6
                    dnsLinkHost = outcome.result.host
                    dnsLinkUpdatedAt = System.currentTimeMillis()
                }
                DnsLinkResolver.Outcome.EmptyInput -> dnsLinkError = R.string.dns_link_error_empty
                DnsLinkResolver.Outcome.InvalidLink -> dnsLinkError = R.string.dns_link_error_invalid
                DnsLinkResolver.Outcome.ResolveFailed -> dnsLinkError = R.string.dns_link_error_resolve
            }
        }
    }

    fun queryGeoDisplayName(uri: Uri): String? {
        var name: String? = null
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val value = cursor.getString(0)
                    if (!value.isNullOrEmpty()) {
                        name = value
                    }
                }
            }
        } catch (_: Exception) {
        }
        return name ?: uri.lastPathSegment?.let { Uri.decode(it) }
    }

    fun restoreGeoPickerFocus(requester: FocusRequester) {
        DialogFocusRestore.arm(requester, view)
        mainHandler.post {
            focusManager.clearFocus(force = true)
            view.requestFocusFromTouch()
            runCatching { requester.requestFocus() }
        }
    }

    fun importLocalGeoFile(type: DataType, uri: Uri) {
        if (geoImportingType != null || geoUpdating) {
            return
        }
        val fallbackName = if (type == DataType.GEOIP) "geoip.dat" else "geosite.dat"
        geoImportingType = type
        geoUpdateError = null
        scope.launch {
            val (displayName, result) = withContext(Dispatchers.IO) {
                val name = queryGeoDisplayName(uri) ?: fallbackName
                val importResult = GeoDataStore.importLocalFile(context, type, uri)
                Pair(name, importResult)
            }
            geoImportingType = null
            geoStatus = withContext(Dispatchers.IO) { GeoDataStore.getStatus(context) }
            if (result.success) {
                GeoDataStore.saveLocalFileName(context, type, displayName)
                if (type == DataType.GEOIP) {
                    geoipLocalName = displayName
                } else {
                    geositeLocalName = displayName
                }
                geoUpdateError = null
                Toast.makeText(context, R.string.geo_local_loaded, Toast.LENGTH_SHORT).show()
            } else {
                geoUpdateError = context.getString(
                    when (result.errorCode) {
                        GeoDataStore.ERROR_INVALID_FILE -> R.string.geo_data_error_invalid_file
                        GeoDataStore.ERROR_BUSY -> R.string.geo_data_error_busy
                        else -> R.string.geo_data_error_io
                    }
                )
            }
            restoreGeoPickerFocus(
                if (type == DataType.GEOIP) geoipPickerFocusRequester else geositePickerFocusRequester
            )
        }
    }

    val geoipPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        restoreGeoPickerFocus(geoipPickerFocusRequester)
        if (uri != null) {
            importLocalGeoFile(DataType.GEOIP, uri)
        }
    }
    val geositePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        restoreGeoPickerFocus(geositePickerFocusRequester)
        if (uri != null) {
            importLocalGeoFile(DataType.GEOSITE, uri)
        }
    }

    fun launchGeoPicker(type: DataType) {
        if (!geoEnabled || geoSourceMode != GeoSourceMode.OFFLINE ||
            geoImportingType != null || geoUpdating
        ) {
            return
        }
        DialogFocusRestore.cancel()
        try {
            if (type == DataType.GEOIP) {
                geoipPickerLauncher.launch(arrayOf("*/*"))
            } else {
                geositePickerLauncher.launch(arrayOf("*/*"))
            }
        } catch (e: Exception) {
            geoUpdateError = context.getString(R.string.geo_local_picker_unavailable)
            restoreGeoPickerFocus(
                if (type == DataType.GEOIP) geoipPickerFocusRequester else geositePickerFocusRequester
            )
        }
    }

    fun updateGeoData() {
        if (!geoEnabled || geoUpdating || geoImportingType != null ||
            geoSourceMode != GeoSourceMode.ONLINE
        ) {
            return
        }
        val geoipUrl = geoipUrlInput.trim().ifEmpty { GeoDataStore.DEFAULT_GEOIP_URL }
        val geositeUrl = geositeUrlInput.trim().ifEmpty { GeoDataStore.DEFAULT_GEOSITE_URL }
        if (!GeoDataStore.isValidUrl(geoipUrl) || !GeoDataStore.isValidUrl(geositeUrl)) {
            geoUpdateError = context.getString(R.string.geo_data_error_invalid_url)
            return
        }
        GeoDataStore.saveGeoipUrl(context, geoipUrl)
        GeoDataStore.saveGeositeUrl(context, geositeUrl)
        geoipUrlInput = GeoDataStore.getGeoipUrl(context)
        geositeUrlInput = GeoDataStore.getGeositeUrl(context)
        geoUpdating = true
        geoUpdateProgress = -1
        geoUpdateError = null
        scope.launch {
            val summary = withContext(Dispatchers.IO) {
                GeoDataStore.updateAll(context) { type, percent ->
                    val overall = when {
                        percent < 0 -> -1
                        type == DataType.GEOIP -> percent / 2
                        else -> 50 + percent / 2
                    }
                    mainHandler.post { geoUpdateProgress = overall }
                }
            }
            geoUpdating = false
            geoUpdateProgress = -1
            geoStatus = withContext(Dispatchers.IO) { GeoDataStore.getStatus(context) }
            if (summary.allSuccess()) {
                geoUpdateError = null
                Toast.makeText(context, R.string.geo_data_updated, Toast.LENGTH_SHORT).show()
            } else {
                geoUpdateError = context.getString(
                    when (summary.firstErrorCode()) {
                        GeoDataStore.ERROR_INVALID_URL -> R.string.geo_data_error_invalid_url
                        GeoDataStore.ERROR_NETWORK -> R.string.geo_data_error_network
                        GeoDataStore.ERROR_HTTP -> R.string.geo_data_error_http
                        GeoDataStore.ERROR_INVALID_FILE -> R.string.geo_data_error_invalid_file
                        GeoDataStore.ERROR_BUSY -> R.string.geo_data_error_busy
                        else -> R.string.geo_data_error_io
                    }
                )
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
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_logo_24),
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 30.dp)
                    .size(80.dp),
            )
            Text(
                text = stringResource(R.string.experimental_features_label),
                color = White,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp, bottom = 10.dp),
            )

            if (!isTv) {
                ExperimentalCard {
                    CardTitle(stringResource(R.string.orientation_settings_title))
                    SwitchRow(
                        text = stringResource(R.string.allow_landscape_label),
                        checked = allowLandscape,
                        onCheckedChange = {
                            allowLandscape = it
                            SharedPrefUtils.saveAllowLandscape(context, it)
                            context.findActivity()?.requestedOrientation = if (it) {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            }
                        },
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.ad_block_title))
                CardDescription(stringResource(R.string.ad_block_description))
                SwitchRow(
                    text = stringResource(R.string.ad_block_enable),
                    checked = adBlockEnabled,
                    onCheckedChange = {
                        adBlockEnabled = it
                        SharedPrefUtils.saveAdBlockEnabled(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.custom_dns_vpn_title))
                CardDescription(stringResource(R.string.custom_dns_vpn_description))
                SwitchRow(
                    text = stringResource(R.string.custom_dns_vpn_enable),
                    checked = customDnsVpnEnabled,
                    onCheckedChange = { enabled ->
                        customDnsVpnEnabled = enabled
                        SharedPrefUtils.saveCustomDnsVpnEnabled(context, enabled)
                        if (!enabled) {
                            customDnsIpv4Enabled = false
                            customDnsIpv6Enabled = false
                            SharedPrefUtils.saveCustomDnsIpv4Enabled(context, false)
                            SharedPrefUtils.saveCustomDnsIpv6Enabled(context, false)
                        }
                    },
                )

                Text(
                    text = stringResource(R.string.custom_dns_vpn_ipv4_title),
                    color = if (customDnsVpnEnabled) White else White.copy(alpha = 0.5f),
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                )
                SwitchRow(
                    text = stringResource(R.string.custom_dns_vpn_ipv4_enable),
                    checked = customDnsVpnEnabled && customDnsIpv4Enabled,
                    enabled = customDnsVpnEnabled,
                    onCheckedChange = {
                        customDnsIpv4Enabled = it
                        SharedPrefUtils.saveCustomDnsIpv4Enabled(context, it)
                    },
                )
                if (customDnsVpnEnabled && customDnsIpv4Enabled) {
                    TextField(
                        value = customDnsIpv4Input,
                        onValueChange = { value ->
                            val filtered = value.filter { it.isDigit() || it == '.' }
                            customDnsIpv4Input = filtered
                            if (filtered.isEmpty() || isValidIpv4Address(filtered)) {
                                SharedPrefUtils.saveCustomDnsIpv4(context, filtered)
                            }
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.custom_dns_vpn_ipv4_hint),
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                            )
                        },
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 17.sp),
                        isError = customDnsIpv4Input.isNotEmpty() && !customDnsIpv4Valid,
                        colors = yellowErrorTextFieldColors(),
                        supportingText = {
                            if (customDnsIpv4Input.isNotEmpty() && !customDnsIpv4Valid) {
                                Text(
                                    text = stringResource(R.string.custom_dns_vpn_ipv4_invalid),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.custom_dns_vpn_ipv6_title),
                    color = if (customDnsVpnEnabled) White else White.copy(alpha = 0.5f),
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                )
                SwitchRow(
                    text = stringResource(R.string.custom_dns_vpn_ipv6_enable),
                    checked = customDnsVpnEnabled && customDnsIpv6Enabled,
                    enabled = customDnsVpnEnabled,
                    onCheckedChange = {
                        customDnsIpv6Enabled = it
                        SharedPrefUtils.saveCustomDnsIpv6Enabled(context, it)
                    },
                )
                if (customDnsVpnEnabled && customDnsIpv6Enabled) {
                    TextField(
                        value = customDnsIpv6Input,
                        onValueChange = { value ->
                            val filtered = value.filter {
                                it.isDigit() || it.lowercaseChar() in 'a'..'f'
                                    || it == ':' || it == '.' || it == '%'
                            }
                            customDnsIpv6Input = filtered
                            if (filtered.isEmpty() || isValidIpv6Address(filtered)) {
                                SharedPrefUtils.saveCustomDnsIpv6(context, filtered)
                            }
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.custom_dns_vpn_ipv6_hint),
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                            )
                        },
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 17.sp),
                        isError = customDnsIpv6Input.isNotEmpty() && !customDnsIpv6Valid,
                        colors = yellowErrorTextFieldColors(),
                        supportingText = {
                            if (customDnsIpv6Input.isNotEmpty() && !customDnsIpv6Valid) {
                                Text(
                                    text = stringResource(R.string.custom_dns_vpn_ipv6_invalid),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.custom_dns_vpn_ipv6_note),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.geo_data_title))
                SwitchRow(
                    text = stringResource(R.string.geo_data_enabled),
                    checked = geoEnabled,
                    onCheckedChange = { enabled ->
                        geoEnabled = enabled
                        GeoDataStore.saveEnabled(context, enabled)
                        if (enabled) {
                            GeoDataStore.maybeAutoUpdateAsync(context)
                        } else {
                            geoSourceMode = GeoSourceMode.NONE
                            geoUpdateError = null
                        }
                        IndexPrebuilder.prebuildAsync(context)
                    },
                )
                val geoBusy = geoUpdating || geoImportingType != null
                Text(
                    text = stringResource(R.string.geo_data_source_label),
                    color = if (geoEnabled) White else White.copy(alpha = 0.5f),
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp),
                )
                SwitchRow(
                    text = stringResource(R.string.geo_source_online),
                    checked = geoEnabled && geoSourceMode == GeoSourceMode.ONLINE,
                    enabled = geoEnabled && !geoBusy && geoSourceMode != GeoSourceMode.OFFLINE,
                    onCheckedChange = { checked ->
                        if (checked) {
                            geoSourceMode = GeoSourceMode.ONLINE
                            GeoDataStore.saveSourceMode(context, GeoSourceMode.ONLINE)
                            geoUpdateError = null
                            GeoDataStore.maybeAutoUpdateAsync(context)
                        } else {
                            geoSourceMode = GeoSourceMode.NONE
                            GeoDataStore.saveSourceMode(context, GeoSourceMode.NONE)
                            geoUpdateError = null
                        }
                        IndexPrebuilder.prebuildAsync(context)
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.geo_source_offline),
                    checked = geoEnabled && geoSourceMode == GeoSourceMode.OFFLINE,
                    enabled = geoEnabled && !geoBusy && geoSourceMode != GeoSourceMode.ONLINE,
                    onCheckedChange = { checked ->
                        if (checked) {
                            geoSourceMode = GeoSourceMode.OFFLINE
                            GeoDataStore.saveSourceMode(context, GeoSourceMode.OFFLINE)
                            geoUpdateError = null
                        } else {
                            geoSourceMode = GeoSourceMode.NONE
                            GeoDataStore.saveSourceMode(context, GeoSourceMode.NONE)
                            geoUpdateError = null
                        }
                        IndexPrebuilder.prebuildAsync(context)
                    },
                )
                if (geoEnabled && geoSourceMode == GeoSourceMode.ONLINE) {
                    Text(
                        text = stringResource(R.string.geo_auto_update_label),
                        color = White,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp),
                    )
                    LegacySpinner(
                        items = GeoAutoUpdateMode.values().toList(),
                        selected = geoAutoUpdateMode,
                        enabled = !geoBusy,
                        minHeight = 68.dp,
                        label = { mode ->
                            stringResource(
                                when (mode) {
                                    GeoAutoUpdateMode.NEVER -> R.string.geo_auto_update_never
                                    GeoAutoUpdateMode.EVERY_1_HOUR -> R.string.geo_auto_update_1h
                                    GeoAutoUpdateMode.EVERY_6_HOURS -> R.string.geo_auto_update_6h
                                    GeoAutoUpdateMode.EVERY_12_HOURS -> R.string.geo_auto_update_12h
                                    GeoAutoUpdateMode.EVERY_24_HOURS -> R.string.geo_auto_update_24h
                                }
                            )
                        },
                        onSelect = { mode ->
                            geoAutoUpdateMode = mode
                            GeoDataStore.saveAutoUpdateMode(context, mode)
                            GeoDataStore.maybeAutoUpdateAsync(context)
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Text(
                        text = stringResource(R.string.geoip_url_label),
                        color = White,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                    )
                    TextField(
                        value = geoipUrlInput,
                        onValueChange = { value ->
                            geoipUrlInput = value
                            if (geoUpdateError != null) {
                                geoUpdateError = null
                            }
                            if (value.isBlank() || GeoDataStore.isValidUrl(value)) {
                                GeoDataStore.saveGeoipUrl(context, value)
                            }
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.geoip_url_hint),
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                            )
                        },
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 17.sp),
                        enabled = !geoBusy,
                        isError = !geoBusy && geoipUrlInput.isNotBlank() && !GeoDataStore.isValidUrl(geoipUrlInput),
                        colors = yellowErrorTextFieldColors(),
                        supportingText = {
                            if (!geoBusy && geoipUrlInput.isNotBlank() && !GeoDataStore.isValidUrl(geoipUrlInput)) {
                                Text(
                                    text = stringResource(R.string.geo_data_error_invalid_url),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .onFocusChanged { focusState ->
                                if (!focusState.isFocused && geoipUrlInput.isBlank()) {
                                    geoipUrlInput = GeoDataStore.DEFAULT_GEOIP_URL
                                    GeoDataStore.saveGeoipUrl(context, GeoDataStore.DEFAULT_GEOIP_URL)
                                }
                            }
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.geosite_url_label),
                        color = White,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                    )
                    TextField(
                        value = geositeUrlInput,
                        onValueChange = { value ->
                            geositeUrlInput = value
                            if (geoUpdateError != null) {
                                geoUpdateError = null
                            }
                            if (value.isBlank() || GeoDataStore.isValidUrl(value)) {
                                GeoDataStore.saveGeositeUrl(context, value)
                            }
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.geosite_url_hint),
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                            )
                        },
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 17.sp),
                        enabled = !geoBusy,
                        isError = !geoBusy && geositeUrlInput.isNotBlank() && !GeoDataStore.isValidUrl(geositeUrlInput),
                        colors = yellowErrorTextFieldColors(),
                        supportingText = {
                            if (!geoBusy && geositeUrlInput.isNotBlank() && !GeoDataStore.isValidUrl(geositeUrlInput)) {
                                Text(
                                    text = stringResource(R.string.geo_data_error_invalid_url),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .onFocusChanged { focusState ->
                                if (!focusState.isFocused && geositeUrlInput.isBlank()) {
                                    geositeUrlInput = GeoDataStore.DEFAULT_GEOSITE_URL
                                    GeoDataStore.saveGeositeUrl(context, GeoDataStore.DEFAULT_GEOSITE_URL)
                                }
                            }
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                }
                if (geoEnabled && geoSourceMode == GeoSourceMode.OFFLINE) {
                    Text(
                        text = stringResource(R.string.geo_local_description),
                        color = White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.geo_local_geoip_label),
                        color = White,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                    )
                    val geoipName = geoipLocalName
                    val geoipRowText = when {
                        geoImportingType == DataType.GEOIP -> stringResource(R.string.geo_local_importing)
                        geoipName != null -> stringResource(R.string.geo_local_file_selected, geoipName)
                        geoStatus?.geoipLoaded == true -> stringResource(R.string.geo_local_file_loaded)
                        else -> stringResource(R.string.geo_local_choose_geoip)
                    }
                    GeoLocalFileRow(
                        text = geoipRowText,
                        dimmed = geoBusy,
                        requester = geoipPickerFocusRequester,
                        onClick = { launchGeoPicker(DataType.GEOIP) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.geo_local_geosite_label),
                        color = White,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                    )
                    val geositeName = geositeLocalName
                    val geositeRowText = when {
                        geoImportingType == DataType.GEOSITE -> stringResource(R.string.geo_local_importing)
                        geositeName != null -> stringResource(R.string.geo_local_file_selected, geositeName)
                        geoStatus?.geositeLoaded == true -> stringResource(R.string.geo_local_file_loaded)
                        else -> stringResource(R.string.geo_local_choose_geosite)
                    }
                    GeoLocalFileRow(
                        text = geositeRowText,
                        dimmed = geoBusy,
                        requester = geositePickerFocusRequester,
                        onClick = { launchGeoPicker(DataType.GEOSITE) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.geo_data_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 6.dp, end = 12.dp),
                ) {
                    val status = geoStatus
                    val statusText: String
                    val statusColor: Color
                    when {
                        !geoEnabled -> {
                            statusText = stringResource(R.string.geo_data_disabled)
                            statusColor = Yellow
                        }
                        geoSourceMode == GeoSourceMode.NONE -> {
                            statusText = stringResource(R.string.geo_source_none)
                            statusColor = Yellow
                        }
                        status == null -> {
                            statusText = stringResource(R.string.geo_data_checking)
                            statusColor = Yellow
                        }
                        status.allLoaded() -> {
                            statusText = stringResource(R.string.geo_data_loaded)
                            statusColor = Yellow
                        }
                        status.anyLoaded() -> {
                            statusText = stringResource(R.string.geo_data_partially_loaded)
                            statusColor = Yellow
                        }
                        else -> {
                            statusText = stringResource(R.string.geo_data_not_loaded)
                            statusColor = Yellow
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        val statusIcon = when {
                            !geoEnabled -> R.drawable.ic_warning_24
                            geoSourceMode == GeoSourceMode.NONE -> R.drawable.ic_warning_24
                            status == null -> null
                            status.allLoaded() -> R.drawable.ic_check_circle_24
                            else -> R.drawable.ic_warning_24
                        }
                        if (statusIcon != null) {
                            Icon(
                                painter = painterResource(statusIcon),
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = statusText,
                            color = statusColor,
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    if (geoUpdating || geoImportingType != null) {
                        Text(
                            text = when {
                                geoImportingType != null -> stringResource(R.string.geo_local_importing)
                                geoUpdateProgress >= 0 -> "${stringResource(R.string.geo_data_updating)} $geoUpdateProgress%"
                                else -> stringResource(R.string.geo_data_updating)
                            },
                            color = White.copy(alpha = 0.4f),
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    } else if (geoEnabled && geoSourceMode == GeoSourceMode.ONLINE) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh_24),
                            contentDescription = stringResource(R.string.geo_data_update_button),
                            tint = White.copy(alpha = if (geoBusy) 0.3f else 0.7f),
                            modifier = Modifier
                                .tvFocusHighlight(cornerRadius = 8.dp)
                                .clickable(enabled = !geoBusy) { updateGeoData() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .size(24.dp),
                        )
                    }
                }
                val lastUpdated = geoStatus?.lastUpdated ?: 0L
                if (lastUpdated > 0) {
                    Text(
                        text = stringResource(R.string.geo_data_updated_at, formatGeoTime(lastUpdated)),
                        color = White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                }
                geoUpdateError?.let { error ->
                    Text(
                        text = error,
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.dns_link_title))
                CardDescription(stringResource(R.string.dns_link_description))
                TextField(
                    value = dnsLinkInput,
                    onValueChange = { value ->
                        dnsLinkInput = value
                        if (dnsLinkError != null) {
                            dnsLinkError = null
                        }
                        if (dnsLinkHost != null || dnsLinkIpv4.isNotEmpty() || dnsLinkIpv6.isNotEmpty()) {
                            dnsLinkIpv4 = emptyList()
                            dnsLinkIpv6 = emptyList()
                            dnsLinkHost = null
                            dnsLinkUpdatedAt = null
                        }
                    },
                    enabled = !dnsLinkLoading,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.dns_link_hint),
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                        )
                    },
                    textStyle = TextStyle(fontSize = 14.sp, lineHeight = 17.sp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .tvFocusHighlight(cornerRadius = 8.dp),
                )
                Text(
                    text = if (dnsLinkLoading) {
                        stringResource(R.string.dns_link_loading)
                    } else {
                        stringResource(R.string.dns_link_button)
                    },
                    color = White.copy(alpha = if (dnsLinkLoading) 0.4f else 0.7f),
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    textDecoration = TextDecoration.Underline,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .tvFocusHighlight(cornerRadius = 8.dp)
                        .clickable(enabled = !dnsLinkLoading) { resolveDnsLink() }
                        .padding(vertical = 6.dp),
                )
                dnsLinkError?.let { errorRes ->
                    Text(
                        text = stringResource(errorRes),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                if (dnsLinkIpv4.isNotEmpty() || dnsLinkIpv6.isNotEmpty()) {
                    dnsLinkHost?.let { host ->
                        Text(
                            text = stringResource(R.string.dns_link_resolved_host, host),
                            color = White.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                        )
                    }
                    if (dnsLinkIpv4.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.dns_link_ipv4_label),
                            color = White,
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 12.dp),
                        )
                        dnsLinkIpv4.forEach { address ->
                            DnsAddressRow(address = address, onCopy = { copyDnsAddress(context, address) })
                        }
                    }
                    if (dnsLinkIpv6.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.dns_link_ipv6_label),
                            color = White,
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 12.dp),
                        )
                        dnsLinkIpv6.forEach { address ->
                            DnsAddressRow(address = address, onCopy = { copyDnsAddress(context, address) })
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 6.dp, end = 12.dp),
                    ) {
                        if (dnsLinkUpdatedAt != null) {
                            Text(
                                text = stringResource(
                                    R.string.dns_link_updated,
                                    formatDnsLinkTime(dnsLinkUpdatedAt!!),
                                ),
                                color = White.copy(alpha = 0.7f),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Box(modifier = Modifier.weight(1f))
                        }
                        Text(
                            text = stringResource(R.string.dns_link_refresh),
                            color = White.copy(alpha = if (dnsLinkLoading) 0.4f else 0.7f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier
                                .tvFocusHighlight(cornerRadius = 8.dp)
                                .clickable(enabled = !dnsLinkLoading) { resolveDnsLink() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.speed_notification_title))
                SwitchRow(
                    text = stringResource(R.string.speed_notification_enable),
                    checked = showSpeedInNotification,
                    onCheckedChange = {
                        showSpeedInNotification = it
                        SharedPrefUtils.saveShowSpeedInNotification(context, it)
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.traffic_notification_enable),
                    checked = showTrafficInNotification,
                    onCheckedChange = {
                        showTrafficInNotification = it
                        SharedPrefUtils.saveShowTrafficInNotification(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.home_screen_settings_title))
                SwitchRow(
                    text = stringResource(R.string.show_traffic_chart_label),
                    checked = showTrafficChart,
                    onCheckedChange = {
                        showTrafficChart = it
                        SharedPrefUtils.saveShowTrafficChart(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.connect_failed_help_settings_title))
                CardDescription(stringResource(R.string.connect_failed_help_settings_description))
                SwitchRow(
                    text = stringResource(R.string.connect_failed_help_enable),
                    checked = connectFailedHelpEnabled,
                    onCheckedChange = {
                        connectFailedHelpEnabled = it
                        SharedPrefUtils.saveConnectFailedHelpEnabled(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.auto_fallback_title))
                SwitchRow(
                    text = stringResource(R.string.auto_fallback_enable),
                    checked = autoFallbackEnabled,
                    onCheckedChange = {
                        autoFallbackEnabled = it
                        SharedPrefUtils.saveAutoFallbackEnabled(context, it)
                        // Same cascade as favorites_enable below: the favorites-only choice is
                        // a stored pref, so without clearing it here the dependent toggle stays
                        // visibly ON (just disabled) while this master switch is off.
                        if (!it) {
                            autoFallbackFavoritesEnabled = false
                            SharedPrefUtils.saveAutoFallbackFavoritesEnabled(context, false)
                        }
                    },
                )
                // Mirrors the favorites-only choice made in the favorites card — when on,
                // connection-loss switching scans starred servers only.
                if (autoFallbackEnabled && autoFallbackFavoritesEnabled) {
                    Text(
                        text = stringResource(R.string.auto_fallback_favorites_note),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                if (autoFallbackEnabled) {
                    DiscreteSeekBar(
                        label = stringResource(R.string.auto_fallback_threshold_label),
                        valueText = String.format(stringResource(R.string.auto_fallback_threshold_value), FALLBACK_THRESHOLD_VALUES[fallbackThresholdProgress.toInt()]),
                        progress = fallbackThresholdProgress,
                        onProgressChange = {
                            fallbackThresholdProgress = it
                            SharedPrefUtils.saveAutoFallbackThreshold(context, FALLBACK_THRESHOLD_VALUES[it.toInt()])
                        },
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.reconnection_on_failure_attempts))
                CardDescription(stringResource(R.string.reconnect_attempts_description))
                val attemptsValue = ATTEMPTS_COUNT_VALUES[attemptsCountProgress.toInt()]
                DiscreteSeekBar(
                    label = stringResource(R.string.attempts_count),
                    valueText = if (attemptsValue == Int.MAX_VALUE) {
                        "∞"
                    } else {
                        String.format(stringResource(R.string.reconnect_attempts_text), attemptsValue)
                    },
                    progress = attemptsCountProgress,
                    onProgressChange = {
                        attemptsCountProgress = it
                        val value = ATTEMPTS_COUNT_VALUES[it.toInt()]
                        SharedPrefUtils.saveReconnectAttemptsCount(context, value)
                    },
                )
                DiscreteSeekBar(
                    label = stringResource(R.string.delay_between_attempts),
                    valueText = String.format(stringResource(R.string.delay_between_attempts_seconds), delayBetweenProgress.toInt() + 1),
                    progress = delayBetweenProgress,
                    onProgressChange = {
                        delayBetweenProgress = it
                        SharedPrefUtils.saveDelayBetweenReconnect(context, it.toInt() + 1)
                    },
                )

                // Warning if an unlimited number of attempts is selected
                if (attemptsValue == Int.MAX_VALUE) {
                    Text(
                        text = stringResource(R.string.kill_switch_infinite_warning),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.reconnect_on_change))
                SwitchRow(
                    text = stringResource(R.string.reconnect_on_change_network_type),
                    checked = reconnectOnChangeNetworkType,
                    onCheckedChange = {
                        reconnectOnChangeNetworkType = it
                        SharedPrefUtils.saveReconnectOnChangeNetworkTypeEnabled(context, it)
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.reconnect_on_change_ip_address),
                    checked = reconnectOnChangeIp,
                    onCheckedChange = {
                        reconnectOnChangeIp = it
                        SharedPrefUtils.saveReconnectOnChangeIPEnabled(context, it)
                    },
                )
            }

            if (!isTv) {
                ExperimentalCard(paddingBottom = 8.dp) {
                    CardTitle(stringResource(R.string.font_scale_title))
                    CardDescription(stringResource(R.string.font_scale_description))

                    SwitchRow(
                        text = stringResource(R.string.font_scale_use_system),
                        checked = useSystemFontSize,
                        onCheckedChange = {
                            useSystemFontSize = it
                            // Updating global state → instant re-rendering of the entire UI
                            FontScaleState.setUseSystem(context, it)
                        },
                    )

                    DiscreteSeekBar(
                        label = stringResource(R.string.font_scale_custom_label),
                        valueText = FONT_SCALE_LABELS[fontScaleProgress.toInt()],
                        progress = fontScaleProgress,
                        enabled = !useSystemFontSize,
                        onProgressChange = {
                            fontScaleProgress = it
                            // Updating global state → instant re-rendering of the entire UI
                            FontScaleState.setIndex(context, it.toInt())
                            XLog.tag(TAG).i("Font scale changed [index=%d, value=%.2f]",
                                it.toInt(), Constants.FONT_SCALE_VALUES[it.toInt()])
                        },
                    )
                }
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.kill_switch_title))
                CardDescription(stringResource(R.string.kill_switch_description))
                SwitchRow(
                    text = stringResource(R.string.kill_switch_enable),
                    checked = killSwitchEnabled,
                    onCheckedChange = {
                        killSwitchEnabled = it
                        SharedPrefUtils.saveKillSwitchEnabled(context, it)
                        if (!it && FptnTileService.getServiceStateMutableLiveData().value == ConnectionState.BLOCKED) {
                            FptnService.startToDisconnect(context)
                        }
                    },
                )

                SwitchRow(
                    text = stringResource(R.string.kill_switch_network_change_enable),
                    checked = killSwitchOnNetworkChange,
                    enabled = killSwitchEnabled,
                    onCheckedChange = {
                        killSwitchOnNetworkChange = it
                        SharedPrefUtils.saveKillSwitchOnNetworkChangeEnabled(context, it)
                    },
                )
                Text(
                    text = stringResource(R.string.kill_switch_network_change_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                // TV: the "Open VPN settings in Android" link starts
                // Settings.ACTION_VPN_SETTINGS, which does not resolve on Android TV and
                // crashes with ActivityNotFoundException when pressed; the Always-on VPN
                // hint above it points at that same link, so on TV both stay phone-only.
                if (!isTv) {
                    Text(
                        text = stringResource(R.string.kill_switch_system_hint),
                        color = White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    Text(
                        text = stringResource(R.string.kill_switch_system_button),
                        color = White.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        textDecoration = TextDecoration.Underline,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusHighlight(cornerRadius = 8.dp)
                            .clickable { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                            .padding(vertical = 3.dp),
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isTv) {
                ExperimentalCard(paddingBottom = 8.dp) {
                    CardTitle(stringResource(R.string.quick_settings_tile_title))
                    Text(
                        text = stringResource(R.string.quick_settings_tile_description),
                        color = White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                    Text(
                        text = stringResource(R.string.quick_settings_tile_button),
                        color = White.copy(alpha = if (tileButtonUsedUp) 0.5f * 0.7f else 0.7f),
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        textDecoration = TextDecoration.Underline,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusHighlight(cornerRadius = 8.dp)
                            .clickable(enabled = tileButtonEnabled) { requestQuickSettingsTile() }
                            .padding(vertical = 3.dp),
                    )
                }
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.settings_reset_server_title))
                SwitchRow(
                    text = stringResource(R.string.settings_reset_server_on_disconnect),
                    checked = resetServerAfterDisconnect,
                    onCheckedChange = {
                        resetServerAfterDisconnect = it
                        SharedPrefUtils.saveResetSelectedServerEnabled(context, it)
                    },
                )
                if (!resetServerAfterDisconnect) {
                    SwitchRow(
                        text = stringResource(R.string.settings_reset_server_on_exception),
                        checked = resetServerAfterDisconnectOnException,
                        onCheckedChange = {
                            resetServerAfterDisconnectOnException = it
                            SharedPrefUtils.saveResetSelectedServerOnExceptionEnabled(context, it)
                        },
                    )
                }
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.favorites_settings_title))
                CardDescription(stringResource(R.string.favorites_settings_description))
                SwitchRow(
                    text = stringResource(R.string.favorites_enable),
                    checked = favoritesEnabled,
                    onCheckedChange = {
                        favoritesEnabled = it
                        SharedPrefUtils.saveFavoritesEnabled(context, it)
                        if (!it) {
                            autoFavoritesEnabled = false
                            SharedPrefUtils.saveAutoFavoritesEnabled(context, false)
                            autoFallbackFavoritesEnabled = false
                            SharedPrefUtils.saveAutoFallbackFavoritesEnabled(context, false)
                        }
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.favorites_auto_only),
                    checked = autoFavoritesEnabled,
                    enabled = favoritesEnabled,
                    onCheckedChange = {
                        autoFavoritesEnabled = it
                        SharedPrefUtils.saveAutoFavoritesEnabled(context, it)
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.favorites_auto_fallback),
                    checked = autoFallbackFavoritesEnabled,
                    enabled = favoritesEnabled && autoFallbackEnabled,
                    onCheckedChange = {
                        autoFallbackFavoritesEnabled = it
                        SharedPrefUtils.saveAutoFallbackFavoritesEnabled(context, it)
                    },
                )
                // Disabled-toggle explainer: switching servers on connection loss is off, so the
                // toggle above cannot be used until that master switch is on. Same styling as the
                // ∞-attempts warning — single line spacing (17.sp at 12.sp), app yellow.
                if (!autoFallbackEnabled) {
                    Text(
                        text = stringResource(R.string.favorites_auto_fallback_requires_fallback),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.auto_start_on_boot_title))
                CardDescription(stringResource(R.string.auto_start_on_boot_description))
                SwitchRow(
                    text = stringResource(R.string.auto_start_on_boot_enable),
                    checked = autoStartOnBoot,
                    onCheckedChange = {
                        autoStartOnBoot = it
                        SharedPrefUtils.saveAutoStartOnBoot(context, it)
                    },
                )
                // Hint with bold OEM names — single line spacing (lineHeight = 17.sp)
                Text(
                    text = buildAnnotatedString {
                        append(stringResource(R.string.auto_start_on_boot_hint_before))
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(stringResource(R.string.auto_start_on_boot_hint_oems))
                        }
                        append(stringResource(R.string.auto_start_on_boot_hint_after))
                    },
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.share_button_title))
                CardDescription(stringResource(R.string.share_button_hide_description))
                SwitchRow(
                    text = stringResource(R.string.hide_share_button_enable),
                    checked = ShareButtonState.hidden,
                    onCheckedChange = { ShareButtonState.set(context, it) },
                )
            }

            Text(
                text = stringResource(R.string.reset_to_default_button),
                color = White.copy(alpha = 0.7f),
                fontSize = 14.sp,
                lineHeight = 17.sp,
                textDecoration = TextDecoration.Underline,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .tvFocusHighlight(cornerRadius = 8.dp)
                    .clickable { resetToDefault() }
                    .padding(vertical = 3.dp),
            )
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

@Composable
private fun ExperimentalCard(paddingBottom: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 8.dp, end = 16.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = paddingBottom),
        content = content,
    )
}

@Composable
private fun CardTitle(text: String) {
    Text(
        text = text,
        color = White,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 22.sp,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun CardDescription(text: String) {
    Text(
        text = text,
        color = White.copy(alpha = 0.7f),
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    // One interaction source feeds BOTH the Switch and the highlight: the Switch emits
    // Focus/Unfocus into it while the D-pad moves focus around, so the highlight always
    // reflects the real focus state (same pattern as DiscreteSeekBar below).
    val switchInteractions = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .tvFocusHighlight(interactionSource = switchInteractions, cornerRadius = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (enabled) White else White.copy(alpha = 0.5f),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            interactionSource = switchInteractions,
        )
    }
}

@Composable
private fun GeoLocalFileRow(
    text: String,
    dimmed: Boolean,
    requester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.5f else 1f)
            .tvFocusHighlight(cornerRadius = 8.dp, requester = requester)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = White.copy(alpha = 0.85f),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_outline_arrow_forward_ios_16),
            contentDescription = null,
            tint = White.copy(alpha = 0.7f),
            modifier = Modifier
                .padding(start = 8.dp)
                .size(16.dp),
        )
    }
}

@Composable
private fun DiscreteSeekBar(
    label: String,
    valueText: String,
    progress: Float,
    onProgressChange: (Float) -> Unit,
    enabled: Boolean = true,
) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Text(
                text = label,
                color = if (enabled) White else White.copy(alpha = 0.5f),
                fontSize = 14.sp,
                lineHeight = 17.sp,
            )
            Text(
                text = valueText,
                color = if (enabled) White else White.copy(alpha = 0.5f),
                fontSize = 14.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        val trackColor = Color(0xFF959292)
        val activeColor = Color(0xFF03DAC5)
        val tickColor = Color(0xFF03DAC5).copy(alpha = 0.7f)
        val thumbColor = Color(0xFFFFFFFF)

        val maxStep = 3
        val tickFractions = (1 until maxStep).map { it.toFloat() / maxStep }

        val currentProgress by rememberUpdatedState(progress)
        val currentOnProgressChange by rememberUpdatedState(onProgressChange)
        val currentEnabled by rememberUpdatedState(enabled)

        // One interaction source feeds BOTH the focusable and the highlight: the interaction
        // stream is exactly what the focus ripple listens to, so the highlight always reflects
        // D-pad focus (an onFocusEvent-based observer proved unreliable for this element).
        val seekbarInteractions = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .alpha(if (enabled) 1f else 0.5f)
                // The seekbar is D-pad focusable (left/right adjust the value) but had no focus
                // visual at all — highlight it so TV users can see which slider is selected.
                .tvFocusHighlight(interactionSource = seekbarInteractions, cornerRadius = 12.dp)
                .focusable(enabled, interactionSource = seekbarInteractions)
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && currentEnabled) {
                        when (event.key) {
                            Key.DirectionLeft -> {
                                val newValue = (currentProgress - 1).coerceIn(0f, maxStep.toFloat())
                                if (newValue != currentProgress) {
                                    currentOnProgressChange(newValue)
                                }
                                true
                            }
                            Key.DirectionRight -> {
                                val newValue = (currentProgress + 1).coerceIn(0f, maxStep.toFloat())
                                if (newValue != currentProgress) {
                                    currentOnProgressChange(newValue)
                                }
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .pointerInput(Unit) {
                    // Early check: if the slider is disabled, don't process gestures at all.
                    if (!currentEnabled) return@pointerInput

                    val widthPx = size.width.toFloat()

                    fun snapToStep(x: Float) {
                        if (!currentEnabled) return
                        val rawFraction = (x / widthPx).coerceIn(0f, 1f)
                        val snapped = (rawFraction * maxStep).roundToInt().coerceIn(0, maxStep).toFloat()
                        if (snapped != currentProgress) {
                            currentOnProgressChange(snapped)
                        }
                    }

                    detectTapGestures { offset -> snapToStep(offset.x) }
                    detectHorizontalDragGestures(
                        onDragStart = { offset -> snapToStep(offset.x) },
                        onHorizontalDrag = { change, _ ->
                            snapToStep(change.position.x)
                            change.consume()
                        },
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                val trackY = size.height / 2f
                val trackHeightPx = 8.dp.toPx()
                val trackStart = 12.dp.toPx()
                val trackEnd = size.width - 12.dp.toPx()
                val trackWidth = trackEnd - trackStart

                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(trackStart, trackY - trackHeightPx / 2),
                    size = androidx.compose.ui.geometry.Size(trackWidth, trackHeightPx),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeightPx / 2),
                )

                val activeEnd = trackStart + trackWidth * (progress / maxStep)
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(trackStart, trackY - trackHeightPx / 2),
                    size = androidx.compose.ui.geometry.Size(activeEnd - trackStart, trackHeightPx),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeightPx / 2),
                )

                tickFractions.forEach { fraction ->
                    val cx = trackStart + trackWidth * fraction
                    drawCircle(
                        color = Color.White,
                        radius = 5.dp.toPx(),
                        center = Offset(cx, trackY),
                    )
                }

                val thumbX = trackStart + trackWidth * (progress / maxStep)
                drawCircle(
                    color = thumbColor,
                    radius = 10.dp.toPx(),
                    center = Offset(thumbX, trackY),
                )
            }
        }
    }
}

private fun initialAttemptsCountProgress(context: android.content.Context): Float {
    val saved = SharedPrefUtils.getReconnectAttemptsCount(context)
    for (i in ATTEMPTS_COUNT_VALUES.indices) {
        if (ATTEMPTS_COUNT_VALUES[i] >= saved) return i.toFloat()
    }
    return 2f
}

private fun initialFallbackThresholdProgress(context: android.content.Context): Float {
    val saved = SharedPrefUtils.getAutoFallbackThreshold(context)
    for (i in FALLBACK_THRESHOLD_VALUES.indices) {
        if (FALLBACK_THRESHOLD_VALUES[i] >= saved) return i.toFloat()
    }
    return 1f
}

@Composable
private fun yellowErrorTextFieldColors() = TextFieldDefaults.colors(
    errorTextColor = Yellow,
    errorCursorColor = Yellow,
    errorIndicatorColor = Yellow,
    errorLabelColor = Yellow,
    errorPlaceholderColor = Yellow,
    errorSupportingTextColor = Yellow,
)

@Composable
private fun DnsAddressRow(address: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = address,
            color = White,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_content_paste_24),
            contentDescription = stringResource(R.string.dns_link_copy),
            tint = White,
            modifier = Modifier
                .padding(start = 8.dp)
                .size(24.dp)
                .tvFocusHighlight(cornerRadius = 6.dp)
                .clickable(onClick = onCopy),
        )
    }
}

private fun copyDnsAddress(context: Context, address: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("DNS IP", address))
    Toast.makeText(context, R.string.dns_link_copied, Toast.LENGTH_SHORT).show()
}

private fun formatDnsLinkTime(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))

private fun formatGeoTime(millis: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(millis))

private fun isValidIpv4Address(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return false
    val parts = trimmed.split(".")
    if (parts.size != 4) return false
    return parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
}

private fun isValidIpv6Address(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isEmpty() || !trimmed.contains(':')) return false
    return try {
        InetAddress.getByName(trimmed) is Inet6Address
    } catch (e: Exception) {
        false
    }
}
