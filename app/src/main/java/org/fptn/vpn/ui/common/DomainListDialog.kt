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
import org.fptn.vpn.network.DomainListIndex
import org.fptn.vpn.network.DomainListStore
import java.io.IOException
import java.text.NumberFormat
import org.fptn.vpn.ui.theme.AppTheme

/** Lists above this size open the file-backed paged editor instead of a single text field. */
private const val EDIT_TEXT_MAX_RULES = 1_000
private const val EDIT_TEXT_MAX_BYTES = 128L * 1024L

enum class DomainImportError {
    CANCELLED,
    FILE_NOT_READABLE,
    NO_VALID_RULES,
    IO_ERROR,
}

private sealed interface DomainImportResult {
    data class Success(val imported: Long, val skipped: Long) : DomainImportResult
    data class Error(val error: DomainImportError) : DomainImportResult
}

private data class DomainListStats(
    val exactCount: Int,
    val exactOnlyCount: Int,
    val wildcardCount: Int,
    val regexCount: Int,
    val sourceEntryCount: Int,
    val fileBytes: Long,
) {
    val total: Int get() = exactCount + exactOnlyCount + wildcardCount + regexCount
}

/**
 * Management dialog for the split-tunnel and domain-blacklist rule lists.
 *
 * The list itself lives in a file (see [DomainListStore]) and is compiled into a
 * memory-mapped index (see [DomainListIndex]), so multi-million-rule lists are
 * imported from a .txt file instead of being loaded into a text field. Small
 * lists keep the familiar text editor; large ones show the rule count and offer
 * file import, reset to default and clear.
 *
 * Follows the app's dialog conventions: custom font scale via dialogDensity,
 * single line spacing (17.sp at 12-14.sp), yellow focus highlight on rows and
 * focus return to the opener row after nested dialogs close (touch and keys).
 */
@Composable
fun DomainListDialog(
    title: String,
    listId: DomainListStore.ListId,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val dialogDensity = LocalDensity.current
    var stats by remember { mutableStateOf<DomainListStats?>(null) }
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
            val index = DomainListIndex.loadOrBuild(context, listId) { percent ->
                mainHandler.post { loadingProgress = percent }
            }
            DomainListStats(
                exactCount = index.exactCount(),
                exactOnlyCount = index.exactOnlyCount(),
                wildcardCount = index.wildcardCount(),
                regexCount = index.regexCount(),
                sourceEntryCount = index.sourceEntryCount(),
                fileBytes = DomainListStore.resolveListFile(context, listId)?.length() ?: 0L,
            )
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
                    DomainImportResult.Error(DomainImportError.FILE_NOT_READABLE)
                } else {
                    stream.use { input ->
                        val imported = DomainListStore.importFromStream(context, listId, input)
                        if (imported.imported == 0L) {
                            DomainImportResult.Error(DomainImportError.NO_VALID_RULES)
                        } else {
                            DomainListIndex.loadOrBuild(context, listId) { percent ->
                                mainHandler.post { importProgress = percent }
                            }
                            DomainImportResult.Success(imported.imported, imported.skipped)
                        }
                    }
                }
            } catch (e: SecurityException) {
                DomainImportResult.Error(DomainImportError.FILE_NOT_READABLE)
            } catch (e: IOException) {
                DomainImportResult.Error(DomainImportError.IO_ERROR)
            } catch (e: Exception) {
                DomainImportResult.Error(DomainImportError.IO_ERROR)
            }
        }
        importing = false
        importProgress = 0
        pendingImportUri = null
        when (result) {
            is DomainImportResult.Success -> {
                refreshKey++
                val message = if (result.skipped > 0) {
                    context.getString(
                        R.string.domain_list_imported_skipped,
                        formatCount(result.imported),
                        formatCount(result.skipped),
                    )
                } else {
                    context.getString(R.string.domain_list_imported, formatCount(result.imported))
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
            is DomainImportResult.Error -> importError = result.error
        }
    }

    // Nested dialogs are separate windows: when the text editor closes, put focus
    // back on the row that opened it instead of letting the framework pick the
    // first focusable element of the list dialog.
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
                        val countText = if (current.wildcardCount > 0) {
                            stringResource(
                                R.string.domain_list_rules_count_wildcards,
                                formatCount(current.total),
                                formatCount(current.wildcardCount),
                            )
                        } else {
                            stringResource(R.string.domain_list_rules_count, formatCount(current.total))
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
                        (current.sourceEntryCount > EDIT_TEXT_MAX_RULES || current.fileBytes > EDIT_TEXT_MAX_BYTES)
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
                        text = stringResource(R.string.reset_default_button),
                        enabled = actionsEnabled,
                        onClick = {
                            DomainListStore.resetToDefault(context, listId)
                            refreshKey++
                        },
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
                        text = stringResource(R.string.domain_list_import_hint),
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
            hint = stringResource(R.string.blacklist_hint),
            initialText = remember { DomainListStore.readText(context, listId) },
            onSave = { text ->
                coroutineScope.launch {
                    withContext(Dispatchers.IO) {
                        DomainListStore.writeText(context, listId, text)
                    }
                    refreshKey++
                }
            },
            onDismiss = { showTextEditor = false },
            directiveKind = ListDirectiveKind.DOMAIN,
        )
    }

    if (showLargeTextEditor) {
        val sourceFile = remember { DomainListStore.resolveListFile(context, listId) }
        LargeListTextEditorDialog(
            title = title,
            hint = stringResource(R.string.blacklist_hint),
            sourceFile = sourceFile,
            directiveKind = ListDirectiveKind.DOMAIN,
            onSave = { file -> DomainListStore.writeFromFile(context, listId, file) },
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
                        DomainListStore.clear(context, listId)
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

@Composable
fun DomainImportErrorDialog(
    error: DomainImportError?,
    onDismiss: () -> Unit,
) {
    if (error == null || error == DomainImportError.CANCELLED) {
        return
    }
    val dialogDensity = LocalDensity.current
    val messageResId = when (error) {
        DomainImportError.FILE_NOT_READABLE -> R.string.domain_list_import_error_read
        DomainImportError.NO_VALID_RULES -> R.string.domain_list_import_error_no_valid_rules
        DomainImportError.IO_ERROR -> R.string.domain_list_import_error_io
        DomainImportError.CANCELLED -> return
    }
    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(
                    text = stringResource(R.string.domain_list_import_error_title),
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
                    text = stringResource(messageResId),
                    color = AppTheme.colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                )
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    )
}

private fun formatCount(value: Long): String = NumberFormat.getIntegerInstance().format(value)

private fun formatCount(value: Int): String = formatCount(value.toLong())
