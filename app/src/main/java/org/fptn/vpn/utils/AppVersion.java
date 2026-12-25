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

package org.fptn.vpn.utils;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

/** Cached app version code, used to invalidate indexes built from bundled raw lists. */
public final class AppVersion {
    private static volatile int cachedCode = -1;

    private AppVersion() {
    }

    public static int code(Context context) {
        int code = cachedCode;
        if (code >= 0) {
            return code;
        }
        synchronized (AppVersion.class) {
            code = cachedCode;
            if (code >= 0) {
                return code;
            }
            try {
                PackageInfo info = context.getApplicationContext().getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0);
                code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        ? (int) info.getLongVersionCode()
                        : info.versionCode;
            } catch (Exception e) {
                code = 0;
            }
            cachedCode = code;
            return code;
        }
    }
}
