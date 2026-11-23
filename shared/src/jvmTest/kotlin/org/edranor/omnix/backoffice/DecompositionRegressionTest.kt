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
class DecompositionRegressionTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var tempDir: File
    private lateinit var tempWhDb: File
    private lateinit var warehouseGateway: SqliteWarehouseGateway

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        apiClient = StorefrontApiClient()
        tempDir = Files.createTempDirectory("omnix_decomp_test").toFile()
        tempWhDb = File(tempDir, "warehouse.db")
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE country (
                        id TEXT PRIMARY KEY,
                        code TEXT,
                        name TEXT NOT NULL,
                        display_name TEXT,
                        default_channel TEXT
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inventory_item (
                        id TEXT PRIMARY KEY,
                        reference_item_id TEXT,
                        condition_id INTEGER,
                        status TEXT DEFAULT 'FOR_SALE',
                        sold_date TEXT,
                        sold_date_num INTEGER,
                        sold_to TEXT
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inventory_item_storefront (
                        inventory_item_id TEXT PRIMARY KEY,
                        storefront_listing_id TEXT,
                        sku TEXT,
                        target_channel TEXT DEFAULT 'DIRECT',
                        listing_status TEXT,
                        asking_price REAL,
                        showcase_url TEXT,
                        last_error_message TEXT,
                        last_synced_at TEXT,
                        updated_at TEXT
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inventory_item_financial (
                        inventory_item_id TEXT PRIMARY KEY,
                        sold_price REAL,
                        currency TEXT DEFAULT 'GBP'
                    );
                    """.trimIndent(),
                )
            }
        }
        warehouseGateway = SqliteWarehouseGateway(explicitDatabasePath = tempWhDb.absolutePath)
    }

    @After
    fun tearDown() {
        apiClient.close()
        driver.close()
        tempDir.deleteRecursively()
    }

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

        assertEquals("ORD-2026-0100", resolveOrderReference(res1))
        assertEquals(1, reservationItemSequenceIndex("res_ord100"))
        assertEquals(2, reservationItemSequenceIndex("res_ord100_2"))

        val groups = buildReservationGroups(listOf(res2, res1))
        assertEquals(1, groups.size)
        val grp = groups.first()
        assertTrue(grp.isBasketOrder)
        assertEquals(2, grp.itemCount)
        assertEquals(200.0, grp.itemsSubtotal, 0.001)
        assertEquals(4.5, grp.postageAmount, 0.001)
        assertEquals(204.5, grp.totalAmount, 0.001)

        assertEquals(1, applyReservationGroupFilter(groups, "ACTIVE", "Alice").size)
        assertEquals(0, applyReservationGroupFilter(groups, "DISPATCHED", "Alice").size)
        assertEquals(2, applyReservationFilter(listOf(res1, res2), "ACTIVE", "COIN-000").size)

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
        assertEquals(1, applyInquiryFilter(listOf(inq), "UNREAD", "rim", emptyList()).size)

        val vm = FulfillmentViewModel(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            scope = testScope,
        )
        val slip = vm.documentCoordinator.buildOrderSlipData(
            reservation = res1,
            relatedReservations = listOf(res1, res2),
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
        assertEquals("COIN-0003", vm.documentCoordinator.resolveInquiryDisplayRef(inq))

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
    fun `ListingLifecycleCoordinator synchronizes BackOffice DB and Omnix Warehouse DB and preserves payload metadata`() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("INSERT INTO inventory_item (id, status) VALUES ('inv_sync_1', 'FOR_SALE')")
            }
        }

        val richPayload = ListingPayload(
            inventoryItemId = "inv_sync_1",
            targetChannel = "DIRECT",
            pricing = ListingPricing(askingPrice = 140.0, currency = "GBP"),
            item = ListingItemDetails(
                title = "1887 Victoria Double Florin",
                countryName = "United Kingdom",
                issueYear = 1887L,
                sku = "COIN-0140",
                attributes = mapOf("grade" to "EF", "metal" to "Silver"),
                imageHashes = listOf(ListingImageHash(hash = "hash_obv_1234567890", role = "OBVERSE")),
            ),
            sku = "COIN-0140",
            storefrontListingId = "lst_sync_1",
            status = "ACTIVE",
        )
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        repository.saveListing(
            inventoryItemId = "inv_sync_1",
            storefrontListingId = "lst_sync_1",
            sku = "COIN-0140",
            targetChannel = "DIRECT",
            showcaseUrl = "https://store.example.com/p/COIN-0140",
            listingStatus = "ACTIVE",
            askingPrice = 140.0,
            currency = "GBP",
            listingTitleOverride = "1887 Victoria Double Florin",
            payloadJson = json.encodeToString(ListingPayload.serializer(), richPayload),
        )
        repository.saveReservation(
            reservationId = "res_sync_1",
            inventoryItemId = "inv_sync_1",
            storefrontListingId = "lst_sync_1",
            sku = "COIN-0140",
            itemTitle = "1887 Victoria Double Florin",
            buyerName = "Collector Jane",
            buyerEmail = "jane@example.com",
            buyerPostalAddress = "1 Coin Lane",
            paymentMethod = "BACS",
            agreedPrice = 140.0,
            postageAmount = 3.5,
            currency = "GBP",
            paymentReference = "ORD-2026-0140",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-18T10:00:00Z",
            holdExpiresAt = "2026-11-25T10:00:00Z",
            notes = null,
            sourceInquiryId = null,
        )

        val coordinator = ListingLifecycleCoordinator(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
        )

        // 1. Verify buildStatusPayload preserves full item metadata, images, and attributes on status/price change
        val rebuiltPayload = coordinator.buildStatusPayload(
            org.edranor.omnix.backoffice.storefront.domain.BuildStatusPayloadRequest(
                inventoryItemId = "inv_sync_1",
                targetStatus = "RESERVED",
                fallbackPrice = 135.0,
            ),
        )
        assertEquals("RESERVED", rebuiltPayload.status)
        assertEquals(135.0, rebuiltPayload.pricing.askingPrice)
        assertEquals("United Kingdom", rebuiltPayload.item.countryName)
        assertEquals(1887L, rebuiltPayload.item.issueYear)
        assertEquals("EF", rebuiltPayload.item.attributes["grade"])
        assertEquals(1, rebuiltPayload.item.imageHashes.size)

        // 2. Transition to RESERVED -> verifies both backoffice.db and omnix.db are synchronized
        coordinator.transitionToReserved(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                inventoryItemId = "inv_sync_1",
                timestamp = "2026-11-18T11:00:00Z",
                syncRemote = false,
            ),
        )
        assertEquals("RESERVED", repository.getListing("inv_sync_1")?.listing_status)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("RESERVED", rs1.getString("status"))
                val rs2 = stmt.executeQuery("SELECT listing_status, sku, storefront_listing_id FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("RESERVED", rs2.getString("listing_status"))
                assertEquals("COIN-0140", rs2.getString("sku"))
                assertEquals("lst_sync_1", rs2.getString("storefront_listing_id"))
            }
        }

        // 3. Transition to SOLD -> verifies both backoffice.db and omnix.db (item + storefront + financial) are synchronized
        coordinator.transitionToSold(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                inventoryItemId = "inv_sync_1",
                soldPrice = 135.0,
                soldDate = "2026-11-19T09:00:00Z",
                soldTo = "Collector Jane",
                updateListingAskingPrice = true,
                syncRemote = false,
            ),
        )
        assertEquals("SOLD", repository.getListing("inv_sync_1")?.listing_status)
        assertEquals(135.0, repository.getListing("inv_sync_1")?.asking_price)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status, sold_to FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("SOLD", rs1.getString("status"))
                assertEquals("Collector Jane", rs1.getString("sold_to"))
                val rs2 = stmt.executeQuery("SELECT listing_status, asking_price FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("SOLD", rs2.getString("listing_status"))
                assertEquals(135.0, rs2.getDouble("asking_price"), 0.001)
                val rs3 = stmt.executeQuery("SELECT sold_price FROM inventory_item_financial WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs3.next())
                assertEquals(135.0, rs3.getDouble("sold_price"), 0.001)
            }
        }

        // 4. Transition back to ACTIVE with pending reservation expiration
        coordinator.transitionToActive(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                inventoryItemId = "inv_sync_1",
                timestamp = "2026-11-19T09:30:00Z",
                expirePendingReservationNotesSuffix = "[Hold Released]",
                syncRemote = false,
            ),
        )
        assertEquals("ACTIVE", repository.getListing("inv_sync_1")?.listing_status)
        assertEquals("EXPIRED_RELEASED", repository.getReservation("res_sync_1")?.status)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status, sold_to FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("FOR_SALE", rs1.getString("status"))
                assertNull(rs1.getString("sold_to"))
                val rs2 = stmt.executeQuery("SELECT listing_status FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("ACTIVE", rs2.getString("listing_status"))
            }
        }

        // 5. Transition to ENDED
        coordinator.transitionToEnded(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest(
                inventoryItemId = "inv_sync_1",
                timestamp = "2026-11-19T10:00:00Z",
                syncRemote = false,
            ),
        )
        assertEquals("ENDED", repository.getListing("inv_sync_1")?.listing_status)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("OWNED", rs1.getString("status"))
                val rs2 = stmt.executeQuery("SELECT listing_status FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("ENDED", rs2.getString("listing_status"))
            }
        }
    }

    @Test
    fun `UnifiedOrderAggregator unifies mirrored orders local reservations sold listings and OCF archives without duplicate counting`() = runTest {
        repository.setSetting("storefront_url", "https://storefront.example.com")

        // 1. Seed a mirrored Storefront order
        repository.upsertStorefrontOrders(
            listOf(
                StorefrontOrderDto(
                    id = "ord_mirror_100",
                    orderNumber = "ORD-2026-0100",
                    customerId = "cust_100",
                    customerEmail = "alice@example.com",
                    customerName = "Alice Collector",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 125.0,
                    shippingOptionId = "uk_signed",
                    shippingLabel = "Signed For",
                    shippingAmount = 4.5,
                    totalAmount = 129.5,
                    currency = "GBP",
                    createdAt = "2026-11-18T10:00:00Z",
                    updatedAt = "2026-11-18T10:00:00Z",
                    items = listOf(
                        StorefrontOrderItemDto(
                            id = "oi_100_1",
                            orderId = "ord_mirror_100",
                            inventoryItemId = "inv_100",
                            listingId = "lst_100",
                            sku = "COIN-0100",
                            title = "1887 Victoria Crown",
                            price = 125.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        // 2. Seed a local reservation with "REF-ord-2026-0100" (case & REF- prefix difference) — must NOT duplicate ORD-2026-0100
        repository.saveReservation(
            reservationId = "res_100",
            inventoryItemId = "inv_100",
            storefrontListingId = "lst_100",
            sku = "COIN-0100",
            itemTitle = "1887 Victoria Crown",
            buyerName = "Alice Collector",
            buyerEmail = "alice@example.com",
            buyerPostalAddress = "10 High St",
            paymentMethod = "OTHER",
            agreedPrice = 125.0,
            postageAmount = 4.5,
            currency = "GBP",
            paymentReference = "REF-ord-2026-0100",
            status = "PAID_SOLD",
            reservedAt = "2026-11-18T10:00:00Z",
            holdExpiresAt = "2026-11-25T10:00:00Z",
            completedAt = "2026-11-18T10:05:00Z",
            notes = "Paid online",
            sourceInquiryId = null,
        )

        // 3. Seed a 2-item local basket reservation (not yet in storefront_order mirror) to verify postage sum
        repository.saveReservation(
            reservationId = "res_200",
            inventoryItemId = "inv_201",
            storefrontListingId = "lst_201",
            sku = "COIN-0201",
            itemTitle = "1889 Crown",
            buyerName = "Bob Buyer",
            buyerEmail = "bob@example.com",
            buyerPostalAddress = "20 Low St",
            paymentMethod = "BACS",
            agreedPrice = 80.0,
            postageAmount = 3.0,
            currency = "GBP",
            paymentReference = "ORD-2026-0200",
            status = "PAID_SOLD",
            reservedAt = "2026-11-18T11:00:00Z",
            holdExpiresAt = "2026-11-25T11:00:00Z",
            completedAt = "2026-11-18T11:30:00Z",
            notes = "[Dispatched]",
            sourceInquiryId = null,
        )
        repository.saveReservation(
            reservationId = "res_200_2",
            inventoryItemId = "inv_202",
            storefrontListingId = "lst_202",
            sku = "COIN-0202",
            itemTitle = "1890 Crown",
            buyerName = "Bob Buyer",
            buyerEmail = "bob@example.com",
            buyerPostalAddress = "20 Low St",
            paymentMethod = "BACS",
            agreedPrice = 70.0,
            postageAmount = 1.5,
            currency = "GBP",
            paymentReference = "ORD-2026-0200",
            status = "PAID_SOLD",
            reservedAt = "2026-11-18T11:00:00Z",
            holdExpiresAt = "2026-11-25T11:00:00Z",
            completedAt = "2026-11-18T11:30:00Z",
            notes = "[Dispatched]",
            sourceInquiryId = null,
        )

        // 4. Write an OCF archive file with an archived order where subtotal=90, shipping=5, totalAmount=0 (verifies computed total = 95.0)
        val ocfFile = File(tempDir, "archive_orders.json")
        ocfFile.writeText(
            """
            {
              "format": "omnix_common_v1",
              "orders": [
                {
                  "orderNumber": "LEGACY-500",
                  "customerEmail": "charlie@example.com",
                  "customerName": "Charlie Legacy",
                  "status": "DISPATCHED",
                  "paymentMethod": "ARCHIVE",
                  "shippingAmount": 5.0,
                  "totalAmount": 0.0,
                  "currency": "GBP",
                  "createdAt": "2026-10-01T12:00:00Z",
                  "items": [
                    {
                      "inventoryItemId": "inv_500",
                      "sku": "COIN-0500",
                      "title": "1847 Gothic Crown",
                      "price": 90.0,
                      "currency": "GBP"
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        repository.setSetting("ocf_import_path", ocfFile.absolutePath)

        // 5. Seed listings to test OrderReferenceLookup across reservations, mirror, and OCF archive
        repository.saveListing(
            inventoryItemId = "inv_100",
            storefrontListingId = "lst_100",
            sku = "COIN-0100",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 125.0,
            payloadJson = "{}",
        )
        repository.saveListing(
            inventoryItemId = "inv_500",
            storefrontListingId = "lst_500",
            sku = "COIN-0500",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 90.0,
            payloadJson = "{}",
        )

        val aggregator = UnifiedOrderAggregator(repository)

        // Verify unified StorefrontOrderDto aggregation (no duplicate for ORD-2026-0100, summed postage for ORD-2026-0200, computed total for LEGACY-500)
        val unifiedOrders = aggregator.aggregateStorefrontOrders(
            completedOnly = true,
            includeSoldListings = true,
            includeArchiveFile = true,
            truncateDatesToIsoDay = true,
        )
        assertEquals(3, unifiedOrders.size)
        val ord100 = unifiedOrders.first { it.orderNumber == "ORD-2026-0100" }
        assertEquals(129.5, ord100.totalAmount, 0.001)

        val ord200 = unifiedOrders.first { it.orderNumber == "ORD-2026-0200" }
        assertEquals(150.0, ord200.subtotalAmount, 0.001)
        assertEquals(4.5, ord200.shippingAmount, 0.001)
        assertEquals(154.5, ord200.totalAmount, 0.001)

        val ord500 = unifiedOrders.first { it.orderNumber == "LEGACY-500" }
        assertEquals(90.0, ord500.subtotalAmount, 0.001)
        assertEquals(5.0, ord500.shippingAmount, 0.001)
        assertEquals(95.0, ord500.totalAmount, 0.001)

        // Verify reservation merging for FulfillmentViewModel
        val mergedReservations = aggregator.mergeReservationsWithMirrorAndArchive()
        val refSet = mergedReservations.mapNotNull { UnifiedOrderAggregator.normalizeOrderReferenceKey(it.payment_reference) }.toSet()
        assertEquals(setOf("ORD-2026-0100", "ORD-2026-0200", "LEGACY-500"), refSet)

        // Verify OrderReferenceLookup for ListingsViewModel
        val lookup = aggregator.buildOrderReferenceLookup()
        assertEquals("ord-2026-0100", lookup.resolveForListing(repository.getListing("inv_100")!!)?.lowercase())
        assertEquals("LEGACY-500", lookup.resolveForListing(repository.getListing("inv_500")!!))

        // Verify mergeListingsWithCompletedOrderItems synthesizes SOLD listings for order items not in storefront_listing
        val reconciledListings = aggregator.mergeListingsWithCompletedOrderItems()
        val soldSkus = reconciledListings.filter { it.listing_status == "SOLD" }.map { it.sku }.toSet()
        assertEquals(setOf("COIN-0100", "COIN-0201", "COIN-0202", "COIN-0500"), soldSkus)
    }

    @Test
    fun `Structured fulfillment columns and typed domain enums replace stringly-typed notes parsing`() = runTest {
        assertEquals(ReservationStatus.PENDING_PAYMENT, ReservationStatus.fromRaw("pending_payment"))
        assertEquals(ReservationStatus.PAID_SOLD, ReservationStatus.fromRaw("DISPATCHED"))
        assertEquals(ReservationStatus.EXPIRED_RELEASED, ReservationStatus.fromRaw("RELEASED"))
        assertEquals("PAYPAL_INVOICE", PaymentMethod.normalizeDbCode("PayPal"))
        assertEquals("BACS", PaymentMethod.normalizeDbCode("bank_transfer"))

        // 1. Save a reservation with structured deliveryMethod and no notes
        repository.saveReservation(
            reservationId = "res_struct_1",
            inventoryItemId = "inv_struct_1",
            storefrontListingId = "lst_struct_1",
            sku = "COIN-0777",
            itemTitle = "1902 Edward VII Sovereign",
            buyerName = "Structured Buyer",
            buyerEmail = "struct@example.com",
            buyerPostalAddress = "77 Mint Road",
            paymentMethod = "BACS",
            agreedPrice = 420.0,
            postageAmount = 6.5,
            currency = "GBP",
            paymentReference = "ORD-2026-0777",
            status = "PAID_SOLD",
            reservedAt = "2026-11-19T10:00:00Z",
            holdExpiresAt = "2026-11-26T10:00:00Z",
            completedAt = "2026-11-19T10:05:00Z",
            notes = null,
            sourceInquiryId = null,
            deliveryMethod = "Royal Mail Special Delivery",
        )

        val initial = repository.getReservation("res_struct_1")!!
        assertEquals(ReservationStatus.PAID_SOLD, initial.reservationStatus)
        assertFalse(initial.isReservationDispatched)
        assertEquals("Royal Mail Special Delivery", initial.resolvedDeliveryMethod)

        // 2. Update structured dispatch state directly via updateReservationDispatch (even without [Dispatched] in notes)
        repository.updateReservationDispatch(
            reservationId = "res_struct_1",
            status = "PAID_SOLD",
            completedAt = "2026-11-19T10:05:00Z",
            dispatchedAt = "2026-11-19T12:00:00Z",
            trackingNumber = "SD999888777GB",
            trackingCarrier = "Royal Mail",
            notes = "Packed in double capsule",
        )

        val dispatched = repository.getReservation("res_struct_1")!!
        assertTrue(dispatched.isReservationDispatched)
        assertEquals("2026-11-19T12:00:00Z", dispatched.dispatched_at)
        assertEquals("SD999888777GB", dispatched.tracking_number)
        assertEquals("Royal Mail", dispatched.tracking_carrier)

        val group = buildReservationGroups(listOf(dispatched)).first()
        assertTrue(group.isDispatched)
        assertFalse(group.isActionable)
        assertEquals("SD999888777GB", group.trackingNumber)
        assertEquals("Royal Mail", group.trackingCarrier)
        assertEquals("Royal Mail Special Delivery", group.deliveryMethod)

        // 3. Undo dispatch clears structured columns cleanly
        repository.updateReservationDispatch(
            reservationId = "res_struct_1",
            status = "PAID_SOLD",
            completedAt = "2026-11-19T10:05:00Z",
            dispatchedAt = null,
            trackingNumber = null,
            trackingCarrier = null,
            notes = "Packed in double capsule",
        )
        val undone = repository.getReservation("res_struct_1")!!
        assertFalse(undone.isReservationDispatched)
        assertNull(undone.dispatched_at)
        assertNull(undone.tracking_number)
        assertNull(undone.tracking_carrier)
    }

    @Test
    fun `Remote sync failures surface warnings instead of being silently swallowed and repository writes are serialized`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        try {
            // 1. Configure an unreachable Storefront URL so remote HTTP calls fail
            repository.setSetting("storefront_url", "http://127.0.0.1:1")
            repository.setSetting("storefront_token", "tok_test_warn")

            repository.saveListing(
                inventoryItemId = "inv_warn_1",
                storefrontListingId = "sf_warn_1",
                sku = "COIN-0888",
                targetChannel = "DIRECT",
                listingStatus = "RESERVED",
                askingPrice = 150.0,
                listingTitleOverride = "1889 Victoria Crown",
                payloadJson = "{}",
            )
            repository.saveReservation(
                reservationId = "res_warn_1",
                inventoryItemId = "inv_warn_1",
                storefrontListingId = "sf_warn_1",
                sku = "COIN-0888",
                itemTitle = "1889 Victoria Crown",
                buyerName = "Warning Buyer",
                buyerEmail = "warn@example.com",
                buyerPostalAddress = "1 Test Road",
                paymentMethod = "CHEQUE",
                agreedPrice = 150.0,
                postageAmount = 4.5,
                currency = "GBP",
                paymentReference = "ORD-2026-0888",
                status = "PENDING_PAYMENT",
                reservedAt = "2026-11-19T09:00:00Z",
                holdExpiresAt = "2026-11-26T09:00:00Z",
            )

            // Verify ListingLifecycleCoordinator reports remote sync failures via onRemoteWarning callback
            val warnings = mutableListOf<String>()
            val coordinator = ListingLifecycleCoordinator(
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
            )
            coordinator.transitionToSold(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                    inventoryItemId = "inv_warn_1",
                    soldPrice = 150.0,
                    soldDate = "2026-11-19T10:00:00Z",
                    soldTo = "Warning Buyer",
                    onRemoteWarning = { warnings += it },
                ),
            )
            assertTrue(warnings.isNotEmpty(), "Expected remote sync failure warning to be reported instead of swallowed")

            // Verify FulfillmentViewModel surfaces remote sync warning in feedbackMessage when marking order dispatched offline
            val vm = FulfillmentViewModel(
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
                scope = testScope,
            )
            val res = repository.getReservation("res_warn_1")!!
            vm.markOrderDispatched(res, trackingNumber = "RM000111222GB", trackingCarrier = "Royal Mail")
            val deadline = System.currentTimeMillis() + 3_000L
            while (vm.uiState.value.feedbackMessage == null && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(15L)
            }
            val msg = vm.uiState.value.feedbackMessage.orEmpty()
            assertTrue(msg.contains("Order ORD-2026-0888 marked as Dispatched"), "Expected dispatch confirmation in '$msg'")
            assertTrue(msg.contains("Storefront sync warning:"), "Expected Storefront sync warning in '$msg'")

            // Verify serialized repository writeLock handles concurrent settings and reservation updates cleanly
            repository.withWriteLock {
                repository.setSetting("atomic_key_1", "v1")
                repository.setSetting("atomic_key_2", "v2")
            }
            assertEquals("v1", repository.getSetting("atomic_key_1"))
            assertEquals("v2", repository.getSetting("atomic_key_2"))
        } finally {
            testJob.cancelAndJoin()
        }
    }

    @Test
    fun `Sold and Archive listings avoid N+1 warehouse lookups and lazily enrich visible pages`() = runTest {
        var singleItemLookups = 0
        var batchLookups = 0
        val countingGateway = object : org.edranor.omnix.backoffice.warehouse.WarehouseGateway by warehouseGateway {
            override suspend fun isAvailable(): Boolean = true
            override suspend fun getItemsForSale(): List<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary> = emptyList()
            override suspend fun getItemById(inventoryItemId: String): org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary? {
                singleItemLookups++
                return null
            }
            override suspend fun getItemsByIds(
                inventoryItemIds: Collection<String>,
            ): Map<String, org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary> {
                batchLookups++
                return emptyMap()
            }
        }

        repository.setSetting("listings_archive_window", "ALL")

        // Seed 120 SOLD listings with payload_json descriptions and no listing_title_override (2+ pages of 50)
        for (i in 1..120) {
            val idxStr = i.toString().padStart(4, '0')
            val payloadJson = """{"inventoryItemId":"inv_sold_$idxStr","targetChannel":"direct","pricing":{"askingPrice":45.0,"currency":"GBP"},"item":{"title":"Archived Coin #$idxStr","countryName":"Great Britain","issueYear":1900}}"""
            repository.saveListing(
                inventoryItemId = "inv_sold_$idxStr",
                storefrontListingId = "sf_sold_$idxStr",
                sku = "COIN-S$idxStr",
                targetChannel = "DIRECT",
                listingStatus = "SOLD",
                askingPrice = 45.0,
                listingTitleOverride = null,
                payloadJson = payloadJson,
            )
        }

        val vm = org.edranor.omnix.backoffice.ui.listings.ListingsViewModel(
            repository = repository,
            warehouseGateway = countingGateway,
            apiClient = apiClient,
        )
        val deadline = System.currentTimeMillis() + 3_000L
        while ((vm.uiState.value.isLoading || vm.uiState.value.soldArchiveListings.size < 120) && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(15L)
        }

        val stateAfterLoad = vm.uiState.value
        assertEquals(120, stateAfterLoad.soldArchiveListings.size)
        // Crucial: Zero N+1 per-item warehouse queries were executed for the 120 sold items!
        assertEquals(0, singleItemLookups, "Expected 0 N+1 getItemById calls when loading Sold & Archive items")

        val firstPageItem = stateAfterLoad.soldArchiveListings.first()
        val secondPageItem = stateAfterLoad.soldArchiveListings[75]
        assertNotNull(
            stateAfterLoad.itemDescriptions[firstPageItem.inventory_item_id],
            "First page item description should be available immediately",
        )
        assertNull(
            stateAfterLoad.itemDescriptions[secondPageItem.inventory_item_id],
            "Off-screen second page item payload should be deferred until scrolled into view",
        )

        // Simulate scrolling to page 2 in HistoricalTable
        val secondPageSlice = stateAfterLoad.soldArchiveListings.subList(50, 100)
        vm.ensureListingsEnriched(secondPageSlice)
        val enrichDeadline = System.currentTimeMillis() + 2_000L
        while (vm.uiState.value.itemDescriptions[secondPageItem.inventory_item_id] == null && System.currentTimeMillis() < enrichDeadline) {
            kotlinx.coroutines.delay(15L)
        }

        assertNotNull(
            vm.uiState.value.itemDescriptions[secondPageItem.inventory_item_id],
            "Second page item description should be lazily populated after ensureListingsEnriched",
        )
        assertEquals(0, singleItemLookups, "Lazy page enrichment must never fall back to N+1 getItemById calls")
    }

    @Test
    fun `runCatchingNonFatal rethrows CancellationException and logs non-fatal exceptions`() {
        val captured = mutableListOf<org.edranor.omnix.backoffice.util.BackofficeLogEntry>()
        val previousListener = org.edranor.omnix.backoffice.util.BackofficeLogger.listener
        org.edranor.omnix.backoffice.util.BackofficeLogger.listener = { captured.add(it) }
        try {
            val fallback = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                tag = "TestTag",
                context = "Parsing config",
                fallback = "default",
            ) {
                throw IllegalStateException("corrupt data")
            }
            assertEquals("default", fallback)
            assertEquals(1, captured.size)
            assertEquals("TestTag", captured.single().tag)
            assertTrue(captured.single().message.contains("Parsing config"))
            assertTrue(captured.single().message.contains("corrupt data"))

            captured.clear()
            var cancellationRethrown = false
            try {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    tag = "TestTag",
                    context = "Cancelled job",
                    fallback = "default",
                ) {
                    throw kotlinx.coroutines.CancellationException("cancelled")
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                cancellationRethrown = true
            }
            assertTrue(cancellationRethrown, "CancellationException must always be rethrown")
            assertTrue(captured.isEmpty(), "CancellationException must not be logged as a warning")
        } finally {
            org.edranor.omnix.backoffice.util.BackofficeLogger.listener = previousListener
        }
    }

    @Test
    fun `BackofficeRepository logs malformed JSON snapshots instead of silently swallowing`() {
        val captured = mutableListOf<org.edranor.omnix.backoffice.util.BackofficeLogEntry>()
        val previousListener = org.edranor.omnix.backoffice.util.BackofficeLogger.listener
        org.edranor.omnix.backoffice.util.BackofficeLogger.listener = { captured.add(it) }
        try {
            repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON, "{not-valid-json")
            repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_CONFIG_JSON, "{not-valid-json")
            repository.setSetting("shipping_rate_options_json", "{not-valid-json")

            assertTrue(repository.getPluginsSnapshot().isEmpty())
            assertNull(repository.getStorefrontConfigSnapshot())
            assertTrue(repository.getShippingRateOptions().isNotEmpty())
            assertEquals(3, captured.size, "All three malformed JSON reads should emit structured warnings")
            assertTrue(captured.all { it.tag == "BackofficeRepository" })
        } finally {
            org.edranor.omnix.backoffice.util.BackofficeLogger.listener = previousListener
        }
    }

    @Test
    fun `ListingsViewModel dispatches loadData onto injected ioDispatcher`() {
        val dispatched = java.util.concurrent.atomic.AtomicBoolean(false)
        val mainDispatcher = kotlinx.coroutines.test.StandardTestDispatcher()
        val trackingDispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                dispatched.set(true)
                mainDispatcher.dispatch(context, block)
            }
        }
        kotlinx.coroutines.Dispatchers.setMain(mainDispatcher)
        try {
            runTest(mainDispatcher) {
                val vm = org.edranor.omnix.backoffice.ui.listings.ListingsViewModel(
                    repository = repository,
                    warehouseGateway = warehouseGateway,
                    apiClient = apiClient,
                    ioDispatcher = trackingDispatcher,
                )
                vm.loadData()
                mainDispatcher.scheduler.advanceUntilIdle()
                assertTrue(dispatched.get(), "ListingsViewModel.loadData() must dispatch onto ioDispatcher")
                vm.close()
            }
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun `BackofficeRepository SaveListingParams and SaveReservationParams round-trip cleanly`() {
        repository.saveListing(
            org.edranor.omnix.backoffice.storefront.data.SaveListingParams(
                inventoryItemId = "inv_param_1",
                storefrontListingId = "sf_param_1",
                sku = "COIN-P001",
                listingStatus = "ACTIVE",
                askingPrice = 42.50,
                payloadJson = "{}",
            ),
        )
        val savedListing = repository.getListing("inv_param_1")
        assertNotNull(savedListing)
        assertEquals("COIN-P001", savedListing.sku)
        assertEquals(42.50, savedListing.asking_price)

        repository.saveReservation(
            org.edranor.omnix.backoffice.storefront.data.SaveReservationParams(
                reservationId = "res_param_1",
                inventoryItemId = "inv_param_1",
                storefrontListingId = "sf_param_1",
                sku = "COIN-P001",
                itemTitle = "1902 Crown",
                buyerName = "Alex Collector",
                buyerEmail = "alex@example.com",
                buyerPostalAddress = "10 Sample Street",
                agreedPrice = 42.50,
                reservedAt = "2026-11-21T10:00:00Z",
                holdExpiresAt = "2026-11-28T10:00:00Z",
            ),
        )
        val savedRes = repository.getReservation("res_param_1")
        assertNotNull(savedRes)
        assertEquals("1902 Crown", savedRes.item_title)
        assertEquals(ReservationStatus.PENDING_PAYMENT.name, savedRes.status)

        repository.saveInquiry(
            org.edranor.omnix.backoffice.storefront.data.SaveInquiryParams(
                inquiryId = "inq_param_1",
                inventoryItemId = "inv_param_1",
                sku = "COIN-P001",
                itemTitle = "1902 Crown",
                senderName = "Alex Collector",
                senderEmail = "alex@example.com",
                message = "Is this toned?",
                receivedAt = "2026-11-21T09:00:00Z",
            ),
        )
        val savedInq = repository.getInquiry("inq_param_1")
        assertNotNull(savedInq)
        assertEquals("Is this toned?", savedInq.message)
        assertEquals("UNREAD", savedInq.status)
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
        val directCallPattern = Regex("""repository\.(saveListing|saveReservation|saveInquiry)\(\s*+(?!Save(Listing|Reservation|Inquiry)Params)""")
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

    @Test
    fun `CurrencyFormatter formats decimals, currencies, compact amounts, and percentages safely`() {
        assertEquals("£", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("GBP"))
        assertEquals("£", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor(null))
        assertEquals("€", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("eur"))
        assertEquals("$", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("USD"))
        assertEquals("CHF ", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("CHF"))

        assertEquals("0.00", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(0.0))
        assertEquals("0.00", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(-0.001))
        assertEquals("12.50", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(12.5))
        assertEquals("-4.75", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(-4.75))
        assertEquals("0.00", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(Double.NaN))

        assertEquals("£12.50", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(12.5, "GBP"))
        assertEquals("-€5.25", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(-5.25, "EUR"))
        assertEquals("£12", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoneyCompact(12.0, "GBP"))
        assertEquals("£12.50", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoneyCompact(12.5, "GBP"))
        assertEquals("42.5%", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(42.54, decimals = 1))
        assertEquals("43%", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(42.6, decimals = 0))
    }

    @Test
    fun `Decomposed screen and dialog helpers preserve filtering, sorting, and form validation`() {
        // 1. ListingsManagerScreen helpers
        val activeListing = org.edranor.omnix.backoffice.database.Storefront_listing(
            inventory_item_id = "item_1",
            storefront_listing_id = "sf_1",
            sku = "COIN-001",
            target_channel = "DIRECT",
            channel_custom_name = null,
            external_listing_id = null,
            external_listing_url = null,
            showcase_url = null,
            listing_status = "ACTIVE",
            asking_price = 45.0,
            currency = "GBP",
            allow_best_offer = 0L,
            auto_accept_price = null,
            minimum_offer_price = null,
            listing_title_override = "1887 Victoria Crown",
            seller_notes = null,
            payload_json = "{}",
            last_error_message = null,
            last_synced_at = "2026-11-20T10:00:00Z",
            created_at = "2026-11-20T10:00:00Z",
            updated_at = "2026-11-20T10:00:00Z",
        )
        val soldListing = activeListing.copy(
            inventory_item_id = "item_2",
            sku = "COIN-002",
            listing_status = "SOLD",
            asking_price = 12.75,
            listing_title_override = "1935 George V Crown",
        )
        val filteredByOrder = org.edranor.omnix.backoffice.ui.listings.filterListingsForTab(
            listings = listOf(activeListing, soldListing),
            searchQuery = "ORD-99",
            statusFilter = "SOLD",
            itemDescriptions = emptyMap(),
            orderRefByItemId = mapOf("item_2" to "ORD-99"),
        )
        assertEquals(listOf("item_2"), filteredByOrder.map { it.inventory_item_id })
        assertEquals("45", org.edranor.omnix.backoffice.ui.listings.formatSellPriceSeed(activeListing, emptyMap()))
        assertEquals("12.75", org.edranor.omnix.backoffice.ui.listings.formatSellPriceSeed(soldListing, emptyMap()))

        // 2. ReservationHoldDialog form validation helper
        val (missingBuyer, buyerErr) = org.edranor.omnix.backoffice.ui.fulfillment.validateReservationHoldForm(
            buyerName = "   ",
            agreedPriceText = "25.00",
            postageText = "2.50",
            buyerEmail = "a@b.com",
            buyerPostalAddress = "",
            reservationNotes = "",
        )
        assertNull(missingBuyer)
        assertEquals("Buyer Name is required.", buyerErr)

        val (badPrice, priceErr) = org.edranor.omnix.backoffice.ui.fulfillment.validateReservationHoldForm(
            buyerName = "Alice",
            agreedPriceText = "-5.00",
            postageText = "2.50",
            buyerEmail = "",
            buyerPostalAddress = "",
            reservationNotes = "",
        )
        assertNull(badPrice)
        assertEquals("Please enter a valid agreed price.", priceErr)

        val (validForm, validErr) = org.edranor.omnix.backoffice.ui.fulfillment.validateReservationHoldForm(
            buyerName = " Alice ",
            agreedPriceText = "25.50",
            postageText = "2.50",
            buyerEmail = " alice@example.com ",
            buyerPostalAddress = " ",
            reservationNotes = " Hold note ",
        )
        assertNull(validErr)
        assertNotNull(validForm)
        assertEquals("Alice", validForm.buyerName)
        assertEquals(25.50, validForm.agreedPrice)
        assertEquals(2.50, validForm.postageAmount)
        assertEquals("alice@example.com", validForm.buyerEmail)
        assertNull(validForm.buyerPostalAddress)
        assertEquals("Hold note", validForm.notes)

        // 3. DashboardScreen event sorting helper
        val ev1 = org.edranor.omnix.backoffice.database.Sync_event_log(
            event_id = "e1",
            timestamp = "2026-11-20T09:00:00Z",
            event_type = "LISTING_PUBLISHED",
            inventory_item_id = "item_1",
            channel = "DIRECT",
            summary = "Published coin",
            raw_payload_json = "{}",
            processed_at = "2026-11-20T09:00:00Z",
        )
        val ev2 = org.edranor.omnix.backoffice.database.Sync_event_log(
            event_id = "e2",
            timestamp = "2026-11-21T12:00:00Z",
            event_type = "ORDER_CREATED",
            inventory_item_id = "item_2",
            channel = "DIRECT",
            summary = "New order",
            raw_payload_json = "{}",
            processed_at = "2026-11-21T12:00:00Z",
        )
        val byTimeDesc = org.edranor.omnix.backoffice.ui.dashboard.sortDashboardEvents(
            events = listOf(ev1, ev2),
            itemDescriptions = emptyMap(),
            sortColumn = org.edranor.omnix.backoffice.ui.dashboard.EventSortColumn.TIMESTAMP,
            sortDescending = true,
        )
        assertEquals(listOf("e2", "e1"), byTimeDesc.map { it.event_id })
        val byTypeAsc = org.edranor.omnix.backoffice.ui.dashboard.sortDashboardEvents(
            events = listOf(ev2, ev1),
            itemDescriptions = emptyMap(),
            sortColumn = org.edranor.omnix.backoffice.ui.dashboard.EventSortColumn.EVENT_TYPE,
            sortDescending = false,
        )
        assertEquals(listOf("e1", "e2"), byTypeAsc.map { it.event_id })

        // 4. ValidationFixDialog normalization & evaluation helpers
        val countries = org.edranor.omnix.backoffice.ui.listings.normalizeValidationCountryOptions(
            listOf("United Kingdom", "Unknown", "Unknown Country", "france", "France", " "),
        )
        assertEquals(listOf("france", "United Kingdom", "Various"), countries)

        val evalFixed = org.edranor.omnix.backoffice.ui.listings.evaluateValidationFixInputs(
            org.edranor.omnix.backoffice.ui.listings.ValidationFixInputs(
                isTitleError = true,
                titleInput = "1902 Florin",
                isCountryError = true,
                countryInput = "United Kingdom",
                isYearError = true,
                yearInput = "1902",
                isDenomError = false,
                faceValueInput = "2 Shillings",
                isPriceError = true,
                priceInput = "",
                allowZeroPrice = true,
            ),
        )
        assertTrue(evalFixed.hasAnyEdit)
        assertTrue(evalFixed.allErrorsResolved)
        assertEquals(1902L, evalFixed.parsedYear)
    }

    @Test
    fun `Decomposed screen and dialog composables remain below size budget`() {
        val sharedRoot = File("src").takeIf { it.exists() } ?: File("shared/src")
        val budgets = listOf(
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsManagerScreen.kt", "fun ListingsManagerScreen(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/customers/CustomerDetailPane.kt", "internal fun CustomerDetailPane(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/ReservationHoldDialog.kt", "fun ReservationHoldDialog(", 220),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/App.kt", "fun App(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardScreen.kt", "fun DashboardScreen(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/InventoryDetailsDialog.kt", "fun InventoryDetailsDialog(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/InquiryDetailPanel.kt", "internal fun InquiryDetailPanel(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ValidationFixDialog.kt", "fun ValidationFixDialog(", 200),
        )
        for ((relPath, signaturePrefix, maxLines) in budgets) {
            val lines = File(sharedRoot, relPath).readLines()
            val startIdx = lines.indexOfFirst { it.trimStart().startsWith(signaturePrefix) }
            assertTrue(startIdx >= 0, "Could not locate '$signaturePrefix' in $relPath")
            val indent = lines[startIdx].takeWhile { it == ' ' }
            val endIdx = (startIdx + 1 until lines.size).firstOrNull { lines[it] == "$indent}" } ?: (lines.size - 1)
            val fnLines = endIdx - startIdx + 1
            assertTrue(
                fnLines <= maxLines,
                "Expected $signaturePrefix in $relPath to stay <= $maxLines lines, but was $fnLines lines",
            )
        }
    }
}
