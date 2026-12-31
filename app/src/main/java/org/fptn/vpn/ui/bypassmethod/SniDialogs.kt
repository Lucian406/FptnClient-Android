package org.fptn.vpn.ui.bypassmethod

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import org.fptn.vpn.ui.common.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.elvishew.xlog.XLog
import org.fptn.vpn.R
import org.fptn.vpn.database.entity.ServerEntity
import org.fptn.vpn.services.snichecker.SniFilter
import org.fptn.vpn.ui.common.ServerDropdown
import org.fptn.vpn.ui.common.textFieldFocusKeys
import org.fptn.vpn.ui.common.tvHideKeyboardOnFocus
import org.fptn.vpn.ui.common.tvTextFieldBackHandler
import org.fptn.vpn.ui.input.HidDpadWindowEffect
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.utils.isTv
import java.io.BufferedReader
import java.io.InputStreamReader
import org.fptn.vpn.ui.common.trackFocusHighlightNavKeys
import org.fptn.vpn.ui.common.trackFocusHighlightPointer

private const val TAG = "SniDialogs"
private const val MIN_SNI_SUGGESTION_LENGTH = 3

/**
 * Material3 AlertDialog pads its content by 24dp on every side, so the text slot is 48dp
 * narrower than the dialog surface. The dropdown extends back into that padding but stops
 * 12dp short of the surface edge, leaving visible breathing room instead of touching the
 * dialog border.
 */
private const val DIALOG_CONTENT_PADDING_DP = 24
private const val DROPDOWN_SURFACE_MARGIN_DP = 12
private const val DROPDOWN_SURFACE_EXTENSION_DP =
    (DIALOG_CONTENT_PADDING_DP - DROPDOWN_SURFACE_MARGIN_DP) * 2

/**
 * The two dialogs `BypassMethodsScreen` uses to manage SNI values: picking a server to
 * auto-scan against, and manually editing the SNI text (with autocomplete suggestions loaded
 * from the bundled SNI lists). Extracted out of the screen file since this is a self-contained
 * "SNI picker" feature rather than part of the screen's own layout.
 */
@Composable
fun AutoSelectSniDialog(
    servers: List<ServerEntity>,
    onCancel: () -> Unit,
    onStart: (ServerEntity, Boolean) -> Unit,
) {
    // Track the selection by id: the server list refreshes with live pings while the dialog
    // is open, and keying the state on the list itself would reset the choice on every update.
    var selectedId by remember { mutableStateOf<Int?>(null) }
    val selected = servers.firstOrNull { it.id == selectedId } ?: servers.firstOrNull() ?: ServerEntity.AUTO
    var resetChecked by remember { mutableStateOf(false) }

    val dialogDensity = LocalDensity.current
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    AlertDialog(
        // Phones: widen the dialog beyond the platform default width (~280dp), which
        // squeezes the ServerDropdown anchor and truncates server names ("United
        // Kingdom-Premium" barely fits) — the surface then spans the screen minus 4dp
        // per side. TV keeps today's platform width and margins.
        modifier = (if (isTv) Modifier else Modifier.padding(horizontal = 4.dp))
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        properties = DialogProperties(usePlatformDefaultWidth = isTv),
        onDismissRequest = onCancel,

        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Column {
                    Text(stringResource(R.string.select_server_for_autoselect), modifier = Modifier.padding(bottom = 16.dp))
                    // Favorites are a home-screen concept: this picker only selects the
                    // scan target, so never show the (non-interactive) star icons here.
                    // Size the dropdown from the dialog's actual content width rather than
                    // screenWidthDp: the AlertDialog surface is capped at Material3's
                    // DialogMaxWidth (560dp), so on wide screens (landscape phones, tablets)
                    // a screen-based width overflowed the surface and got clipped. The
                    // requiredWidth extends the anchor into the 24dp content padding on both
                    // sides, leaving a 12dp margin to the surface edge; TopCenter keeps it
                    // symmetric inside the surface. The open popup mirrors the anchor's width
                    // and position (see ServerDropdown).
                    // TV: null → the platform-width dialog keeps the plain anchor width.
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        val dropdownWidth = if (isTv) null else maxWidth + DROPDOWN_SURFACE_EXTENSION_DP.dp
                        ServerDropdown(
                            servers = servers,
                            selected = selected,
                            onSelect = { selectedId = it.id },
                            showFavorite = false,
                            modifier = dropdownWidth?.let { Modifier.requiredWidth(it) } ?: Modifier,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .tvFocusHighlight(cornerRadius = 8.dp)
                            .clickable { resetChecked = !resetChecked },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = resetChecked, onCheckedChange = { resetChecked = it })
                        Text(stringResource(R.string.reset_checked_previously_checkbox_label))
                    }
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = { onStart(selected, resetChecked) }, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                    Text(stringResource(R.string.start_sni_checking_button_label))
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onCancel, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        },
    )
}

