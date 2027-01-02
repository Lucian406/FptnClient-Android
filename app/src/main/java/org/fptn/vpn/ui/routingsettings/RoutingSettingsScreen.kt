package org.fptn.vpn.ui.routingsettings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.R
import org.fptn.vpn.enums.DomainCheckStrategy
import org.fptn.vpn.enums.GeoAutoUpdateMode
import org.fptn.vpn.enums.GeoSourceMode
import org.fptn.vpn.enums.ModePriority
import org.fptn.vpn.network.DnsLinkResolver
import org.fptn.vpn.network.DomainListStore
import org.fptn.vpn.network.IndexPrebuilder
import org.fptn.vpn.network.geo.GeoDataParser.DataType
import org.fptn.vpn.network.geo.GeoDataStore
import org.fptn.vpn.network.iprouting.IpRoutingStore
import org.fptn.vpn.ui.common.AppSwitch
import org.fptn.vpn.ui.common.BottomNavBar
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.DialogFocusRestore
import org.fptn.vpn.ui.common.DomainListDialog
import org.fptn.vpn.ui.common.HtmlLinkText
import org.fptn.vpn.ui.common.IpListDialog
import org.fptn.vpn.ui.common.LastFocusedElement
import org.fptn.vpn.ui.common.LegacySpinner
import org.fptn.vpn.ui.common.ShareDialog
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.rememberPrivateDnsState
import org.fptn.vpn.ui.common.textFieldFocusKeys
import org.fptn.vpn.ui.common.tvHideKeyboardOnFocus
import org.fptn.vpn.ui.common.tvTextFieldBackHandler
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.utils.SharedPrefUtils
import java.net.Inet6Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fptn.vpn.ui.theme.AppTheme

