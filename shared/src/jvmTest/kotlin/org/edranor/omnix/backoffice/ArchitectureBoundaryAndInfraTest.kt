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

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.edranor.omnix.backoffice.platform.PlatformCollections
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogEntry
import org.edranor.omnix.backoffice.util.BackofficeLogLevel
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.getOrWarn
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ArchitectureBoundaryAndInfraTest {

    @Serializable
    private data class SamplePayload(
        val name: String = "default",
        val count: Int = 1,
        val note: String? = null,
    )

    @Test
    fun `commonMain has no direct java or javax imports`() {
        val candidates = listOf(
            File("src/commonMain/kotlin"),
            File("shared/src/commonMain/kotlin"),
        )
        val commonMainRoot = candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate commonMain/kotlin directory from ${File("").absolutePath}")

        val offending = mutableListOf<String>()
        val jvmRefRegex = Regex("""\b(java[x]?\.|System\.|Thread\.|Runtime\.)""")
        commonMainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("//") && !trimmed.startsWith("*") && jvmRefRegex.containsMatchIn(trimmed)) {
                        offending += "${file.relativeTo(commonMainRoot).path}:${idx + 1}: $trimmed"
                    }
                }
            }

        assertTrue(
            offending.isEmpty(),
            "commonMain must not reference JVM-only java.*/javax.*/System.*/Thread.*/Runtime.* APIs:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `BackofficeJson presets preserve expected serialization flags`() {
        val decoded = BackofficeJson.Default.decodeFromString(
            SamplePayload.serializer(),
            """{"name":"amber","unknownField":123}""",
        )
        assertEquals(SamplePayload(name = "amber", count = 1, note = null), decoded)

        val encodedDefault = BackofficeJson.Default.encodeToString(SamplePayload.serializer(), SamplePayload())
        assertTrue(encodedDefault.contains(""""count":1"""))

        val encodedPretty = BackofficeJson.Pretty.encodeToString(SamplePayload.serializer(), SamplePayload())
        assertTrue(encodedPretty.contains("\n"))
        assertTrue(!encodedPretty.contains(""""note":null"""))
    }

    @Test
    fun `BackofficeLogger installDefaultConsoleSinkIfUnset preserves existing test listener`() {
        val original = BackofficeLogger.listener
        try {
            val captured = mutableListOf<BackofficeLogEntry>()
            val testSink: (BackofficeLogEntry) -> Unit = { captured += it }
            BackofficeLogger.listener = testSink

            BackofficeLogger.installDefaultConsoleSinkIfUnset()
            assertSame(testSink, BackofficeLogger.listener)

            BackofficeLogger.listener = null
            BackofficeLogger.installDefaultConsoleSinkIfUnset()
            assertNotNull(BackofficeLogger.listener)
        } finally {
            BackofficeLogger.listener = original
        }
    }

    @Test
    fun `KmpPlatformSupport primitives behave consistently`() {
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            PlatformCrypto.sha256Hex("hello"),
        )
        assertEquals(16, PlatformCrypto.secureRandomBytes(16).size)

        val epochMs = PlatformTime.currentEpochMillis()
        assertTrue(epochMs > 1_700_000_000_000L, "Expected positive modern epoch millis, got $epochMs")
        assertTrue(PlatformTime.formatEpochMillisIso(epochMs).contains("T"))

        val userHome = PlatformFiles.userHomePath()
        assertEquals(userHome, org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath("~"))
        assertEquals("$userHome/docs", org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath("~/docs"))

        val iso = PlatformTime.currentIsoTimestamp()
        assertTrue(iso.contains("T"))
        assertEquals(10, PlatformTime.currentLocalDateIso().length)
        assertEquals("2026-01-15", PlatformTime.addDaysToLocalDateIso("2026-01-10", 5))
        assertEquals(5L, PlatformTime.daysBetweenLocalDates("2026-01-10", "2026-01-15"))

        val map = PlatformCollections.createConcurrentMap<String, Int>()
        map["a"] = 1
        assertEquals(1, map["a"])

        val set = PlatformCollections.createConcurrentSet<String>()
        assertTrue(set.add("item_1"))
        assertTrue("item_1" in set)

        val hex = PlatformCrypto.randomHexId(10)
        assertEquals(10, hex.length)
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })

        val lock = org.edranor.omnix.backoffice.platform.PlatformLock()
        assertEquals(42, lock.withLock { 42 })

        assertEquals(
            "Coins+%26+Stamps",
            org.edranor.omnix.backoffice.platform.PlatformUrl.encodeQueryComponent("Coins & Stamps"),
        )

        val temp = PlatformFiles.createTempFile("omnix-kmp-test-", ".txt")
        try {
            PlatformFiles.writeText(temp, "ok")
            assertTrue(PlatformFiles.exists(temp))
            assertTrue(PlatformFiles.isFile(temp))
            assertEquals("ok", PlatformFiles.readText(temp))
        } finally {
            File(temp).delete()
        }
    }

    @Test
    fun `runCatchingNonFatal logs non-fatal exceptions and rethrows CancellationException`() {
        val original = BackofficeLogger.listener
        val captured = mutableListOf<BackofficeLogEntry>()
        try {
            BackofficeLogger.listener = { captured += it }

            val fallback = runCatchingNonFatal("TestSync", "Simulated warehouse read failure", "fallback") {
                throw IllegalStateException("disk busy")
            }
            assertEquals("fallback", fallback)
            assertEquals(1, captured.size)
            assertEquals(BackofficeLogLevel.WARN, captured.first().level)
            assertEquals("TestSync", captured.first().tag)
            assertTrue(captured.first().message.contains("Simulated warehouse read failure"))
            assertTrue(captured.first().message.contains("disk busy"))

            assertFailsWith<CancellationException> {
                runCatchingNonFatal("TestSync", "Cancelled operation", Unit) {
                    throw CancellationException("job cancelled")
                }
            }
            assertEquals(1, captured.size, "CancellationException must be rethrown without logging as a warning")
        } finally {
            BackofficeLogger.listener = original
        }
    }

    @Test
    fun `core sync backup and storage pipelines have no silent catch blocks`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val corePipelineFiles = listOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontCatalogSyncService.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontMasterMirrorService.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontSyncOrchestrator.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontEventProcessor.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/ListingLifecycleCoordinator.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/UnifiedOrderAggregator.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/data/BackofficeRepository.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/database/BackofficeDatabaseManager.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/WarehouseDatabaseLocator.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/WarehouseRowMapper.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/SqliteWarehouseGateway.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/WarehouseImageLoader.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/SqliteDatabaseBackupManager.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/BackofficeSecretVault.jvm.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/export/ShopDataExporter.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/FulfillmentViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/FulfillmentDocumentCoordinator.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/reports/ReportsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/StorefrontCmsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SettingsBackupVaultCoordinator.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SettingsDriftAndArchiveCoordinator.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/database/BackofficeDatabaseFactory.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/AutostartManager.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/PlatformFilePicker.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/KmpPlatformSupport.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/FilesystemPermissionHardener.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/PdfDocumentSupport.jvm.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/util/QrCodeGenerator.jvm.kt",
        )

        val silentCatchRegex = Regex("""catch\s*\(\s*_\s*:\s*(Exception|Throwable)\s*\)""")
        val offending = mutableListOf<String>()

        for (relPath in corePipelineFiles) {
            val file = File(sharedRoot, relPath)
            assertTrue(file.exists(), "Expected core pipeline file to exist: ${file.path}")
            file.readLines().forEachIndexed { idx, line ->
                if (silentCatchRegex.containsMatchIn(line)) {
                    offending += "$relPath:${idx + 1}: ${line.trim()}"
                }
            }
        }

        assertTrue(
            offending.isEmpty(),
            "Core sync/backup/storage pipelines must log failures via BackofficeLogger / runCatchingNonFatal instead of silent catch blocks:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `SqliteDatabaseBackupManager avoids runBlocking and synchronized in suspend paths`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val backupMgr = File(sharedRoot, "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/SqliteDatabaseBackupManager.jvm.kt")
        assertTrue(backupMgr.exists())
        val text = backupMgr.readText()
        assertTrue(!text.contains("runBlocking"), "SqliteDatabaseBackupManager must not use runBlocking")
        assertTrue(text.contains("backupMutex.withLock"), "SqliteDatabaseBackupManager must serialize suspend backup/restore via Mutex")
    }

    @Test
    fun `lifecycle status enums normalize wire and legacy values consistently`() {
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.ERROR,
            org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.normalizeRemote("ACTIVE", hasNoImages = true),
        )
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.RESERVED,
            org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.normalizeRemote("reserved", hasNoImages = false),
        )
        assertTrue(org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.ACTIVE.isLiveOnStorefront)
        assertTrue(org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.RESERVED.isLiveOnStorefront)

        assertTrue(org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.FOR_SALE_VALIDATION.isForSaleLike)
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.FOR_SALE_INVALID,
            org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.FOR_SALE_VALIDATION.normalized(),
        )
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.CustomerStatus.BLOCKED,
            org.edranor.omnix.backoffice.storefront.domain.CustomerStatus.fromRaw("blocked"),
        )
        assertEquals(
            listOf("ACTIVE", "NEEDS_DISPATCH", "DISPATCHED", "ALL"),
            org.edranor.omnix.backoffice.ui.fulfillment.ReservationFilterKey.entries.map { it.name },
        )
        assertEquals(
            listOf("ALL", "UNREAD", "REPLIED", "RESERVED", "CLOSED"),
            org.edranor.omnix.backoffice.ui.fulfillment.InquiryFilterKey.entries.map { it.name },
        )
    }

    @Test
    fun `production code uses typed status enums instead of raw status literals`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val statusLiterals = listOf(
            """"PAID_SOLD"""",
            """"PENDING_PAYMENT"""",
            """"FOR_SALE"""",
            """"FOR_SALE_INVALID"""",
            """"ACTIVE"""",
            """"RESERVED"""",
            """"SOLD"""",
            """"ENDED"""",
            """"UNREAD"""",
            """"REPLIED"""",
        )

        val offending = mutableListOf<String>()
        sharedRoot.walkTopDown()
            .filter {
                it.isFile &&
                    it.extension == "kt" &&
                    !it.path.contains("Test") &&
                    !it.name.endsWith("Models.kt") &&
                    !it.name.endsWith("StatusModels.kt")
            }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                        statusLiterals.firstOrNull { trimmed.contains(it) }?.let { hit ->
                            offending += "${file.relativeTo(sharedRoot).path}:${idx + 1}: [$hit] $trimmed"
                        }
                    }
                }
            }

        assertTrue(
            offending.isEmpty(),
            "Production code should reference typed status enums instead of raw string literals:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `commonMain avoids cancellation-swallowing raw runCatching blocks`() {
        val sharedRoot = listOf(File("src/commonMain/kotlin"), File("shared/src/commonMain/kotlin"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate commonMain/kotlin")

        val rawRunCatchingRegex = Regex("""\brunCatching\s*\{""")
        val offending = mutableListOf<String>()
        sharedRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("//") && !trimmed.startsWith("*") && rawRunCatchingRegex.containsMatchIn(trimmed)) {
                        offending += "${file.relativeTo(sharedRoot).path}:${idx + 1}: $trimmed"
                    }
                }
            }

        assertTrue(
            offending.isEmpty(),
            "Use runCatchingNonFatal (which rethrows CancellationException) instead of raw runCatching in commonMain:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `loadInventoryImageBitmapNonFatal rethrows CancellationException and logs non-fatal errors`() =
        kotlinx.coroutines.test.runTest {
            assertFailsWith<CancellationException> {
                org.edranor.omnix.backoffice.ui.listings.loadInventoryImageBitmapNonFatal(
                    tag = "TestTag",
                    hash = "hash_cancel",
                ) {
                    throw CancellationException("cancelled")
                }
            }

            val originalListener = BackofficeLogger.listener
            val logged = mutableListOf<BackofficeLogEntry>()
            try {
                BackofficeLogger.listener = { logged += it }
                val res = org.edranor.omnix.backoffice.ui.listings.loadInventoryImageBitmapNonFatal(
                    tag = "TestTag",
                    hash = "hash_fail",
                ) {
                    throw IllegalStateException("disk read error")
                }
                assertEquals(null, res)
                assertTrue(
                    logged.any { it.level == BackofficeLogLevel.WARN && it.tag == "TestTag" && it.message.contains("hash_fail") },
                    "Expected warning log entry for non-fatal image load failure, got: $logged",
                )
            } finally {
                BackofficeLogger.listener = originalListener
            }
        }

    @Test
    fun `Result getOrWarn logs non-fatal failures and rethrows CancellationException`() {
        val originalListener = BackofficeLogger.listener
        val logged = mutableListOf<BackofficeLogEntry>()
        try {
            BackofficeLogger.listener = { logged += it }

            val ok = Result.success("value").getOrWarn("TestTag", "Should not warn")
            assertEquals("value", ok)
            assertTrue(logged.isEmpty(), "Expected no logs on Result.success, got: $logged")

            val failed = Result.failure<String>(IllegalStateException("network timeout"))
                .getOrWarn("TestTag", "Fetch failed")
            assertEquals(null, failed)
            assertTrue(
                logged.any {
                    it.level == BackofficeLogLevel.WARN &&
                        it.tag == "TestTag" &&
                        it.message.contains("Fetch failed") &&
                        it.message.contains("network timeout")
                },
                "Expected WARN log entry for Result.failure, got: $logged",
            )

            assertFailsWith<CancellationException> {
                Result.failure<String>(CancellationException("job cancelled"))
                    .getOrWarn("TestTag", "Should rethrow cancellation")
            }
        } finally {
            BackofficeLogger.listener = originalListener
        }
    }

    @Test
    fun `production code avoids silent Result getOrNull calls outside BackofficeLogger`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")
        val repoRoot = sharedRoot.parentFile?.parentFile
        val sourceDirs = listOfNotNull(
            File(sharedRoot, "commonMain"),
            File(sharedRoot, "jvmMain"),
            repoRoot?.let { File(it, "desktopApp/src/main") }?.takeIf { it.exists() && it.isDirectory },
        )

        val offending = mutableListOf<String>()
        val getOrNullRegex = Regex("""\.getOrNull\(\)""")
        sourceDirs.forEach { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.name != "BackofficeLogger.kt" }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("//") && !trimmed.startsWith("*") && getOrNullRegex.containsMatchIn(trimmed)) {
                            offending += "${file.path}:${idx + 1}: $trimmed"
                        }
                    }
                }
        }

        assertTrue(
            offending.isEmpty(),
            "Use Result.getOrWarn(...) or Result.getOrThrow() inside checked isSuccess branches instead of silent .getOrNull():\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `production functions stay below 10 parameters using parameter objects`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val funSigRegex = Regex("""(?:^|\n)\s*(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:private|internal|public|override|suspend|actual|expect)\s+)*fun\s+([A-Za-z0-9_]+)\s*\(([^)]+)\)""")
        val offending = mutableListOf<String>()

        listOf("commonMain", "jvmMain").forEach { sourceSet ->
            File(sharedRoot, sourceSet).walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val text = file.readText()
                    funSigRegex.findAll(text).forEach { match ->
                        val name = match.groupValues[1]
                        val params = match.groupValues[2]
                        var depth = 0
                        var commas = 0
                        for (ch in params) {
                            when (ch) {
                                '(', '<', '[' -> depth++
                                ')', '>', ']' -> depth--
                                ',' -> if (depth == 0) commas++
                            }
                        }
                        val paramCount = commas + 1
                        if (paramCount >= 10) {
                            val line = text.substring(0, match.range.first).count { it == '\n' } + 1
                            offending += "${file.relativeTo(sharedRoot).path}:$line fun $name ($paramCount params)"
                        }
                    }
                }
        }

        assertTrue(
            offending.isEmpty(),
            "Functions with >= 10 parameters should use a parameter object:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `StorefrontSyncOrchestrator avoids middle-man pass-through wrappers`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")
        val orchestratorFile = File(
            sharedRoot,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontSyncOrchestrator.kt",
        )
        assertTrue(orchestratorFile.exists())
        val text = orchestratorFile.readText()
        val removedPassThroughs = listOf(
            "refreshCustomers",
            "refreshOrders",
            "extractCmsImageHashes",
            "pullStorefrontConfigIfNeeded",
            "drainHoldingQueue",
            "pollSyncUpdates",
            "reconcileCatalog",
            "propagateWarehouseRevisions",
            "publishStagedWarehouseItems",
            "isConnectivityFailure",
        )
        val offending = removedPassThroughs.filter { name ->
            Regex("""fun\s+$name\s*\(""").containsMatchIn(text)
        }
        assertTrue(
            offending.isEmpty(),
            "StorefrontSyncOrchestrator should not reintroduce pass-through wrappers: ${offending.joinToString()}",
        )
    }

    @Test
    fun `BackofficeRepository has no unused-parameter suppressions and entry points stay concise`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")
        val repoRoot = sharedRoot.parentFile?.parentFile

        val repoFile = File(sharedRoot, "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/data/BackofficeRepository.kt")
        assertTrue(repoFile.exists())
        assertTrue(
            !repoFile.readText().contains("UNUSED_PARAMETER"),
            "BackofficeRepository should not retain dead parameters with @Suppress(\"UNUSED_PARAMETER\")",
        )

        val bulkPublishFile = File(sharedRoot, "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/BulkPublishDialog.kt")
        assertTrue(bulkPublishFile.exists())
        val bulkLines = bulkPublishFile.readLines()
        val bulkStart = bulkLines.indexOfFirst { it.contains("fun BulkPublishDialog(") }
        val previewStart = bulkLines.indexOfFirst { it.contains("fun BulkPublishItemsPreview(") }
        assertTrue(bulkStart >= 0 && previewStart > bulkStart)
        assertTrue(
            previewStart - bulkStart < 130,
            "BulkPublishDialog should remain concise (<130 lines), was ${previewStart - bulkStart}",
        )

        val desktopMain = repoRoot?.let { File(it, "desktopApp/src/main/kotlin/org/edranor/omnix/backoffice/Main.kt") }
        if (desktopMain != null && desktopMain.exists()) {
            val mainLines = desktopMain.readLines()
            val mainStart = mainLines.indexOfFirst { it.startsWith("fun main(") }
            val mainEnd = (mainStart + 1 until mainLines.size).firstOrNull { mainLines[it] == "}" } ?: -1
            assertTrue(mainStart >= 0 && mainEnd > mainStart)
            assertTrue(
                mainEnd - mainStart + 1 < 40,
                "Desktop main() entry point should remain concise (<40 lines), was ${mainEnd - mainStart + 1}",
            )
        }
    }

    @Test
    fun `ui layer has zero direct SQLDelight database model imports`() {
        val uiRoot = listOf(
            File("src/commonMain/kotlin/org/edranor/omnix/backoffice/ui"),
            File("shared/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui"),
        ).firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate commonMain ui directory from ${File("").absolutePath}")

        val offending = mutableListOf<String>()
        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("//") && !trimmed.startsWith("*") &&
                        trimmed.contains("org.edranor.omnix.backoffice.database.")
                    ) {
                        offending += "${file.relativeTo(uiRoot).path}:${idx + 1}: $trimmed"
                    }
                }
            }

        assertTrue(
            offending.isEmpty(),
            "UI files must use pure domain models instead of SQLDelight generated database rows:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `runtime storefront and BackofficeAppSession have zero Compose imports`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val targets = listOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/runtime",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/BackofficeAppSession.kt",
        )
        val offending = mutableListOf<String>()
        targets.forEach { rel ->
            val targetFile = File(sharedRoot, rel)
            if (targetFile.exists()) {
                val files = if (targetFile.isDirectory) {
                    targetFile.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
                } else {
                    listOf(targetFile)
                }
                files.forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        val trimmed = line.trim()
                        if (trimmed.startsWith("import androidx.compose.")) {
                            offending += "${file.relativeTo(sharedRoot).path}:${idx + 1}: $trimmed"
                        }
                    }
                }
            }
        }

        assertTrue(
            offending.isEmpty(),
            "Headless engine, runtime, and BackofficeAppSession must not depend on Compose:\n${offending.joinToString("\n")}",
        )
    }
}
