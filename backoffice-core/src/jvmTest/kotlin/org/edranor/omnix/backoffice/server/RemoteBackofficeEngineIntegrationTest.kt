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

package org.edranor.omnix.backoffice.server

import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.runtime.BackofficeServiceHost
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.domain.LogSyncEventRequest
import org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RemoteBackofficeEngineIntegrationTest {

    @Test
    fun `BackofficeRuntimeConfig parses api-token, remote-url, and remote-token from args and env`() {
        val cfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = arrayOf("--api-token=srv_tok_1", "--remote-url=https://nas.local:8090", "--remote-token=cli_tok_2"),
            env = emptyMap(),
            dbPathProperty = null,
            userHome = "/home/tester",
            osName = "Linux",
        )
        assertEquals("srv_tok_1", cfg.apiToken)
        assertEquals("https://nas.local:8090", cfg.remoteUrl)
        assertEquals("cli_tok_2", cfg.remoteToken)

        val envCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = emptyArray(),
            env = mapOf(
                "OMNIX_API_TOKEN" to "env_srv",
                "OMNIX_REMOTE_URL" to "http://10.0.0.5:8090",
                "OMNIX_REMOTE_TOKEN" to "env_cli",
            ),
            dbPathProperty = null,
            userHome = "/home/tester",
            osName = "Linux",
        )
        assertEquals("env_srv", envCfg.apiToken)
        assertEquals("http://10.0.0.5:8090", envCfg.remoteUrl)
        assertEquals("env_cli", envCfg.remoteToken)
    }

    @Test
    fun `RemoteBackofficeEngine enforces auth and round-trips core engine operations against live host`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-engine-test").toFile()
        val freePort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_test_token_987654321"
        val dbFile = File(tempDir, "backoffice.db")
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = dbFile,
                apiHost = "127.0.0.1",
                apiPort = freePort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$freePort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            // 1. Unauthorized requests to /api/v1/engine/state and /api/v1/engine/rpc must fail with 401
            val unauthState = URI("http://127.0.0.1:$freePort/api/v1/engine/state").toURL().openConnection() as HttpURLConnection
            unauthState.requestMethod = "GET"
            assertEquals(401, unauthState.responseCode)
            unauthState.disconnect()

            val unauthRpc = URI("http://127.0.0.1:$freePort/api/v1/engine/rpc").toURL().openConnection() as HttpURLConnection
            unauthRpc.requestMethod = "POST"
            unauthRpc.doOutput = true
            unauthRpc.setRequestProperty("Content-Type", "application/json")
            unauthRpc.outputStream.use { it.write("""{"method":"isDaemonPaused"}""".toByteArray()) }
            assertEquals(401, unauthRpc.responseCode)
            unauthRpc.disconnect()

            // 2. Settings single & batch CRUD
            remoteEngine.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, "Remote Numismatics")
            assertEquals("Remote Numismatics", remoteEngine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME))

            remoteEngine.saveSettingsBatch(
                mapOf(
                    BackofficeSettingKeys.STOREFRONT_TAGLINE to "Curated Coins",
                    BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE to "15.50",
                ),
            )
            assertEquals("Curated Coins", remoteEngine.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE))
            assertEquals(15.50, remoteEngine.getMinimumBundleValue(), 0.001)

            // 3. CMS config snapshot & binary CMS asset round-trip
            val cfgPayload = StorefrontConfigPayload(
                branding = StorefrontBranding(storeName = "Remote Numismatics", tagline = "Curated Coins"),
                aboutPage = StorefrontAboutPage(headline = "About Us", bodyMarkdown = "Hello remote world"),
                termsPage = StorefrontTermsPage(),
                contactPage = StorefrontContactPage(),
            )
            remoteEngine.saveStorefrontConfigSnapshot(cfgPayload)
            assertTrue(remoteEngine.hasStorefrontConfigSnapshot())
            assertEquals("Hello remote world", remoteEngine.getStorefrontConfigSnapshot()?.aboutPage?.bodyMarkdown)

            val assetBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            remoteEngine.saveCmsAsset("hash_remote_png_0123456789", "image/png", assetBytes)
            assertContentEquals(assetBytes, remoteEngine.getCmsAssetBytes("hash_remote_png_0123456789"))
            assertEquals(1L, remoteEngine.countCmsAssets())

            // 4. Customers, orders, reservations, sync events
            val customer = StorefrontCustomerDto(
                id = "cust_remote_1",
                email = "collector@example.test",
                name = "Ada Collector",
                status = "ACTIVE",
            )
            remoteEngine.upsertStorefrontCustomers(listOf(customer))
            assertEquals(1L, remoteEngine.countStorefrontCustomers())
            assertEquals("Ada Collector", remoteEngine.getAllStorefrontCustomers().single().fullName)

            val order = StorefrontOrderDto(
                id = "ord_remote_1",
                orderNumber = "ORD-2026-9001",
                customerId = "cust_remote_1",
                customerEmail = "collector@example.test",
                customerName = "Ada Collector",
                status = "PAID",
                subtotalAmount = 120.0,
                shippingOptionId = "std",
                shippingLabel = "Tracked",
                shippingAmount = 5.0,
                totalAmount = 125.0,
                currency = "GBP",
                paymentMethod = "STRIPE",
                createdAt = "2026-11-23T10:00:00Z",
                updatedAt = "2026-11-23T10:00:00Z",
            )
            remoteEngine.upsertStorefrontOrders(listOf(order))
            assertEquals(1L, remoteEngine.countStorefrontOrders())

            remoteEngine.saveReservation(
                SaveReservationParams(
                    reservationId = "res_remote_1",
                    inventoryItemId = "inv_remote_1",
                    storefrontListingId = "lst_remote_1",
                    sku = "COIN-90001",
                    itemTitle = "1902 Sovereign",
                    buyerName = "Ada Collector",
                    buyerEmail = "collector@example.test",
                    buyerPostalAddress = "1 High Street",
                    agreedPrice = 495.0,
                    reservedAt = "2026-11-23T10:00:00Z",
                    holdExpiresAt = "2026-11-30T10:00:00Z",
                ),
            )
            val savedRes = remoteEngine.getReservationForInventoryItem("inv_remote_1")
            assertNotNull(savedRes)
            assertEquals("COIN-90001", savedRes.sku)

            remoteEngine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_remote_1",
                    timestamp = "2026-11-23T10:01:00Z",
                    eventType = "INFO",
                    inventoryItemId = "inv_remote_1",
                    channel = "DIRECT",
                    summary = "Remote RPC smoke test",
                ),
            )
            assertTrue(remoteEngine.getRecentSyncEvents(10).any { it.eventId == "evt_remote_1" })

            // 5. Backup encryption config & health
            val encCfg = BackupEncryptionConfig(
                publicKeyBase64 = "pub_b64",
                wrappedPrivateKeyBase64 = "priv_b64",
                kdfSaltBase64 = "salt_b64",
                keyFingerprint = "ABCD-1234",
            )
            remoteEngine.saveBackupEncryptionConfig(encCfg)
            assertEquals("ABCD-1234", remoteEngine.loadBackupEncryptionConfig()?.keyFingerprint)
            assertNotNull(remoteEngine.computeDetailedBackupHealth())
            assertFalse(remoteEngine.isDaemonPaused())

            // 6. Live state snapshot polling
            assertTrue(remoteEngine.refreshLiveStateNow())
            assertEquals(host.engine.syncGeneration.value, remoteEngine.syncGeneration.value)
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }
}