@Composable
fun RoutingSettingsScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
) {
    val context = LocalContext.current
    var showShareDialog by remember { mutableStateOf(false) }
    val privateDnsState = rememberPrivateDnsState()

    val initialSplitTunnelMode = SharedPrefUtils.getSplitTunnelModeEnabled(context)
    val initialBlacklistMode = SharedPrefUtils.getBlacklistModeEnabled(context)
    var splitTunnelModeEnabled by remember { mutableStateOf(initialSplitTunnelMode) }
    var splitTunnelDomainsEnabled by remember {
        mutableStateOf(initialSplitTunnelMode && SharedPrefUtils.getSplitTunnelDomainsRulesEnabled(context))
    }
    var directIpEnabled by remember {
        mutableStateOf(initialSplitTunnelMode && SharedPrefUtils.getIpRoutingDirectEnabled(context))
    }
    var blacklistModeEnabled by remember { mutableStateOf(initialBlacklistMode) }
    var blacklistDomainsEnabled by remember {
        mutableStateOf(initialBlacklistMode && SharedPrefUtils.getBlacklistDomainsRulesEnabled(context))
    }
    var blockedIpEnabled by remember {
        mutableStateOf(initialBlacklistMode && SharedPrefUtils.getIpRoutingBlockedEnabled(context))
    }
    var udpBlockVpnEnabled by remember {
        mutableStateOf(SharedPrefUtils.getUdpBlockVpnEnabled(context))
    }
    var udpBlockSplitTunnelEnabled by remember {
        mutableStateOf(initialSplitTunnelMode && SharedPrefUtils.getUdpBlockSplitTunnelEnabled(context))
    }
    var modePriority by remember { mutableStateOf(SharedPrefUtils.getModePriority(context)) }
    var domainCheckStrategy by remember { mutableStateOf(SharedPrefUtils.getDomainCheckStrategy(context)) }
    val blacklistDomainRulesActive = blacklistModeEnabled && blacklistDomainsEnabled
    val blockedIpActive = blacklistModeEnabled && blockedIpEnabled
    val splitTunnelDomainRulesActive = splitTunnelModeEnabled && splitTunnelDomainsEnabled
    val directIpActive = splitTunnelModeEnabled && directIpEnabled
    val anyIpRulesActive = blockedIpActive || directIpActive
    val anyDomainRulesActive = blacklistDomainRulesActive || splitTunnelDomainRulesActive
    val bothModesEnabled = blacklistModeEnabled && splitTunnelModeEnabled
    val anyModeEnabled = blacklistModeEnabled || splitTunnelModeEnabled
    val effectiveModePriority = when {
        bothModesEnabled -> modePriority
        blacklistModeEnabled -> ModePriority.BLACKLIST
        splitTunnelModeEnabled -> ModePriority.SPLIT_TUNNEL
        else -> null
    }
    val effectiveDomainCheckStrategy = if (anyIpRulesActive) {
        domainCheckStrategy
    } else {
        DomainCheckStrategy.DOMAIN_ONLY
    }
    val domainCheckEnabled = effectiveDomainCheckStrategy != DomainCheckStrategy.DOMAIN_ONLY
    var showSplitTunnelDialog by remember { mutableStateOf(false) }
    var showDirectIpDialog by remember { mutableStateOf(false) }
    var showBlacklistDialog by remember { mutableStateOf(false) }
    var showBlockedIpDialog by remember { mutableStateOf(false) }
    val splitTunnelLinkRequester = remember { FocusRequester() }
    val directIpLinkRequester = remember { FocusRequester() }
    val blacklistLinkRequester = remember { FocusRequester() }
    val blockedIpLinkRequester = remember { FocusRequester() }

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
    var dnsLinkResolvedInput by remember { mutableStateOf<String?>(null) }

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

    fun setBlacklistMode(enabled: Boolean) {
        blacklistModeEnabled = enabled
        SharedPrefUtils.saveBlacklistModeEnabled(context, enabled)
        if (!enabled) {
            blacklistDomainsEnabled = false
            blockedIpEnabled = false
            SharedPrefUtils.saveBlacklistDomainsRulesEnabled(context, false)
            SharedPrefUtils.saveIpRoutingBlockedEnabled(context, false)
        }
    }

    fun setSplitTunnelMode(enabled: Boolean) {
        splitTunnelModeEnabled = enabled
        SharedPrefUtils.saveSplitTunnelModeEnabled(context, enabled)
        if (!enabled) {
            splitTunnelDomainsEnabled = false
            directIpEnabled = false
            udpBlockSplitTunnelEnabled = false
            SharedPrefUtils.saveSplitTunnelDomainsRulesEnabled(context, false)
            SharedPrefUtils.saveIpRoutingDirectEnabled(context, false)
            SharedPrefUtils.saveUdpBlockSplitTunnelEnabled(context, false)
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
            val outcome = withTimeoutOrNull(15000L) {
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
                    dnsLinkResolvedInput = input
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
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_routing_settings_24),
                contentDescription = null,
                colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
                modifier = Modifier
                    .padding(top = 30.dp)
                    .size(80.dp),
            )
            Text(
                text = stringResource(R.string.routing_settings_title),
                color = AppTheme.colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            HtmlLinkText(
                html = stringResource(R.string.routing_domains_github_notice),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                color = AppTheme.colors.textSecondary,
                fontSize = 12.sp,
            )

            // Common domain and IP rules info card
            SettingsCard(
                modifier = Modifier
                    .tvFocusHighlight(cornerRadius = 20.dp)
                    .focusable(),
            ) {
                CardTitle(stringResource(R.string.domain_ip_rules_title))
                CardDescription(stringResource(R.string.domain_rules_info))
                CardDescription(stringResource(R.string.ip_routing_formats_description))
            }

            // Split tunneling card
            SettingsCard {
                CardTitle(stringResource(R.string.split_tunnel_title))
                IpSwitchRow(
                    label = stringResource(R.string.split_tunnel_mode_enable),
                    checked = splitTunnelModeEnabled,
                    onCheckedChange = { setSplitTunnelMode(it) },
                )
                CardDescription(stringResource(R.string.split_tunnel_mode_description))
                IpSwitchRow(
                    label = stringResource(R.string.split_tunnel_domains_rules_enable),
                    checked = splitTunnelDomainsEnabled,
                    enabled = splitTunnelModeEnabled,
                    onCheckedChange = {
                        splitTunnelDomainsEnabled = it
                        SharedPrefUtils.saveSplitTunnelDomainsRulesEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )
                CardDescription(stringResource(R.string.split_tunnel_description))
                ListLink(
                    text = stringResource(R.string.split_tunnel_list_link),
                    requester = splitTunnelLinkRequester,
                    onClick = { showSplitTunnelDialog = true },
                )
                IpSwitchRow(
                    label = stringResource(R.string.ip_routing_direct_enable),
                    checked = directIpEnabled,
                    enabled = splitTunnelModeEnabled,
                    onCheckedChange = {
                        directIpEnabled = it
                        SharedPrefUtils.saveIpRoutingDirectEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )
                CardDescription(stringResource(R.string.ip_routing_direct_description))
                ListLink(
                    text = stringResource(R.string.ip_routing_direct_list_link),
                    requester = directIpLinkRequester,
                    onClick = { showDirectIpDialog = true },
                )
                if (splitTunnelModeEnabled && !splitTunnelDomainsEnabled && !directIpEnabled) {
                    CardHint(stringResource(R.string.mode_empty_hint))
                }
            }

            // Blacklist + Blocked IP card
            SettingsCard {
                CardTitle(stringResource(R.string.blacklist_title))
                IpSwitchRow(
                    label = stringResource(R.string.blacklist_mode_enable),
                    checked = blacklistModeEnabled,
                    onCheckedChange = { setBlacklistMode(it) },
                )
                CardDescription(stringResource(R.string.blacklist_mode_description))
                IpSwitchRow(
                    label = stringResource(R.string.blacklist_domains_rules_enable),
                    checked = blacklistDomainsEnabled,
                    enabled = blacklistModeEnabled,
                    onCheckedChange = {
                        blacklistDomainsEnabled = it
                        SharedPrefUtils.saveBlacklistDomainsRulesEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )
                CardDescription(stringResource(R.string.blacklist_description))
                if (privateDnsState.available && privateDnsState.strict && blacklistDomainRulesActive) {
                    CardHint(stringResource(R.string.private_dns_warning_blacklist))
                }
                ListLink(
                    text = stringResource(R.string.blacklist_list_link),
                    requester = blacklistLinkRequester,
                    onClick = { showBlacklistDialog = true },
                )
                IpSwitchRow(
                    label = stringResource(R.string.ip_routing_blocked_enable),
                    checked = blockedIpEnabled,
                    enabled = blacklistModeEnabled,
                    onCheckedChange = {
                        blockedIpEnabled = it
                        SharedPrefUtils.saveIpRoutingBlockedEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )
                CardDescription(stringResource(R.string.ip_routing_blocked_description))
                ListLink(
                    text = stringResource(R.string.ip_routing_blocked_list_link),
                    requester = blockedIpLinkRequester,
                    onClick = { showBlockedIpDialog = true },
                )
                if (blacklistModeEnabled && !blacklistDomainsEnabled && !blockedIpEnabled) {
                    CardHint(stringResource(R.string.mode_empty_hint))
                }
            }

            // Mode priority card
            SettingsCard {
                CardTitle(stringResource(R.string.mode_priority_title))
                CardDescription(stringResource(R.string.mode_priority_description))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .selectableGroup(),
                ) {
                    PriorityRadioRowWithDescription(
                        label = stringResource(R.string.blacklist_title),
                        description = stringResource(R.string.mode_priority_blacklist_description),
                        selected = effectiveModePriority == ModePriority.BLACKLIST,
                        enabled = bothModesEnabled,
                        onSelect = {
                            modePriority = ModePriority.BLACKLIST
                            SharedPrefUtils.saveModePriority(context, ModePriority.BLACKLIST)
                        },
                    )
                    PriorityRadioRowWithDescription(
                        label = stringResource(R.string.mode_priority_split_tunnel),
                        description = stringResource(R.string.mode_priority_split_tunnel_description),
                        selected = effectiveModePriority == ModePriority.SPLIT_TUNNEL,
                        enabled = bothModesEnabled,
                        onSelect = {
                            modePriority = ModePriority.SPLIT_TUNNEL
                            SharedPrefUtils.saveModePriority(context, ModePriority.SPLIT_TUNNEL)
                        },
                    )
                }
                val selectedModeHasRules = when (effectiveModePriority) {
                    ModePriority.BLACKLIST -> blacklistDomainsEnabled || blockedIpEnabled
                    ModePriority.SPLIT_TUNNEL -> splitTunnelDomainsEnabled || directIpEnabled
                    null -> false
                }
                when {
                    !anyModeEnabled -> CardHint(stringResource(R.string.mode_priority_hint_none))
                    !bothModesEnabled -> CardHint(stringResource(R.string.mode_priority_hint_one))
                    !selectedModeHasRules -> CardHint(stringResource(R.string.mode_priority_hint_empty_mode))
                }
            }

            // Domain check card
            SettingsCard {
                CardTitle(stringResource(R.string.domain_check_title))
                CardDescription(stringResource(R.string.domain_check_description))
                IpSwitchRow(
                    label = stringResource(R.string.domain_check_enable),
                    checked = domainCheckEnabled,
                    enabled = anyIpRulesActive,
                    onCheckedChange = { checked ->
                        val newStrategy = if (checked) {
                            if (domainCheckStrategy == DomainCheckStrategy.DOMAIN_ONLY) {
                                DomainCheckStrategy.ALWAYS_IP
                            } else {
                                domainCheckStrategy
                            }
                        } else {
                            DomainCheckStrategy.DOMAIN_ONLY
                        }
                        domainCheckStrategy = newStrategy
                        SharedPrefUtils.saveDomainCheckStrategy(context, newStrategy)
                    },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .selectableGroup(),
                ) {
                    if (domainCheckEnabled) {
                        PriorityRadioRowWithDescription(
                            label = stringResource(R.string.domain_check_domain_then_ip),
                            description = stringResource(R.string.domain_check_domain_then_ip_description),
                            selected = domainCheckStrategy == DomainCheckStrategy.DOMAIN_THEN_IP,
                            enabled = true,
                            onSelect = {
                                domainCheckStrategy = DomainCheckStrategy.DOMAIN_THEN_IP
                                SharedPrefUtils.saveDomainCheckStrategy(context, DomainCheckStrategy.DOMAIN_THEN_IP)
                            },
                        )
                        PriorityRadioRowWithDescription(
                            label = stringResource(R.string.domain_check_always_ip),
                            description = stringResource(R.string.domain_check_always_ip_description),
                            selected = domainCheckStrategy == DomainCheckStrategy.ALWAYS_IP,
                            enabled = true,
                            onSelect = {
                                domainCheckStrategy = DomainCheckStrategy.ALWAYS_IP
                                SharedPrefUtils.saveDomainCheckStrategy(context, DomainCheckStrategy.ALWAYS_IP)
                            },
                        )
                    } else {
                        PriorityRadioRowWithDescription(
                            label = stringResource(R.string.domain_check_domain_only),
                            description = stringResource(R.string.domain_check_domain_only_description),
                            selected = true,
                            enabled = false,
                            onSelect = {},
                        )
                    }
                }
                val domainCheckHint = when {
                    !anyIpRulesActive && !anyDomainRulesActive -> stringResource(R.string.domain_check_hint_no_rules)
                    !anyIpRulesActive -> stringResource(R.string.domain_check_hint_no_ip_rules)
                    !domainCheckEnabled -> stringResource(R.string.domain_check_hint_domain_only)
                    !anyDomainRulesActive -> stringResource(R.string.domain_check_hint_no_domain_rules)
                    domainCheckStrategy == DomainCheckStrategy.ALWAYS_IP -> stringResource(R.string.domain_check_hint_always_ip)
                    else -> null
                }
                if (domainCheckHint != null) {
                    CardHint(domainCheckHint)
                }
            }

            // Strict UDP blocking card (opt-in, DNS/53 always allowed)
            SettingsCard {
                CardTitle(stringResource(R.string.udp_block_title))
                IpSwitchRow(
                    label = stringResource(R.string.udp_block_vpn_enable),
                    checked = udpBlockVpnEnabled,
                    onCheckedChange = {
                        udpBlockVpnEnabled = it
                        SharedPrefUtils.saveUdpBlockVpnEnabled(context, it)
                    },
                )
                CardDescription(stringResource(R.string.udp_block_vpn_description))
                IpSwitchRow(
                    label = stringResource(R.string.udp_block_split_tunnel_enable),
                    checked = udpBlockSplitTunnelEnabled,
                    enabled = splitTunnelModeEnabled,
                    onCheckedChange = {
                        udpBlockSplitTunnelEnabled = it
                        SharedPrefUtils.saveUdpBlockSplitTunnelEnabled(context, it)
                    },
                )
                CardDescription(stringResource(R.string.udp_block_split_tunnel_description))
                if (!splitTunnelModeEnabled) {
                    CardHint(stringResource(R.string.udp_block_split_tunnel_disabled_hint))
                }
                if (udpBlockVpnEnabled || udpBlockSplitTunnelEnabled) {
                    CardHint(stringResource(R.string.udp_block_warning))
                }
            }

            // Geo data card
            SettingsCard {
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
                    color = if (geoEnabled) AppTheme.colors.textPrimary else AppTheme.colors.textPrimary.copy(alpha = 0.5f),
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
                        color = AppTheme.colors.textPrimary,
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
                        color = AppTheme.colors.textPrimary,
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
                            .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler()
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.geosite_url_label),
                        color = AppTheme.colors.textPrimary,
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
                            .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler()
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                }
                if (geoEnabled && geoSourceMode == GeoSourceMode.OFFLINE) {
                    Text(
                        text = stringResource(R.string.geo_local_description),
                        color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.geo_local_geoip_label),
                        color = AppTheme.colors.textPrimary,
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
                        color = AppTheme.colors.textPrimary,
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
                    color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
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
                            statusColor = AppTheme.colors.hint
                        }
                        geoSourceMode == GeoSourceMode.NONE -> {
                            statusText = stringResource(R.string.geo_source_none)
                            statusColor = AppTheme.colors.hint
                        }
                        status == null -> {
                            statusText = stringResource(R.string.geo_data_checking)
                            statusColor = AppTheme.colors.hint
                        }
                        status.allLoaded() -> {
                            statusText = stringResource(R.string.geo_data_loaded)
                            statusColor = AppTheme.colors.hint
                        }
                        status.anyLoaded() -> {
                            statusText = stringResource(R.string.geo_data_partially_loaded)
                            statusColor = AppTheme.colors.hint
                        }
                        else -> {
                            statusText = stringResource(R.string.geo_data_not_loaded)
                            statusColor = AppTheme.colors.hint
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
                            color = AppTheme.colors.textPrimary.copy(alpha = 0.4f),
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    } else if (geoEnabled && geoSourceMode == GeoSourceMode.ONLINE) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh_24),
                            contentDescription = stringResource(R.string.geo_data_update_button),
                            tint = AppTheme.colors.textPrimary.copy(alpha = if (geoBusy) 0.3f else 0.7f),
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
                        color = if (geoBusy) AppTheme.colors.hint else AppTheme.colors.accent,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                }
                geoUpdateError?.let { error ->
                    Text(
                        text = error,
                        color = AppTheme.colors.hint,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            // Custom DNS card
            SettingsCard {
                CardTitle(stringResource(R.string.custom_dns_vpn_title))
                CardDescription(stringResource(R.string.custom_dns_vpn_description))
                if (privateDnsState.available) {
                    Text(
                        text = privateDnsState.statusText,
                        color = if (privateDnsState.strict) AppTheme.colors.hint else AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    if (privateDnsState.strict) {
                        CardHint(stringResource(R.string.private_dns_warning_custom_dns))
                    }
                }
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
                    color = if (customDnsVpnEnabled) AppTheme.colors.textPrimary else AppTheme.colors.textPrimary.copy(alpha = 0.5f),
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
                            .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler()
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.custom_dns_vpn_ipv6_title),
                    color = if (customDnsVpnEnabled) AppTheme.colors.textPrimary else AppTheme.colors.textPrimary.copy(alpha = 0.5f),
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
                            .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler()
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.custom_dns_vpn_ipv6_note),
                        color = AppTheme.colors.hint,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            // DNS link resolver card
            SettingsCard {
                CardTitle(stringResource(R.string.dns_link_title))
                CardDescription(stringResource(R.string.dns_link_description))
                TextField(
                    value = dnsLinkInput,
                    onValueChange = { value ->
                        dnsLinkInput = value
                        if (dnsLinkError != null) {
                            dnsLinkError = null
                        }
                        val hasResults = dnsLinkHost != null || dnsLinkIpv4.isNotEmpty() || dnsLinkIpv6.isNotEmpty()
                        if (hasResults && value.isNotEmpty() && value.trim() != dnsLinkResolvedInput) {
                            dnsLinkIpv4 = emptyList()
                            dnsLinkIpv6 = emptyList()
                            dnsLinkHost = null
                            dnsLinkUpdatedAt = null
                            dnsLinkResolvedInput = null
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
                        .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler()
                        .tvFocusHighlight(cornerRadius = 8.dp),
                )
                Text(
                    text = if (dnsLinkLoading) {
                        stringResource(R.string.dns_link_loading)
                    } else {
                        stringResource(R.string.dns_link_button)
                    },
                    color = AppTheme.colors.textPrimary.copy(alpha = if (dnsLinkLoading) 0.4f else 0.7f),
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
                        color = AppTheme.colors.hint,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                if (dnsLinkIpv4.isNotEmpty() || dnsLinkIpv6.isNotEmpty()) {
                    dnsLinkHost?.let { host ->
                        Text(
                            text = stringResource(R.string.dns_link_resolved_host, host),
                            color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                        )
                    }
                    if (dnsLinkIpv4.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.dns_link_ipv4_label),
                            color = AppTheme.colors.textPrimary,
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
                            color = AppTheme.colors.textPrimary,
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
                                color = if (dnsLinkLoading) AppTheme.colors.hint else AppTheme.colors.accent,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Box(modifier = Modifier.weight(1f))
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh_24),
                            contentDescription = stringResource(R.string.dns_link_refresh),
                            tint = AppTheme.colors.textPrimary.copy(alpha = if (dnsLinkLoading) 0.4f else 0.7f),
                            modifier = Modifier
                                .tvFocusHighlight(cornerRadius = 8.dp)
                                .clickable(enabled = !dnsLinkLoading) { resolveDnsLink() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .size(24.dp),
                        )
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

    ClearFocusAfterDialog(
        dialogOpen = showSplitTunnelDialog || showDirectIpDialog ||
            showBlacklistDialog || showBlockedIpDialog || showShareDialog,
    )

    if (showSplitTunnelDialog) {
        DomainListDialog(
            title = stringResource(R.string.split_tunnel_title),
            listId = DomainListStore.ListId.SPLIT_TUNNEL,
            onDismiss = { showSplitTunnelDialog = false },
        )
    }

    if (showDirectIpDialog) {
        IpListDialog(
            title = stringResource(R.string.ip_routing_direct_title),
            listId = IpRoutingStore.ListId.DIRECT,
            onDismiss = { showDirectIpDialog = false },
        )
    }

    if (showBlacklistDialog) {
        DomainListDialog(
            title = stringResource(R.string.blacklist_title),
            listId = DomainListStore.ListId.BLACKLIST,
            onDismiss = { showBlacklistDialog = false },
        )
    }

    if (showBlockedIpDialog) {
        IpListDialog(
            title = stringResource(R.string.ip_routing_blocked_title),
            listId = IpRoutingStore.ListId.BLOCKED,
            onDismiss = { showBlockedIpDialog = false },
        )
    }

    if (showShareDialog) {
        ShareDialog(onDismiss = { showShareDialog = false })
    }
}

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .then(modifier)
            .padding(10.dp),
        content = { content() },
    )
}

@Composable
private fun CardTitle(text: String) {
    Text(
        text = text,
        color = AppTheme.colors.textPrimary,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 22.sp,
        modifier = Modifier.padding(bottom = 4.dp, start = 4.dp),
    )
}

@Composable
private fun CardDescription(text: String) {
    Text(
        text = text,
        color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(horizontal = 12.dp).padding(vertical = 4.dp),
    )
}

@Composable
private fun CardHint(text: String) {
    Text(
        text = text,
        color = AppTheme.colors.hint,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(horizontal = 12.dp).padding(top = 8.dp),
    )
}

@Composable
private fun ListLink(text: String, requester: FocusRequester, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Text(
        text = text,
        color = AppTheme.colors.textPrimary.copy(alpha = 0.8f),
        fontSize = 14.sp,
        lineHeight = 17.sp,
        textAlign = TextAlign.Center,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 8.dp)
            .focusProperties { canFocus = true }
            .tvFocusHighlight(cornerRadius = 8.dp, requester = requester)
            .clickable(
                interactionSource = interactions,
                indication = null,
            ) {
                LastFocusedElement.requester = requester
                onClick()
            },
    )
}

@Composable
private fun IpSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .tvFocusHighlight(interactionSource = interactions, cornerRadius = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = AppTheme.colors.textPrimary,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        AppSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            interactionSource = interactions,
        )
    }
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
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
            color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textPrimary.copy(alpha = 0.5f),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f)
        )
        AppSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            interactionSource = switchInteractions,
        )
    }
}

