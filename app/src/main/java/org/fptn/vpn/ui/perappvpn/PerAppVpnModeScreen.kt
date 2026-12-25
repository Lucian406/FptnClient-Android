package org.fptn.vpn.ui.perappvpn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elvishew.xlog.XLog
import org.fptn.vpn.R
import org.fptn.vpn.enums.DomainRulePriority
import org.fptn.vpn.enums.PerAppVpnMode
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.BottomNavBar
import org.fptn.vpn.ui.common.HtmlLinkText
import org.fptn.vpn.ui.common.LegacySpinner
import org.fptn.vpn.ui.common.LinkifiedText
import org.fptn.vpn.ui.common.DomainListDialog
import org.fptn.vpn.ui.common.IpListDialog
import org.fptn.vpn.ui.common.LastFocusedElement
import org.fptn.vpn.ui.common.ShareDialog
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.ui.theme.Gray
import org.fptn.vpn.ui.theme.TealAccent
import org.fptn.vpn.ui.theme.White
import org.fptn.vpn.ui.theme.Yellow
import org.fptn.vpn.network.DomainListStore
import org.fptn.vpn.network.IndexPrebuilder
import org.fptn.vpn.network.iprouting.IpRoutingPriority
import org.fptn.vpn.network.iprouting.IpRoutingStore
import org.fptn.vpn.utils.SharedPrefUtils
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    val apps by viewModel.appListMutableLiveData.observeAsState(emptyList())
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(viewModel.showSystemApps) }
    var splitTunnelEnabled by remember { mutableStateOf(SharedPrefUtils.getSplitTunnelDomainsEnabled(context)) }
    var directIpEnabled by remember { mutableStateOf(SharedPrefUtils.getIpRoutingDirectEnabled(context)) }
    var vpnIpEnabled by remember { mutableStateOf(SharedPrefUtils.getIpRoutingVpnEnabled(context)) }
    var blacklistEnabled by remember { mutableStateOf(SharedPrefUtils.getBlacklistEnabled(context)) }
    var blockedIpEnabled by remember { mutableStateOf(SharedPrefUtils.getIpRoutingBlockedEnabled(context)) }
    var domainRulePriority by remember { mutableStateOf(SharedPrefUtils.getDomainRulePriority(context)) }
    var ipRoutingPriority by remember { mutableStateOf(SharedPrefUtils.getIpRoutingPriority(context)) }
    val domainPriorityEnabled = splitTunnelEnabled && blacklistEnabled
    val activeIpOrder = ipRoutingPriority.activeOrder(directIpEnabled, vpnIpEnabled, blockedIpEnabled)
    val ipPriorityEnabled = activeIpOrder.size >= 2
    val ipPriorityOptions = remember(activeIpOrder) { IpRoutingPriority.permutations(activeIpOrder) }
    var showSplitTunnelDialog by remember { mutableStateOf(false) }
    var showDirectIpDialog by remember { mutableStateOf(false) }
    var showVpnIpDialog by remember { mutableStateOf(false) }
    var showBlacklistDialog by remember { mutableStateOf(false) }
    var showBlockedIpDialog by remember { mutableStateOf(false) }
    var showShareDialog by remember { mutableStateOf(false) }
    val splitTunnelLinkRequester = remember { FocusRequester() }
    val directIpLinkRequester = remember { FocusRequester() }
    val vpnIpLinkRequester = remember { FocusRequester() }
    val blacklistLinkRequester = remember { FocusRequester() }
    val blockedIpLinkRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        viewModel.loadInstalledApps(context.packageManager)
    }

    // NOTE: deliberately NOT keyed on the toggles. Re-sorting on every toggle teleports the
    // toggled row to the active/inactive section, which drops D-pad focus onto a random
    // neighbor (up or down); with two installed apps sharing a label (e.g. two InviZible Pro
    // builds) the focus/row swap makes the next OK press toggle the other same-named app.
    // Each row's switch reads AppInfo's state-backed isAllowed/isDisallowed flags, so it
    // re-renders in place and focus stays on the row.
    val displayApps = remember(apps, mode, searchQuery) {
        apps
            .filter { searchQuery.isEmpty() || it.label.contains(searchQuery, ignoreCase = true) }
            .sortedWith(
                compareByDescending<AppInfo> { isActive(it, mode) }
                    .thenBy { it.label.lowercase() },
            )
    }

    fun onToggle(app: AppInfo) {
        when (mode) {
            PerAppVpnMode.ONLY_ALLOWED -> app.isAllowed = !app.isAllowed
            PerAppVpnMode.EXCEPT_DISALLOWED -> app.isDisallowed = !app.isDisallowed
            else -> Unit
        }
        viewModel.saveAppRule(app)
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
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_per_app_vpn_mode),
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 30.dp)
                    .size(80.dp),
            )
            Text(
                text = stringResource(R.string.per_app_vpn_settings_title),
                color = White,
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
                color = Gray,
                fontSize = 12.sp,
            )

            // Split tunneling card
            SettingsCard {
                Text(
                    text = stringResource(R.string.split_tunnel_title),
                    color = White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                    modifier = Modifier.padding(bottom = 4.dp, start = 4.dp),
                )

                Text(
                    text = stringResource(R.string.split_tunnel_list_link),
                    color = White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .focusProperties { canFocus = true }
                        .tvFocusHighlight(cornerRadius = 8.dp, requester = splitTunnelLinkRequester)
                        .clickable {
                            LastFocusedElement.requester = splitTunnelLinkRequester
                            showSplitTunnelDialog = true
                        }
                )

                val splitTunnelSwitchInteractions = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .tvFocusHighlight(interactionSource = splitTunnelSwitchInteractions, cornerRadius = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.split_tunnel_enable),
                        color = White,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = splitTunnelEnabled,
                        onCheckedChange = {
                            splitTunnelEnabled = it
                            SharedPrefUtils.saveSplitTunnelDomainsEnabled(context, it)
                            if (it) IndexPrebuilder.prebuildAsync(context)
                        },
                        interactionSource = splitTunnelSwitchInteractions,
                    )
                }

                Text(
                    text = stringResource(R.string.split_tunnel_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(vertical = 4.dp)
                )

                IpSwitchRow(
                    label = stringResource(R.string.ip_routing_direct_enable),
                    checked = directIpEnabled,
                    onCheckedChange = {
                        directIpEnabled = it
                        SharedPrefUtils.saveIpRoutingDirectEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )

                Text(
                    text = stringResource(R.string.ip_routing_direct_list_link),
                    color = White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .focusProperties { canFocus = true }
                        .tvFocusHighlight(cornerRadius = 8.dp, requester = directIpLinkRequester)
                        .clickable {
                            LastFocusedElement.requester = directIpLinkRequester
                            showDirectIpDialog = true
                        }
                )

                Text(
                    text = stringResource(R.string.ip_routing_direct_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(vertical = 4.dp)
                )

                IpSwitchRow(
                    label = stringResource(R.string.ip_routing_vpn_enable),
                    checked = vpnIpEnabled,
                    onCheckedChange = {
                        vpnIpEnabled = it
                        SharedPrefUtils.saveIpRoutingVpnEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )

                Text(
                    text = stringResource(R.string.ip_routing_vpn_list_link),
                    color = White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .focusProperties { canFocus = true }
                        .tvFocusHighlight(cornerRadius = 8.dp, requester = vpnIpLinkRequester)
                        .clickable {
                            LastFocusedElement.requester = vpnIpLinkRequester
                            showVpnIpDialog = true
                        }
                )

                Text(
                    text = stringResource(R.string.ip_routing_vpn_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(vertical = 4.dp)
                )

                Text(
                    text = stringResource(R.string.ip_routing_formats_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 4.dp)
                )
            }

            // Blacklist + Blocked IP card
            SettingsCard {
                Text(
                    text = stringResource(R.string.blacklist_title),
                    color = White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                    modifier = Modifier.padding(bottom = 4.dp, start = 4.dp),
                )

                Text(
                    text = stringResource(R.string.blacklist_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(vertical = 4.dp),
                )

                Text(
                    text = stringResource(R.string.blacklist_list_link),
                    color = White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .focusProperties { canFocus = true }
                        .tvFocusHighlight(cornerRadius = 8.dp, requester = blacklistLinkRequester)
                        .clickable {
                            LastFocusedElement.requester = blacklistLinkRequester
                            showBlacklistDialog = true
                        }
                )

                IpSwitchRow(
                    label = stringResource(R.string.blacklist_enable),
                    checked = blacklistEnabled,
                    onCheckedChange = {
                        blacklistEnabled = it
                        SharedPrefUtils.saveBlacklistEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )

                IpSwitchRow(
                    label = stringResource(R.string.ip_routing_blocked_enable),
                    checked = blockedIpEnabled,
                    onCheckedChange = {
                        blockedIpEnabled = it
                        SharedPrefUtils.saveIpRoutingBlockedEnabled(context, it)
                        if (it) IndexPrebuilder.prebuildAsync(context)
                    },
                )

                Text(
                    text = stringResource(R.string.ip_routing_blocked_list_link),
                    color = White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .focusProperties { canFocus = true }
                        .tvFocusHighlight(cornerRadius = 8.dp, requester = blockedIpLinkRequester)
                        .clickable {
                            LastFocusedElement.requester = blockedIpLinkRequester
                            showBlockedIpDialog = true
                        }
                )

                Text(
                    text = stringResource(R.string.ip_routing_blocked_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(vertical = 4.dp),
                )

                Text(
                    text = stringResource(R.string.ip_routing_formats_description),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 4.dp),
                )
            }

            // Domain and IP rule priority card
            SettingsCard {
                Text(
                    text = stringResource(R.string.domain_rule_priority_title),
                    color = White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                    modifier = Modifier.padding(bottom = 4.dp, start = 4.dp),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .selectableGroup(),
                ) {
                    PriorityRadioRow(
                        label = stringResource(R.string.blacklist_title),
                        selected = domainRulePriority == DomainRulePriority.BLACKLIST,
                        enabled = domainPriorityEnabled,
                        onSelect = {
                            domainRulePriority = DomainRulePriority.BLACKLIST
                            SharedPrefUtils.saveDomainRulePriority(context, DomainRulePriority.BLACKLIST)
                        },
                    )
                    PriorityRadioRow(
                        label = stringResource(R.string.domain_rule_priority_split_tunnel),
                        selected = domainRulePriority == DomainRulePriority.SPLIT_TUNNEL,
                        enabled = domainPriorityEnabled,
                        onSelect = {
                            domainRulePriority = DomainRulePriority.SPLIT_TUNNEL
                            SharedPrefUtils.saveDomainRulePriority(context, DomainRulePriority.SPLIT_TUNNEL)
                        },
                    )
                }

                if (!domainPriorityEnabled) {
                    Text(
                        text = stringResource(R.string.domain_rule_priority_hint),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp).padding(top = 8.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.ip_routing_priority_label),
                    color = White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                )

                LegacySpinner(
                    items = ipPriorityOptions,
                    selected = activeIpOrder,
                    label = { order -> ipPriorityLabel(order) },
                    onSelect = { order ->
                        val updated = ipRoutingPriority.withActiveOrder(order)
                        ipRoutingPriority = updated
                        SharedPrefUtils.saveIpRoutingPriority(context, updated)
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    enabled = ipPriorityEnabled,
                    minHeight = 68.dp,
                    maxVisibleItems = 6,
                )

                if (!ipPriorityEnabled) {
                    Text(
                        text = stringResource(R.string.ip_routing_priority_hint),
                        color = Yellow,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 12.dp).padding(top = 8.dp),
                    )
                }
            }

            // Per-app VPN method card
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.ic_logo_24),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(start = 4.dp, end = 12.dp)
                            .size(32.dp),
                    )
                    Text(
                        text = stringResource(R.string.per_app_vpn_mode_title),
                        color = White,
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
                        modifier = Modifier.size(18.dp),
                    )
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = White, fontSize = 14.sp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp),
                        decorationBox = { inner ->
                            if (searchQuery.isEmpty()) {
                                Text(stringResource(R.string.search_apps_hint), color = Gray, fontSize = 14.sp)
                            }
                            inner()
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
                        color = Gray,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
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
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(400.dp)) {
                        items(displayApps, key = { it.packageName }) { app ->
                            AppRow(app = app, mode = mode, onToggle = { onToggle(app) })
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
        dialogOpen = showSplitTunnelDialog || showDirectIpDialog || showVpnIpDialog ||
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

    if (showVpnIpDialog) {
        IpListDialog(
            title = stringResource(R.string.ip_routing_vpn_title),
            listId = IpRoutingStore.ListId.VPN,
            onDismiss = { showVpnIpDialog = false },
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

private fun isActive(app: AppInfo, mode: PerAppVpnMode): Boolean = when {
    app.isForcedExcluded -> true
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
private fun IpSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .tvFocusHighlight(interactionSource = interactions, cornerRadius = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = White,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            interactionSource = interactions,
        )
    }
}

@Composable
private fun PriorityRadioRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .focusProperties { canFocus = enabled }
            .tvFocusHighlight(cornerRadius = 12.dp)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            text = label,
            color = White,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun ipPriorityLabel(order: List<IpRoutingStore.ListId>): String {
    if (order.isEmpty()) {
        return stringResource(R.string.ip_routing_priority_none)
    }
    val parts = order.map { id ->
        when (id) {
            IpRoutingStore.ListId.BLOCKED -> stringResource(R.string.ip_routing_priority_blocked_short)
            IpRoutingStore.ListId.VPN -> stringResource(R.string.ip_routing_priority_vpn_short)
            IpRoutingStore.ListId.DIRECT -> stringResource(R.string.ip_routing_priority_direct_short)
        }
    }
    return parts.joinToString(" ➔ ")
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
            Text(text = label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = White)
        }
        Text(
            text = info,
            color = Gray,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(start = 30.dp),
        )
    }
}

@Composable
private fun AppRow(app: AppInfo, mode: PerAppVpnMode, onToggle: () -> Unit) {
    val forcedExcluded = app.isForcedExcluded
    val checked = when {
        forcedExcluded -> mode == PerAppVpnMode.EXCEPT_DISALLOWED
        mode == PerAppVpnMode.ONLY_ALLOWED -> app.isAllowed
        mode == PerAppVpnMode.EXCEPT_DISALLOWED -> app.isDisallowed
        else -> false
    }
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
            color = if (forcedExcluded) TealAccent else White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            enabled = !forcedExcluded,
            interactionSource = switchInteractions,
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
