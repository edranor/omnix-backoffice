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

package org.edranor.omnix.backoffice.ui.customers

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.AppDependencies
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.runtime.BackofficeServiceHost
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.ui.BackofficeAppSession
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CustomersViewModelTest {

    private lateinit var repository: BackofficeRepository
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var tempDir: File

    private val minimalOcfJson = """
        {
          "format": "omnix_common_v1",
          "version": "1.0",
          "source": "External Store",
          "items": [],
          "customers": [
            {
              "email": "clara@example.co.uk",
              "name": "Clara Collector",
              "invoiceApproved": true
            }
          ],
          "orders": []
        }
    """.trimIndent()

    @Before
    fun setUp() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
        apiClient = StorefrontApiClient()
        tempDir = Files.createTempDirectory("omnix-customers-vm-test-").toFile()
    }

    @After
    fun tearDown() {
        apiClient.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun `remote engine isolates OCF_IMPORT_PATH on init and does not clobber daemon setting on import`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val engine = LocalBackofficeEngine(repository = repository, apiClient = apiClient)

        repository.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, "/srv/omnix/host-ocf.json")
        repository.setSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH, "/srv/omnix/host-drupal.json")

        val vm = CustomersViewModel(
            engine = engine,
            ioDispatcher = dispatcher,
            scope = scope,
            capabilities = ClientCapabilities.desktopRemote(),
        )
        try {
            advanceUntilIdle()
            assertEquals(
                "",
                vm.uiState.value.ocfImportPath,
                "Remote thin client must not load daemon-host OCF_IMPORT_PATH or DRUPAL_ARCHIVE_ORDERS_PATH into local UI state",
            )

            val clientOcfFile = File(tempDir, "client-ocf-import.json").apply {
                writeText(minimalOcfJson)
            }
            vm.importOcfData(clientOcfFile.absolutePath)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isError, "Expected OCF import to succeed: ${vm.uiState.value.feedbackMessage}")
            assertEquals(clientOcfFile.absolutePath, vm.uiState.value.ocfImportPath)
            assertEquals(1, vm.uiState.value.customers.size)
            assertEquals("clara@example.co.uk", vm.uiState.value.customers.single().email)
            assertEquals(
                "/srv/omnix/host-ocf.json",
                repository.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH),
                "Remote thin client must not overwrite daemon-host OCF_IMPORT_PATH setting",
            )
        } finally {
            vm.close()
        }
    }

    @Test
    fun `local desktop loads saved OCF_IMPORT_PATH with Drupal fallback and persists imported path`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val engine = LocalBackofficeEngine(repository = repository, apiClient = apiClient)

        repository.setSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH, "/local/drupal-archive.json")

        val vm = CustomersViewModel(
            engine = engine,
            ioDispatcher = dispatcher,
            scope = scope,
        )
        try {
            advanceUntilIdle()
            assertEquals(ClientCapabilities.desktopLocal(), vm.capabilities)
            assertEquals(
                "/local/drupal-archive.json",
                vm.uiState.value.ocfImportPath,
                "Local desktop should load DRUPAL_ARCHIVE_ORDERS_PATH fallback when OCF_IMPORT_PATH is unset",
            )

            val localOcfFile = File(tempDir, "local-ocf-import.json").apply {
                writeText(minimalOcfJson)
            }
            vm.importOcfData(localOcfFile.absolutePath)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isError, "Expected local OCF import to succeed: ${vm.uiState.value.feedbackMessage}")
            assertEquals(localOcfFile.absolutePath, vm.uiState.value.ocfImportPath)
            assertEquals(
                localOcfFile.absolutePath,
                repository.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH),
                "Local desktop must persist imported OCF_IMPORT_PATH setting",
            )
            assertTrue(vm.uiState.value.customers.any { it.email == "clara@example.co.uk" })
        } finally {
            vm.close()
        }
    }

    @Test
    fun `local desktop prefers OCF_IMPORT_PATH over DRUPAL_ARCHIVE_ORDERS_PATH on init`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val engine = LocalBackofficeEngine(repository = repository, apiClient = apiClient)

        repository.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, "/local/primary-ocf.json")
        repository.setSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH, "/local/drupal-archive.json")

        val vm = CustomersViewModel(
            engine = engine,
            ioDispatcher = dispatcher,
            scope = scope,
        )
        try {
            advanceUntilIdle()
            assertEquals("/local/primary-ocf.json", vm.uiState.value.ocfImportPath)
        } finally {
            vm.close()
        }
    }

    @Test
    fun `remote HTTP RPC via BackofficeAppSession imports client OCF file without clobbering daemon OCF_IMPORT_PATH`() = runTest {
        val freePort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_customers_rpc_token_12345"
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "daemon-backoffice.db"),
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
        host.repository.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, "/srv/omnix/host-ocf.json")
        host.repository.setSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH, "/srv/omnix/host-drupal.json")
        host.repository.upsertStorefrontCustomers(
            listOf(
                StorefrontCustomerDto(
                    id = "cust_seed_1",
                    email = "existing@example.co.uk",
                    name = "Existing Collector",
                ),
            ),
        )

        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$freePort",
            token = apiToken,
            startStatePolling = false,
        )
        val session = BackofficeAppSession.fromDependencies(
            dependencies = AppDependencies(
                engine = remoteEngine,
                capabilities = ClientCapabilities.desktopRemote(),
            ),
            initialWindowVisible = false,
        )
        try {
            val vm = requireNotNull(session.customers)
            assertTrue(vm.capabilities.isRemoteEngine)

            // Wait until the init warmup coroutine has actually fetched cached customers over HTTP RPC.
            val initDeadline = System.currentTimeMillis() + 5_000L
            while (
                vm.uiState.value.customers.none { it.email == "existing@example.co.uk" } &&
                System.currentTimeMillis() < initDeadline
            ) {
                Thread.sleep(20)
            }
            assertTrue(
                vm.uiState.value.customers.any { it.email == "existing@example.co.uk" },
                "Expected init warmup to load seeded customer over HTTP RPC",
            )
            assertEquals(
                "",
                vm.uiState.value.ocfImportPath,
                "Remote HTTP RPC client must not load daemon-host OCF_IMPORT_PATH",
            )

            val clientOcfFile = File(tempDir, "rpc-client-ocf.json").apply {
                writeText(minimalOcfJson)
            }
            vm.updateOcfImportPath(clientOcfFile.absolutePath)
            vm.importOcfData()

            val importDeadline = System.currentTimeMillis() + 10_000L
            while (
                (vm.uiState.value.isImportingArchive || vm.uiState.value.customers.none { it.email == "clara@example.co.uk" }) &&
                !vm.uiState.value.isError &&
                System.currentTimeMillis() < importDeadline
            ) {
                Thread.sleep(25)
            }

            assertFalse(vm.uiState.value.isError, "Expected remote RPC OCF import to succeed: ${vm.uiState.value.feedbackMessage}")
            assertEquals(clientOcfFile.absolutePath, vm.uiState.value.ocfImportPath)
            assertTrue(vm.uiState.value.customers.any { it.email == "clara@example.co.uk" })
            assertTrue(host.repository.getAllStorefrontCustomers().any { it.email == "clara@example.co.uk" })
            assertEquals(
                "/srv/omnix/host-ocf.json",
                host.repository.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH),
                "Daemon host OCF_IMPORT_PATH must remain untouched after remote client OCF import",
            )
        } finally {
            session.close()
            remoteEngine.close()
            host.close()
        }
    }
}
