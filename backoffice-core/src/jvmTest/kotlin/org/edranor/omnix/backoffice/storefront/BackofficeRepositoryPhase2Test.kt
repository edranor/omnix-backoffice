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

package org.edranor.omnix.backoffice.storefront

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.platform.BackofficeSecretVault
import org.edranor.omnix.backoffice.platform.OmnixBackupCrypto
import org.edranor.omnix.backoffice.platform.SqliteDatabaseBackupManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipGenerator
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackofficeRepositoryPhase2Test {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun testOnConflictListingFiresSkuTriggerAndPreservesCreatedAt() {
        repository.saveListing(
            inventoryItemId = "item_conflict_1",
            storefrontListingId = "lst_c1",
            sku = "COIN-1001",
            listingStatus = "ACTIVE",
            askingPrice = 50.0,
            payloadJson = "{}",
            createdAt = "2025-01-01T00:00:00Z",
        )
        assertEquals("2025-01-01T00:00:00Z", repository.getListing("item_conflict_1")?.created_at)

        // Same SKU updates cleanly and preserves created_at
        repository.saveListing(
            inventoryItemId = "item_conflict_1",
            storefrontListingId = "lst_c1",
            sku = "COIN-1001",
            listingStatus = "RESERVED",
            askingPrice = 55.0,
            payloadJson = "{}",
        )
        val sameSku = repository.getListing("item_conflict_1")
        assertNotNull(sameSku)
        assertEquals("2025-01-01T00:00:00Z", sameSku.created_at)
        assertEquals("RESERVED", sameSku.listing_status)

        // Changed SKU via ON CONFLICT DO UPDATE fires trg_prevent_sku_mutation
        assertFailsWith<Exception> {
            repository.saveListing(
                inventoryItemId = "item_conflict_1",
                storefrontListingId = "lst_c1",
                sku = "COIN-9999",
                listingStatus = "ACTIVE",
                askingPrice = 55.0,
                payloadJson = "{}",
            )
        }
        assertEquals("COIN-1001", repository.getListing("item_conflict_1")?.sku)
    }

    @Test
    fun testGetReservationForInventoryItemWithMultipleRowsAndQuotedSecrets() {
        repository.saveReservation(
            reservationId = "res_old_exp",
            inventoryItemId = "item_multi_res",
            storefrontListingId = "lst_m1",
            sku = "COIN-2001",
            itemTitle = "Coin A",
            buyerName = "Old Buyer",
            buyerEmail = "old@example.com",
            buyerPostalAddress = null,
            agreedPrice = 20.0,
            status = "EXPIRED_RELEASED",
            reservedAt = "2026-01-01T10:00:00Z",
            holdExpiresAt = "2026-01-08T10:00:00Z",
        )
        repository.saveReservation(
            reservationId = "res_active_hold",
            inventoryItemId = "item_multi_res",
            storefrontListingId = "lst_m1",
            sku = "COIN-2001",
            itemTitle = "Coin A",
            buyerName = "Active Buyer",
            buyerEmail = "active@example.com",
            buyerPostalAddress = null,
            agreedPrice = 20.0,
            status = "PENDING_PAYMENT",
            reservedAt = "2026-02-01T10:00:00Z",
            holdExpiresAt = "2026-02-08T10:00:00Z",
        )

        val picked = repository.getReservationForInventoryItem("item_multi_res")
        assertNotNull(picked)
        assertEquals("res_active_hold", picked.reservation_id)

        repository.setSetting("smtp_pass", "\"quoted-secret-with-quotes\"")
        assertEquals("\"quoted-secret-with-quotes\"", repository.getSetting("smtp_pass"))

        val html = OrderSlipGenerator.generateOrderSlipHtml(
            OrderSlipData(
                reservationId = "RES-XSS",
                date = "2026-11-17",
                sku = "SKU<script>",
                specimenTitle = "<img src=x onerror=alert(1)>",
                agreedPrice = 10.0,
                buyerName = "<script>alert(2)</script>",
                holdExpiresAt = "2026-11-24",
                lineItems = listOf(OrderSlipLineItem(sku = "SKU<1>", title = "<svg onload=alert(3)>", price = 10.0)),
            ),
        )
        assertFalse(html.contains("<script>alert(2)</script>"))
        assertFalse(html.contains("<svg onload=alert(3)>"))
        assertTrue(html.contains("&lt;script&gt;alert(2)&lt;/script&gt;"))

        val pickHtml = OrderSlipGenerator.generatePickingListHtml(
            OrderSlipData(
                reservationId = "RES-PICK",
                date = "2026-11-17",
                sku = "SKU-1",
                specimenTitle = "<b>Item</b>",
                agreedPrice = 10.0,
                buyerName = "<script>alert(4)</script>",
                holdExpiresAt = "2026-11-24",
            ),
        )
        assertFalse(pickHtml.contains("<script>alert(4)</script>"))
        assertTrue(pickHtml.contains("&lt;script&gt;alert(4)&lt;/script&gt;"))
    }

    @Test
    fun testSecretSettingsEncryptedAtRestRejectAadSwapAndMigrateLegacyPlaintext() {
        val rawDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val rawDb = BackofficeDatabaseManager.initializeDatabase(rawDriver)
        val rawRepo = BackofficeRepository(rawDb)

        rawRepo.setSetting("storefront_token", "omnix_sk_secret_token_123")
        rawRepo.setSetting("pulse_api_key", "omnix_pk_pulse_456")
        rawRepo.setSetting("smtp_pass", "\"quoted!pass\"")
        rawRepo.saveStorefrontConfigSnapshot(
            StorefrontConfigPayload(
                branding = StorefrontBranding(storeName = "Encrypted Config Shop"),
                contactPage = StorefrontContactPage(publicEmail = "contact@example.com"),
                termsPage = StorefrontTermsPage(termsMarkdown = "Terms"),
                smtpConfig = org.edranor.omnix.backoffice.storefront.domain.SmtpServerConfig(
                    host = "smtp.example.com",
                    user = "shop@example.com",
                    pass = "super-secret-smtp",
                ),
            ),
        )

        // Raw SQL rows must be enc:bo1:... ciphertext, never plaintext
        val storedToken = rawDb.backofficeDatabaseQueries.getSetting("storefront_token").executeAsOneOrNull()
        val storedConfig = rawDb.backofficeDatabaseQueries.getSetting("storefront_config_json").executeAsOneOrNull()
        assertNotNull(storedToken)
        assertNotNull(storedConfig)
        assertTrue(storedToken.startsWith("enc:bo1:"))
        assertFalse(storedToken.contains("omnix_sk_secret_token_123"))
        assertTrue(storedConfig.startsWith("enc:bo1:"))
        assertFalse(storedConfig.contains("super-secret-smtp"))

        // Transparent repository reads recover exact plaintext & config
        assertEquals("omnix_sk_secret_token_123", rawRepo.getSetting("storefront_token"))
        assertEquals("omnix_pk_pulse_456", rawRepo.getSetting("pulse_api_key"))
        assertEquals("\"quoted!pass\"", rawRepo.getSetting("smtp_pass"))
        assertEquals("super-secret-smtp", rawRepo.getStorefrontConfigSnapshot()?.smtpConfig?.pass)

        // Transplanting ciphertext across setting keys must fail AAD check and return null
        rawDb.backofficeDatabaseQueries.setSetting("pulse_api_key", storedToken)
        assertNull(rawRepo.getSetting("pulse_api_key"))

        // Legacy plaintext row written directly to SQLite is transparently decrypted & lazily wrapped
        rawDb.backofficeDatabaseQueries.setSetting("payment_paypal_secret", "legacy_plaintext_secret")
        assertEquals("legacy_plaintext_secret", rawRepo.getSetting("payment_paypal_secret"))
        val rewrapped = rawDb.backofficeDatabaseQueries.getSetting("payment_paypal_secret").executeAsOneOrNull()
        assertNotNull(rewrapped)
        assertTrue(rewrapped.startsWith("enc:bo1:"))

        rawDriver.close()
    }

    @Test
    fun testFileBackedKekWrapsSecretsAtRestAndEncryptedBackupRestoresPortablyToNewHost() = runTest {
        val tempRoot = Files.createTempDirectory("omnix-kek-portable-test-").toFile()
        val srcDir = File(tempRoot, "source").apply { mkdirs() }
        val dstDir = File(tempRoot, "fresh-host").apply { mkdirs() }
        val srcDbFile = File(srcDir, "backoffice.db")
        val dstDbFile = File(dstDir, "backoffice.db")
        val archiveFile = File(tempRoot, "portable.omnixbak")
        val passphrase = "recovery-passphrase-2026".toCharArray()

        val srcManaged = BackofficeDatabaseFactory.createManagedDatabase(srcDbFile)
        val dstManaged = BackofficeDatabaseFactory.createManagedDatabase(dstDbFile)
        try {
            val srcRepo = BackofficeRepository(srcManaged.database)
            srcRepo.setSetting("storefront_token", "omnix_sk_live_portable")
            srcRepo.setSetting("smtp_pass", "smtp_live_secret")

            // Verify .kek exists and raw SQLite file stores enc:bo1:... (not plaintext)
            val srcKek = BackofficeSecretVault.kekFileFor(srcDbFile)
            assertTrue(srcKek.exists() && srcKek.length() == 32L)
            DriverManager.getConnection("jdbc:sqlite:${srcDbFile.absolutePath}").use { c ->
                c.prepareStatement("SELECT value FROM backoffice_settings WHERE key = 'storefront_token'").use { s ->
                    s.executeQuery().use { rs ->
                        assertTrue(rs.next())
                        val v = rs.getString(1)
                        assertTrue(v.startsWith("enc:bo1:"))
                        assertFalse(v.contains("omnix_sk_live_portable"))
                    }
                }
            }

            // Export encrypted .omnixbak backup
            val srcBackup = SqliteDatabaseBackupManager(
                dbFile = srcDbFile,
                driver = srcManaged.driver!!,
                backupDir = File(srcDir, "backups"),
            )
            val encCfg = OmnixBackupCrypto.generateKeyConfig(passphrase = passphrase, kdfIterations = 100_000)
            srcBackup.setEncryptionConfig(encCfg)
            srcRepo.saveBackupEncryptionConfig(encCfg)

            val createRes = srcBackup.createBackup(
                destinationPath = archiveFile.absolutePath,
                encrypt = true,
                includeWarehouseDatabases = false,
            )
            assertTrue(createRes.isSuccess, "Encrypted backup failed: ${createRes.exceptionOrNull()}")

            // Restore onto fresh host WITHOUT copying srcKek
            val dstBackup = SqliteDatabaseBackupManager(
                dbFile = dstDbFile,
                driver = dstManaged.driver!!,
                backupDir = File(dstDir, "backups"),
            )
            val restoreRes = dstBackup.restoreFromBackup(
                backupPath = archiveFile.absolutePath,
                passphrase = passphrase,
                restoreWarehouseDatabases = false,
            )
            assertTrue(restoreRes.isSuccess, "Portable restore failed: ${restoreRes.exceptionOrNull()}")

            val dstRepo = BackofficeRepository(dstManaged.database)
            assertEquals("omnix_sk_live_portable", dstRepo.getSetting("storefront_token"))
            assertEquals("smtp_live_secret", dstRepo.getSetting("smtp_pass"))

            // Restored host must have its own distinct .kek and wrapped ciphertext on disk
            val dstKek = BackofficeSecretVault.kekFileFor(dstDbFile)
            assertTrue(dstKek.exists() && dstKek.length() == 32L)
            assertNotEquals(srcKek.readBytes().toList(), dstKek.readBytes().toList())
            DriverManager.getConnection("jdbc:sqlite:${dstDbFile.absolutePath}").use { c ->
                c.prepareStatement("SELECT value FROM backoffice_settings WHERE key = 'storefront_token'").use { s ->
                    s.executeQuery().use { rs ->
                        assertTrue(rs.next())
                        assertTrue(rs.getString(1).startsWith("enc:bo1:"))
                    }
                }
            }
        } finally {
            srcManaged.close()
            dstManaged.close()
            tempRoot.deleteRecursively()
        }
    }
}
