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

package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.platform.DaemonLifecyclePolicy
import org.edranor.omnix.backoffice.platform.WindowCloseAction
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest : SettingsViewModelTestBase() {

    @Test
    fun testSaveConnectivitySettings() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.saveConnectivitySettings(
            SaveConnectivitySettingsParams(
                url = "https://numismatics.store",
                token = "secret-token-xyz",
                intervalSeconds = 60,
                dbPath = "/var/omnix/warehouse.db",
            ),
        )
        advanceUntilIdle()

        assertEquals("https://numismatics.store", repository.getSetting("storefront_url"))
        assertEquals("secret-token-xyz", repository.getSetting("storefront_token"))
        assertEquals("60", repository.getSetting("storefront_sync_interval"))
        assertEquals("/var/omnix/warehouse.db", repository.getSetting("warehouse_db_path"))
    }

    @Test
    fun testAutostartToggle() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertTrue(viewModel.connectivityState.value.isAutostartSupported)
        assertFalse(viewModel.connectivityState.value.isAutostartEnabled)

        viewModel.toggleAutostart(true)
        advanceUntilIdle()

        assertTrue(viewModel.connectivityState.value.isAutostartEnabled)
        assertTrue(fakeAutostart.enabled)

        viewModel.toggleAutostart(false)
        advanceUntilIdle()

        assertFalse(viewModel.connectivityState.value.isAutostartEnabled)
        assertFalse(fakeAutostart.enabled)
    }

    @Test
    fun testToggleDaemonPersistsAndInvokesCallback() = runTest(testDispatcher) {
        advanceUntilIdle()
        assertTrue(viewModel.connectivityState.value.isDaemonRunning)

        var callbackFired = false
        viewModel.toggleDaemon(false) { callbackFired = true }
        advanceUntilIdle()

        assertTrue(callbackFired)
        assertFalse(viewModel.connectivityState.value.isDaemonRunning)
        assertEquals("true", repository.getSetting("sync_daemon_paused"))
        assertEquals(WindowCloseAction.EXIT_APPLICATION, DaemonLifecyclePolicy.resolveWindowCloseAction(repository))

        viewModel.toggleDaemon(true)
        advanceUntilIdle()
        assertTrue(viewModel.connectivityState.value.isDaemonRunning)
        assertEquals("false", repository.getSetting("sync_daemon_paused"))
        assertEquals(WindowCloseAction.MINIMIZE_TO_TRAY, DaemonLifecyclePolicy.resolveWindowCloseAction(repository))
    }

    @Test
    fun testHealthTestConnection() = runTest(testDispatcher) {
        viewModel.testStorefrontConnection()
        var attempts = 0
        while (viewModel.connectivityState.value.connectionStatus != "ONLINE" && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals("ONLINE", viewModel.connectivityState.value.connectionStatus)
    }

    @Test
    fun testDriftAuditDetectsIssues() = runTest(testDispatcher) {
        viewModel.runDriftAudit()
        var attempts = 0
        while (viewModel.driftAndArchiveState.value.auditIssues.isEmpty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val issues = viewModel.driftAndArchiveState.value.auditIssues
        assertEquals(3, issues.size)

        val priceDrift = issues.find { it.issueType == AuditIssueType.PRICE_DRIFT }
        assertNotNull(priceDrift)
        assertEquals("item_coin_1", priceDrift.inventoryItemId)
        assertEquals(99.0, priceDrift.remotePrice)
        assertEquals(120.0, priceDrift.localPrice)

        val ghostHold = issues.find { it.issueType == AuditIssueType.GHOST_HOLD }
        assertNotNull(ghostHold)
        assertEquals("item_coin_2", ghostHold.inventoryItemId)

        val orphan = issues.find { it.issueType == AuditIssueType.ORPHAN_LISTING }
        assertNotNull(orphan)
        assertEquals("item_deleted_3", orphan.inventoryItemId)
    }

    @Test
    fun testResolvePriceDrift() = runTest(testDispatcher) {
        viewModel.runDriftAudit()
        var attempts = 0
        while (viewModel.driftAndArchiveState.value.auditIssues.isEmpty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val priceDrift = viewModel.driftAndArchiveState.value.auditIssues.find { it.issueType == AuditIssueType.PRICE_DRIFT }!!
        viewModel.resolveAuditIssue(priceDrift, "RE_SYNC_PRICE")
        attempts = 0
        while (viewModel.driftAndArchiveState.value.auditIssues.size == 3 && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // Issue removed from active list
        val remaining = viewModel.driftAndArchiveState.value.auditIssues
        println("DEBUG: remaining.size=${remaining.size}, types=${remaining.map { it.issueType }}, feedback=${viewModel.feedbackState.value.feedbackMessage}")
        assertEquals(2, remaining.size)
        assertTrue(remaining.none { it.issueType == AuditIssueType.PRICE_DRIFT })
    }

    @Test
    fun testResetStorefrontAndBackofficePurgesAllListingsAndTracking() = runTest(testDispatcher) {
        repository.saveListing(
            inventoryItemId = "item_coin_1",
            storefrontListingId = "store_1",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 120.0,
            payloadJson = "{}",
        )
        assertEquals(1, repository.getAllListings().size)

        viewModel.resetStorefrontAndBackoffice()
        var attempts = 0
        while (viewModel.feedbackState.value.feedbackMessage?.contains("Storefront reset complete") != true && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }
        advanceUntilIdle()

        assertTrue(repository.getAllListings().isEmpty())
        assertTrue(fakeWarehouse.clearedAllTracking)
        assertTrue(viewModel.feedbackState.value.feedbackMessage?.contains("Storefront reset complete") == true)
    }

    @Test
    fun testResetStorefrontAndBackofficeClearsOcfArchivePathAndRecentSales() = runTest(testDispatcher) {
        val recentDate = org.edranor.omnix.backoffice.platform.PlatformTime.currentIsoTimestamp()
        val archiveFile = java.io.File.createTempFile("omnix-reset-ocf-", ".json")
        try {
            archiveFile.writeText(
                """
                {
                  "format": "omnix_common_v1",
                  "orders": [
                    {
                      "id": "ord_archive_1",
                      "orderNumber": "ARCH-1001",
                      "customerName": "Archive Collector",
                      "customerEmail": "collector@example.com",
                      "status": "COMPLETED",
                      "currency": "GBP",
                      "totalAmount": 175.0,
                      "createdAt": "$recentDate",
                      "items": [
                        {
                          "inventoryItemId": "item_archive_1",
                          "sku": "COIN-ARCH-1",
                          "title": "1902 Sovereign",
                          "price": 175.0,
                          "currency": "GBP"
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent(),
            )
            repository.setSetting(
                org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL,
                "https://shop.example.com",
            )
            repository.setSetting(
                org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_TOKEN,
                "",
            )
            repository.setSetting(
                org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.OCF_IMPORT_PATH,
                archiveFile.absolutePath,
            )
            val aggregator = org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator(repository)
            assertEquals(1, aggregator.mergeReservationsWithMirrorAndArchive().size)

            viewModel.resetStorefrontAndBackoffice(flushOrders = true)
            var attempts = 0
            while (viewModel.feedbackState.value.feedbackMessage?.contains("Storefront reset complete") != true && attempts++ < 50) {
                advanceUntilIdle()
                Thread.sleep(20)
            }
            advanceUntilIdle()

            assertEquals("", repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.OCF_IMPORT_PATH))
            assertEquals("", repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH))
            assertEquals("", viewModel.driftAndArchiveState.value.ocfImportPath)
            assertTrue(aggregator.mergeReservationsWithMirrorAndArchive().isEmpty())
        } finally {
            archiveFile.delete()
        }
    }

    @Test
    fun testPrinterSettingsPersistence() = runTest(testDispatcher) {
        viewModel.savePrinterSettings(
            documentPrinter = "HP-5470DW",
            labelPrinter = "Dymo-450",
            outputMode = "DIRECT",
        )
        advanceUntilIdle()

        assertEquals("HP-5470DW", repository.getSetting("printer_document"))
        assertEquals("Dymo-450", repository.getSetting("printer_label"))
        assertEquals("DIRECT", repository.getSetting("print_output_mode"))
        assertEquals("HP-5470DW", viewModel.printersAndTemplatesState.value.documentPrinter)
        assertEquals("Dymo-450", viewModel.printersAndTemplatesState.value.labelPrinter)
        assertEquals("DIRECT", viewModel.printersAndTemplatesState.value.printOutputMode)
    }

    @Test
    fun testTemplateSettingsPersistenceAndReset() = runTest(testDispatcher) {
        var initAttempts = 0
        while (viewModel.printersAndTemplatesState.value.shippingLabelReturnName.isEmpty() && initAttempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // Check defaults
        assertEquals(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME, viewModel.printersAndTemplatesState.value.shippingLabelReturnName)
        assertEquals(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME, viewModel.printersAndTemplatesState.value.packingSlipHeader)
        assertEquals("FRAGILE — PLEASE DO NOT BEND", viewModel.printersAndTemplatesState.value.shippingLabelFooterNote)
        assertTrue(viewModel.printersAndTemplatesState.value.shippingLabelReturnEnabled)
        assertTrue(viewModel.printersAndTemplatesState.value.packingSlipRemittanceForHoldsOnly)

        var savedFired = false
        viewModel.saveTemplateSettings(
            params = SaveTemplateSettingsParams(
                shippingLabelReturnEnabled = false,
                shippingLabelReturnName = "Custom Coin Shop",
                shippingLabelReturnAddress = "10 High Street, London",
                shippingLabelFooterNote = "HANDLE WITH CARE",
                shippingLabelPrintOrderRef = false,
                packingSlipHeader = "Custom Numismatics Ltd",
                packingSlipTagline = "Finest Ancient Coins",
                packingSlipInstructions = "Bank transfer to IBAN GB99...",
                packingSlipFooterNote = "All items guaranteed authentic.",
                packingSlipRemittanceForHoldsOnly = false,
                emailDispatchedSubject = "[{orderNumber}] Dispatched!",
                emailDispatchedBody = "Hi {customerName}, your items were sent.",
                emailInvoiceSubject = "Invoice for {orderNumber}",
                emailInvoiceBody = "Hi {customerName}, invoice attached.",
                emailPaymentSubject = "Paid: {orderNumber}",
                emailPaymentBody = "Hi {customerName}, received {totalAmount}.",
                emailEnquirySubject = "Enquiry: {sku}",
                emailEnquiryBody = "Hi {customerName}, re: {itemTitle}.",
            ),
            onSaved = { savedFired = true },
        )

        var attempts = 0
        while (!savedFired && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertTrue(savedFired)
        assertEquals("false", repository.getSetting("shipping_label_return_enabled"))
        assertEquals("Custom Coin Shop", repository.getSetting("shipping_label_return_name"))
        assertEquals("10 High Street, London", repository.getSetting("shipping_label_return_address"))
        assertEquals("HANDLE WITH CARE", repository.getSetting("shipping_label_footer_note"))
        assertEquals("false", repository.getSetting("shipping_label_print_order_ref"))
        assertEquals("Custom Numismatics Ltd", repository.getSetting("packing_slip_header"))
        assertEquals("Finest Ancient Coins", repository.getSetting("packing_slip_tagline"))
        assertEquals("Bank transfer to IBAN GB99...", repository.getSetting("packing_slip_instructions"))
        assertEquals("All items guaranteed authentic.", repository.getSetting("packing_slip_footer_note"))
        assertEquals("false", repository.getSetting("packing_slip_remittance_holds_only"))
        assertEquals("[{orderNumber}] Dispatched!", repository.getSetting("template_email_dispatched_subject"))

        // UI state reflected
        assertEquals("Custom Coin Shop", viewModel.printersAndTemplatesState.value.shippingLabelReturnName)
        assertFalse(viewModel.printersAndTemplatesState.value.shippingLabelReturnEnabled)
        assertEquals("Custom Numismatics Ltd", viewModel.printersAndTemplatesState.value.packingSlipHeader)

        // Reset to defaults
        var resetFired = false
        viewModel.resetTemplatesToDefaults(onReset = { resetFired = true })

        attempts = 0
        while (!resetFired && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertTrue(resetFired)
        assertEquals(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME, viewModel.printersAndTemplatesState.value.shippingLabelReturnName)
        assertTrue(viewModel.printersAndTemplatesState.value.shippingLabelReturnEnabled)
        assertEquals(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME, viewModel.printersAndTemplatesState.value.packingSlipHeader)
        assertEquals(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME, repository.getSetting("shipping_label_return_name"))
        assertEquals("true", repository.getSetting("shipping_label_return_enabled"))
    }

    @Test
    fun testLoadSettingsFetchesAndCachesPulseApiKey() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.connectivityState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals("pulse-initial-token", viewModel.connectivityState.value.pulseApiKey)
        assertEquals("pulse-initial-token", repository.getSetting("pulse_api_key"))
        assertEquals("database", viewModel.connectivityState.value.pulseKeySource)
        assertEquals("env", viewModel.connectivityState.value.storefrontKeySource)
    }

    @Test
    fun testRegenerateStorefrontApiKeyUpdatesRepositoryAndState() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.connectivityState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        viewModel.regenerateStorefrontApiKey()
        attempts = 0
        while ((viewModel.connectivityState.value.isRotatingStorefrontKey || viewModel.connectivityState.value.storefrontToken == "test-token") && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val newToken = viewModel.connectivityState.value.storefrontToken
        assertTrue(newToken.startsWith("omnix_sk_"))
        assertEquals(64 + "omnix_sk_".length, newToken.length)
        assertEquals(newToken, repository.getSetting("storefront_token"))
        assertEquals(newToken, serverAdminKey)
        assertEquals("database", viewModel.connectivityState.value.storefrontKeySource)
        assertEquals("2026-11-14T08:00:00Z", viewModel.connectivityState.value.storefrontKeyRotatedAt)
        assertEquals(1, viewModel.connectivityState.value.storefrontKeyRotationCount)
        assertFalse(viewModel.connectivityState.value.isKeyManagementError)
        assertTrue(viewModel.connectivityState.value.keyManagementMessage?.contains("Storefront API Key regenerated") == true)
        assertEquals(listOf("storefront"), keyRotationTargets)
        assertFalse(viewModel.feedbackState.value.isError)
    }

    @Test
    fun testUpdateStorefrontKeyAutoRotateDaysPersistsSettingAndUpdatesState() = runTest(testDispatcher) {
        assertEquals(0, viewModel.connectivityState.value.storefrontKeyAutoRotateDays)

        viewModel.updateStorefrontKeyAutoRotateDays(90)
        advanceUntilIdle()

        assertEquals(90, viewModel.connectivityState.value.storefrontKeyAutoRotateDays)
        assertEquals("90", repository.getSetting("storefront_key_auto_rotate_days"))
        assertFalse(viewModel.feedbackState.value.isError)

        viewModel.updateStorefrontKeyAutoRotateDays(0)
        advanceUntilIdle()

        assertEquals(0, viewModel.connectivityState.value.storefrontKeyAutoRotateDays)
        assertEquals("0", repository.getSetting("storefront_key_auto_rotate_days"))
    }

    @Test
    fun testRegeneratePulseApiKeyUpdatesRepositoryAndState() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.connectivityState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        viewModel.regeneratePulseApiKey()
        attempts = 0
        while ((viewModel.connectivityState.value.isRotatingPulseKey || viewModel.connectivityState.value.pulseApiKey == "pulse-initial-token") && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val newPulseKey = viewModel.connectivityState.value.pulseApiKey
        assertTrue(newPulseKey.startsWith("omnix_pk_"))
        assertEquals(64 + "omnix_pk_".length, newPulseKey.length)
        assertEquals(newPulseKey, repository.getSetting("pulse_api_key"))
        assertEquals(newPulseKey, serverPulseKey)
        assertEquals("database", viewModel.connectivityState.value.pulseKeySource)
        assertEquals(1, viewModel.connectivityState.value.pulseKeyRotationCount)
        assertFalse(viewModel.connectivityState.value.isKeyManagementError)
        assertTrue(viewModel.connectivityState.value.keyManagementMessage?.contains("re-pair") == true)
        assertEquals(listOf("pulse"), keyRotationTargets)
        assertFalse(viewModel.feedbackState.value.isError)
        assertTrue(viewModel.feedbackState.value.feedbackMessage?.contains("re-pair") == true)
    }

    @Test
    fun testRegeneratePulseApiKeyFailureSurfacesInlineError() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.connectivityState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        viewModel.regeneratePulseApiKey(currentToken = "wrong-token")
        attempts = 0
        while ((viewModel.connectivityState.value.isRotatingPulseKey || !viewModel.connectivityState.value.isKeyManagementError) && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals(0, viewModel.connectivityState.value.pulseKeyRotationCount)
        assertTrue(viewModel.connectivityState.value.isKeyManagementError)
        assertTrue(viewModel.connectivityState.value.keyManagementMessage?.contains("Failed to regenerate Omnix Pulse API Key") == true)
    }

    @Test
    fun testBuildPulsePairingUriEncodesDeepLinkParameters() {
        val uri = buildPulsePairingUri(
            name = "Sample Coin Shop",
            url = "https://store.example.com/",
            token = "omnix_pk_abc123",
        )
        assertTrue(uri.startsWith("omnixpulse://pair?v=1&"))
        assertTrue(uri.contains("name=Sample+Coin+Shop"))
        assertTrue(uri.contains("url=https%3A%2F%2Fstore.example.com"))
        assertTrue(uri.contains("token=omnix_pk_abc123"))
    }

    @Test
    fun testLoadSettingsPopulatesLocalIpcToken() = runTest {
        repository.setSetting(
            org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.LOCAL_IPC_TOKEN,
            "local_ipc_bearer_secret_42",
        )
        val viewModel = SettingsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient(),
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
        )
        assertEquals("local_ipc_bearer_secret_42", viewModel.connectivityState.value.localIpcToken)
    }

    @Test
    fun testBackofficePluginsAndDefaultExportDirSettings() = runTest {
        val vm = SettingsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient(),
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
        )
        val initialPlugins = vm.policiesState.value.backofficePlugins
        assertEquals(1, initialPlugins.size)
        assertEquals(
            org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
            initialPlugins.first().id,
        )
        assertTrue(initialPlugins.first().isEnabled)

        vm.setBackofficePluginEnabled(
            org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
            false,
        )
        assertFalse(vm.policiesState.value.backofficePlugins.first().isEnabled)
        assertFalse(vm.feedbackState.value.isError)

        vm.updateBackofficePluginConfiguration(
            org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
            kotlinx.serialization.json.buildJsonObject {
                put("delimiter", kotlinx.serialization.json.JsonPrimitive(";"))
                put("includeBom", kotlinx.serialization.json.JsonPrimitive(true))
            },
        )
        assertEquals(
            ";",
            vm.policiesState.value.backofficePlugins.first().config["delimiter"]?.toString()?.trim('"'),
        )
        assertFalse(vm.feedbackState.value.isError)

        vm.saveDefaultReportExportDir("~/Accounting/2026")
        assertEquals("~/Accounting/2026", vm.policiesState.value.defaultReportExportDir)
        assertEquals(
            "~/Accounting/2026",
            repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR),
        )

        vm.registerCustomBackofficePlugin(
            org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor(
                id = "custom:xero-export",
                name = "Xero Export",
                hook = org.edranor.omnix.backoffice.plugins.BackofficePluginHook.REPORT_EXPORTER,
                executable = "python3",
                arguments = "{plugin_dir}/xero.py",
            ),
        )
        assertTrue(vm.policiesState.value.backofficePlugins.any { it.id == "custom:xero-export" })
        assertFalse(vm.feedbackState.value.isError)

        vm.removeCustomBackofficePlugin("custom:xero-export")
        assertFalse(vm.policiesState.value.backofficePlugins.any { it.id == "custom:xero-export" })
        assertFalse(vm.feedbackState.value.isError)
    }

    @Test
    fun testPluginSchemaFieldValidationCatchesInvalidNumbersAndBlankRequiredFields() {
        val schema = listOf(
            org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema(
                key = "vatRatePercent",
                label = "VAT Rate (%)",
                type = "number",
                required = true,
            ),
            org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema(
                key = "label",
                label = "Tax Label",
                type = "string",
                required = true,
            ),
        )

        val invalidErrors = validateSchemaConfigFields(
            schema = schema,
            textValues = mapOf("vatRatePercent" to "abc", "label" to "   "),
        )
        assertEquals(2, invalidErrors.size)
        assertTrue(invalidErrors["vatRatePercent"]?.contains("valid number") == true)
        assertTrue(invalidErrors["label"]?.contains("required") == true)

        val validErrors = validateSchemaConfigFields(
            schema = schema,
            textValues = mapOf("vatRatePercent" to "19.0", "label" to "MwSt"),
        )
        assertTrue(validErrors.isEmpty())
    }
}
