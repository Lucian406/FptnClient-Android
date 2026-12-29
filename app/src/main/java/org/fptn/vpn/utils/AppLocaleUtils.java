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
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;

import org.fptn.vpn.enums.AppLanguage;

import java.util.Locale;

/** Creates contexts configured with the in-app language for non-Activity components. */
public final class AppLocaleUtils {
    private AppLocaleUtils() {
    }

    public static Locale getLocale(Context context) {
        return resolveLocale(context);
    }

    public static Context localizedContext(Context context) {
        Locale locale = resolveLocale(context);
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocales(new LocaleList(locale));
        configuration.setLayoutDirection(locale);
        return context.createConfigurationContext(configuration);
    }

    private static Locale resolveLocale(Context context) {
        AppLanguage language = SharedPrefUtils.getAppLanguage(context);
        if (language == AppLanguage.SYSTEM) {
            LocaleList systemLocales = Resources.getSystem().getConfiguration().getLocales();
            return systemLocales.isEmpty() ? Locale.getDefault() : systemLocales.get(0);
        }
        return Locale.forLanguageTag(language.getLanguageTag());
    }
}
