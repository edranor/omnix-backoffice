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

package org.edranor.omnix.backoffice.ui.printing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.export.ShopExportResult
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListing
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.BackofficeSyncEvent
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingPublishOutcome
import org.edranor.omnix.backoffice.storefront.domain.ListingResponse
import org.edranor.omnix.backoffice.storefront.domain.LocalMirrorImportSummary
import org.edranor.omnix.backoffice.storefront.domain.LogSyncEventRequest
import org.edranor.omnix.backoffice.storefront.domain.MasterRestoreSummary
import org.edranor.omnix.backoffice.storefront.domain.OcfMigrationResponse
import org.edranor.omnix.backoffice.storefront.domain.OpenInOmnixResult
import org.edranor.omnix.backoffice.storefront.domain.OrderReferenceLookup
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.PublishWarehouseItemRequest
import org.edranor.omnix.backoffice.storefront.domain.PurgeListingsResponse
import org.edranor.omnix.backoffice.storefront.domain.PushRemoteStatusUpdateRequest
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyResponse
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListing
import org.edranor.omnix.backoffice.storefront.domain.SyncCycleResult
import org.edranor.omnix.backoffice.storefront.domain.SyncProgressState
import org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest
import org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest
import org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest
import org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.VaultSnapshotStatusDto
import org.edranor.omnix.backoffice.storefront.domain.VaultUploadResponseDto
import org.edranor.omnix.backoffice.ui.settings.buildAvailablePrinterOptions
import org.edranor.omnix.backoffice.ui.settings.reconcilePrinterSelectionForTarget
import org.edranor.omnix.backoffice.ui.settings.shouldShowPrintTargetSelector
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentPrintRouterTest {

    private class RecordingEngine(
        var daemonPrinters: List<String> = emptyList(),
        var renderShouldFail: Boolean = false,
        var spoolResult: Boolean = true,
    ) : BackofficeEngine {
        val settings = mutableMapOf<String, String>()
        val renderedKinds = mutableListOf<String>()
        val daemonSpoolCalls = mutableListOf<Triple<ByteArray, String?, String>>()

        override val syncGeneration: StateFlow<Long> = MutableStateFlow(0L).asStateFlow()
        override val syncProgress: StateFlow<SyncProgressState> = MutableStateFlow(SyncProgressState()).asStateFlow()
        override val customers: StateFlow<List<StorefrontCustomerDto>> =
            MutableStateFlow<List<StorefrontCustomerDto>>(emptyList()).asStateFlow()

        private fun fakePdf(kind: String): Result<ByteArray> {
            renderedKinds += kind
            return if (renderShouldFail) {
                Result.failure(IllegalStateException("render $kind failed"))
            } else {
                Result.success("%PDF-1.4-$kind".encodeToByteArray())
            }
        }

        override suspend fun renderOrderSlipPdfBytes(orderData: OrderSlipData): Result<ByteArray> = fakePdf("orderSlip")
        override suspend fun renderShippingLabelPdfBytes(orderData: OrderSlipData): Result<ByteArray> = fakePdf("shippingLabel")
        override suspend fun renderPickingListPdfBytes(orderData: OrderSlipData): Result<ByteArray> = fakePdf("pickingList")
        override suspend fun renderBatchPickingListPdfBytes(orders: List<OrderSlipData>): Result<ByteArray> = fakePdf("batchPickingList")
        override suspend fun renderInvoicePdfBytes(orderData: OrderSlipData): Result<ByteArray> = fakePdf("invoice")
        override suspend fun renderRecoverySheetPdfBytes(data: BackupRecoverySheetData): Result<ByteArray> = fakePdf("recoverySheet")
        override suspend fun renderTestPagePdfBytes(printerName: String?, labelMode: Boolean): Result<ByteArray> = fakePdf("testPage")
        override suspend fun getDaemonPrinters(): List<String> = daemonPrinters
        override suspend fun printPdfOnDaemon(pdfBytes: ByteArray, printerName: String?, jobName: String): Result<Boolean> {
            daemonSpoolCalls += Triple(pdfBytes, printerName, jobName)
            return Result.success(spoolResult)
        }

        override suspend fun getSetting(key: String): String? = settings[key]
        override suspend fun getStringSetting(key: String, defaultValue: String): String = settings[key] ?: defaultValue
        override suspend fun getIntSetting(key: String, defaultValue: Int): Int = settings[key]?.toIntOrNull() ?: defaultValue
        override suspend fun getBooleanSetting(key: String, defaultValue: Boolean): Boolean = settings[key]?.toBooleanStrictOrNull() ?: defaultValue
        override suspend fun setSetting(key: String, value: String) { settings[key] = value }
        override suspend fun saveSettingsBatch(entries: Map<String, String>) { settings.putAll(entries) }

        // Unused BackofficeEngine stubs
        override suspend fun runSyncCycle(baseUrl: String, token: String, reconcileCatalog: Boolean) = Result.success(SyncCycleResult())
        override suspend fun pollSyncUpdates(baseUrl: String, token: String) = Result.success(0)
        override suspend fun reloadLocalMirrors() {}
        override suspend fun stopSyncLoop() {}
        override suspend fun stopSyncLoopAndAwait() {}
        override suspend fun startSyncLoop(intervalMs: Long) {}
        override suspend fun reconcileCatalog(baseUrl: String, token: String) = Result.success(0)
        override suspend fun pushSyncHeartbeat(baseUrl: String, token: String, syncStatus: String, lastSummary: String) {}
        override suspend fun restoreStorefrontFromLocalMaster(baseUrl: String, token: String) = Result.failure<MasterRestoreSummary>(UnsupportedOperationException())
        override suspend fun getStorefrontHealth(baseUrl: String, token: String?) = Result.failure<HealthResponse>(UnsupportedOperationException())
        override suspend fun getAllListings(): List<BackofficeListing> = emptyList()
        override suspend fun getListing(inventoryItemId: String): BackofficeListing? = null
        override suspend fun getListingBySku(sku: String): BackofficeListing? = null
        override suspend fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing> = emptyList()
        override suspend fun buildOrderReferenceLookup(): OrderReferenceLookup = OrderReferenceLookup(emptyMap(), emptyMap())
        override suspend fun updateListingStatus(inventoryItemId: String, listingStatus: String, askingPrice: Double, lastSyncedAt: String) {}
        override suspend fun getRemoteListings(baseUrl: String, token: String, status: String?) = Result.success(emptyList<StorefrontRemoteListing>())
        override suspend fun pushRemoteStatusUpdate(request: PushRemoteStatusUpdateRequest): Result<ListingResponse>? = null
        override suspend fun transitionToSold(request: TransitionToSoldRequest): BackofficeListing? = null
        override suspend fun transitionToReserved(request: TransitionToReservedRequest): BackofficeListing? = null
        override suspend fun transitionToActive(request: TransitionToActiveRequest): BackofficeListing? = null
        override suspend fun transitionToEnded(request: TransitionToEndedRequest): BackofficeListing? = null
        override suspend fun isWarehouseAvailable(): Boolean = false
        override suspend fun getWarehouseDatabaseNames(): List<String> = emptyList()
        override suspend fun getWarehouseDatabasePath(): String? = null
        override suspend fun setWarehouseDatabasePath(path: String) {}
        override suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> = emptyMap()
        override suspend fun getWarehouseAvailableCountries(): List<String> = emptyList()
        override suspend fun getWarehouseImageBytes(hash: String): ByteArray? = null
        override suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean = false
        override suspend fun clearWarehouseSystemNotes(inventoryItemId: String?): Int = 0
        override suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean = false
        override suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String) {}
        override suspend fun updateWarehouseStorefrontTracking(inventoryItemId: String, storefrontListingId: String, sku: String?, status: String, askingPrice: Double?, showcaseUrl: String?) {}
        override suspend fun clearAllWarehouseStorefrontTracking(): Int = 0
        override suspend fun isZeroPriceAllowed(): Boolean = false
        override suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome = error("unused")
        override suspend fun openItemInOmnix(inventoryItemId: String?, referenceItemId: String?, sku: String?, edit: Boolean) = Result.failure<OpenInOmnixResult>(UnsupportedOperationException())
        override suspend fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent> = emptyList()
        override suspend fun logSyncEvent(request: LogSyncEventRequest) {}
        override suspend fun getAllInquiries(): List<BackofficeInquiry> = emptyList()
        override suspend fun getInquiry(inquiryId: String): BackofficeInquiry? = null
        override suspend fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?) {}
        override suspend fun getAllReservations(): List<BackofficeReservation> = emptyList()
        override suspend fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation? = null
        override suspend fun saveReservation(params: SaveReservationParams) {}
        override suspend fun updateReservationStatus(reservationId: String, status: String, completedAt: String?, notes: String?) {}
        override suspend fun updateReservationDispatch(reservationId: String, status: String, completedAt: String?, dispatchedAt: String?, trackingNumber: String?, trackingCarrier: String?, notes: String?) {}
        override suspend fun extendReservationHold(reservationId: String, holdExpiresAt: String) {}
        override suspend fun updateReservationPostage(reservationId: String, postageAmount: Double) {}
        override suspend fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation> = emptyList()
        override suspend fun getStorefrontConfig(baseUrl: String, token: String) = Result.failure<StorefrontConfigPayload>(UnsupportedOperationException())
        override suspend fun refreshRemoteOrders(baseUrl: String, token: String) = Result.success(emptyList<StorefrontOrderDto>())
        override suspend fun updateRemoteOrder(baseUrl: String, token: String, request: UpdateStorefrontOrderRequest) = Result.success(Unit)
        override suspend fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> = emptyList()
        override suspend fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>) {}
        override suspend fun refreshRemoteCustomers(baseUrl: String, token: String) = Result.success(emptyList<StorefrontCustomerDto>())
        override suspend fun updateRemoteCustomer(baseUrl: String, token: String, request: UpdateStorefrontCustomerRequest) = Result.success(Unit)
        override suspend fun importOcfArchiveToLocalMirror(rawJson: String): LocalMirrorImportSummary = error("unused")
        override suspend fun importOcfArchiveRemote(baseUrl: String, token: String, rawJson: String) = Result.failure<OcfMigrationResponse>(UnsupportedOperationException())
        override suspend fun getAllStorefrontOrders(): List<StorefrontOrderDto> = emptyList()
        override suspend fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>) {}
        override suspend fun countStorefrontCustomers(): Long = 0L
        override suspend fun countStorefrontOrders(): Long = 0L
        override suspend fun countCmsAssets(): Long = 0L
        override suspend fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? = null
        override suspend fun aggregateStorefrontOrders(mirroredOrders: List<StorefrontOrderDto>?, completedOnly: Boolean, requireBuyerEmailForReservations: Boolean, includeSoldListings: Boolean, includeArchiveFile: Boolean, truncateDatesToIsoDay: Boolean, baseUrl: String): List<StorefrontOrderDto> = emptyList()
        override suspend fun isDaemonPaused(): Boolean = false
        override suspend fun isDaemonServiceActive(): Boolean = true
        override fun currentIsoTimestamp(): String = "2026-11-26T10:00:00Z"
        override suspend fun getMinimumBundleValue(): Double = 0.0
        override suspend fun setMinimumBundleValue(value: Double) {}
        override suspend fun loadEmailTemplatesConfig(): EmailTemplatesConfig = EmailTemplatesConfig()
        override suspend fun saveEmailTemplatesConfig(config: EmailTemplatesConfig) {}
        override suspend fun getShippingRateOptions(): List<ShippingRateOption> = emptyList()
        override suspend fun setShippingRateOptions(options: List<ShippingRateOption>) {}
        override suspend fun hasStorefrontConfigSnapshot(): Boolean = false
        override suspend fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) {}
        override suspend fun isStorefrontConfigDirty(): Boolean = false
        override suspend fun setStorefrontConfigDirty(dirty: Boolean) {}
        override suspend fun updateStorefrontConfig(baseUrl: String, token: String, payload: StorefrontConfigPayload) = Result.failure<StorefrontConfigPayload>(UnsupportedOperationException())
        override suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String) = Result.success("ok")
        override suspend fun getCmsAssetBytes(hash: String): ByteArray? = null
        override suspend fun saveCmsAsset(hash: String, contentType: String, data: ByteArray) {}
        override suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String) = Result.failure<ByteArray>(UnsupportedOperationException())
        override suspend fun uploadRemoteImage(baseUrl: String, token: String, hash: String, bytes: ByteArray, mimeType: String) = Result.success(Unit)
        override suspend fun getPluginsSnapshot(): List<PluginStateDto> = emptyList()
        override suspend fun savePluginsSnapshot(plugins: List<PluginStateDto>) {}
        override suspend fun getRemotePlugins(baseUrl: String, token: String) = Result.success(emptyList<PluginStateDto>())
        override suspend fun updateRemotePlugin(baseUrl: String, token: String, request: UpdatePluginRequest) = Result.failure<PluginStateDto>(UnsupportedOperationException())
        override suspend fun getRemoteVaultStatus(baseUrl: String, token: String) = Result.failure<VaultSnapshotStatusDto>(UnsupportedOperationException())
        override suspend fun uploadVaultBackup(baseUrl: String, token: String, encryptedBytes: ByteArray, sha256Hex: String, keyFingerprint: String) = Result.failure<VaultUploadResponseDto>(UnsupportedOperationException())
        override suspend fun downloadLatestVaultBackup(baseUrl: String, token: String) = Result.failure<ByteArray>(UnsupportedOperationException())
        override suspend fun getApiKeysStatus(baseUrl: String, token: String, ensurePulseKey: Boolean) = Result.failure<ApiKeysStatusResponse>(UnsupportedOperationException())
        override suspend fun rotateApiKey(baseUrl: String, token: String, target: String, newKey: String?, graceSeconds: Int?) = Result.failure<RotateApiKeyResponse>(UnsupportedOperationException())
        override suspend fun purgeAllRemoteListings(baseUrl: String, token: String, purge: Boolean, purgeOrders: Boolean, purgeCustomers: Boolean) = Result.failure<PurgeListingsResponse>(UnsupportedOperationException())
        override suspend fun clearAllStorefrontRecords() {}
        override suspend fun exportShopData(options: ShopExportOptions): ShopExportResult = error("unused")
        override suspend fun loadBackupEncryptionConfig(): BackupEncryptionConfig? = null
        override suspend fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) {}
        override suspend fun setEncryptLocalSnapshots(enabled: Boolean) {}
        override suspend fun isBackupIncludeWarehouseEnabled(): Boolean = false
        override suspend fun setBackupIncludeWarehouseEnabled(enabled: Boolean) {}
        override suspend fun isStorefrontVaultEnabled(): Boolean = false
        override suspend fun setStorefrontVaultEnabled(enabled: Boolean) {}
        override suspend fun getVaultLastUploadedEpochMs(): Long? = null
        override suspend fun recordVaultLastUploadedEpochMs(epochMs: Long) {}
        override suspend fun recordExternalEncryptedBackupEpochMs(epochMs: Long) {}
        override suspend fun computeCurrentBackupHealth(): BackupHealthSummary? = null
        override suspend fun computeDetailedBackupHealth(): BackupHealthSummary = BackupHealthSummary()
    }

    private class RecordingPrinter : DocumentPrinter {
        val localCalls = mutableListOf<String>()
        val pdfBytesCalls = mutableListOf<Triple<ByteArray, String?, String>>()

        override suspend fun printOrderSlipHtml(html: String): Boolean = true
        override suspend fun generateOrderSlipPdf(orderData: OrderSlipData, outputPath: String?): Boolean {
            localCalls += "orderSlip"
            return true
        }
        override suspend fun printDocumentPdf(orderData: OrderSlipData, printerName: String?, directPrint: Boolean): Boolean {
            localCalls += "orderSlip:$printerName:$directPrint"
            return true
        }
        override suspend fun printInvoicePdf(orderData: OrderSlipData, printerName: String?, directPrint: Boolean, outputPath: String?): Boolean {
            localCalls += "invoice:$printerName:$directPrint"
            return true
        }
        override suspend fun printPickingListPdf(orderData: OrderSlipData, printerName: String?, directPrint: Boolean, outputPath: String?): Boolean {
            localCalls += "pickingList:$printerName:$directPrint"
            return true
        }
        override suspend fun printBatchPickingListPdf(orders: List<OrderSlipData>, printerName: String?, directPrint: Boolean, outputPath: String?): Boolean {
            localCalls += "batchPickingList:$printerName:$directPrint"
            return true
        }
        override suspend fun printShippingLabel(orderData: OrderSlipData, printerName: String?, directPrint: Boolean, outputPath: String?): Boolean {
            localCalls += "shippingLabel:$printerName:$directPrint"
            return true
        }
        override suspend fun printTestPage(printerName: String?, labelMode: Boolean, directPrint: Boolean): Boolean {
            localCalls += "testPage:$printerName:$labelMode:$directPrint"
            return true
        }
        override suspend fun generateEmergencyRecoverySheetPdf(data: BackupRecoverySheetData, outputPath: String?, printerName: String?, directPrint: Boolean): Boolean {
            localCalls += "recoverySheet:$outputPath"
            return true
        }
        override suspend fun printPdfBytes(pdfBytes: ByteArray, printerName: String?, directPrint: Boolean, outputPath: String?, jobName: String): Boolean {
            pdfBytesCalls += Triple(pdfBytes, printerName, jobName)
            return true
        }
    }

    private val sampleOrder = OrderSlipData(
        reservationId = "res_1",
        date = "2026-11-26",
        sku = "SKU-1",
        specimenTitle = "1902 Crown",
        agreedPrice = 50.0,
        buyerName = "Ada",
        holdExpiresAt = "2026-12-01",
        orderRef = "ORD-1",
    )

    private val sampleRecovery = BackupRecoverySheetData(
        storeName = "Test Store",
        storefrontUrl = "https://shop.test",
        keyFingerprint = "FP-1",
        createdDate = "2026-11-26",
    )

    @Test
    fun `PC GUI with NAS daemon prints locally without requiring daemon printers`() = runTest {
        val engine = RecordingEngine(daemonPrinters = emptyList())
        // Even if a stale DAEMON_HOST setting existed, empty daemonPrinters forces LOCAL.
        engine.settings[BackofficeSettingKeys.PRINT_TARGET] = PrintTarget.DAEMON_HOST.settingValue
        val printer = RecordingPrinter()
        val caps = ClientCapabilities.desktopRemote()
        val router = DocumentPrintRouter(engine, printer, caps)

        assertFalse(shouldShowPrintTargetSelector(caps, engine.daemonPrinters))
        assertEquals(PrintTarget.LOCAL, router.resolveEffectiveTarget())

        val outcome = router.printShippingLabel(sampleOrder, "Brother_QL_800", directPrint = true)
        assertTrue(outcome.ok)
        assertEquals(PrintTarget.LOCAL, outcome.target)
        assertEquals(listOf("shippingLabel:Brother_QL_800:true"), printer.localCalls)
        assertTrue(engine.renderedKinds.isEmpty())
        assertTrue(engine.daemonSpoolCalls.isEmpty())
    }

    @Test
    fun `iPad GUI with NAS daemon fetches PDF bytes over RPC and dispatches via local AirPrint printPdfBytes`() = runTest {
        val engine = RecordingEngine(daemonPrinters = emptyList())
        val printer = RecordingPrinter()
        val caps = ClientCapabilities.iPadRemote()
        val router = DocumentPrintRouter(engine, printer, caps)

        assertFalse(shouldShowPrintTargetSelector(caps, engine.daemonPrinters))

        assertTrue(router.printOrderSlip(sampleOrder, "AIRPRINT", directPrint = false).ok)
        assertTrue(router.printInvoice(sampleOrder, "AIRPRINT", directPrint = false).ok)
        assertTrue(router.printPickingList(sampleOrder, "AIRPRINT", directPrint = false).ok)
        assertTrue(router.printBatchPickingList(listOf(sampleOrder), "AIRPRINT", directPrint = false).ok)
        assertTrue(router.printShippingLabel(sampleOrder, "AIRPRINT", directPrint = false).ok)
        assertTrue(router.printRecoverySheet(sampleRecovery).ok)
        assertTrue(router.printTestPage("AIRPRINT", labelMode = false).ok)

        assertEquals(
            listOf("orderSlip", "invoice", "pickingList", "batchPickingList", "shippingLabel", "recoverySheet", "testPage"),
            engine.renderedKinds,
        )
        assertEquals(7, printer.pdfBytesCalls.size)
        assertContentEquals("%PDF-1.4-orderSlip".encodeToByteArray(), printer.pdfBytesCalls[0].first)
        assertEquals("AIRPRINT", printer.pdfBytesCalls[0].second)
        assertTrue(printer.localCalls.isEmpty())
        assertTrue(engine.daemonSpoolCalls.isEmpty())
    }

    @Test
    fun `iPad GUI with PC daemon exposes Print Target selector and spools to daemon host printer when selected`() = runTest {
        val engine = RecordingEngine(daemonPrinters = listOf("Brother_QL_800", "HP_LaserJet"))
        val caps = ClientCapabilities.iPadRemote()

        assertTrue(shouldShowPrintTargetSelector(caps, engine.daemonPrinters))
        // Default target when unset is LOCAL (AirPrint)
        assertEquals(
            PrintTarget.LOCAL,
            PrintTarget.resolveEffective(null, caps.isRemoteEngine, engine.daemonPrinters),
        )

        // Switching to DAEMON_HOST exposes host printer queues instead of AIRPRINT/PDF_VIEWER
        assertEquals(
            listOf("SYSTEM_DEFAULT", "Brother_QL_800", "HP_LaserJet"),
            buildAvailablePrinterOptions(
                detectedPrinters = emptyList(),
                capabilities = caps,
                printTarget = PrintTarget.DAEMON_HOST,
                daemonPrinters = engine.daemonPrinters,
            ),
        )

        engine.settings[BackofficeSettingKeys.PRINT_TARGET] = PrintTarget.DAEMON_HOST.settingValue
        // Works even when local documentPrinter is null because spooling happens on the daemon host
        val router = DocumentPrintRouter(engine, documentPrinter = null, capabilities = caps)

        val labelOutcome = router.printShippingLabel(sampleOrder, "Brother_QL_800", directPrint = true)
        assertTrue(labelOutcome.ok)
        assertEquals(PrintTarget.DAEMON_HOST, labelOutcome.target)
        assertEquals(listOf("shippingLabel"), engine.renderedKinds)
        assertEquals(1, engine.daemonSpoolCalls.size)
        assertEquals("Brother_QL_800", engine.daemonSpoolCalls.single().second)

        // Client-only virtual printer names (PDF_VIEWER / AIRPRINT / SYSTEM_DEFAULT) sanitize to null (host default)
        val slipOutcome = router.printOrderSlip(sampleOrder, "AIRPRINT", directPrint = false)
        assertTrue(slipOutcome.ok)
        assertNull(engine.daemonSpoolCalls.last().second)
    }

    @Test
    fun `explicit local outputPath for recovery sheet stays local even when DAEMON_HOST target is selected`() = runTest {
        val engine = RecordingEngine(daemonPrinters = listOf("HP_LaserJet"))
        engine.settings[BackofficeSettingKeys.PRINT_TARGET] = PrintTarget.DAEMON_HOST.settingValue
        val printer = RecordingPrinter()
        val router = DocumentPrintRouter(engine, printer, ClientCapabilities.desktopRemote())

        val outcome = router.printRecoverySheet(sampleRecovery, outputPath = "/tmp/recovery.pdf")
        assertTrue(outcome.ok)
        assertEquals(PrintTarget.LOCAL, outcome.target)
        assertEquals(listOf("recoverySheet:/tmp/recovery.pdf"), printer.localCalls)
        assertTrue(engine.daemonSpoolCalls.isEmpty())
    }

    @Test
    fun `daemon render failure and missing local printer return structured failure outcomes`() = runTest {
        val failingEngine = RecordingEngine(daemonPrinters = listOf("Brother_QL_800"), renderShouldFail = true)
        failingEngine.settings[BackofficeSettingKeys.PRINT_TARGET] = PrintTarget.DAEMON_HOST.settingValue
        val hostRouter = DocumentPrintRouter(failingEngine, documentPrinter = null, capabilities = ClientCapabilities.iPadRemote())
        val hostOutcome = hostRouter.printOrderSlip(sampleOrder, "Brother_QL_800", directPrint = true)
        assertFalse(hostOutcome.ok)
        assertEquals(PrintTarget.DAEMON_HOST, hostOutcome.target)
        assertTrue(failingEngine.daemonSpoolCalls.isEmpty())

        val localNoPrinterRouter = DocumentPrintRouter(
            RecordingEngine(daemonPrinters = emptyList()),
            documentPrinter = null,
            capabilities = ClientCapabilities.desktopLocal(),
        )
        val localOutcome = localNoPrinterRouter.printOrderSlip(sampleOrder, "SYSTEM_DEFAULT", directPrint = false)
        assertFalse(localOutcome.ok)
        assertTrue(localOutcome.printerUnavailable)
    }

    @Test
    fun `switching Print Target reconciles incompatible local and host printer selections to SYSTEM_DEFAULT`() {
        val desktopRemote = ClientCapabilities.desktopRemote()
        val iPadRemote = ClientCapabilities.iPadRemote()
        val localPrinters = listOf("Local_Epson_L3150", "Shared_Network_HP")
        val daemonPrinters = listOf("Brother_QL_800", "Shared_Network_HP")

        val hostOptions = buildAvailablePrinterOptions(
            detectedPrinters = localPrinters,
            capabilities = desktopRemote,
            printTarget = PrintTarget.DAEMON_HOST,
            daemonPrinters = daemonPrinters,
        )
        assertEquals("SYSTEM_DEFAULT", reconcilePrinterSelectionForTarget("Local_Epson_L3150", hostOptions))
        assertEquals("SYSTEM_DEFAULT", reconcilePrinterSelectionForTarget("PDF_VIEWER", hostOptions))
        assertEquals("SYSTEM_DEFAULT", reconcilePrinterSelectionForTarget("AIRPRINT", hostOptions))
        assertEquals("Shared_Network_HP", reconcilePrinterSelectionForTarget("Shared_Network_HP", hostOptions))

        val localDesktopOptions = buildAvailablePrinterOptions(
            detectedPrinters = localPrinters,
            capabilities = desktopRemote,
            printTarget = PrintTarget.LOCAL,
            daemonPrinters = daemonPrinters,
        )
        assertEquals("SYSTEM_DEFAULT", reconcilePrinterSelectionForTarget("Brother_QL_800", localDesktopOptions))
        assertEquals("Shared_Network_HP", reconcilePrinterSelectionForTarget("Shared_Network_HP", localDesktopOptions))

        val localIpadOptions = buildAvailablePrinterOptions(
            detectedPrinters = emptyList(),
            capabilities = iPadRemote,
            printTarget = PrintTarget.LOCAL,
            daemonPrinters = daemonPrinters,
        )
        assertEquals("SYSTEM_DEFAULT", reconcilePrinterSelectionForTarget("Brother_QL_800", localIpadOptions))
        assertEquals("AIRPRINT", reconcilePrinterSelectionForTarget("AIRPRINT", localIpadOptions))
    }
}
