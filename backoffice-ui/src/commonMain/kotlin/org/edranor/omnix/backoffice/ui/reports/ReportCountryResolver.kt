/*
 * Copyright (C) 2026 Robert Scott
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
 */

package org.edranor.omnix.backoffice.ui.reports

internal object ReportCountryResolver {
    private val LEADING_YEAR_REGEX = Regex("""^\d{4}\s+""")

    private val ALIASES: Map<String, String> = mapOf(
        "united kingdom" to "Great Britain",
        "great britain" to "Great Britain",
        "britain" to "Great Britain",
        "england" to "Great Britain",
        "scotland" to "Great Britain",
        "wales" to "Great Britain",
        "uk" to "Great Britain",
        "u.k." to "Great Britain",
        "gb" to "Great Britain",
        "united states of america" to "United States",
        "united states" to "United States",
        "u.s.a." to "United States",
        "usa" to "United States",
        "u.s." to "United States",
        "ussr" to "Soviet Union",
        "u.s.s.r." to "Soviet Union",
        "ddr" to "East Germany",
        "uae" to "United Arab Emirates",
        "u.a.e." to "United Arab Emirates",
        "eire" to "Ireland",
        "holland" to "Netherlands",
        "persia" to "Iran",
        "siam" to "Thailand",
        "czech republic" to "Czechia",
    )

    private val WORLD_AND_NUMISMATIC_COUNTRIES: List<String> = listOf(
        "Afghanistan", "Albania", "Algeria", "Ancient Greece", "Andorra", "Angola",
        "Antigua and Barbuda", "Argentina", "Armenia", "Aruba", "Australia", "Austria",
        "Austria-Hungary", "Azerbaijan", "Bahamas", "Bahrain", "Bangladesh", "Barbados",
        "Belarus", "Belgium", "Belize", "Benin", "Bermuda", "Bhutan", "Bolivia",
        "Bosnia and Herzegovina", "Botswana", "Brazil", "British Guiana", "British Honduras",
        "British India", "British North Borneo", "British Virgin Islands", "British West Africa",
        "Brunei", "Bulgaria", "Burkina Faso", "Burma", "Burundi", "Byzantine Empire",
        "Cambodia", "Cameroon", "Canada", "Cape Verde", "Cayman Islands",
        "Central African Republic", "Ceylon", "Chad", "Channel Islands", "Chile", "China",
        "Colombia", "Comoros", "Congo", "Cook Islands", "Costa Rica", "Croatia", "Cuba",
        "Curacao", "Cyprus", "Czechoslovakia", "Czechia", "Denmark", "Djibouti", "Dominica",
        "Dominican Republic", "East Africa", "East Germany", "East Timor", "Ecuador", "Egypt",
        "El Salvador", "Equatorial Guinea", "Eritrea", "Estonia", "Eswatini", "Ethiopia",
        "Falkland Islands", "Faroe Islands", "Fiji", "Finland", "France", "French Guiana",
        "French Indo-China", "French Polynesia", "Gabon", "Gambia", "Georgia", "Germany",
        "Ghana", "Gibraltar", "Great Britain", "Greece", "Greenland", "Grenada", "Guatemala",
        "Guernsey", "Guinea", "Guinea-Bissau", "Guyana", "Haiti", "Honduras", "Hong Kong",
        "Hungary", "Iceland", "India", "Indonesia", "Iran", "Iraq", "Ireland", "Isle of Man",
        "Israel", "Italy", "Ivory Coast", "Jamaica", "Japan", "Jersey", "Jordan", "Kazakhstan",
        "Kenya", "Kiribati", "Kuwait", "Kyrgyzstan", "Laos", "Latvia", "Lebanon", "Lesotho",
        "Liberia", "Libya", "Liechtenstein", "Lithuania", "Luxembourg", "Macau", "Madagascar",
        "Malawi", "Malaya", "Malaysia", "Maldives", "Mali", "Malta", "Marshall Islands",
        "Mauritania", "Mauritius", "Mexico", "Micronesia", "Moldova", "Monaco", "Mongolia",
        "Montenegro", "Montserrat", "Morocco", "Mozambique", "Myanmar", "Namibia", "Nauru",
        "Nepal", "Netherlands", "Netherlands Antilles", "New Caledonia", "New Zealand",
        "Newfoundland", "Nicaragua", "Niger", "Nigeria", "Niue", "North Korea",
        "North Macedonia", "Northern Ireland", "Norway", "Oman", "Ottoman Empire", "Pakistan",
        "Palau", "Palestine", "Panama", "Papua New Guinea", "Paraguay", "Peru", "Philippines",
        "Pitcairn Islands", "Poland", "Portugal", "Prussia", "Puerto Rico", "Qatar", "Rhodesia",
        "Roman Empire", "Romania", "Russia", "Rwanda", "Saint Helena", "Saint Kitts and Nevis",
        "Saint Lucia", "Saint Vincent", "Samoa", "San Marino", "Sao Tome and Principe",
        "Sarawak", "Saudi Arabia", "Senegal", "Serbia", "Seychelles", "Sierra Leone",
        "Singapore", "Slovakia", "Slovenia", "Solomon Islands", "Somalia", "South Africa",
        "South Korea", "South Sudan", "Southern Rhodesia", "Soviet Union", "Spain", "Sri Lanka",
        "Straits Settlements", "Sudan", "Suriname", "Swaziland", "Sweden", "Switzerland",
        "Syria", "Taiwan", "Tajikistan", "Tanzania", "Thailand", "Tibet", "Togo", "Tonga",
        "Trinidad and Tobago", "Tunisia", "Turkey", "Turkmenistan", "Turks and Caicos",
        "Tuvalu", "Uganda", "Ukraine", "United Arab Emirates", "United States", "Uruguay",
        "Uzbekistan", "Vanuatu", "Vatican City", "Venezuela", "Vietnam", "West Germany",
        "Yemen", "Yugoslavia", "Zaire", "Zambia", "Zanzibar", "Zimbabwe",
    )

