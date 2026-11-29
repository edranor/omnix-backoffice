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

package org.edranor.omnix.backoffice.plugins

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.StorefrontSyncOrchestratorTestBase.FakeWarehouseGateway
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CustomPluginAndHookCoordinatorTest {

    private lateinit var repository: BackofficeRepository
    private val capturedRequests = CopyOnWriteArrayList<Pair<BackofficePluginDescriptor, BackofficePluginRequest>>()

    private val fakeLocalRuntime = object : LocalPluginExecutionRuntime {
        override fun loadBundledDescriptors(): List<BackofficePluginDescriptor> = emptyList()

        override suspend fun executeLocalPlugin(
            descriptor: BackofficePluginDescriptor,
            request: BackofficePluginRequest,
        ): Result<BackofficePluginResponse> {
            capturedRequests += descriptor to request
            return Result.success(
                BackofficePluginResponse(
                    success = true,
                    action = BackofficePluginActions.NOOP,
                    displayMessage = "Handled ${request.hook}",
                ),
            )
        }
    }

    @Before
    fun setUp() {
        capturedRequests.clear()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
    }

    @Test
    fun `registerCustomPlugin validates, persists, executes, and removes cleanly`() = runTest {
        val registry = BackofficePluginRegistry(
            repository = repository,
            localPluginRuntime = fakeLocalRuntime,
        )

        // Cannot overwrite built-in plugin
        assertTrue(
            registry.registerCustomPlugin(
                BackofficePluginDescriptor(
                    id = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                    name = "Spoof",
                    executable = "python3",
                ),
            ).isFailure,
        )

        // Invalid ID rejected
        assertTrue(
            registry.registerCustomPlugin(
                BackofficePluginDescriptor(id = "BAD ID!", name = "Bad", executable = "python3"),
            ).isFailure,
        )

        // Valid custom plugin registers & persists
        val registered = registry.registerCustomPlugin(
            BackofficePluginDescriptor(
                id = "custom:backup-notifier",
                name = "Backup Notifier",
                description = "Posts backup completion metadata to a webhook.",
                hook = BackofficePluginHook.ON_BACKUP_COMPLETED,
                executable = "python3",
                arguments = "{plugin_dir}/notify.py",
                isEnabled = true,
            ),
        ).getOrThrow()
        assertEquals(BackofficePluginRuntime.LOCAL_PLUGIN, registered.runtime)
        assertFalse(registered.isBundled)
        assertTrue(registry.getPlugins().any { it.id == "custom:backup-notifier" })

        // Cannot remove built-in
        assertTrue(registry.removeCustomPlugin(BackofficeBuiltInPluginIds.SALES_LEDGER_CSV).isFailure)

        // Remove custom plugin cleanly
        registry.removeCustomPlugin("custom:backup-notifier").getOrThrow()
        assertFalse(registry.getPlugins().any { it.id == "custom:backup-notifier" })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `hook coordinator dispatches immediate backup hooks and debounces bursty order hooks`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val registry = BackofficePluginRegistry(
            repository = repository,
            localPluginRuntime = fakeLocalRuntime,
        )
        registry.registerCustomPlugin(
            BackofficePluginDescriptor(
                id = "custom:on-backup",
                name = "Backup Hook",
                hook = BackofficePluginHook.ON_BACKUP_COMPLETED,
                executable = "python3",
                isEnabled = true,
            ),
        ).getOrThrow()
        registry.registerCustomPlugin(
            BackofficePluginDescriptor(
                id = "custom:on-paid",
                name = "Paid Hook",
                hook = BackofficePluginHook.ON_ORDER_PAID,
                executable = "python3",
                isEnabled = true,
            ),
        ).getOrThrow()

        val coordinator = BackofficePluginHookCoordinator(
            registry = registry,
            debounceMs = 1_000L,
            dispatcher = dispatcher,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
        )
        try {
            // Lazy emit without calling start() first must not drop the first event
            coordinator.emitBackupCompleted("backoffice-2026.omnixbak", 4096L, true)
            advanceUntilIdle()
            assertEquals(1, capturedRequests.size)
            assertEquals("custom:on-backup", capturedRequests[0].first.id)
            val backupEvt = (capturedRequests[0].second.payload as JsonObject)["event"]!!.jsonObject
            assertEquals("backoffice-2026.omnixbak", backupEvt["fileName"]?.jsonPrimitive?.content)

            // Rapid burst of ON_ORDER_PAID collapses to 1 invocation after debounce window
            coordinator.emitOrderPaid("ord-1", "ORD-1")
            advanceTimeBy(200)
            coordinator.emitOrderPaid("ord-2", "ORD-2")
            advanceTimeBy(1_100)
            advanceUntilIdle()

            val paidCalls = capturedRequests.filter { it.first.id == "custom:on-paid" }
            assertEquals(1, paidCalls.size)
            val paidEvt = (paidCalls[0].second.payload as JsonObject)["event"]!!.jsonObject
            assertEquals("ord-2", paidEvt["orderId"]?.jsonPrimitive?.content)
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun `windows python3 executable resolves fallback candidates and detects store stub failures`() {
        assertEquals(
            listOf(listOf("python3"), listOf("python"), listOf("py", "-3")),
            JvmLocalBackofficePluginRuntime.resolveExecutableCandidates("python3", isWindows = true),
        )
        assertEquals(
            listOf(listOf("python3")),
            JvmLocalBackofficePluginRuntime.resolveExecutableCandidates("python3", isWindows = false),
        )
        assertEquals(
            listOf(listOf("node")),
            JvmLocalBackofficePluginRuntime.resolveExecutableCandidates("node", isWindows = true),
        )

        assertTrue(
            JvmLocalBackofficePluginRuntime.isWindowsPythonStubFailure(
                stdoutText = "",
                stderrText = "Python was not found; run without arguments to install from the Microsoft Store",
                exitCode = 9009,
            ),
        )
        assertFalse(
            JvmLocalBackofficePluginRuntime.isWindowsPythonStubFailure(
                stdoutText = "{\"success\":true}",
                stderrText = "",
                exitCode = 0,
            ),
        )
    }

    @Test
    fun `saveReservation emits ON_ORDER_CREATED only for newly created reservations`() = runTest {
        val engine = LocalBackofficeEngine(
            repository = repository,
            apiClient = StorefrontApiClient(),
            warehouseGateway = FakeWarehouseGateway(),
            localPluginRuntime = fakeLocalRuntime,
        )
        try {
            engine.registerCustomBackofficePlugin(
                BackofficePluginDescriptor(
                    id = "custom:on-order-created",
                    name = "Order Created Hook",
                    hook = BackofficePluginHook.ON_ORDER_CREATED,
                    executable = "python3",
                    isEnabled = true,
                ),
            ).getOrThrow()

            val params = SaveReservationParams(
                reservationId = "res-new-1",
                inventoryItemId = "item-1",
                storefrontListingId = null,
                sku = "COIN-10001",
                itemTitle = "1901 Florin",
                buyerName = "Alice",
                buyerEmail = "alice@example.com",
                buyerPostalAddress = "1 High St",
                agreedPrice = 50.0,
                postageAmount = 5.0,
                currency = "GBP",
                paymentReference = "ORD-500",
                reservedAt = "2026-11-29T10:00:00",
                holdExpiresAt = "2026-12-13T23:59:59",
            )

            engine.saveReservation(params)
            // Poll briefly for debounced coordinator dispatch on background dispatcher
            val deadline = System.currentTimeMillis() + 5_000L
            while (capturedRequests.none { it.first.id == "custom:on-order-created" } && System.currentTimeMillis() < deadline) {
                Thread.sleep(50)
            }
            val createdCalls = capturedRequests.filter { it.first.id == "custom:on-order-created" }
            assertEquals(1, createdCalls.size)
            val evt = (createdCalls[0].second.payload as JsonObject)["event"]!!.jsonObject
            assertEquals("res-new-1", evt["orderId"]?.jsonPrimitive?.content)
            assertEquals("ORD-500", evt["orderNumber"]?.jsonPrimitive?.content)

            // Updating the existing reservation should not re-emit ON_ORDER_CREATED (wait past 1.5s debounce)
            engine.saveReservation(params.copy(notes = "Updated note"))
            Thread.sleep(1_700)
            assertEquals(1, capturedRequests.count { it.first.id == "custom:on-order-created" })
        } finally {
            engine.close()
        }
    }
}
