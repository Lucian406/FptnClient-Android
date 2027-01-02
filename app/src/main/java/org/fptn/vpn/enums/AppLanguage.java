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

package org.fptn.vpn.enums;

import org.fptn.vpn.R;

public enum AppLanguage {
    SYSTEM("", R.string.language_system_default),
    ENGLISH("en", R.string.language_english),
    RUSSIAN("ru-RU", R.string.language_russian),
    CHINESE("zh-CN", R.string.language_chinese),
    CHINESE_TRADITIONAL("zh-TW", R.string.language_chinese_traditional),
    PERSIAN("fa-IR", R.string.language_persian);

    private final String languageTag;
    private final int labelRes;

    AppLanguage(String languageTag, int labelRes) {
        this.languageTag = languageTag;
        this.labelRes = labelRes;
    }

    public String getLanguageTag() {
        return languageTag;
    }

    public int getLabelRes() {
        return labelRes;
    }
}
