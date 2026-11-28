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
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CustomPluginAndHookCoordinatorTest {

    private lateinit var repository: BackofficeRepository
    private val capturedRequests = mutableListOf<Pair<BackofficePluginDescriptor, BackofficePluginRequest>>()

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
}
