package org.fptn.vpn.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.fptn.vpn.ui.common.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import org.fptn.vpn.ui.theme.AppTheme
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.R
import org.fptn.vpn.ui.common.HtmlLinkText
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.ui.common.trackFocusHighlightNavKeys
import org.fptn.vpn.ui.common.trackFocusHighlightPointer

/**
 * All the dialogs `HomeScreen` can show, extracted out of it so its own composable body stays
 * focused on wiring state and laying out the screen. Each dialog only takes the callbacks it
 * needs — closing itself and any follow-up navigation stay the caller's responsibility.
 */
@Composable
fun TokenReminderDialog(onUpdateToken: () -> Unit, onLater: () -> Unit) {
    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = {}, // Not cancelable — the user must pick "Update" or "Later".
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(stringResource(R.string.token_reminder_title))
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                HtmlLinkText(html = stringResource(R.string.token_reminder_message))
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onUpdateToken, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.token_reminder_update)) }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onLater, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.token_reminder_later)) }
            }
        },
    )
}

@Composable
fun VpnSwitchDialog(onSwitch: () -> Unit, onCancel: () -> Unit) {
    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onCancel,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(stringResource(R.string.vpn_switch_title))
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(stringResource(R.string.vpn_switch_message))
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onSwitch, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.vpn_switch_button)) }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onCancel, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.cancel_button)) }
            }
        },
    )
}

@Composable
fun VpnSetupErrorDialog(
    onOk: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    showOpenVpnSettings: Boolean = true,
) {
    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onOk,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(stringResource(R.string.vpn_setup_error_title))
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(stringResource(R.string.vpn_setup_error_message))
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onOk, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(android.R.string.ok)) }
            }
        },
        dismissButton = if (showOpenVpnSettings) {
            {
                CompositionLocalProvider(LocalDensity provides dialogDensity) {
                    TextButton(onClick = onOpenVpnSettings, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.open_vpn_settings)) }
                }
            }
        } else {
            null
        },
    )
}

@Composable
fun BackgroundSetupDialog(
    notificationsGranted: Boolean,
    batteryGranted: Boolean,
    pinDone: Boolean,
    isXiaomi: Boolean,
    isTv: Boolean,
    onRequestNotifications: () -> Unit,
    onRequestBattery: () -> Unit,
    onOpenPin: () -> Unit,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
) {
    val maxDialogContentHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Column(
                    modifier = Modifier
                        .heightIn(max = maxDialogContentHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = stringResource(R.string.background_setup_title),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                    Text(
                        text = stringResource(R.string.background_setup_text),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(bottom = 14.dp),
                    )
                    SetupChecklistRow(
                        icon = R.drawable.bell_ring_24,
                        title = stringResource(R.string.background_setup_notifications_title),
                        done = notificationsGranted,
                        onClick = onRequestNotifications,
                    )
                    // TV: battery optimization does not exist there and the request intent
                    // does not resolve — the row stays phone-only.
                    if (!isTv) {
                        Spacer(modifier = Modifier.height(8.dp))
                        SetupChecklistRow(
                            icon = R.drawable.eco_battery_24,
                            title = stringResource(R.string.background_setup_battery_title),
                            description = stringResource(R.string.background_setup_battery_desc),
                            done = batteryGranted,
                            onClick = onRequestBattery,
                        )
                    }
                    // MIUI app pinning lives in com.miui.securitycenter, which does not
                    // exist on Android TV — even on Xiaomi boxes. Phone-only.
                    if (isXiaomi && !isTv) {
                        Spacer(modifier = Modifier.height(8.dp))
                        SetupChecklistRow(
                            icon = R.drawable.ic_baseline_settings_24,
                            title = stringResource(R.string.background_setup_pin_title),
                            description = stringResource(R.string.background_setup_pin_desc),
                            done = pinDone,
                            onClick = onOpenPin,
                        )
                    }
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                // TV: the battery row is hidden, so "Done" must not depend on it.
                TextButton(onClick = onDone, enabled = notificationsGranted && (isTv || batteryGranted), modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                    Text(stringResource(R.string.background_setup_done))
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDone, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.background_setup_later)) }
            }
        },
    )
}

@Composable
private fun SetupChecklistRow(icon: Int, title: String, description: String? = null, done: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .tvFocusHighlight()
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(text = title, fontSize = 14.sp)
            if (description != null) {
                Text(text = description, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 1.dp))
            }
        }
        Image(
            painter = painterResource(if (done) R.drawable.ic_check_16 else R.drawable.ic_outline_arrow_forward_ios_16),
            contentDescription = null,
            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
fun ConnectFailedHelpDialog(
    tokenIsStale: Boolean,
    onGetToken: () -> Unit,
    onBypass: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(stringResource(R.string.connect_failed_help_title))
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Column {
                    Text(
                        text = stringResource(
                            if (tokenIsStale) R.string.connect_failed_help_message_token_stale else R.string.connect_failed_help_message,
                        ),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(bottom = 14.dp),
                    )
                    ConnectFailedHelpRow(text = stringResource(R.string.connect_failed_help_bypass), onClick = onBypass)
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectFailedHelpRow(text = stringResource(R.string.connect_failed_help_get_token), onClick = onGetToken)
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) { Text(stringResource(R.string.connect_failed_help_skip)) }
            }
        },
    )
}

@Composable
private fun ConnectFailedHelpRow(text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .tvFocusHighlight()
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Image(
            painter = painterResource(R.drawable.ic_outline_arrow_forward_ios_16),
            contentDescription = null,
            colorFilter = ColorFilter.tint(AppTheme.colors.textPrimary),
            modifier = Modifier.size(16.dp),
        )
    }
}