@Composable
fun EditSniDialog(
    initialSni: String,
    suggestions: List<String>,
    onSave: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initialSni) }
    var expanded by remember { mutableStateOf(false) }
    val filteredSuggestions = remember(text, suggestions) {
        if (text.length < MIN_SNI_SUGGESTION_LENGTH) {
            emptyList()
        } else {
            suggestions.filter { it.contains(text, ignoreCase = true) }.take(5)
        }
    }

    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        text = {
            CompositionLocalProvider(
                LocalDensity provides dialogDensity,
                LocalLayoutDirection provides LayoutDirection.Ltr // Force LTR for the whole dialog content
            ) {
                Box {
                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            expanded = it.isNotEmpty()
                        },
                        label = { Text(stringResource(R.string.sni_text_view_hint)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .textFieldFocusKeys()
                            .tvHideKeyboardOnFocus()
                            .tvTextFieldBackHandler {
                                if (expanded) expanded = false else onDismiss()
                            }
                            .tvFocusHighlight(cornerRadius = 8.dp),
                    )
                    DropdownMenu(
                        expanded = expanded && filteredSuggestions.isNotEmpty(),
                        onDismissRequest = { expanded = false },
                        properties = PopupProperties(focusable = false),
                        modifier = Modifier.heightIn(max = 250.dp),
                    ) {
                        HidDpadWindowEffect(onBack = { expanded = false })
                        CompositionLocalProvider(
                            LocalDensity provides dialogDensity,
                            LocalLayoutDirection provides LayoutDirection.Ltr
                        ) {
                            filteredSuggestions.forEach { suggestion ->
                                DropdownMenuItem(
                                    modifier = Modifier.tvFocusHighlight(cornerRadius = 8.dp),
                                    text = { Text(suggestion) },
                                    onClick = {
                                        text = suggestion
                                        expanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = {
                    onSave(text)
                    onDismiss()
                },
                    modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(stringResource(R.string.save_button))
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = {
                    onResetDefault()
                    onDismiss()
                },
                    modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(stringResource(R.string.reset_default_button))
                }
            }
        },
    )
}

fun loadSniSuggestions(context: Context): List<String> {
    val result = mutableListOf<String>()
    val language = context.resources.configuration.locales[0].language
    if (language == "ru") {
        result.addAll(readSniRawFile(context, R.raw.russia))
    }
    result.addAll(readSniRawFile(context, R.raw.global))
    return result
}

private fun readSniRawFile(context: Context, rawResId: Int): List<String> {
    val list = mutableListOf<String>()
    try {
        context.resources.openRawResource(rawResId).use { inputStream ->
            BufferedReader(InputStreamReader(inputStream)).useLines { lines ->
                lines.forEach { line ->
                    val trimmed = line.trim()
                    if (SniFilter.isAllowedSniLine(trimmed)) {
                        list.add(trimmed)
                    }
                }
            }
        }
    } catch (e: Exception) {
        XLog.tag(TAG).e("Failed to read SNI suggestions file: %s", e.message)
    }
    return list
}