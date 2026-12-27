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

import java.text.Normalizer
import java.util.Locale

@Suppress("MagicNumber")
object CountryFlags {
    private const val REGIONAL_INDICATOR_A = 0x1F1E6
    private val DIACRITICS = "\\p{M}+".toRegex()
    private val WHITESPACE = "[\\s\\u00A0\\u2007\\u202F]+".toRegex()

    private val ISO_COUNTRY_CODES: Set<String> = Locale.getISOCountries()
        .map { it.uppercase(Locale.ROOT) }
        .filter { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
        .toSet()

    /**
     * Flag emoji sequences that are not ISO 3166-1 alpha-2 countries but are commonly used
     * for territories/special regions and are present in Noto Color Emoji.
     */
    private val EXTRA_FLAG_CODES: Set<String> = setOf(
        "AC", "CP", "CQ", "DG", "EA", "EU", "IC", "TA", "UN", "XK",
    )

    private val SUPPORTED_FLAG_CODES: Set<String> = ISO_COUNTRY_CODES + EXTRA_FLAG_CODES

    private val CODE_ALIASES: Map<String, String> = mapOf(
        "UK" to "GB",
        "EL" to "GR",
        "EN" to "GB",
        "KO" to "KR",
        "USA" to "US",
        "UAE" to "AE",
        "ENG" to "GB",
        "SCO" to "GB",
        "WLS" to "GB",
        "NIR" to "GB",
        "KOS" to "XK",
        "XKX" to "XK",
        "CS" to "RS",
        "YU" to "RS",
        "SU" to "RU",
        "ZR" to "CD",
        "BU" to "MM",
        "TP" to "TL",
        "FX" to "FR",
        "DD" to "DE",
        "HV" to "BF",
        "DY" to "BJ",
        "RH" to "ZW",
        "NH" to "VU",
        "PC" to "FM",
        "PU" to "UM",
        "PZ" to "PA",
    )

    private val NAME_ALIASES: Map<String, String> = buildMap {
        fun add(name: String, code: String) {
            put(normalizeKey(name), code)
        }

        // Common abbreviations and alternative names.
        add("UK", "GB")
        add("U.K.", "GB")
        add("Great Britain", "GB")
        add("Britain", "GB")
        add("England", "GB")
        add("Scotland", "GB")
        add("Wales", "GB")
        add("Northern Ireland", "GB")
        add("United Kingdom of Great Britain and Northern Ireland", "GB")
        add("USA", "US")
        add("U.S.A.", "US")
        add("United States of America", "US")
        add("America", "US")
        add("UAE", "AE")
        add("U.A.E.", "AE")
        add("Emirates", "AE")
        add("Holland", "NL")
        add("The Netherlands", "NL")
        add("Korea", "KR")
        add("South Korea", "KR")
        add("Republic of Korea", "KR")
        add("ROK", "KR")
        add("North Korea", "KP")
        add("DPRK", "KP")
        add("Democratic People's Republic of Korea", "KP")
        add("Korea, Republic of", "KR")
        add("Korea, Democratic People's Republic of", "KP")
        add("Czech Republic", "CZ")
        add("Czechia", "CZ")
        add("Slovak Republic", "SK")
        add("Macedonia", "MK")
        add("North Macedonia", "MK")
        add("Republic of North Macedonia", "MK")
        add("Burma", "MM")
        add("Myanmar", "MM")
        add("Myanmar (Burma)", "MM")
        add("Cape Verde", "CV")
        add("Cabo Verde", "CV")
        add("Swaziland", "SZ")
        add("Eswatini", "SZ")
        add("Turkey", "TR")
        add("Türkiye", "TR")
        add("Turkiye", "TR")
        add("Ivory Coast", "CI")
        add("Cote d'Ivoire", "CI")
        add("Côte d'Ivoire", "CI")
        add("Côte d’Ivoire", "CI")
        add("East Timor", "TL")
        add("Timor-Leste", "TL")
        add("Vatican", "VA")
        add("Vatican City", "VA")
        add("Holy See", "VA")
        add("Palestine", "PS")
        add("State of Palestine", "PS")
        add("Palestinian Territories", "PS")
        add("Palestinian Territory", "PS")
        add("Palestine, State of", "PS")
        add("Kosovo", "XK")
        add("Republic of Kosovo", "XK")
        add("European Union", "EU")
        add("United Nations", "UN")
        add("Russia", "RU")
        add("Russian Federation", "RU")
        add("Russian", "RU")
        add("Moldova", "MD")
        add("Republic of Moldova", "MD")
        add("Moldova, Republic of", "MD")
        add("Republic of Ireland", "IE")
        add("Republic of Serbia", "RS")
        add("Republic of Cyprus", "CY")
        add("Kingdom of the Netherlands", "NL")
        add("Kingdom of Denmark", "DK")
        add("Kingdom of Norway", "NO")
        add("Kingdom of Sweden", "SE")
        add("Kingdom of Spain", "ES")
        add("Kingdom of Belgium", "BE")
        add("Kingdom of Saudi Arabia", "SA")
        add("Saudi Arabia", "SA")
        add("Saudi", "SA")
        add("United Arab Emirates", "AE")
        add("People's Republic of China", "CN")
        add("PRC", "CN")
        add("China", "CN")
        add("Chinese", "CN")
        add("Republic of China", "TW")
        add("Taiwan", "TW")
        add("Chinese Taipei", "TW")
        add("Taiwan, Province of China", "TW")
        add("Hong Kong", "HK")
        add("Hong Kong SAR", "HK")
        add("Hong Kong SAR China", "HK")
        add("Macau", "MO")
        add("Macao", "MO")
        add("Macao SAR", "MO")
        add("Macao SAR China", "MO")
        add("Congo", "CG")
        add("Republic of the Congo", "CG")
        add("Congo-Brazzaville", "CG")
        add("Congo - Brazzaville", "CG")
        add("DR Congo", "CD")
        add("Democratic Republic of the Congo", "CD")
        add("Congo-Kinshasa", "CD")
        add("Congo - Kinshasa", "CD")
        add("Congo, The Democratic Republic of the", "CD")
        add("Sao Tome and Principe", "ST")
        add("São Tomé and Príncipe", "ST")
        add("Sao Tome", "ST")
        add("Curacao", "CW")
        add("Curaçao", "CW")
        add("Reunion", "RE")
        add("Réunion", "RE")
        add("Aland Islands", "AX")
        add("Åland Islands", "AX")
        add("Aland", "AX")
        add("Svalbard and Jan Mayen", "SJ")
        add("Svalbard", "SJ")
        add("Jan Mayen", "SJ")
        add("Ascension Island", "AC")
        add("Ascension", "AC")
        add("Tristan da Cunha", "TA")
        add("Clipperton Island", "CP")
        add("Diego Garcia", "DG")
        add("Ceuta and Melilla", "EA")
        add("Ceuta & Melilla", "EA")
        add("Canary Islands", "IC")
        add("Sark", "CQ")
        add("Saint Helena", "SH")
        add("St Helena", "SH")
        add("Saint Kitts and Nevis", "KN")
        add("St Kitts and Nevis", "KN")
        add("Saint Lucia", "LC")
        add("St Lucia", "LC")
        add("Saint Vincent and the Grenadines", "VC")
        add("St Vincent and the Grenadines", "VC")
        add("Saint Pierre and Miquelon", "PM")
        add("St Pierre and Miquelon", "PM")
        add("Saint Martin", "MF")
        add("St Martin", "MF")
        add("Saint Barthelemy", "BL")
        add("Saint Barthélemy", "BL")
        add("St Barthelemy", "BL")
        add("Sint Maarten", "SX")
        add("Bonaire, Sint Eustatius and Saba", "BQ")
        add("Bonaire", "BQ")
        add("Caribbean Netherlands", "BQ")
        add("U.S. Virgin Islands", "VI")
        add("US Virgin Islands", "VI")
        add("Virgin Islands, U.S.", "VI")
        add("Virgin Islands U.S.", "VI")
        add("British Virgin Islands", "VG")
        add("Virgin Islands, British", "VG")
        add("Virgin Islands British", "VG")
        add("Falkland Islands", "FK")
        add("Falklands", "FK")
        add("Faeroe Islands", "FO")
        add("Faroe Islands", "FO")
        add("Cocos (Keeling) Islands", "CC")
        add("Cocos Islands", "CC")
        add("Keeling Islands", "CC")
        add("Pitcairn Islands", "PN")
        add("Pitcairn", "PN")
        add("United States Minor Outlying Islands", "UM")
        add("South Georgia and the South Sandwich Islands", "GS")
        add("Heard Island and McDonald Islands", "HM")
        add("French Southern Territories", "TF")
        add("British Indian Ocean Territory", "IO")
        add("Bosnia and Herzegovina", "BA")
        add("Bosnia", "BA")
        add("Micronesia", "FM")
        add("Federated States of Micronesia", "FM")
        add("Micronesia, Federated States of", "FM")
        add("Bolivia", "BO")
        add("Bolivia, Plurinational State of", "BO")
        add("Venezuela", "VE")
        add("Venezuela, Bolivarian Republic of", "VE")
        add("Tanzania", "TZ")
        add("Tanzania, United Republic of", "TZ")
        add("Iran", "IR")
        add("Iran, Islamic Republic of", "IR")
        add("Syria", "SY")
        add("Syrian Arab Republic", "SY")
        add("Vietnam", "VN")
        add("Viet Nam", "VN")
        add("Laos", "LA")
        add("Lao People's Democratic Republic", "LA")
        add("Brunei", "BN")
        add("Brunei Darussalam", "BN")
        add("Guinea-Bissau", "GW")
        add("Guinea Bissau", "GW")
        add("Papua New Guinea", "PG")
        add("South Sudan", "SS")
        add("Western Sahara", "EH")
        add("Sahrawi Arab Democratic Republic", "EH")
        add("SADR", "EH")
        add("Burkina Faso", "BF")
        add("Sierra Leone", "SL")
        add("Costa Rica", "CR")
        add("El Salvador", "SV")
        add("Antigua and Barbuda", "AG")
        add("Trinidad and Tobago", "TT")
        add("New Zealand", "NZ")
        add("South Africa", "ZA")
        add("San Marino", "SM")
        add("Sri Lanka", "LK")

        // Russian names and common Russian abbreviations.
        add("Россия", "RU")
        add("РФ", "RU")
        add("Русский", "RU")
        add("Турция", "TR")
        add("Туркия", "TR")
        add("США", "US")
        add("Америка", "US")
        add("Германия", "DE")
        add("Франция", "FR")
        add("Нидерланды", "NL")
        add("Голландия", "NL")
        add("Англия", "GB")
        add("Британия", "GB")
        add("Великобритания", "GB")
        add("Япония", "JP")
        add("Китай", "CN")
        add("Корея", "KR")
        add("Южная Корея", "KR")
        add("Северная Корея", "KP")
        add("Индия", "IN")
        add("Украина", "UA")
        add("Беларусь", "BY")
        add("Польша", "PL")
        add("Италия", "IT")
        add("Испания", "ES")
        add("Финляндия", "FI")
        add("Швеция", "SE")
        add("Норвегия", "NO")
        add("Дания", "DK")
        add("Исландия", "IS")
        add("Ирландия", "IE")
        add("Португалия", "PT")
        add("Бельгия", "BE")
        add("Швейцария", "CH")
        add("Австрия", "AT")
        add("Чехия", "CZ")
        add("Словакия", "SK")
        add("Венгрия", "HU")
        add("Румыния", "RO")
        add("Болгария", "BG")
        add("Греция", "GR")
        add("Сербия", "RS")
        add("Хорватия", "HR")
        add("Словения", "SI")
        add("Босния и Герцеговина", "BA")
        add("Черногория", "ME")
        add("Албания", "AL")
        add("Македония", "MK")
        add("Молдова", "MD")
        add("Литва", "LT")
        add("Латвия", "LV")
        add("Эстония", "EE")
        add("Казахстан", "KZ")
        add("Узбекистан", "UZ")
        add("Грузия", "GE")
        add("Армения", "AM")
        add("Азербайджан", "AZ")
        add("Израиль", "IL")
        add("Египет", "EG")
        add("Кипр", "CY")
        add("Мальта", "MT")
        add("Канада", "CA")
        add("Мексика", "MX")
        add("Бразилия", "BR")
        add("Аргентина", "AR")
        add("Чили", "CL")
        add("Перу", "PE")
        add("Австралия", "AU")
        add("Новая Зеландия", "NZ")
        add("Индонезия", "ID")
        add("Малайзия", "MY")
        add("Сингапур", "SG")
        add("Таиланд", "TH")
        add("Вьетнам", "VN")
        add("Филиппины", "PH")
        add("Тайвань", "TW")
        add("Гонконг", "HK")
        add("Макао", "MO")
        add("Монголия", "MN")
        add("Пакистан", "PK")
        add("Бангладеш", "BD")
        add("Шри-Ланка", "LK")
        add("Непал", "NP")
        add("Саудовская Аравия", "SA")
        add("ОАЭ", "AE")
        add("Катар", "QA")
        add("Кувейт", "KW")
        add("Бахрейн", "BH")
        add("Оман", "OM")
        add("Иордания", "JO")
        add("Ливан", "LB")
        add("Сирия", "SY")
        add("Ирак", "IQ")
        add("Иран", "IR")
        add("Афганистан", "AF")
        add("ЮАР", "ZA")
        add("Нигерия", "NG")
        add("Кения", "KE")
        add("Марокко", "MA")
        add("Тунис", "TN")
        add("Алжир", "DZ")
        add("Эфиопия", "ET")
        add("Куба", "CU")
        add("Ямайка", "JM")
        add("Панама", "PA")
        add("Коста-Рика", "CR")
        add("Уругвай", "UY")
        add("Парагвай", "PY")
        add("Боливия", "BO")
        add("Венесуэла", "VE")
        add("Колумбия", "CO")
        add("Эквадор", "EC")
    }

    private val DISPLAY_LOCALES: List<Locale> = listOf(
        Locale.US,
        Locale.ENGLISH,
        Locale.forLanguageTag("ru"),
        Locale.forLanguageTag("fa"),
        Locale.forLanguageTag("zh"),
        Locale.getDefault(),
    ).distinct()

    private val NAME_TO_CODE: Map<String, String> = buildMap {
        for (code in SUPPORTED_FLAG_CODES) {
            putIfMissing(normalizeKey(code), code)
            if (code.length == 2) {
                val locale = Locale.Builder().setRegion(code).build()
                val o3 = runCatching { locale.isO3Country }.getOrNull()
                if (!o3.isNullOrBlank()) {
                    putIfMissing(normalizeKey(o3), code)
                }
                for (displayLocale in DISPLAY_LOCALES) {
                    val name = runCatching { locale.getDisplayCountry(displayLocale) }.getOrNull()
                    if (!name.isNullOrBlank() && !name.equals(code, ignoreCase = true)) {
                        putIfMissing(normalizeKey(name), code)
                    }
                }
                val nativeName = runCatching { locale.getDisplayCountry(locale) }.getOrNull()
                if (!nativeName.isNullOrBlank() && !nativeName.equals(code, ignoreCase = true)) {
                    putIfMissing(normalizeKey(nativeName), code)
                }
            }
        }
        for ((alias, code) in CODE_ALIASES) {
            put(normalizeKey(alias), code)
        }
        for ((alias, code) in NAME_ALIASES) {
            put(alias, code)
        }
    }

    private val SORTED_NAME_ENTRIES: List<Pair<String, String>> = NAME_TO_CODE.entries
        .sortedByDescending { it.key.length }
        .map { it.key to it.value }

    @Volatile
    private var flagsEnabled: Boolean = true

    @JvmStatic
    fun setFlagsEnabled(enabled: Boolean) {
        flagsEnabled = enabled
    }

    @JvmStatic
    fun isFlagsEnabled(): Boolean = flagsEnabled

    private fun MutableMap<String, String>.putIfMissing(key: String, value: String) {
        if (key.isNotEmpty() && !containsKey(key)) {
            put(key, value)
        }
    }

    private fun normalizeKey(value: String): String {
        val decomposed = Normalizer.normalize(value.replace('\u00A0', ' ').trim(), Normalizer.Form.NFD)
        val withoutMarks = DIACRITICS.replace(decomposed, "")
        return withoutMarks
            .lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace("'", "")
            .replace("&", " and ")
            .replace(".", "")
            .replace(",", "")
            .replace("(", " ")
            .replace(")", " ")
            .replace("[", " ")
            .replace("]", " ")
            .replace('–', '-')
            .replace('—', '-')
            .let { WHITESPACE.replace(it, " ") }
            .trim()
    }

    private fun isBoundary(character: Char): Boolean {
        return character.isWhitespace() ||
            character == '\u00A0' ||
            character == '-' ||
            character == '_' ||
            character == '/' ||
            character == '|' ||
            character == ':' ||
            character == ',' ||
            character == '(' ||
            character == ')' ||
            character == '[' ||
            character == ']'
    }

    private fun getCodeByCharacter(character: Char): String {
        val upper = character.uppercaseChar()
        if (upper !in 'A'..'Z') return ""
        return getEmojiByUnicode(REGIONAL_INDICATOR_A + (upper - 'A'))
    }

    private fun getEmojiByUnicode(unicode: Int): String {
        return String(Character.toChars(unicode))
    }

    private fun resolveCountryCode(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val upper = trimmed.uppercase(Locale.ROOT)
        CODE_ALIASES[upper]?.let { return it }
        if (upper.length == 2 && upper.all { it in 'A'..'Z' }) {
            return upper.takeIf { it in SUPPORTED_FLAG_CODES }
        }
        if (upper.length == 3 && upper.all { it in 'A'..'Z' }) {
            NAME_TO_CODE[normalizeKey(upper)]?.let { return it }
            return null
        }
        return getCountryCode(trimmed)
    }

    @JvmStatic
    fun getCountryFlagByCountryCode(countryCode: String?): String? {
        if (!flagsEnabled) return null
        if (countryCode.isNullOrBlank()) return null
        val code = resolveCountryCode(countryCode) ?: return null
        if (code.length != 2) return null
        val first = getCodeByCharacter(code[0])
        val second = getCodeByCharacter(code[1])
        if (first.isEmpty() || second.isEmpty()) return null
        return first + second
    }

    @JvmStatic
    fun stripFlag(text: String?): String? {
        if (text == null) return null
        var end = text.length
        while (end > 0 && text[end - 1].isWhitespace()) end--
        if (end >= 4 &&
            isRegionalIndicatorPair(text[end - 4], text[end - 3]) &&
            isRegionalIndicatorPair(text[end - 2], text[end - 1])
        ) {
            end -= 4
            while (end > 0 && text[end - 1].isWhitespace()) end--
            return text.substring(0, end)
        }
        return text
    }

    private fun isRegionalIndicatorPair(high: Char, low: Char): Boolean {
        return high == '\uD83C' && low in '\uDDE6'..'\uDDFF'
    }

    @JvmStatic
    fun getCountryCode(countryName: String?): String? {
        if (countryName.isNullOrBlank()) return null
        val normalized = normalizeKey(countryName)
        if (normalized.isEmpty()) return null

        NAME_TO_CODE[normalized]?.let { return it }

        for ((name, code) in SORTED_NAME_ENTRIES) {
            if (normalized.length > name.length &&
                normalized.startsWith(name) &&
                isBoundary(normalized[name.length])
            ) {
                return code
            }
        }

        return null
    }

    @JvmStatic
    fun getCountryCodeFromHostName(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val trimmed = name.trim()
        getCountryCode(trimmed)?.let { return it }

        val segments = trimmed.split(Regex("[-_/|:,()\\[\\]]+"))
        for (segment in segments) {
            val candidate = segment.trim()
            if (candidate.isEmpty()) continue
            getCountryCode(candidate)?.let { return it }
        }
        return null
    }
}
