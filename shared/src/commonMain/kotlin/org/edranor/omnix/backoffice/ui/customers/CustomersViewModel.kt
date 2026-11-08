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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.DrupalArchivePayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import java.io.File

data class CustomersUiState(
    val customers: List<StorefrontCustomerDto> = emptyList(),
    val filteredCustomers: List<StorefrontCustomerDto> = emptyList(),
    val orders: List<StorefrontOrderDto> = emptyList(),
    val selectedCustomer: StorefrontCustomerDto? = null,
    val selectedCustomerOrders: List<StorefrontOrderDto> = emptyList(),
    val selectedFilter: String = "ALL", // ALL, INVOICE_REQUESTED, INVOICE_APPROVED, BLOCKED
    val searchQuery: String = "",
    val drupalArchivePath: String = "/home/example/PhpstormProjects/coins/export/coinsonabudget_backoffice_orders.json",
    val isLoading: Boolean = false,
    val isImportingArchive: Boolean = false,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
) {
    val pendingInvoiceApprovalCount: Int
        get() = customers.count { it.invoiceRequested && !it.invoiceApproved && it.status != "BLOCKED" }
}

class CustomersViewModel(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val _uiState = MutableStateFlow(CustomersUiState())
    val uiState: StateFlow<CustomersUiState> = _uiState.asStateFlow()

    init {
        if (orchestrator != null) {
            scope.launch {
                orchestrator.customers.collect { syncedCustomers ->
                    if (syncedCustomers.isNotEmpty()) {
                        if (_uiState.value.orders.isEmpty()) {
                            val baseUrl = repository.getSetting("storefront_url")
                            val token = repository.getSetting("storefront_token")
                            if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                                val remoteOrders = apiClient.getOrders(baseUrl, token).getOrNull().orEmpty()
                                val mergedOrders = mergeWithLocalAndArchiveOrders(remoteOrders, baseUrl)
                                _uiState.update { it.copy(orders = mergedOrders) }
                            }
                        }
                        applyCustomersList(syncedCustomers)
                    }
                }
            }
        }
        loadCustomers()
    }

    fun loadCustomers() {
        scope.launch {
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
                return@launch
            }
            _uiState.update { it.copy(isLoading = true) }
            val res = if (orchestrator != null) {
                orchestrator.refreshCustomers(baseUrl, token)
            } else {
                apiClient.getCustomers(baseUrl, token)
            }
            val ordersRes = apiClient.getOrders(baseUrl, token)
            val remoteOrders = ordersRes.getOrNull().orEmpty()
            val mergedOrders = mergeWithLocalAndArchiveOrders(remoteOrders, baseUrl)
            _uiState.update { current ->
                current.copy(
                    orders = mergedOrders,
                    selectedCustomerOrders = filterOrdersForCustomer(mergedOrders, current.selectedCustomer),
                )
            }
            if (res.isSuccess) {
                applyCustomersList(res.getOrThrow())
                _uiState.update { it.copy(isLoading = false) }
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedbackMessage = "Could not load customers: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    private fun mergeWithLocalAndArchiveOrders(
        remoteOrders: List<StorefrontOrderDto>,
        baseUrl: String,
    ): List<StorefrontOrderDto> {
        val byOrderNumber = remoteOrders.associateBy { it.orderNumber }.toMutableMap()
        val isLocalTestMock = baseUrl.contains("127.0.0.1") || baseUrl.contains("localhost")

        if (!isLocalTestMock) {
            val archiveFile = File(_uiState.value.drupalArchivePath)
            if (archiveFile.exists() && archiveFile.isFile) {
                try {
                    val archive = json.decodeFromString(DrupalArchivePayload.serializer(), archiveFile.readText())
                    for (ord in archive.orders) {
                        if (ord.customerEmail.isBlank()) continue
                        val orderNum = ord.orderReference.ifBlank { "DRUPAL-${ord.orderId}" }
                        if (!byOrderNumber.containsKey(orderNum)) {
                            val ordId = "ord_drupal_${ord.orderId}"
                            val custId = "cust_${ord.customerEmail.trim().lowercase().hashCode().toUInt().toString(16)}"
                            byOrderNumber[orderNum] = StorefrontOrderDto(
                                id = ordId,
                                orderNumber = orderNum,
                                customerId = custId,
                                customerEmail = ord.customerEmail.trim(),
                                customerName = ord.customerName,
                                status = if (ord.status.uppercase() in listOf("COMPLETED", "DISPATCHED")) "DISPATCHED" else "PAID",
                                paymentMethod = "ARCHIVE",
                                subtotalAmount = ord.totalAmount,
                                shippingOptionId = "standard",
                                shippingLabel = "Archived Delivery",
                                shippingAmount = 0.0,
                                totalAmount = ord.totalAmount,
                                currency = ord.currency,
                                createdAt = ord.orderDate,
                                updatedAt = ord.orderDate,
                                items = ord.items.mapIndexed { idx, item ->
                                    StorefrontOrderItemDto(
                                        id = "${ordId}_item_$idx",
                                        orderId = ordId,
                                        inventoryItemId = item.referenceItemId ?: "drupal_${item.drupalNid ?: idx}",
                                        sku = item.sku,
                                        title = item.title,
                                        price = item.soldPrice,
                                        currency = item.currency,
                                    )
                                },
                            )
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }

        try {
            val reservations = repository.getAllReservations()
                .filter { !it.buyer_email.isNullOrBlank() && it.status in listOf("PAID_SOLD", "PENDING_PAYMENT") }
            val byRef = reservations.groupBy { it.payment_reference?.takeIf { r -> r.isNotBlank() } ?: it.reservation_id }
            for ((ref, grp) in byRef) {
                if (!byOrderNumber.containsKey(ref)) {
                    val first = grp.first()
                    val subtotal = grp.sumOf { it.agreed_price }
                    val shipping = grp.maxOfOrNull { it.postage_amount } ?: 0.0
                    val ordId = "ord_local_${first.reservation_id}"
                    val custId = "cust_local_${first.buyer_email!!.trim().lowercase().hashCode().toUInt().toString(16)}"
                    val isDispatched = grp.any { it.notes?.contains("[DISPATCHED", ignoreCase = true) == true }
                    val status = when {
                        isDispatched -> "DISPATCHED"
                        first.status == "PAID_SOLD" -> "PAID"
                        else -> "AWAITING_INVOICE_PAYMENT"
                    }
                    byOrderNumber[ref] = StorefrontOrderDto(
                        id = ordId,
                        orderNumber = ref,
                        customerId = custId,
                        customerEmail = first.buyer_email.trim(),
                        customerName = first.buyer_name,
                        status = status,
                        paymentMethod = first.payment_method,
                        paymentReference = ref,
                        subtotalAmount = subtotal,
                        shippingOptionId = "standard",
                        shippingLabel = "Standard Delivery",
                        shippingAmount = shipping,
                        totalAmount = subtotal + shipping,
                        currency = first.currency,
                        createdAt = first.reserved_at,
                        updatedAt = first.completed_at ?: first.reserved_at,
                        items = grp.mapIndexed { idx, r ->
                            StorefrontOrderItemDto(
                                id = "${ordId}_item_$idx",
                                orderId = ordId,
                                inventoryItemId = r.inventory_item_id,
                                listingId = r.storefront_listing_id,
                                sku = r.sku,
                                title = r.item_title,
                                price = r.agreed_price,
                                currency = r.currency,
                            )
                        },
                    )
                }
            }
        } catch (_: Exception) {
        }

        return byOrderNumber.values.sortedByDescending { it.createdAt }
    }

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

    fun updateDrupalArchivePath(path: String) {
        _uiState.update { it.copy(drupalArchivePath = path) }
    }

    fun importDrupalArchive(customPath: String? = null) {
        scope.launch {
            val targetPath = (customPath ?: _uiState.value.drupalArchivePath).trim()
            val file = File(targetPath)
            if (!file.exists() || !file.isFile) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Drupal archive file not found at: $targetPath",
                        isError = true,
                    )
                }
                return@launch
            }

            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront URL and Bearer Token in Settings before importing.",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isImportingArchive = true,
                    feedbackMessage = "Importing Drupal historical customers & orders...",
                    isError = false,
                )
            }

            try {
                val rawJson = file.readText()
                val archive = json.decodeFromString(DrupalArchivePayload.serializer(), rawJson)

                // 1. Push to Storefront API (/api/v1/migration/drupal)
                val remoteRes = apiClient.importDrupalArchive(baseUrl, token, rawJson)
                if (remoteRes.isFailure) {
                    _uiState.update {
                        it.copy(
                            isImportingArchive = false,
                            feedbackMessage = "Storefront import failed: ${remoteRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                    return@launch
                }

                val summary = remoteRes.getOrThrow()
                loadCustomers()
                _uiState.update {
                    it.copy(
                        isImportingArchive = false,
                        feedbackMessage = "Drupal archive imported! Storefront: +${summary.importedCustomers} customers (Pay by Invoice pre-approved), +${summary.importedOrders} orders (${summary.importedItems} items).",
                        isError = false,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImportingArchive = false,
                        feedbackMessage = "Failed to import Drupal archive: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun setInvoiceApproval(customer: StorefrontCustomerDto, approved: Boolean) {
        scope.launch {
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val isDenial = !approved && customer.invoiceRequested && !customer.invoiceApproved
            val res = apiClient.updateCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    invoiceApproved = approved,
                    invoiceRequested = if (!approved) false else null,
                ),
            )
            if (res.isSuccess) {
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
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val newStatus = if (blocked) "BLOCKED" else "ACTIVE"
            val res = apiClient.updateCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    status = newStatus,
                ),
            )
            if (res.isSuccess) {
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
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val res = apiClient.updateCustomer(
                baseUrl = baseUrl,
                token = token,
                request = UpdateStorefrontCustomerRequest(
                    customerId = customer.id,
                    notes = notes,
                ),
            )
            if (res.isSuccess) {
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
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return@launch

            val res = apiClient.updateCustomer(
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