    private val SORTED_BUILTIN_CANDIDATES: List<Pair<String, String>> = buildList {
        WORLD_AND_NUMISMATIC_COUNTRIES.forEach { add(it to it) }
        ALIASES.forEach { (alias, canonical) -> add(alias to canonical) }
    }.sortedByDescending { it.first.length }

    fun resolve(
        whCountry: String?,
        whDetails: Map<String, String>?,
        payloadCountry: String?,
        payloadAttributes: Map<String, String>?,
        payloadCountryCode: String?,
        title: String,
        knownWarehouseCountries: List<String>,
    ): String {
        val direct = listOf(
            whCountry,
            whDetails?.get("Country"),
            payloadCountry,
            payloadAttributes?.get("Country"),
            payloadCountryCode,
        ).firstNotNullOfOrNull { candidate ->
            candidate?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Various", ignoreCase = true) }
        }
        if (direct != null) return direct

        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) return "Various"
        val candidatesToCheck = listOf(
            trimmedTitle,
            trimmedTitle.replaceFirst(LEADING_YEAR_REGEX, "").trim(),
        ).distinct().filter { it.isNotEmpty() }

        for (text in candidatesToCheck) {
            knownWarehouseCountries.firstOrNull { matchesPrefix(text, it) }?.let { return it }
            SORTED_BUILTIN_CANDIDATES.firstOrNull { (prefix, _) -> matchesPrefix(text, prefix) }?.let { (_, canonical) ->
                return canonical
            }
        }
        return "Various"
    }

    private fun matchesPrefix(text: String, prefix: String): Boolean {
        if (!text.startsWith(prefix, ignoreCase = true)) return false
        if (text.length == prefix.length) return true
        return !text[prefix.length].isLetterOrDigit()
    }
}
