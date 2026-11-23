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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.edranor.omnix.backoffice.storefront.data.toDomain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveInquiry
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingImageHash
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.PaymentMethod
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.applyInquiryFilter
import org.edranor.omnix.backoffice.ui.fulfillment.applyReservationFilter
import org.edranor.omnix.backoffice.ui.fulfillment.applyReservationGroupFilter
import org.edranor.omnix.backoffice.ui.fulfillment.buildReservationGroups
import org.edranor.omnix.backoffice.ui.fulfillment.isReservationDispatched
import org.edranor.omnix.backoffice.ui.fulfillment.reservationItemSequenceIndex
import org.edranor.omnix.backoffice.ui.fulfillment.reservationStatus
import org.edranor.omnix.backoffice.ui.fulfillment.resolveOrderReference
import org.edranor.omnix.backoffice.ui.fulfillment.resolvedDeliveryMethod
import org.edranor.omnix.backoffice.ui.settings.SaveConnectivitySettingsParams
import org.edranor.omnix.backoffice.ui.settings.SaveTemplateSettingsParams
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel
import org.edranor.omnix.backoffice.ui.settings.toTemplateDraft
import org.edranor.omnix.backoffice.ui.settings.buildPulsePairingUri
import org.edranor.omnix.backoffice.ui.settings.formatBackupEpoch
import org.edranor.omnix.backoffice.ui.settings.formatKeyFingerprint
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
import org.edranor.omnix.backoffice.warehouse.isValidImageMagic
import org.edranor.omnix.backoffice.warehouse.readConfinedImageFile
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DecompositionRegressionTest : DecompositionRegressionTestBase() {

    @Test
    fun `AuditAndSettingsScreen extracted helpers preserve formatting and URI encoding`() {
        assertNull(formatKeyFingerprint("short"))
        assertEquals("omnix_sk_…abcdef", formatKeyFingerprint("omnix_sk_1234567890abcdef"))
        assertEquals("omnix_pk_…654321", formatKeyFingerprint("omnix_pk_abcdef12345654321"))

        val uri = buildPulsePairingUri(
            name = "Sample Coin Shop",
            url = "https://store.example.com/",
            token = "omnix_pk_test123",
        )
        assertTrue(uri.startsWith("omnixpulse://pair?v=1&"))
        assertTrue(uri.contains("name=Sample+Coin+Shop"))
        assertTrue(uri.contains("url=https%3A%2F%2Fstore.example.com"))
        assertTrue(uri.contains("token=omnix_pk_test123"))

        val formattedEpoch = formatBackupEpoch(1_700_000_000_000L)
        assertTrue(formattedEpoch.matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}""")))
    }

    @Test
    fun `SettingsViewModel delegates to templates print drift and backup coordinators`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        val orchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = warehouseGateway,
            scope = testScope,
        )
        val vm = SettingsViewModel(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            orchestrator = orchestrator,
            scope = testScope,
        )
        // Allow SettingsViewModel.init async warehouse availability probe on Dispatchers.IO to settle
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.delay(100)
        }

        vm.savePrinterSettings(
            documentPrinter = "HP_LaserJet",
            labelPrinter = "Zebra_ZD420",
            invoicePrinter = "Office_A4",
            outputMode = "DIRECT",
        )
        assertEquals("HP_LaserJet", vm.printersAndTemplatesState.value.documentPrinter)
        assertEquals("Zebra_ZD420", vm.printersAndTemplatesState.value.labelPrinter)
        assertEquals("Office_A4", vm.printersAndTemplatesState.value.printerInvoice)
        assertEquals("DIRECT", vm.printersAndTemplatesState.value.printOutputMode)
        assertEquals("HP_LaserJet", repository.getSetting("printer_document"))

        val connectivityBeforePolicy = vm.connectivityState.value
        val backupBeforePolicy = vm.backupVaultState.value
        vm.setShowSoldListingsTab(true)
        assertTrue(vm.policiesState.value.showSoldListingsTab)
        assertEquals(connectivityBeforePolicy, vm.connectivityState.value)
        assertEquals(backupBeforePolicy, vm.backupVaultState.value)

        vm.saveInvoiceSettings(
            org.edranor.omnix.backoffice.ui.settings.SaveInvoiceSettingsParams(
                prefix = "INV-2026-",
                dueDaysText = "14",
                vatNumber = "GB123456789",
                bankName = "Barclays",
                accountName = "Coins Ltd",
                sortCode = "20-00-00",
                accountNumber = "87654321",
                iban = "GB29BARC",
                footerNote = "Prompt payment appreciated",
            ),
        )
        assertEquals("INV-2026-", vm.printersAndTemplatesState.value.invoicePrefix)
        assertEquals(14, vm.printersAndTemplatesState.value.invoiceDueDays)
        assertEquals("GB123456789", repository.getSetting("invoice_vat_number"))

        vm.openEncryptionSetupPrompt()
        assertTrue(vm.backupVaultState.value.showEncryptionSetupPrompt)
        assertTrue(vm.backupVaultState.value.suggestedRecoveryPassphrase.isNotBlank())
        vm.dismissEncryptionSetupPrompt()
        assertFalse(vm.backupVaultState.value.showEncryptionSetupPrompt)

        assertEquals(
            "/backups/archive.omnixbak",
            vm.backupVaultCoordinator.ensureOmnixBakExtension("/backups/archive.db"),
        )
        assertEquals(
            "/backups/suite.omnixbak",
            vm.backupVaultCoordinator.ensureOmnixBakExtension("/backups/suite.zip"),
        )
        testJob.cancelAndJoin()
    }

    @Test
    fun `StorefrontSyncOrchestrator delegates to masterMirrorService eventProcessor and catalogSyncService`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        val orchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = warehouseGateway,
            scope = testScope,
        )

        val config = StorefrontConfigPayload(
            branding = StorefrontBranding(
                storeName = "Omnix Store",
                logoImageHash = "/api/v1/images/abcdef0123456789abcdef?v=1",
                heroBannerImageHash = "1234567890abcdef123456",
            ),
            aboutPage = StorefrontAboutPage(
                bodyMarkdown = "Welcome! ![Banner](/api/v1/images/fedcba9876543210fedcba)",
            ),
            termsPage = StorefrontTermsPage(),
            contactPage = StorefrontContactPage(),
        )
        val hashes = orchestrator.masterMirrorService.extractCmsImageHashes(config)
        assertEquals(
            setOf("abcdef0123456789abcdef", "1234567890abcdef123456", "fedcba9876543210fedcba"),
            hashes,
        )

        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("java.net.ConnectException: Connection refused"))
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("SocketTimeoutException: Read timed out"))
        assertFalse(orchestrator.catalogSyncService.isConnectivityFailure("HTTP 400: Invalid price"))

        repository.saveListing(
            inventoryItemId = "item_99",
            storefrontListingId = "sf_99",
            sku = "COIN-0099",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 120.0,
            listingTitleOverride = "1887 Sovereign",
            payloadJson = "{}",
        )
        val label = orchestrator.eventProcessor.resolveHumanItemLabel(
            inventoryItemId = "item_99",
            payloadJson = null,
            sku = null,
        )
        assertTrue(label.contains("1887 Sovereign") || label.contains("COIN-0099"))
        testJob.cancelAndJoin()
    }

    @Test
    fun `SqliteWarehouseGateway delegates to locator imageLoader and rowMapper`() = runTest {
        val usedNames = mutableSetOf<String>()
        assertEquals("coins.db", warehouseGateway.locator.deduplicateSnapshotName("coins.db", usedNames))
        assertEquals("coins_2.db", warehouseGateway.locator.deduplicateSnapshotName("coins.db", usedNames))
        assertEquals("coins_3.db", warehouseGateway.locator.deduplicateSnapshotName("coins.db", usedNames))

        assertEquals(20261117, warehouseGateway.locator.parseDateNum("2026-11-17T10:15:00Z"))
        assertNull(warehouseGateway.locator.parseDateNum("invalid-date"))

        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        assertTrue(isValidImageMagic(jpegBytes))
        assertFalse(isValidImageMagic(byteArrayOf(0x00, 0x01, 0x02, 0x03)))

        val imgFile = File(tempDir, "coin_photo.jpg")
        imgFile.writeBytes(jpegBytes)
        val loadedBytes = readConfinedImageFile(tempWhDb, "coin_photo.jpg")
        assertNotNull(loadedBytes)
        assertEquals(jpegBytes.toList(), loadedBytes.toList())
        assertNull(readConfinedImageFile(tempWhDb, "../outside.jpg"))

        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            val createdId = warehouseGateway.rowMapper.resolveOrCreateCountryId(conn, "United Kingdom")
            assertEquals("co_united_kingdom", createdId)
            val resolvedAgain = warehouseGateway.rowMapper.resolveOrCreateCountryId(conn, "united kingdom")
            assertEquals(createdId, resolvedAgain)
        }
    }

    @Test
    fun `FulfillmentViewModel delegates to FulfillmentModelsAndFilters and FulfillmentDocumentCoordinator`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        repository.setSetting("storefront_name", "Sample Coin Shop")
        repository.setSetting("packing_slip_header", "Sample Coin Shop")

        val res1 = Storefront_reservation(
            reservation_id = "res_ord100",
            inventory_item_id = "inv_1",
            storefront_listing_id = "sf_1",
            sku = "COIN-0001",
            item_title = "1887 Victoria Crown",
            buyer_name = "Alice Collector",
            buyer_email = "alice@example.com",
            buyer_postal_address = "10 High St\nLondon",
            payment_method = "CHEQUE",
            agreed_price = 125.0,
            postage_amount = 4.5,
            currency = "GBP",
            payment_reference = "ORD-2026-0100",
            status = "PENDING_PAYMENT",
            reserved_at = "2026-11-17T09:00:00Z",
            hold_expires_at = "2026-11-24T09:00:00Z",
            completed_at = null,
            notes = "First item",
            source_inquiry_id = null,
            dispatched_at = null,
            tracking_number = null,
            tracking_carrier = null,
            delivery_method = "Royal Mail Tracked",
        )
        val res2 = res1.copy(
            reservation_id = "res_ord100_2",
            inventory_item_id = "inv_2",
            sku = "COIN-0002",
            item_title = "1889 Victoria Double Florin",
            agreed_price = 75.0,
            postage_amount = 0.0,
        )

        val res1Domain = res1.toDomain()
        val res2Domain = res2.toDomain()
        assertEquals("ORD-2026-0100", resolveOrderReference(res1Domain))
        assertEquals(1, reservationItemSequenceIndex("res_ord100"))
        assertEquals(2, reservationItemSequenceIndex("res_ord100_2"))

        val groups = buildReservationGroups(listOf(res2Domain, res1Domain))
        assertEquals(1, groups.size)
        val grp = groups.first()
        assertTrue(grp.isBasketOrder)
        assertEquals(2, grp.itemCount)
        assertEquals(200.0, grp.itemsSubtotal, 0.001)
        assertEquals(4.5, grp.postageAmount, 0.001)
        assertEquals(204.5, grp.totalAmount, 0.001)

        assertEquals(1, applyReservationGroupFilter(groups, "ACTIVE", "Alice").size)
        assertEquals(0, applyReservationGroupFilter(groups, "DISPATCHED", "Alice").size)
        assertEquals(2, applyReservationFilter(listOf(res1Domain, res2Domain), "ACTIVE", "COIN-000").size)

        val inq = Storefront_inquiry(
            inquiry_id = "inq_1",
            inventory_item_id = "inv_3",
            sku = "COIN-0003",
            item_title = "1902 Crown",
            channel = "showcase",
            sender_name = "Bob Buyer",
            sender_email = "bob@example.com",
            message = "Is the rim free of knocks?",
            status = "UNREAD",
            seller_reply_notes = null,
            received_at = "2026-11-17T10:00:00Z",
            updated_at = "2026-11-17T10:00:00Z",
        )
        val inqDomain = inq.toDomain()
        assertEquals(1, applyInquiryFilter(listOf(inqDomain), "UNREAD", "rim", emptyList()).size)

        val vm = FulfillmentViewModel(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            scope = testScope,
        )
        val slip = vm.documentCoordinator.buildOrderSlipData(
            reservation = res1Domain,
            relatedReservations = listOf(res1Domain, res2Domain),
            lineItems = listOf(
                OrderSlipLineItem(sku = res1.sku, title = res1.item_title, price = res1.agreed_price),
                OrderSlipLineItem(sku = res2.sku, title = res2.item_title, price = res2.agreed_price),
            ),
            totalPostage = 4.5,
            orderRef = "ORD-2026-0100",
            isPaid = false,
            deliveryMethod = "Royal Mail Tracked",
        )
        assertEquals("Sample Coin Shop", slip.storeName)
        assertEquals(200.0, slip.agreedPrice, 0.001)
        assertEquals(4.5, slip.postageAmount, 0.001)

        val mailto = vm.buildEnquiryMailtoUrl(
            recipientEmail = "bob@example.com",
            senderName = "Bob Buyer",
            sku = "COIN-0003",
            itemTitle = "1902 Crown",
        )
        assertTrue(mailto.startsWith("mailto:bob@example.com?subject="))
        assertTrue(mailto.contains("COIN-0003"))
        assertEquals("COIN-0003", vm.documentCoordinator.resolveInquiryDisplayRef(inqDomain))

        // Verify loadData() immediately populates orders from local SQLite mirror without network round-trip
        repository.setSetting("storefront_url", "https://remote-storefront.example.com")
        repository.upsertStorefrontOrders(
            listOf(
                StorefrontOrderDto(
                    id = "ord_fast_1",
                    orderNumber = "ORD-2026-0999",
                    customerId = "cust_1",
                    customerEmail = "fast@example.com",
                    customerName = "Fast Buyer",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 55.0,
                    shippingOptionId = "std",
                    shippingLabel = "Tracked",
                    shippingAmount = 3.5,
                    totalAmount = 58.5,
                    currency = "GBP",
                    createdAt = "2026-11-18T12:00:00Z",
                    updatedAt = "2026-11-18T12:00:00Z",
                    items = listOf(
                        StorefrontOrderItemDto(
                            id = "oi_1",
                            orderId = "ord_fast_1",
                            inventoryItemId = "inv_fast_1",
                            listingId = "sf_fast_1",
                            sku = "COIN-0999",
                            title = "1893 Crown",
                            price = 55.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )
        vm.loadData()
        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.reservationGroups.any { it.orderRef == "ORD-2026-0999" })
        testJob.cancelAndJoin()
    }

    @Test
    fun `decomposed BackofficeRepository stores preserve settings, CMS mirror, and customer-order behavior`() {
        repository.setSetting("storefront_name", "Decomposed Coins")
        assertEquals("Decomposed Coins", repository.getStringSetting("storefront_name"))

        val updatedCfg = repository.updateStorefrontConfigSnapshot { cfg ->
            cfg.copy(branding = cfg.branding.copy(storeName = "Decomposed Coins"))
        }
        assertEquals("Decomposed Coins", updatedCfg.branding.storeName)
        assertTrue(repository.hasStorefrontConfigSnapshot())
        assertEquals("Decomposed Coins", repository.getStorefrontConfigSnapshot()?.branding?.storeName)

        repository.saveCmsAsset(hash = "abc123", contentType = "image/png", data = byteArrayOf(1, 2, 3))
        assertEquals(1L, repository.countCmsAssets())
        assertEquals(listOf(1.toByte(), 2.toByte(), 3.toByte()), repository.getCmsAssetBytes("abc123")?.toList())

        repository.upsertStorefrontCustomers(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto(
                    id = "cust_1",
                    email = "Buyer@Example.com",
                    name = "Buyer One",
                ),
            ),
        )
        assertEquals(1L, repository.countStorefrontCustomers())
        assertEquals("buyer@example.com", repository.getAllStorefrontCustomers().first().email)
    }

    @Test
    fun `decomposed core files stay within size bounds and production code avoids telescoping overloads`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val boundedFiles = listOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/data/BackofficeRepository.kt" to 700,
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/SqliteDatabaseBackupManager.jvm.kt" to 700,
            "jvmMain/kotlin/org/edranor/omnix/backoffice/platform/OmnixBackupCrypto.jvm.kt" to 560,
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/SqliteWarehouseGateway.jvm.kt" to 500,
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/WarehouseWriteOperations.jvm.kt" to 560,
            "commonMain/kotlin/org/edranor/omnix/backoffice/export/ShopDataExporter.kt" to 500,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/data/StorefrontApiClient.kt" to 640,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SettingsBackupVaultCoordinator.kt" to 660,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/TemplatesLayoutTab.kt" to 700,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/StorefrontCmsViewModel.kt" to 720,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/FulfillmentViewModel.kt" to 560,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/ConnectivitySettingsTab.kt" to 680,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/customers/CustomersScreen.kt" to 420,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/ListingLifecycleCoordinator.kt" to 620,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/OrdersAndHoldsTab.kt" to 450,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontCatalogSyncService.kt" to 720,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/BackupAndVaultSection.kt" to 680,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsViewModel.kt" to 720,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ZeroPriceWarningDialog.kt" to 250,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardScreen.kt" to 460,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/InventoryDetailsDialog.kt" to 570,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/CmsBrandingTab.kt" to 370,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/InquiriesInboxTab.kt" to 360,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/CmsContentPagesTab.kt" to 430,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsManagerScreen.kt" to 520,
            "commonMain/kotlin/org/edranor/omnix/backoffice/App.kt" to 320,
        )
        for ((relPath, maxLines) in boundedFiles) {
            val file = File(sharedRoot, relPath)
            assertTrue(file.exists(), "Missing file: ${file.path}")
            val lineCount = file.readLines().size
            assertTrue(
                lineCount <= maxLines,
                "Expected $relPath to stay <= $maxLines lines after decomposition, but was $lineCount",
            )
        }

        val boundedFunctions = listOf(
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontCatalogSyncService.kt", "fun reconcileCatalog(", 80),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/UnifiedOrderAggregator.kt", "fun aggregateStorefrontOrders(", 60),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/export/ShopDataExporter.kt", "fun export(", 80),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/ConnectivitySettingsTab.kt", "fun ConnectivitySettingsTab(", 180),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/CmsBrandingTab.kt", "fun BrandingTab(", 60),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ValidationFixDialog.kt", "fun ValidationFixDialog(", 350),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/reports/ReportsScreen.kt", "fun ReportsScreen(", 60),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/OrdersAndHoldsTab.kt", "fun ReservationsTable(", 140),
        )
        for ((relPath, signaturePrefix, maxFunLines) in boundedFunctions) {
            val lines = File(sharedRoot, relPath).readLines()
            val startIdx = lines.indexOfFirst { it.contains(signaturePrefix) }
            assertTrue(startIdx >= 0, "Could not find '$signaturePrefix' in $relPath")
            var depth = 0
            var started = false
            var endIdx = startIdx
            for (i in startIdx until lines.size) {
                for (ch in lines[i]) {
                    if (ch == '{') {
                        depth++
                        started = true
                    } else if (ch == '}') {
                        depth--
                    }
                }
                if (started && depth <= 0) {
                    endIdx = i
                    break
                }
            }
            val funLength = endIdx - startIdx + 1
            assertTrue(
                funLength <= maxFunLines,
                "Expected $signaturePrefix in $relPath to stay <= $maxFunLines lines, but was $funLength",
            )
        }

        val settingsVmText = File(
            sharedRoot,
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SettingsViewModel.kt",
        ).readText()
        assertTrue(
            !settingsVmText.contains("backupVaultCoordinator::computeCurrentBackupHealth"),
            "SettingsViewModel must not wire a circular dependency between backupVaultCoordinator and storefrontVaultCoordinator",
        )

        val prodRoots = listOf(
            File(sharedRoot, "commonMain/kotlin"),
            File(sharedRoot, "jvmMain/kotlin"),
        )
        val directCallPattern = Regex("""repository\.(saveListing|saveReservation|saveInquiry)\(\s*+(?!Save(Listing|Reservation|Inquiry)Params|params\s*\))""")
        val settingsCallPattern = Regex("""\.(saveTemplateSettings|saveConnectivitySettings)\(\s*+(?!Save(Template|Connectivity)SettingsParams\b|(params|templateDraft)\s*[,)]|params\s*=)""")
        val offending = mutableListOf<String>()
        for (root in prodRoots) {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val text = file.readText()
                    if (directCallPattern.containsMatchIn(text) || settingsCallPattern.containsMatchIn(text)) {
                        offending += file.relativeTo(sharedRoot).path
                    }
                }
        }
        assertTrue(
            offending.isEmpty(),
            "Production code must use parameter objects instead of telescoping overloads:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `SettingsViewModel saveTemplateSettings and saveConnectivitySettings accept parameter objects and persist all fields`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        val orchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = warehouseGateway,
            scope = testScope,
        )
        val vm = SettingsViewModel(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            orchestrator = null,
            scope = testScope,
        )

        try {
            var templateSaved = false
            val templateParams = SaveTemplateSettingsParams(
                shippingLabelReturnEnabled = false,
                shippingLabelReturnName = "Example Coin Vault",
                shippingLabelReturnAddress = "10 Mint Lane, London",
                shippingLabelFooterNote = "Handle with care",
                shippingLabelPrintOrderRef = false,
                packingSlipHeader = "Example Slip Header",
                packingSlipTagline = "Rare Numismatics",
                packingSlipInstructions = "Check seal on arrival",
                packingSlipFooterNote = "Thank you for collecting",
                packingSlipRemittanceForHoldsOnly = false,
                packingSlipShowTax = true,
                emailDispatchedSubject = "Shipped: {orderNumber}",
                emailDispatchedBody = "Dispatched body",
                emailInvoiceSubject = "Invoice: {orderNumber}",
                emailInvoiceBody = "Invoice body",
                emailPaymentSubject = "Paid: {orderNumber}",
                emailPaymentBody = "Payment body",
                emailEnquirySubject = "Re: {sku}",
                emailEnquiryBody = "Enquiry body",
            )
            vm.saveTemplateSettings(templateParams) { templateSaved = true }
            assertTrue(templateSaved)
            assertEquals(templateParams, vm.printersAndTemplatesState.value.toTemplateDraft())
            assertEquals("Example Slip Header", repository.getSetting("packing_slip_header"))
            assertEquals("Example Coin Vault", repository.getSetting("shipping_label_return_name"))
            assertEquals("Shipped: {orderNumber}", repository.loadEmailTemplatesConfig().dispatchedSubject)

            var connectivitySaved = false
            val connectivityParams = SaveConnectivitySettingsParams(
                url = "https://store.example.test",
                token = "",
                intervalSeconds = 60,
                dbPath = tempWhDb.absolutePath,
                minimumBundleValue = 12.50,
                autoBackupEnabled = false,
                customAutoBackupDir = "",
                autoBackupIntervalHours = 12,
                autoBackupMaxRetained = 7,
            )
            vm.saveConnectivitySettings(connectivityParams) { connectivitySaved = true }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                kotlinx.coroutines.withTimeout(5_000) {
                    while (!connectivitySaved) {
                        kotlinx.coroutines.delay(10)
                    }
                }
            }
            assertTrue(connectivitySaved, "Expected onSaved; feedback=${vm.feedbackState.value}")
            assertEquals("https://store.example.test", vm.connectivityState.value.storefrontUrl)
            assertEquals(60, vm.connectivityState.value.syncIntervalSeconds)
            assertEquals(tempWhDb.absolutePath, vm.connectivityState.value.warehouseDbPath)
            assertEquals(12.50, vm.policiesState.value.minimumBundleValue)
            assertFalse(vm.backupVaultState.value.autoBackupEnabled)
            assertEquals(12, vm.backupVaultState.value.autoBackupIntervalHours)
            assertEquals(7, vm.backupVaultState.value.autoBackupMaxRetained)
        } finally {
            vm.close()
            testJob.cancelAndJoin()
        }
    }

    @Test
    fun `design tokens, typed status enums, and ViewModel BackofficeCloseable contracts are enforced`() {
        val sharedRoot = listOf(File("src"), File("shared/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate shared/src directory from ${File("").absolutePath}")

        val viewModelFiles = listOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/FulfillmentViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/customers/CustomersViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/reports/ReportsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/StorefrontCmsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SettingsViewModel.kt",
        )
        for (relPath in viewModelFiles) {
            val text = File(sharedRoot, relPath).readText()
            assertTrue(
                text.contains("BackofficeCloseable"),
                "Expected $relPath to implement BackofficeCloseable for consistent lifecycle management",
            )
            assertTrue(
                text.contains("override fun close()"),
                "Expected $relPath to override close()",
            )
        }

        val tokenEnforcedFiles = listOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/App.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/reports/ReportsScreen.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardScreen.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/customers/CustomersScreen.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsManagerScreen.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsTables.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/FulfillmentScreen.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/OrdersAndHoldsTab.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/InquiriesInboxTab.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ZeroPriceWarningDialog.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/BulkPublishDialog.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/components/KpiCard.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/ConnectivitySettingsTab.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/AuditAndSettingsScreen.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/BackupDialogs.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/BackupAndVaultSection.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SalesChannelsAndPoliciesTabs.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/DriftAuditorTab.kt",
        )
        val bannedSemanticHex = listOf("Color(0xFFE65100)", "Color(0xFFC62828)", "Color(0xFF2E7D32)")
        for (relPath in tokenEnforcedFiles) {
            val text = File(sharedRoot, relPath).readText()
            for (hex in bannedSemanticHex) {
                assertFalse(
                    text.contains(hex),
                    "Expected $relPath to use OmnixColors semantic token instead of hardcoded $hex",
                )
            }
        }

        val statusLiteralEnforcedFiles = listOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsViewModel.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontMasterMirrorService.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontEventProcessor.kt",
            "commonMain/kotlin/org/edranor/omnix/backoffice/export/ShopDataExporter.kt",
            "jvmMain/kotlin/org/edranor/omnix/backoffice/warehouse/WarehouseRowMapper.jvm.kt",
        )
        val rawStatusComparison = Regex("""(==|!=)\s*"(ACTIVE|SOLD|ENDED)"|"^(ACTIVE|SOLD|ENDED)"\s*->""")
        for (relPath in statusLiteralEnforcedFiles) {
            val text = File(sharedRoot, relPath).readText()
            assertFalse(
                rawStatusComparison.containsMatchIn(text),
                "Expected $relPath to use BackofficeListingStatus instead of raw status string literals",
            )
        }

        val ignoredCatchPattern = Regex("""catch\s*\(\s*_""")
        val ignoredCatchOffenders = mutableListOf<String>()
        for (root in listOf(File(sharedRoot, "commonMain/kotlin"), File(sharedRoot, "jvmMain/kotlin"))) {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    if (ignoredCatchPattern.containsMatchIn(file.readText())) {
                        ignoredCatchOffenders += file.relativeTo(sharedRoot).path
                    }
                }
        }
        assertTrue(
            ignoredCatchOffenders.isEmpty(),
            "Production code must not use ignored catch (_: ...) blocks:\n${ignoredCatchOffenders.joinToString("\n")}",
        )

        val forceUnwrapOffenders = mutableListOf<String>()
        for (root in listOf(File(sharedRoot, "commonMain/kotlin"), File(sharedRoot, "jvmMain/kotlin"))) {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    if (file.readText().contains("!!")) {
                        forceUnwrapOffenders += file.relativeTo(sharedRoot).path
                    }
                }
        }
        assertTrue(
            forceUnwrapOffenders.isEmpty(),
            "Production code must not use unsafe force-unwraps (!!):\n${forceUnwrapOffenders.joinToString("\n")}",
        )

        val settingsDeprecatedOffenders = File(sharedRoot, "commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.readText().contains("@Deprecated") }
            .map { it.relativeTo(sharedRoot).path }
            .toList()
        assertTrue(
            settingsDeprecatedOffenders.isEmpty(),
            "Deprecated telescoping settings overloads should stay removed:\n${settingsDeprecatedOffenders.joinToString("\n")}",
        )

        val jvmFormatOffenders = File(sharedRoot, "commonMain/kotlin")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.readText().contains(".format(") }
            .map { it.relativeTo(sharedRoot).path }
            .toList()
        assertTrue(
            jvmFormatOffenders.isEmpty(),
            "commonMain must use KMP-safe CurrencyFormatter instead of JVM String.format:\n${jvmFormatOffenders.joinToString("\n")}",
        )

        val deprecatedProdOffenders = listOf(File(sharedRoot, "commonMain/kotlin"), File(sharedRoot, "jvmMain/kotlin"))
            .flatMap { root ->
                root.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" && it.readText().contains("@Deprecated") }
                    .map { it.relativeTo(sharedRoot).path }
                    .toList()
            }
        assertTrue(
            deprecatedProdOffenders.isEmpty(),
            "Production code must not retain legacy @Deprecated telescoping overloads:\n${deprecatedProdOffenders.joinToString("\n")}",
        )

        val bannedDeprecatedComposeApis = listOf("LocalClipboardManager", "Icons.Outlined.ReceiptLong", "Icons.Outlined.OpenInNew")
        val deprecatedComposeOffenders = mutableListOf<String>()
        File(sharedRoot, "commonMain/kotlin").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                bannedDeprecatedComposeApis.forEach { api ->
                    if (text.contains(api)) {
                        deprecatedComposeOffenders += "${file.relativeTo(sharedRoot).path} ($api)"
                    }
                }
            }
        assertTrue(
            deprecatedComposeOffenders.isEmpty(),
            "commonMain must not use deprecated Compose APIs:\n${deprecatedComposeOffenders.joinToString("\n")}",
        )

        val hardcodedColorOffenders = mutableListOf<String>()
        File(sharedRoot, "commonMain/kotlin").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "OmnixBackofficeTheme.kt" }
            .forEach { file ->
                val text = file.readText()
                if (text.contains("Color(0x")) {
                    hardcodedColorOffenders += file.relativeTo(sharedRoot).path
                }
            }
        assertTrue(
            hardcodedColorOffenders.isEmpty(),
            "commonMain UI must use OmnixColors / StorefrontThemeSwatches tokens instead of raw Color(0x...) literals:\n${hardcodedColorOffenders.joinToString("\n")}",
        )
        assertEquals(7, org.edranor.omnix.backoffice.theme.StorefrontThemeSwatches.presets.size)
        assertEquals(7, org.edranor.omnix.backoffice.theme.StorefrontThemeSwatches.presets.map { it.code }.toSet().size)

        // Ensure every suspend function catching Exception/Throwable explicitly handles CancellationException
        val suspendDeclRegex = Regex("""^\s*(?:(?:public|private|internal|protected|override|inline|actual|expect)\s+)*suspend\s+fun\s+([A-Za-z0-9_.<>]+)""")
        val catchGenericRegex = Regex("""catch\s*\([^)]*(?:Exception|Throwable)""")
        val cancellationOffenders = mutableListOf<String>()
        for (root in listOf(File(sharedRoot, "commonMain/kotlin"), File(sharedRoot, "jvmMain/kotlin"))) {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val lines = file.readLines()
                    var idx = 0
                    while (idx < lines.size) {
                        val match = suspendDeclRegex.find(lines[idx])
                        if (match != null) {
                            val fnName = match.groupValues[1]
                            var brace = 0
                            var started = false
                            var k = idx
                            while (k < lines.size) {
                                for (ch in lines[k]) {
                                    if (ch == '{') {
                                        brace++
                                        started = true
                                    } else if (ch == '}') {
                                        brace--
                                    }
                                }
                                if (started && brace <= 0) break
                                k++
                            }
                            val body = lines.subList(idx, (k + 1).coerceAtMost(lines.size)).joinToString("\n")
                            if (catchGenericRegex.containsMatchIn(body) && !body.contains("CancellationException")) {
                                cancellationOffenders += "${file.relativeTo(sharedRoot).path}:${idx + 1} ($fnName)"
                            }
                            idx = k
                        }
                        idx++
                    }
                }
        }
        assertTrue(
            cancellationOffenders.isEmpty(),
            "suspend functions catching Exception/Throwable must rethrow CancellationException:\n${cancellationOffenders.joinToString("\n")}",
        )
    }
}
