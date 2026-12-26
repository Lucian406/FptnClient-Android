package org.fptn.vpn.ui.common

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.R
import org.fptn.vpn.ui.theme.Secondary
import org.fptn.vpn.utils.isTv

private val TOKEN_CLIPBOARD_PREFIXES = listOf("fptn:", "fptnb:")

/**
 * The multi-line "edit a domain list" dialog shape shared by the split-tunnel and domain
 * blacklist settings (a plain multi-line text field, Save/Cancel), reproducing each legacy
 * `AlertDialog.Builder` with a custom `EditText` view exactly (6-10 visible lines, save on
 * positive button, dismiss-only on negative).
 */
@Composable
fun MultilineTextInputDialog(
    title: String,
    hint: String,
    initialText: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    onImportFromFile: (() -> Unit)? = null,
    importedText: String? = null,
    // When true (token dialog): show paste/clear buttons below the field, end-aligned.
    // When false (domain list dialog): no buttons, original behavior.
    showPasteClearIcons: Boolean = false,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(initialText) }

    // With a hardware keyboard (emulator, phones with a physical keyboard) focus can leak
    // out of a Compose Dialog: an unhandled Enter/Enter-like key reaches the window behind
    // the dialog, lands on its first focusable row and paints the yellow TV highlight there.
    // Two guards: clear whatever focus the underlying screen still holds when the dialog
    // opens (this composable's body runs in the SCREEN's composition, so LocalFocusManager
    // here is the screen's manager), and auto-focus the text field itself on non-TV so
    // keyboard events stay inside the dialog. On TV the field is not auto-focused — a
    // focused multiline field would trap the D-pad — the buttons stay reachable instead.
    val screenFocusManager = LocalFocusManager.current
    val isTv = remember { context.isTv() }
    val fieldFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        screenFocusManager.clearFocus()
    }

    LaunchedEffect(importedText) {
        if (importedText != null) {
            text = importedText
        }
    }

    fun onPaste() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clipText: String? = try {
            clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.text?.toString()?.trim()
        } catch (e: Exception) {
            null  // DeadObjectException / SecurityException — silent no-op
        }
        if (clipText != null && TOKEN_CLIPBOARD_PREFIXES.any { clipText.startsWith(it) }) {
            text = clipText
        }
    }

    val dialogDensity = LocalDensity.current
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(title, fontSize = 16.sp, lineHeight = 22.sp)
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                if (showPasteClearIcons) {
                    // Token mode: OutlinedTextField + paste/clear buttons below, end-aligned.
                    Column(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            placeholder = { Text(hint) },
                            minLines = 6,
                            maxLines = 10,
                            modifier = Modifier.focusRequester(fieldFocusRequester).fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { onPaste() }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_content_paste_24),
                                    contentDescription = stringResource(R.string.paste_button),
                                    tint = Secondary,
                                )
                            }
                            IconButton(onClick = { text = "" }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_baseline_close_24),
                                    contentDescription = stringResource(R.string.clear_button),
                                    tint = Secondary,
                                )
                            }
                        }
                    }
                } else {
                    // Default mode: plain OutlinedTextField (domain lists, etc.)
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text(hint) },
                        minLines = 6,
                        maxLines = 10,
                        modifier = Modifier.focusRequester(fieldFocusRequester).fillMaxWidth(),
                    )
                }
                LaunchedEffect(Unit) {
                    if (!isTv) fieldFocusRequester.requestFocus()
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Row {
                    if (onImportFromFile != null) {
                        TextButton(onClick = onImportFromFile) {
                            Text(stringResource(R.string.token_import_from_file))
                        }
                    }
                    TextButton(onClick = {
                        onSave(text)
                        onDismiss()
                    }) {
                        Text(stringResource(R.string.save_button))
                    }
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel_button))
                }
            }
        },
    )
}