package org.fptn.vpn.ui.common

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.fptn.vpn.R
import org.fptn.vpn.utils.launchFilePickerSafely
import org.fptn.vpn.services.snichecker.SniImportError
import org.fptn.vpn.ui.theme.AppTheme
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier

/**
 * Remembers a launcher that opens the system file picker filtered to .txt / .sni files and
 * hands the picked document Uri to [onFilePicked]. The file itself is streamed into the SNI
 * store on a background thread (see BypassMethodsViewModel.importSniFile), so picking a
 * multi-million-line list never loads it into memory on the UI thread.
 *
 * File-level errors go to [onError]; CANCELLED is reported too so callers can ignore it
 * (the error dialog treats it as "show nothing").
 */
@Composable
fun rememberSniFilePicker(
    onFilePicked: (Uri) -> Unit,
    onError: (SniImportError) -> Unit,
): () -> Unit {
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            onError(SniImportError.CANCELLED)
            return@rememberLauncherForActivityResult
        }

        // Query the real display name: SAF providers (e.g. "Recent") can return a numeric
        // document id as lastPathSegment, which would make every pick fail the extension check.
        val fileName = run {
            var name: String? = null
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null, null, null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val n = cursor.getString(0)
                        if (!n.isNullOrEmpty()) name = n
                    }
                }
            } catch (_: Exception) {
                // best-effort — fall through to lastPathSegment below
            }
            name ?: uri.lastPathSegment?.let { Uri.decode(it) } ?: ""
        }
        val lowerName = fileName.lowercase()
        if (!lowerName.endsWith(".txt") && !lowerName.endsWith(".sni")) {
            onError(SniImportError.NOT_SUPPORTED_EXTENSION)
            return@rememberLauncherForActivityResult
        }

        onFilePicked(uri)
    }

    // text/plain first so well-behaved pickers filter; */* fallback so .sni files (no standard
    // MIME type) and TV file managers that don't set MIME correctly stay selectable.
    val mimeFilter = arrayOf("text/plain", "*/*")
    return remember(launcher, context) {
        { context.launchFilePickerSafely { launcher.launch(mimeFilter) } }
    }
}

/**
 * Universal error dialog for SNI file import errors.
 *
 * - Respects custom font scale via dialogDensity (same pattern as SettingsScreen).
 * - Single line spacing (lineHeight = 17.sp).
 * - CANCELLED is silent (no dialog shown).
 */
@Composable
fun SniImportErrorDialog(
    error: SniImportError?,
    onDismiss: () -> Unit,
) {
    if (error == null || error == SniImportError.CANCELLED) {
        return
    }

    val dialogDensity = LocalDensity.current
    val messageResId = when (error) {
        SniImportError.NOT_SUPPORTED_EXTENSION -> R.string.sni_import_error_not_supported_extension
        SniImportError.FILE_NOT_READABLE -> R.string.sni_import_error_read
        SniImportError.FILE_EMPTY -> R.string.sni_import_error_empty
        SniImportError.NO_VALID_SITES -> R.string.sni_import_error_no_valid_sites
        SniImportError.SITES_NOT_ONE_PER_LINE -> R.string.sni_import_error_sites_not_one_per_line
        SniImportError.IO_ERROR -> R.string.sni_import_error_io
        SniImportError.CANCELLED -> return // unreachable
    }

    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(
                    text = stringResource(R.string.sni_import_error_title),
                    color = AppTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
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
