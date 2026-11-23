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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

data class CustomersUiState(
    val customers: List<StorefrontCustomerDto> = emptyList(),
    val filteredCustomers: List<StorefrontCustomerDto> = emptyList(),
    val orders: List<StorefrontOrderDto> = emptyList(),
    val selectedCustomer: StorefrontCustomerDto? = null,
    val selectedCustomerOrders: List<StorefrontOrderDto> = emptyList(),
    val selectedFilter: String = "ALL", // ALL, INVOICE_REQUESTED, INVOICE_APPROVED, BLOCKED
    val searchQuery: String = "",
    val ocfImportPath: String = "",
    val isLoading: Boolean = false,
    val isImportingArchive: Boolean = false,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
) {
    val pendingInvoiceApprovalCount: Int
        get() = customers.count { it.invoiceRequested && !it.invoiceApproved && it.status != "BLOCKED" }
}

class CustomersViewModel(
    private val engine: BackofficeEngine,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {

    constructor(
        repository: BackofficeRepository,
        apiClient: StorefrontApiClient,
        orchestrator: StorefrontSyncOrchestrator? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
        warehouseGateway: WarehouseGateway? = null,
    ) : this(
        engine = LocalBackofficeEngine(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            orchestrator = orchestrator,
        ),
        ioDispatcher = ioDispatcher,
        scope = scope,
    )

    override fun close() {
        kotlinx.coroutines.CancellationException("CustomersViewModel closed").let { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(it) }
    }
    private val _uiState = MutableStateFlow(CustomersUiState())
    val uiState: StateFlow<CustomersUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            runCatchingNonFatal("CustomersViewModel", "Warm up cached customers and orders", Unit) {
                val savedImportPath = engine.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH)?.takeIf { it.isNotBlank() }
                    ?: engine.getSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH)?.takeIf { it.isNotBlank() }
                    ?: ""
                if (savedImportPath.isNotEmpty()) {
                    _uiState.update { it.copy(ocfImportPath = savedImportPath) }
                }
                val cached = engine.getAllStorefrontCustomers()
                if (cached.isNotEmpty()) {
                    applyCustomersList(cached)
                }
                val cachedOrders = engine.getAllStorefrontOrders()
                if (cachedOrders.isNotEmpty()) {
                    val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
                    val mergedOrders = mergeWithLocalAndArchiveOrders(cachedOrders, baseUrl)
                    _uiState.update { current ->
                        current.copy(
                            orders = mergedOrders,
                            selectedCustomerOrders = filterOrdersForCustomer(mergedOrders, current.selectedCustomer),
                        )
                    }
                }
            }
        }
        scope.launch {
            engine.customers.collect { syncedCustomers ->
                if (syncedCustomers.isNotEmpty()) {
                    applyCustomersList(syncedCustomers)
                }
            }
        }
        loadCustomers()
    }

    fun loadCustomers() {
        scope.launch {
            val localCustomers = engine.getAllStorefrontCustomers()
            if (localCustomers.isNotEmpty()) {
                applyCustomersList(localCustomers)
            }
            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
                val mergedOfflineOrders = mergeWithLocalAndArchiveOrders(
                    engine.getAllStorefrontOrders(),
                    baseUrl.orEmpty(),
                )
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        orders = mergedOfflineOrders,
                        selectedCustomerOrders = filterOrdersForCustomer(mergedOfflineOrders, current.selectedCustomer),
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(isLoading = true) }
            val res = engine.refreshRemoteCustomers(baseUrl, token)
            engine.refreshRemoteOrders(baseUrl, token)
            val mirroredOrders = engine.getAllStorefrontOrders()
            val mergedOrders = mergeWithLocalAndArchiveOrders(mirroredOrders, baseUrl)
            _uiState.update { current ->
                current.copy(
                    orders = mergedOrders,
                    selectedCustomerOrders = filterOrdersForCustomer(mergedOrders, current.selectedCustomer),
                )
            }
            if (res.isSuccess) {
                val refreshed = engine.getAllStorefrontCustomers().ifEmpty { res.getOrThrow() }
                applyCustomersList(refreshed)
                _uiState.update { it.copy(isLoading = false) }
            } else {
                val fallbackCustomers = engine.getAllStorefrontCustomers()
                if (fallbackCustomers.isNotEmpty()) {
                    applyCustomersList(fallbackCustomers)
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedbackMessage = if (fallbackCustomers.isEmpty()) {
                            "Could not load customers: ${res.exceptionOrNull()?.message}"
                        } else {
                            "Showing ${fallbackCustomers.size} cached customer(s) — Storefront unreachable."
                        },
                        isError = fallbackCustomers.isEmpty(),
                    )
                }
            }
        }
    }

    private suspend fun mergeWithLocalAndArchiveOrders(
        remoteOrders: List<StorefrontOrderDto>,
        baseUrl: String,
    ): List<StorefrontOrderDto> = engine.aggregateStorefrontOrders(
        mirroredOrders = remoteOrders,
        completedOnly = false,
        requireBuyerEmailForReservations = true,
        includeSoldListings = false,
        includeArchiveFile = true,
        truncateDatesToIsoDay = false,
        baseUrl = baseUrl,
    )

    private fun applyCustomersList(list: List<StorefrontCustomerDto>) {
        _uiState.update { current ->
            val filtered = filterCustomers(list, current.selectedFilter, current.searchQuery)
            val currentSel = current.selectedCustomer
            val resolvedSel = if (currentSel != null) {
                list.find { it.id == currentSel.id } ?: filtered.firstOrNull()
            } else {
                filtered.firstOrNull()
            }
            current.copy(
                customers = list,
                filteredCustomers = filtered,
                selectedCustomer = resolvedSel,
                selectedCustomerOrders = filterOrdersForCustomer(current.orders, resolvedSel),
            )
        }
    }

    private fun filterOrdersForCustomer(
        orders: List<StorefrontOrderDto>,
        customer: StorefrontCustomerDto?,
    ): List<StorefrontOrderDto> {
        if (customer == null) return emptyList()
        return orders.filter {
            it.customerId == customer.id ||
                it.customerEmail.equals(customer.email, ignoreCase = true)
        }.sortedByDescending { it.createdAt }
    }

    fun selectCustomer(customer: StorefrontCustomerDto) {
        _uiState.update { current ->
            current.copy(
                selectedCustomer = customer,
                selectedCustomerOrders = filterOrdersForCustomer(current.orders, customer),
            )
        }
    }

    fun setFilter(filter: String) {
        _uiState.update { current ->
            val filtered = filterCustomers(current.customers, filter, current.searchQuery)
            val nextSelected = if (current.selectedCustomer != null && filtered.any { it.id == current.selectedCustomer.id }) {
                current.selectedCustomer
            } else {
                filtered.firstOrNull()
            }
            current.copy(
                selectedFilter = filter,
                filteredCustomers = filtered,
                selectedCustomer = nextSelected,
                selectedCustomerOrders = filterOrdersForCustomer(current.orders, nextSelected),
            )
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { current ->
            val filtered = filterCustomers(current.customers, current.selectedFilter, query)
            current.copy(
                searchQuery = query,
                filteredCustomers = filtered,
            )
        }
    }

    fun updateOcfImportPath(path: String) {
        _uiState.update { it.copy(ocfImportPath = path) }
    }

    fun importOcfData(customPath: String? = null) {
        scope.launch {
            val targetPath = expandUserHomePath((customPath ?: _uiState.value.ocfImportPath).trim())
            if (targetPath.isBlank() || !PlatformFiles.exists(targetPath) || !PlatformFiles.isFile(targetPath)) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "OCF file not found at: ${targetPath.ifBlank { "(none)" }}",
                        isError = true,
                    )
                }
                return@launch
            }

            val absPath = PlatformFiles.absolutePath(targetPath)
            _uiState.update {
                it.copy(
                    isImportingArchive = true,
                    ocfImportPath = absPath,
                    feedbackMessage = "Importing Omnix Common Format (OCF) customers & orders...",
                    isError = false,
                )
            }

            try {
                val rawJson = PlatformFiles.readText(targetPath)
                val mirrorSummary = engine.importOcfArchiveToLocalMirror(rawJson)
                val parsed = mirrorSummary.parsed
                engine.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, absPath)

                val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.trim().orEmpty()
                val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)?.trim().orEmpty()
                val canPushRemote = baseUrl.isNotBlank() &&
                    !baseUrl.contains("example.com", ignoreCase = true) &&
                    token.isNotBlank()

                if (canPushRemote) {
                    val remoteRes = engine.importOcfArchiveRemote(baseUrl, token, rawJson)
                    loadCustomers()
                    if (remoteRes.isFailure) {
                        _uiState.update {
                            it.copy(
                                isImportingArchive = false,
                                feedbackMessage = "Imported into local BackOffice mirror (+${parsed.customers.size} customers, +${parsed.orders.size} orders). Storefront push failed: ${remoteRes.exceptionOrNull()?.message}",
                                isError = false,
                            )
                        }
                        return@launch
                    }

                    val summary = remoteRes.getOrThrow()
                    engine.pushSyncHeartbeat(
                        baseUrl = baseUrl,
                        token = token,
                        syncStatus = "ok",
                        lastSummary = "Imported OCF archive",
                    )
                    _uiState.update {
                        it.copy(
                            isImportingArchive = false,
                            feedbackMessage = "OCF imported! Storefront: +${summary.importedCustomers} customers (Pay by Invoice pre-approved), +${summary.importedOrders} orders (${summary.importedItems} items).",
                            isError = false,
                        )
                    }
                } else {
                    loadCustomers()
                    _uiState.update {
                        it.copy(
                            isImportingArchive = false,
                            feedbackMessage = "OCF imported offline into BackOffice mirror (+${parsed.customers.size} customers, +${parsed.orders.size} orders).",
                            isError = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImportingArchive = false,
                        feedbackMessage = "Failed to import OCF archive: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun setInvoiceApproval(customer: StorefrontCustomerDto, approved: Boolean) {
        scope.launch {
            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val isDenial = !approved && customer.invoiceRequested && !customer.invoiceApproved
            val res = engine.updateRemoteCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    invoiceApproved = approved,
                    invoiceRequested = if (!approved) false else null,
                ),
            )
            if (res.isSuccess) {
                engine.upsertStorefrontCustomers(
                    listOf(
                        customer.copy(
                            invoiceApproved = approved,
                            invoiceRequested = if (!approved) false else customer.invoiceRequested,
                        ),
                    ),
                )
                loadCustomers()
                _uiState.update {
                    it.copy(
                        feedbackMessage = if (approved) {
                            "Approved Pay by Invoice for ${customer.fullName} (${customer.email})."
                        } else if (isDenial) {
                            "Denied Pay by Invoice request for ${customer.fullName}."
                        } else {
                            "Revoked Pay by Invoice for ${customer.fullName}."
                        },
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to update customer: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun setCustomerBlocked(customer: StorefrontCustomerDto, blocked: Boolean) {
        scope.launch {
            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val newStatus = if (blocked) {
                org.edranor.omnix.backoffice.storefront.domain.CustomerStatus.BLOCKED.name
            } else {
                org.edranor.omnix.backoffice.storefront.domain.CustomerStatus.ACTIVE.name
            }
            val res = engine.updateRemoteCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    status = newStatus,
                ),
            )
            if (res.isSuccess) {
                engine.upsertStorefrontCustomers(listOf(customer.copy(status = newStatus)))
                loadCustomers()
                _uiState.update {
                    it.copy(
                        feedbackMessage = if (blocked) {
                            "Blocked account ${customer.email} and invalidated active sessions."
                        } else {
                            "Restored account ${customer.email} to ACTIVE status."
                        },
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to update customer status: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun saveCustomerNotes(customer: StorefrontCustomerDto, notes: String) {
        scope.launch {
            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val res = engine.updateRemoteCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    notes = notes,
                ),
            )
            if (res.isSuccess) {
                engine.upsertStorefrontCustomers(listOf(customer.copy(notes = notes)))
                loadCustomers()
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Saved internal notes for ${customer.fullName}.",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to save notes: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun resetCustomerPassword(customer: StorefrontCustomerDto, newPassword: String) {
        val cleanPassword = newPassword.trim()
        if (cleanPassword.length < 8) {
            _uiState.update {
                it.copy(
                    feedbackMessage = "New password must be at least 8 characters long.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val res = engine.updateRemoteCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    newPassword = cleanPassword,
                ),
            )
            if (res.isSuccess) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Password reset for ${customer.fullName} (${customer.email}). Temporary password: $cleanPassword",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to reset password: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun filterCustomers(
        list: List<StorefrontCustomerDto>,
        filter: String,
        query: String,
    ): List<StorefrontCustomerDto> {
        return list.filter { c ->
            val matchesFilter = when (filter.uppercase()) {
                "INVOICE_REQUESTED" -> c.invoiceRequested && !c.invoiceApproved && c.status != "BLOCKED"
                "INVOICE_APPROVED" -> c.invoiceApproved
                "BLOCKED" -> c.status.equals("BLOCKED", ignoreCase = true)
                else -> true
            }
            val matchesQuery = if (query.isBlank()) true else {
                c.fullName.contains(query, ignoreCase = true) ||
                    c.email.contains(query, ignoreCase = true) ||
                    (c.phone?.contains(query, ignoreCase = true) == true) ||
                    c.addresses.any { addr ->
                        addr.postcode.contains(query, ignoreCase = true) ||
                            addr.city.contains(query, ignoreCase = true) ||
                            addr.countryName.contains(query, ignoreCase = true)
                    }
            }
            matchesFilter && matchesQuery
        }.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.fullName.ifBlank { it.email } }
        )
    }
}
