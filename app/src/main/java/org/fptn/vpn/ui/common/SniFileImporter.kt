package org.fptn.vpn.ui.common

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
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
import org.fptn.vpn.ui.theme.White
import java.io.FileNotFoundException
import java.io.IOException

/**
 * File-level errors when loading an SNI list from a .txt / .sni file.
 */
enum class SniImportError {
    /** User pressed Back in the file picker — silent, no dialog. */
    CANCELLED,
    /** Selected file is neither .txt nor .sni */
    NOT_SUPPORTED_EXTENSION,
    /** SecurityException or FileNotFoundException when opening the stream. */
    FILE_NOT_READABLE,
    /** File content is empty after trimming. */
    FILE_EMPTY,
    /** No usable sites after skipping empty lines and '#' comments. */
    NO_VALID_SITES,
    /** A line holds more than one site — the format requires one site per line. */
    SITES_NOT_ONE_PER_LINE,
    /** IOException or other error while reading. */
    IO_ERROR,
}

/** Result of parsing a .txt / .sni file's content into SNI sites. */
internal sealed interface SniParseResult {
    data class Success(
        val sites: List<String>,
    ) : SniParseResult

    data class Failure(
        val error: SniImportError,
    ) : SniParseResult
}

/**
 * Parses the content of a .txt / .sni SNI list: one site per line.
 *
 * - Lines are trimmed; empty lines and lines starting with '#' are skipped.
 * - A line with whitespace, a comma or a semicolon inside means several sites were put on
 *   one line — rejected, because the format requires exactly one site per line.
 * - A leading UTF-8 BOM is ignored.
 */
internal fun parseSniFileContent(rawContent: String): SniParseResult {
    val sites = mutableListOf<String>()
    for (rawLine in rawContent.removePrefix("\uFEFF").lines()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        if (line.any { it.isWhitespace() || it == ',' || it == ';' }) {
            return SniParseResult.Failure(SniImportError.SITES_NOT_ONE_PER_LINE)
        }
        sites.add(line)
    }
    if (sites.isEmpty()) {
        return SniParseResult.Failure(SniImportError.NO_VALID_SITES)
    }
    return SniParseResult.Success(sites)
}

/**
 * Remembers a launcher that opens the system file picker filtered to .txt / .sni files, reads
 * the selected file and calls [onSitesLoaded] with the sites parsed from it (one site per
 * line, see [parseSniFileContent]).
 *
 * File-level errors go to [onError]; CANCELLED is reported too so callers can ignore it
 * (the error dialog treats it as "show nothing").
 */
@Composable
fun rememberSniFilePicker(
    onSitesLoaded: (List<String>) -> Unit,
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

        try {
            val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.readText()
                }
            }
            if (content.isNullOrBlank()) {
                onError(SniImportError.FILE_EMPTY)
                return@rememberLauncherForActivityResult
            }
            when (val result = parseSniFileContent(content)) {
                is SniParseResult.Success -> onSitesLoaded(result.sites)
                is SniParseResult.Failure -> onError(result.error)
            }
        } catch (e: SecurityException) {
            onError(SniImportError.FILE_NOT_READABLE)
        } catch (e: FileNotFoundException) {
            onError(SniImportError.FILE_NOT_READABLE)
        } catch (e: IOException) {
            onError(SniImportError.IO_ERROR)
        } catch (e: Exception) {
            onError(SniImportError.IO_ERROR)
        }
    }

    // text/plain first so well-behaved pickers filter; */* fallback so .sni files (no standard
    // MIME type) and TV file managers that don't set MIME correctly stay selectable.
    val mimeFilter = arrayOf("text/plain", "*/*")
    return remember(launcher) {
        { launcher.launch(mimeFilter) }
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
        onDismissRequest = onDismiss,
        title = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(
                    text = stringResource(R.string.sni_import_error_title),
                    color = White,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                Text(
                    text = stringResource(messageResId),
                    color = White,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                )
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    )
}
