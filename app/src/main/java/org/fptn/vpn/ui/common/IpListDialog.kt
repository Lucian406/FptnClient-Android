package org.fptn.vpn.ui.common

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fptn.vpn.R
import org.fptn.vpn.utils.launchFilePickerSafely
import org.fptn.vpn.network.iprouting.IpRoutingIndex
import org.fptn.vpn.network.iprouting.IpRoutingStore
import java.io.IOException
import java.text.NumberFormat
import org.fptn.vpn.ui.theme.AppTheme

/** Lists above this size open the file-backed paged editor instead of a single text field. */
private const val IP_EDIT_TEXT_MAX_RULES = 1_000
private const val IP_EDIT_TEXT_MAX_BYTES = 128L * 1024L

private sealed interface IpImportResult {
    data class Success(val imported: Long, val skipped: Long) : IpImportResult
    data class Error(val error: DomainImportError) : IpImportResult
}

private data class IpListStats(
    val ruleCount: Int,
    val intervalCount: Int,
    val sourceEntryCount: Int,
    val fileBytes: Long,
)

/**
 * Management dialog for the IPv4 routing lists (Direct IP, VPN IP, Blocked IP).
 *
 * The list lives in a file (see [IpRoutingStore]) and is compiled into a
 * memory-mapped index (see [IpRoutingIndex]), so multi-million-rule lists are
 * imported from a .txt file instead of being loaded into a text field. Small
 * lists keep the familiar text editor; large ones show the rule count and offer
 * file import and clear.
 *
 * Follows the app's dialog conventions: custom font scale via dialogDensity,
 * single line spacing (17.sp at 12-14.sp), yellow focus highlight on rows and
 * focus return to the opener row after nested dialogs close (touch and keys).
 */
