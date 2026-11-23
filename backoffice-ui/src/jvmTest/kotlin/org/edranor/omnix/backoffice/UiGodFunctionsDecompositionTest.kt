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

package org.edranor.omnix.backoffice

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class UiGodFunctionsDecompositionTest {

    @Test
    fun `All decomposed Compose UI functions stay below 200-line budget`() {
        val uiSrcRoot = File("src").takeIf { it.exists() } ?: File("backoffice-ui/src")
        val budgets = listOf(
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/CmsContentPagesTab.kt", "internal fun ContentPagesTab(", 80),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/ReservationOrderGroupRow.kt", "internal fun ReservationOrderGroupRow(", 90),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/ReservationOrderGroupRow.kt", "private fun ReservationOrderExpandedDrawer(", 80),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/FulfillmentScreen.kt", "fun FulfillmentScreen(", 80),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SalesChannelsAndPoliciesTabs.kt", "internal fun PublishingPoliciesTab(", 100),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SalesChannelsAndPoliciesTabs.kt", "internal fun PluginsConfigurationSection(", 90),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsTables.kt", "internal fun HistoricalTable(", 90),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/components/HealthIndicatorBar.kt", "private fun StorefrontPulseDrawer(", 90),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/PrintersAndTemplatesTabs.kt", "internal fun PrintersHardwareTab(", 120),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/customers/CustomersScreen.kt", "fun CustomersScreen(", 60),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/InventoryImageLightboxDialog.kt", "internal fun InventoryImageLightboxDialog(", 120),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/InquiriesInboxTab.kt", "internal fun InquiriesInboxTab(", 100),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/TemplatesLayoutTab.kt", "internal fun TemplatesLayoutTab(", 120),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/ConnectivitySettingsTab.kt", "private fun StorefrontCloudSyncSection(", 120),
        )

        for ((relPath, signaturePrefix, maxLines) in budgets) {
            val lines = File(uiSrcRoot, relPath).readLines()
            val startIdx = lines.indexOfFirst { it.trimStart().startsWith(signaturePrefix) }
            assertTrue(startIdx >= 0, "Could not locate '$signaturePrefix' in $relPath")
            val indent = lines[startIdx].takeWhile { it == ' ' }
            val endIdx = (startIdx + 1 until lines.size).firstOrNull { lines[it] == "$indent}" }
                ?: (lines.size - 1)
            val fnLines = endIdx - startIdx + 1
            assertTrue(
                fnLines <= maxLines,
                "Expected $signaturePrefix in $relPath <= $maxLines lines, but was $fnLines",
            )
        }
    }

    @Test
    fun `No production Composable function in backoffice-ui exceeds 200 lines`() {
        val uiSrcRoot = File("src").takeIf { it.exists() } ?: File("backoffice-ui/src")
        val funRegex = Regex("""^(\s*)(?:(?:public|private|internal|protected|override|inline)\s+)*fun\s+(?:<[^>]+>\s+)?([A-Za-z0-9_.`]+)\s*\(""")
        val offenders = mutableListOf<String>()

        uiSrcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && !it.path.contains("Test") }
            .forEach { file ->
                val lines = file.readLines()
                for (i in lines.indices) {
                    val match = funRegex.find(lines[i]) ?: continue
                    val preceding = lines.subList(maxOf(0, i - 4), i).joinToString("\n")
                    if (!preceding.contains("@Composable")) continue
                    val indent = match.groupValues[1]
                    val name = match.groupValues[2]
                    val sigEnd = (i until minOf(i + 20, lines.size)).firstOrNull { lines[it].contains("{") } ?: continue
                    val endIdx = (sigEnd + 1 until lines.size).firstOrNull { lines[it] == "$indent}" } ?: continue
                    val fnLines = endIdx - i + 1
                    if (fnLines >= 200) {
                        offenders.add("${file.name}:${i + 1} $name ($fnLines lines)")
                    }
                }
            }

        assertTrue(
            offenders.isEmpty(),
            "Found @Composable functions >= 200 lines:\n${offenders.joinToString("\n")}",
        )
    }
}