@Composable
private fun PriorityRadioRowWithDescription(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .focusProperties { canFocus = enabled }
            .tvFocusHighlight(cornerRadius = 12.dp)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect)
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.RadioButton(selected = selected, onClick = null, enabled = enabled)
            Text(
                text = label,
                color = AppTheme.colors.textPrimary,
                fontSize = 14.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Text(
            text = description,
            color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(start = 30.dp),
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
            color = AppTheme.colors.textPrimary.copy(alpha = 0.85f),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_outline_arrow_forward_ios_16),
            contentDescription = null,
            tint = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
            modifier = Modifier
                .padding(start = 8.dp)
                .size(16.dp),
        )
    }
}

@Composable
private fun yellowErrorTextFieldColors() = TextFieldDefaults.colors(
    errorTextColor = AppTheme.colors.hint,
    errorCursorColor = AppTheme.colors.hint,
    errorIndicatorColor = AppTheme.colors.hint,
    errorLabelColor = AppTheme.colors.hint,
    errorPlaceholderColor = AppTheme.colors.hint,
    errorSupportingTextColor = AppTheme.colors.hint,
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
            color = AppTheme.colors.textPrimary,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_content_paste_24),
            contentDescription = stringResource(R.string.dns_link_copy),
            tint = AppTheme.colors.textPrimary,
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