@Composable
fun IpListDialog(
    title: String,
    listId: IpRoutingStore.ListId,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val dialogDensity = LocalDensity.current
    var stats by remember { mutableStateOf<IpListStats?>(null) }
    var importing by remember { mutableStateOf(false) }
    var loadingProgress by remember { mutableIntStateOf(0) }
    var importProgress by remember { mutableIntStateOf(0) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var showTextEditor by remember { mutableStateOf(false) }
    var showLargeTextEditor by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<DomainImportError?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var textEditorWasOpen by remember { mutableStateOf(false) }
    var importErrorWasShown by remember { mutableStateOf(false) }
    var clearConfirmWasOpen by remember { mutableStateOf(false) }
    val editRowRequester = remember { FocusRequester() }
    val importRowRequester = remember { FocusRequester() }
    val clearRowRequester = remember { FocusRequester() }
    val coroutineScope = rememberCoroutineScope()
    var initialFocusRequested by remember { mutableStateOf(false) }

    LaunchedEffect(listId, refreshKey) {
        stats = null
        loadingProgress = 0
        stats = withContext(Dispatchers.IO) {
            runCatching {
                val index = IpRoutingIndex.loadOrBuild(context, listId) { percent ->
                    mainHandler.post { loadingProgress = percent }
                }
                IpListStats(
                    ruleCount = index.ruleCount(),
                    intervalCount = index.intervalCount(),
                    sourceEntryCount = index.sourceEntryCount(),
                    fileBytes = IpRoutingStore.resolveListFile(context, listId)?.length() ?: 0L,
                )
            }.getOrElse {
                IpListStats(ruleCount = 0, intervalCount = 0, sourceEntryCount = 0, fileBytes = 0)
            }
        }
        loadingProgress = 0
    }

    val launchFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            pendingImportUri = uri
        }
    }

    LaunchedEffect(pendingImportUri) {
        val uri = pendingImportUri ?: return@LaunchedEffect
        importing = true
        importProgress = 0
        val result = withContext(Dispatchers.IO) {
            try {
                val stream = context.contentResolver.openInputStream(uri)
                if (stream == null) {
                    IpImportResult.Error(DomainImportError.FILE_NOT_READABLE)
                } else {
                    stream.use { input ->
                        val imported = IpRoutingStore.importFromStream(context, listId, input)
                        if (imported.imported == 0L) {
                            IpImportResult.Error(DomainImportError.NO_VALID_RULES)
                        } else {
                            IpRoutingIndex.loadOrBuild(context, listId) { percent ->
                                mainHandler.post { importProgress = percent }
                            }
                            IpImportResult.Success(imported.imported, imported.skipped)
                        }
                    }
                }
            } catch (e: SecurityException) {
                IpImportResult.Error(DomainImportError.FILE_NOT_READABLE)
            } catch (e: IOException) {
                IpImportResult.Error(DomainImportError.IO_ERROR)
            } catch (e: Exception) {
                IpImportResult.Error(DomainImportError.IO_ERROR)
            }
        }
        importing = false
        importProgress = 0
        pendingImportUri = null
        when (result) {
            is IpImportResult.Success -> {
                refreshKey++
                val message = if (result.skipped > 0) {
                    context.getString(
                        R.string.domain_list_imported_skipped,
                        formatIpCount(result.imported),
                        formatIpCount(result.skipped),
                    )
                } else {
                    context.getString(R.string.domain_list_imported, formatIpCount(result.imported))
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
            is IpImportResult.Error -> importError = result.error
        }
    }

    // Nested dialogs are separate windows: when one closes, put focus back on
    // the row that opened it instead of letting the framework pick the first
    // focusable element of the list dialog.
    LaunchedEffect(showTextEditor, showLargeTextEditor) {
        if (showTextEditor || showLargeTextEditor) {
            textEditorWasOpen = true
        } else if (textEditorWasOpen) {
            textEditorWasOpen = false
            delay(80)
            runCatching { editRowRequester.requestFocus() }
        }
    }

    LaunchedEffect(importError) {
        if (importError != null) {
            importErrorWasShown = true
        } else if (importErrorWasShown) {
            importErrorWasShown = false
            delay(80)
            runCatching { importRowRequester.requestFocus() }
        }
    }

    LaunchedEffect(showClearConfirm) {
        if (showClearConfirm) {
            clearConfirmWasOpen = true
        } else if (clearConfirmWasOpen) {
            clearConfirmWasOpen = false
            delay(80)
            runCatching { clearRowRequester.requestFocus() }
        }
    }

    AlertDialog(
        // Dialog windows are separate from the activity root, so the app-level
        // nav-key tracker never sees keys pressed here: track them on the dialog
        // surface so the yellow focus highlight turns on for keyboard/D-pad
        // navigation even when the dialog was opened by touch.
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = { if (!importing) onDismiss() },
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(
                    text = title,
                    color = AppTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                )
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    val current = stats
                    // Give the dialog an initial focus target once its actions become
                    // enabled, so the very first D-pad key is dispatched through the
                    // dialog's key tracker (the yellow highlight gate) instead of moving
                    // focus from nowhere and staying invisible.
                    LaunchedEffect(current != null) {
                        if (current != null && !initialFocusRequested) {
                            initialFocusRequested = true
                            delay(80)
                            runCatching { importRowRequester.requestFocus() }
                        }
                    }
                    if (importing) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.size(10.dp))
                            Text(
                                text = if (importProgress > 0) {
                                    "${stringResource(R.string.domain_list_importing)} $importProgress%"
                                } else {
                                    stringResource(R.string.domain_list_importing)
                                },
                                color = AppTheme.colors.textPrimary,
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    } else if (current == null) {
                        Text(
                            text = if (loadingProgress > 0) {
                                "${stringResource(R.string.domain_list_rules_loading)} $loadingProgress%"
                            } else {
                                stringResource(R.string.domain_list_rules_loading)
                            },
                            color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                        )
                    } else {
                        val countText = if (current.intervalCount != current.ruleCount) {
                            stringResource(
                                R.string.ip_list_rules_count_ranges,
                                formatIpCount(current.ruleCount),
                                formatIpCount(current.intervalCount),
                            )
                        } else {
                            stringResource(
                                R.string.ip_list_rules_count,
                                formatIpCount(current.ruleCount),
                            )
                        }
                        Text(
                            text = countText,
                            color = AppTheme.colors.textPrimary,
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    val actionsEnabled = !importing && current != null
                    ListActionButton(
                        text = stringResource(R.string.token_import_from_file),
                        enabled = actionsEnabled,
                        onClick = { context.launchFilePickerSafely { launchFilePicker.launch(arrayOf("text/plain", "*/*")) } },
                        modifier = Modifier.focusRequester(importRowRequester),
                    )
                    Spacer(Modifier.height(8.dp))
                    val useLargeEditor = current != null &&
                        (current.sourceEntryCount > IP_EDIT_TEXT_MAX_RULES ||
                            current.fileBytes > IP_EDIT_TEXT_MAX_BYTES)
                    ListActionButton(
                        text = stringResource(R.string.domain_list_edit_text),
                        enabled = current != null && !importing,
                        onClick = {
                            if (useLargeEditor) showLargeTextEditor = true else showTextEditor = true
                        },
                        modifier = Modifier.focusRequester(editRowRequester),
                    )
                    Spacer(Modifier.height(8.dp))
                    ListActionButton(
                        text = stringResource(R.string.domain_list_clear),
                        enabled = actionsEnabled,
                        onClick = { showClearConfirm = true },
                        modifier = Modifier.focusRequester(clearRowRequester),
                        primary = false,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.ip_list_import_hint),
                        color = AppTheme.colors.textPrimary.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss, enabled = !importing, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    )

    if (showTextEditor) {
        MultilineTextInputDialog(
            title = title,
            hint = stringResource(R.string.ip_list_hint),
            initialText = remember { IpRoutingStore.readText(context, listId) },
            onSave = { text ->
                coroutineScope.launch {
                    withContext(Dispatchers.IO) {
                        IpRoutingStore.writeText(context, listId, text)
                    }
                    refreshKey++
                }
            },
            onDismiss = { showTextEditor = false },
            directiveKind = ListDirectiveKind.IP,
        )
    }

    if (showLargeTextEditor) {
        val sourceFile = remember { IpRoutingStore.resolveListFile(context, listId) }
        LargeListTextEditorDialog(
            title = title,
            hint = stringResource(R.string.ip_list_hint),
            sourceFile = sourceFile,
            directiveKind = ListDirectiveKind.IP,
            onSave = { file -> IpRoutingStore.writeFromFile(context, listId, file) },
            onSaved = { refreshKey++ },
            onDismiss = { showLargeTextEditor = false },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
            onDismissRequest = { showClearConfirm = false },
            title = {
                CompositionLocalProvider(LocalDensity provides dialogDensity) {
                    Text(
                        text = stringResource(R.string.domain_list_clear_confirm_title),
                        color = AppTheme.colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                    )
                }
            },
            text = {
                CompositionLocalProvider(LocalDensity provides dialogDensity) {
                    Text(
                        text = stringResource(R.string.domain_list_clear_confirm_text),
                        color = AppTheme.colors.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                    )
                }
            },
            confirmButton = {
                CompositionLocalProvider(LocalDensity provides dialogDensity) {
                    TextButton(onClick = {
                        showClearConfirm = false
                        IpRoutingStore.clear(context, listId)
                        refreshKey++
                    },
                        modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                    ) {
                        Text(stringResource(R.string.domain_list_clear_confirm_button))
                    }
                }
            },
            dismissButton = {
                CompositionLocalProvider(LocalDensity provides dialogDensity) {
                    TextButton(onClick = { showClearConfirm = false }, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                        Text(stringResource(R.string.cancel_button))
                    }
                }
            },
        )
    }

    DomainImportErrorDialog(
        error = importError,
        onDismiss = { importError = null },
    )
}

private fun formatIpCount(value: Long): String = NumberFormat.getIntegerInstance().format(value)

private fun formatIpCount(value: Int): String = formatIpCount(value.toLong())
