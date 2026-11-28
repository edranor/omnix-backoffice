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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.util.BackofficeLogger

data class BackofficeLifecycleHookEvent(
    val hook: BackofficePluginHook,
    val eventPayload: JsonObject,
)

/**
 * Coordinates asynchronous, debounced invocation of enabled BackOffice plugins registered
 * for lifecycle hooks (`ON_ORDER_CREATED`, `ON_ORDER_PAID`, `ON_ORDER_DISPATCHED`,
 * `ON_REPORT_COMPLETED`, `ON_BACKUP_COMPLETED`, `ON_SYNC_COMPLETED`).
 * Mirrors Omnix Desktop's `PluginHookCoordinator`.
 */
@OptIn(FlowPreview::class)
class BackofficePluginHookCoordinator(
    private val registry: BackofficePluginRegistry,
    private val debounceMs: Long = 1_500L,
    dispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
) : BackofficeCloseable {

    private val events = MutableSharedFlow<BackofficeLifecycleHookEvent>(extraBufferCapacity = 64)
    private var collectionJob: Job? = null

    fun start() {
        if (collectionJob != null) return
        // Launch with UNDISPATCHED so SharedFlow collectors subscribe synchronously before
        // start() returns, preventing the very first lazily emitted event from being dropped.
        collectionJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // Debounce bursty order and sync cascades
            for (debouncedHook in DEBOUNCED_HOOKS) {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    events
                        .filter { it.hook == debouncedHook }
                        .debounce(debounceMs)
                        .collect { dispatchEvent(it) }
                }
            }
            // Dispatch report & backup completions immediately
            for (immediateHook in IMMEDIATE_HOOKS) {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    events
                        .filter { it.hook == immediateHook }
                        .collect { dispatchEvent(it) }
                }
            }
        }
    }

    fun emit(event: BackofficeLifecycleHookEvent) {
        if (collectionJob == null) {
            start()
        }
        events.tryEmit(event)
    }

    fun emitOrderCreated(orderId: String, orderNumber: String, totalAmount: Double, currency: String) {
        emit(
            BackofficeLifecycleHookEvent(
                hook = BackofficePluginHook.ON_ORDER_CREATED,
                eventPayload = buildJsonObject {
                    put("orderId", orderId)
                    put("orderNumber", orderNumber)
                    put("totalAmount", totalAmount)
                    put("currency", currency)
                },
            ),
        )
    }

    fun emitOrderPaid(orderId: String, orderNumber: String? = null) {
        emit(
            BackofficeLifecycleHookEvent(
                hook = BackofficePluginHook.ON_ORDER_PAID,
                eventPayload = buildJsonObject {
                    put("orderId", orderId)
                    if (!orderNumber.isNullOrBlank()) put("orderNumber", orderNumber)
                },
            ),
        )
    }

    fun emitOrderDispatched(orderId: String, trackingNumber: String? = null) {
        emit(
            BackofficeLifecycleHookEvent(
                hook = BackofficePluginHook.ON_ORDER_DISPATCHED,
                eventPayload = buildJsonObject {
                    put("orderId", orderId)
                    if (!trackingNumber.isNullOrBlank()) put("trackingNumber", trackingNumber)
                },
            ),
        )
    }

    fun emitReportCompleted(pluginId: String, suggestedFileName: String?, success: Boolean) {
        emit(
            BackofficeLifecycleHookEvent(
                hook = BackofficePluginHook.ON_REPORT_COMPLETED,
                eventPayload = buildJsonObject {
                    put("pluginId", pluginId)
                    if (!suggestedFileName.isNullOrBlank()) put("suggestedFileName", suggestedFileName)
                    put("success", success)
                },
            ),
        )
    }

    fun emitBackupCompleted(fileName: String, sizeBytes: Long, isEncrypted: Boolean) {
        emit(
            BackofficeLifecycleHookEvent(
                hook = BackofficePluginHook.ON_BACKUP_COMPLETED,
                eventPayload = buildJsonObject {
                    put("fileName", fileName)
                    put("sizeBytes", sizeBytes)
                    put("isEncrypted", isEncrypted)
                },
            ),
        )
    }

    fun emitSyncCompleted(eventsProcessed: Int, ordersPulled: Int) {
        emit(
            BackofficeLifecycleHookEvent(
                hook = BackofficePluginHook.ON_SYNC_COMPLETED,
                eventPayload = buildJsonObject {
                    put("eventsProcessed", eventsProcessed)
                    put("ordersPulled", ordersPulled)
                },
            ),
        )
    }

    internal suspend fun dispatchEvent(event: BackofficeLifecycleHookEvent) {
        val targets = registry.getPlugins().filter { it.isEnabled && it.hook == event.hook }
        if (targets.isEmpty()) return

        for (plugin in targets) {
            try {
                val res = registry.executePlugin(
                    BackofficePluginExecutionRequest(
                        pluginId = plugin.id,
                        hook = event.hook,
                        parameters = mapOf(
                            "event" to event.eventPayload,
                            "hookName" to JsonPrimitive(event.hook.name),
                        ),
                    ),
                )
                if (res.isFailure) {
                    BackofficeLogger.warn(
                        TAG,
                        "Lifecycle hook ${event.hook} failed for plugin '${plugin.id}': ${res.exceptionOrNull()?.message}",
                        res.exceptionOrNull(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackofficeLogger.warn(
                    TAG,
                    "Lifecycle hook ${event.hook} threw for plugin '${plugin.id}': ${e.message}",
                    e,
                )
            }
        }
    }

    override fun close() {
        collectionJob?.cancel()
        collectionJob = null
    }

    companion object {
        private const val TAG = "BackofficePluginHookCoordinator"

        private val DEBOUNCED_HOOKS = listOf(
            BackofficePluginHook.ON_ORDER_CREATED,
            BackofficePluginHook.ON_ORDER_PAID,
            BackofficePluginHook.ON_ORDER_DISPATCHED,
            BackofficePluginHook.ON_SYNC_COMPLETED,
        )

        private val IMMEDIATE_HOOKS = listOf(
            BackofficePluginHook.ON_REPORT_COMPLETED,
            BackofficePluginHook.ON_BACKUP_COMPLETED,
        )
    }
}
