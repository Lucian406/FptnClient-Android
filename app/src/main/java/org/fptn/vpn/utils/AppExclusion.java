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

import org.fptn.vpn.R;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Always-excluded app packages: the bundled raw list plus the remotely synced list
 * are looked up through {@link AppExclusionIndex} (compact memory-mapped hash index),
 * so a multi-million-entry list does not allocate a HashSet of strings on every
 * connection. The small exceptions list stays in memory.
 */
public final class AppExclusion {

    private final AppExclusionIndex index;
    private final Set<String> exceptions = new HashSet<>();
    private final String ownPackage;

    public AppExclusion(Context context) {
        this.index = AppExclusionIndex.loadOrBuild(context);
        this.ownPackage = context.getPackageName().toLowerCase(Locale.ROOT);
        for (String packageName : context.getResources().getStringArray(R.array.app_exclusion_exceptions)) {
            exceptions.add(packageName.toLowerCase(Locale.ROOT));
        }
    }

    public boolean isExcluded(String packageName) {
        if (packageName == null) {
            return false;
        }
        String pkg = packageName.toLowerCase(Locale.ROOT);
        if (matches(exceptions, pkg)) {
            return false;
        }
        String prefix = pkg;
        while (prefix.indexOf('.') >= 0) {
            if (prefix.equals(ownPackage) || index.contains(prefix)) {
                return true;
            }
            prefix = prefix.substring(0, prefix.lastIndexOf('.'));
        }
        return false;
    }

    private static boolean matches(Set<String> set, String packageName) {
        String prefix = packageName;
        while (prefix.indexOf('.') >= 0) {
            if (set.contains(prefix)) {
                return true;
            }
            prefix = prefix.substring(0, prefix.lastIndexOf('.'));
        }
        return false;
    }
}
