package org.fptn.vpn.ui.common

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.fptn.vpn.R
import org.fptn.vpn.utils.SharedPrefUtils

data class PrivateDnsState(
    val strict: Boolean,
    val statusText: String,
    val available: Boolean,
)

@Composable
fun rememberPrivateDnsState(): PrivateDnsState {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(SharedPrefUtils.getPrivateDnsMode(context)) }
    var specifier by remember { mutableStateOf(SharedPrefUtils.getPrivateDnsSpecifier(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mode = SharedPrefUtils.getPrivateDnsMode(context)
                specifier = SharedPrefUtils.getPrivateDnsSpecifier(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val strict = mode == "hostname" || mode == "on"
    val modeLabel = stringResource(
        when (mode) {
            "hostname", "on" -> R.string.private_dns_mode_on
            "opportunistic" -> R.string.private_dns_mode_automatic
            else -> R.string.private_dns_mode_off
        }
    )
    val statusText = stringResource(R.string.private_dns_status, modeLabel) +
        if (strict && !specifier.isNullOrBlank()) " ($specifier)" else ""
    return PrivateDnsState(
        strict = strict,
        statusText = statusText,
        available = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
    )
}
