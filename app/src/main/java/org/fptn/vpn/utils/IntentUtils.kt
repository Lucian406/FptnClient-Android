/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package org.fptn.vpn.utils

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.elvishew.xlog.XLog
import org.fptn.vpn.R

private const val TAG = "IntentUtils"

fun Context.startActivitySafely(
    intent: Intent,
    errorMessageRes: Int = R.string.no_app_to_handle_action,
): Boolean {
    return try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        XLog.tag(TAG).w("No activity found for intent: %s", intent)
        Toast.makeText(this, errorMessageRes, Toast.LENGTH_LONG).show()
        false
    } catch (e: SecurityException) {
        XLog.tag(TAG).w("Security exception starting intent: %s", e.message)
        Toast.makeText(this, errorMessageRes, Toast.LENGTH_LONG).show()
        false
    } catch (e: Exception) {
        XLog.tag(TAG).w("Failed to start intent: %s", e.message)
        Toast.makeText(this, errorMessageRes, Toast.LENGTH_LONG).show()
        false
    }
}

fun Context.openUrlSafely(url: String): Boolean =
    startActivitySafely(
        Intent(Intent.ACTION_VIEW, Uri.parse(url)),
        R.string.no_app_to_open_link,
    )

fun Context.startShareChooserSafely(chooserIntent: Intent): Boolean =
    startActivitySafely(chooserIntent, R.string.no_app_to_share)

fun Context.launchFilePickerSafely(launch: () -> Unit): Boolean {
    return try {
        launch()
        true
    } catch (e: Exception) {
        XLog.tag(TAG).w("File picker unavailable: %s", e.message)
        Toast.makeText(this, R.string.file_picker_unavailable, Toast.LENGTH_LONG).show()
        false
    }
}
