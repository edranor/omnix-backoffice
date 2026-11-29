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

package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveListingParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate

class StorefrontCatalogSyncService(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val json: Json,
    private val syncGeneration: MutableStateFlow<Long>,
    private val isStopped: () -> Boolean,
    private val updateProgress: (String, String, Int, Int) -> Unit,
    private val resolveHumanItemLabel: suspend (String?, String?, String?) -> String,
    internal val lifecycleCoordinator: ListingLifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    ),
) {
    private data class PreparedLocalPush(
        val itemNum: Int,
        val local: Storefront_listing,
        val effectivePrice: Double,
        val payload: ListingPayload,
    )

    private data class LocalPushSummary(
        val pushedCount: Int,
        val totalToPush: Int,
        val lastPushError: String?,
    )

    suspend fun reconcileCatalog(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        return try {
            val whAvailable = warehouseGateway.isAvailable()
            val warehouseItems = preloadedWarehouseItems ?: if (whAvailable) {
                runCatchingNonFatal("StorefrontCatalogSync", "Failed to load warehouse items for catalog reconciliation", emptyList()) {
                    warehouseGateway.getItemsForSale()
                }
            } else {
                emptyList()
            }
            val whById = warehouseItems.associateBy { it.inventoryItemId }
            val existingById = repository.getAllListings().associateBy { it.inventory_item_id }

            updateProgress("Reconciling catalog...", "Fetching listings from Storefront", 0, 0)
            val remoteRes = apiClient.getListings(baseUrl, token, status = null)
            if (remoteRes.isFailure) {
                return Result.failure(remoteRes.exceptionOrNull() ?: Exception("Failed to fetch remote listings"))
            }
            val remoteListings = remoteRes.getOrThrow()
            val remoteItemIds = remoteListings.mapNotNull { it.inventoryItemId?.takeIf(String::isNotBlank) }.toSet()

            var reconciledCount = ingestRemoteListings(remoteListings, existingById, whById, whAvailable)

            if (whAvailable) {
                backfillActiveListingImages(baseUrl, token, remoteListings)
                reconciledCount += ingestPreexistingWarehouseTracking(warehouseItems)
            }

            val pushSummary = pushMissingLocalListingsToRemote(
                baseUrl = baseUrl,
                token = token,
                remoteItemIds = remoteItemIds,
                whById = whById,
                whAvailable = whAvailable,
            )
            reconciledCount += pushSummary.pushedCount

            if (pushSummary.totalToPush > 0 && reconciledCount == 0 && pushSummary.lastPushError != null) {
                return Result.failure(IllegalStateException(pushSummary.lastPushError))
            }

            Result.success(reconciledCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun ingestRemoteListings(
        remoteListings: List<StorefrontRemoteListing>,
        existingById: Map<String, Storefront_listing>,
        whById: Map<String, WarehouseItemSummary>,
        whAvailable: Boolean,
    ): Int {
        if (remoteListings.isNotEmpty()) {
            updateProgress(
                "Importing Storefront items...",
                "${remoteListings.size} remote item(s)",
                0,
                remoteListings.size,
            )
        }

        var reconciledCount = 0
        val warehouseUpdates = mutableListOf<WarehouseTrackingUpdate>()
        val seenSkuByItemId = existingById.mapValues { it.value.sku }.toMutableMap()
        val seenItemBySku = existingById.values.associate { it.sku.uppercase() to it.inventory_item_id }.toMutableMap()

        repository.transaction {
            for (remote in remoteListings) {
                val itemId = remote.inventoryItemId
                if (itemId.isNullOrBlank()) continue

                val existing = existingById[itemId]
                val sku = seenSkuByItemId[itemId]?.takeIf(String::isNotBlank)
                    ?: remote.sku?.takeIf(String::isNotBlank)
                    ?: remote.item?.sku?.takeIf(String::isNotBlank)
                if (sku.isNullOrBlank()) continue
                val skuOwner = seenItemBySku[sku.uppercase()]
                if (skuOwner != null && skuOwner != itemId) continue
                seenSkuByItemId[itemId] = sku
                seenItemBySku[sku.uppercase()] = itemId

                val channel = ChannelPolicy.DIRECT_CHANNEL
                val whItem = whById[itemId]
                val hasNoImages = whItem != null && whItem.images.isEmpty()
                val status = normalizeRemoteListingStatus(remote.status, hasNoImages)
                val price = whItem?.askingPrice ?: remote.pricing?.askingPrice ?: existing?.asking_price
                val title = whItem?.title?.takeIf(String::isNotBlank) ?: remote.item?.title ?: existing?.listing_title_override
                val sellerNotes = if (hasNoImages && remote.item?.sellerNotes.isNullOrBlank() && existing?.seller_notes.isNullOrBlank()) {
                    "Missing Image(s)"
                } else {
                    remote.item?.sellerNotes ?: existing?.seller_notes
                }

                val normalizedPayload = buildNormalizedRemotePayload(
                    RemoteListingNormalizationRequest(
                        itemId = itemId,
                        remote = remote,
                        existing = existing,
                        whItem = whItem,
                        sku = sku,
                        channel = channel,
                        status = status,
                        price = price,
                        title = title,
                        sellerNotes = sellerNotes,
                    ),
                )
                val normalizedPayloadJson = json.encodeToString(ListingPayload.serializer(), normalizedPayload)

                repository.saveListing(
                    SaveListingParams(
                        inventoryItemId = itemId,
                        storefrontListingId = remote.storefrontListingId,
                        sku = sku,
                        targetChannel = channel,
                        channelCustomName = existing?.channel_custom_name,
                        externalListingId = remote.channelResult?.externalListingId ?: existing?.external_listing_id,
                        externalListingUrl = remote.channelResult?.externalUrl ?: existing?.external_listing_url,
                        showcaseUrl = remote.showcaseUrl ?: existing?.showcase_url,
                        listingStatus = status,
                        askingPrice = price,
                        currency = remote.pricing?.currency ?: "GBP",
                        listingTitleOverride = title,
                        sellerNotes = sellerNotes,
                        payloadJson = normalizedPayloadJson,
                        lastSyncedAt = remote.updatedAt,
                        createdAt = remote.createdAt,
                    ),
                )

                if (whAvailable) {
                    warehouseUpdates.add(
                        WarehouseTrackingUpdate(
                            inventoryItemId = itemId,
                            storefrontListingId = remote.storefrontListingId,
                            sku = sku,
                            status = status,
                            askingPrice = price,
                            showcaseUrl = remote.showcaseUrl,
                        ),
                    )
                }
                reconciledCount++
            }
        }

        if (whAvailable && warehouseUpdates.isNotEmpty()) {
            runCatchingNonFatal(
                "StorefrontCatalogSync",
                "Failed to batch-update warehouse storefront tracking (${warehouseUpdates.size} items)",
                Unit,
            ) {
                warehouseGateway.updateStorefrontTrackingBatch(warehouseUpdates)
            }
        }
        return reconciledCount
    }

    private fun normalizeRemoteListingStatus(rawStatusInput: String, hasNoImages: Boolean): String =
        BackofficeListingStatus.normalizeRemote(rawStatusInput, hasNoImages).name

    private data class RemoteListingNormalizationRequest(
        val itemId: String,
        val remote: StorefrontRemoteListing,
        val existing: Storefront_listing?,
        val whItem: WarehouseItemSummary?,
        val sku: String,
        val channel: String,
        val status: String,
        val price: Double?,
        val title: String?,
        val sellerNotes: String?,
    )

    private fun buildNormalizedRemotePayload(
        request: RemoteListingNormalizationRequest,
    ): ListingPayload {
        if (request.whItem != null) {
            return StorefrontPayloadBuilder.buildListingPayload(
                item = request.whItem,
                options = StorefrontPayloadBuilder.ListingPayloadOptions(
                    sku = request.sku,
                    targetChannel = request.channel,
                    askingPrice = request.price ?: 0.0,
                ),
            ).copy(
                storefrontListingId = request.remote.storefrontListingId,
                status = request.status,
            )
        }
        val existingPayload = request.existing?.payload_json
            ?.takeIf { it.isNotBlank() && it != "{}" }
            ?.let { raw ->
                runCatchingNonFatal("StorefrontCatalogSync", "Failed to decode cached listing payload for ${request.itemId}", null) {
                    json.decodeFromString(ListingPayload.serializer(), raw)
                }
            }
        if (existingPayload != null) {
            return existingPayload.copy(
                inventoryItemId = request.itemId,
                targetChannel = request.channel.lowercase(),
                pricing = request.remote.pricing ?: existingPayload.pricing.copy(
                    askingPrice = request.price ?: existingPayload.pricing.askingPrice,
                ),
                item = request.remote.item ?: existingPayload.item,
                sku = request.sku,
                storefrontListingId = request.remote.storefrontListingId,
                status = request.status,
            )
        }
        return ListingPayload(
            inventoryItemId = request.itemId,
            targetChannel = request.channel.lowercase(),
            pricing = request.remote.pricing ?: ListingPricing(
                askingPrice = request.price ?: 0.0,
                currency = request.remote.pricing?.currency ?: "GBP",
            ),
            item = request.remote.item ?: ListingItemDetails(
                title = request.title ?: request.sku,
                sku = request.sku,
                sellerNotes = request.sellerNotes,
            ),
            sku = request.sku,
            storefrontListingId = request.remote.storefrontListingId,
            status = request.status,
        )
    }

    private suspend fun backfillActiveListingImages(
        baseUrl: String,
        token: String,
        remoteListings: List<StorefrontRemoteListing>,
    ) {
        val activeHashes = remoteListings
            .filter { BackofficeListingStatus.fromRaw(it.status) == BackofficeListingStatus.ACTIVE }
            .flatMap { it.item?.imageHashes ?: emptyList() }
            .map { it.hash }
        lifecycleCoordinator.syncMissingImages(
            baseUrl = baseUrl,
            token = token,
            imageHashes = activeHashes,
            onMissingFound = { missingCount ->
                updateProgress(
                    "Backfilling missing Storefront images...",
                    "$missingCount image(s)",
                    0,
                    missingCount,
                )
            },
        )
    }

    private fun ingestPreexistingWarehouseTracking(warehouseItems: List<WarehouseItemSummary>): Int {
        val updatedBoIds = repository.getAllListings().map { it.inventory_item_id }.toSet()
        var ingested = 0
        repository.transaction {
            for (wh in warehouseItems) {
                val itemId = wh.inventoryItemId
                if (itemId.isBlank() || updatedBoIds.contains(itemId) || wh.sku.isNullOrBlank() || wh.storefrontListingId == null) {
                    continue
                }
                val hasNoImages = wh.images.isEmpty()
                val status = normalizeRemoteListingStatus(wh.storefrontStatus ?: BackofficeListingStatus.ACTIVE.name, hasNoImages)
                val sellerNotes = if (hasNoImages && wh.sellerNotes.isNullOrBlank()) "Missing Image(s)" else wh.sellerNotes
                repository.saveListing(
                    SaveListingParams(
                        inventoryItemId = itemId,
                        storefrontListingId = wh.storefrontListingId,
                        sku = wh.sku.orEmpty(),
                        targetChannel = ChannelPolicy.DIRECT_CHANNEL,
                        listingStatus = status,
                        askingPrice = wh.askingPrice,
                        listingTitleOverride = wh.title,
                        sellerNotes = sellerNotes,
                        payloadJson = "{}",
                    ),
                )
                ingested++
            }
        }
        return ingested
    }

    private suspend fun pushMissingLocalListingsToRemote(
        baseUrl: String,
        token: String,
        remoteItemIds: Set<String>,
        whById: Map<String, WarehouseItemSummary>,
        whAvailable: Boolean,
    ): LocalPushSummary {
        val localActiveOrReserved = repository.getAllListings().filter {
            BackofficeListingStatus.fromRaw(it.listing_status)?.isLiveOnStorefront == true &&
                !remoteItemIds.contains(it.inventory_item_id)
        }
        if (localActiveOrReserved.isEmpty()) {
            return LocalPushSummary(pushedCount = 0, totalToPush = 0, lastPushError = null)
        }

        val missingPushIds = if (whAvailable) {
            localActiveOrReserved.map { it.inventory_item_id }.filter { it !in whById }.distinct()
        } else {
            emptyList()
        }
        val extraWhById = if (missingPushIds.isNotEmpty()) {
            runCatchingNonFatal(
                "StorefrontCatalogSync",
                "Failed to load ${missingPushIds.size} warehouse item(s) for remote push",
                emptyMap(),
            ) {
                warehouseGateway.getItemsByIds(missingPushIds)
            }
        } else {
            emptyMap()
        }

        var pushedCount = 0
        var lastPushError: String? = null
        val totalToPush = localActiveOrReserved.size

        for (chunk in localActiveOrReserved.withIndex().chunked(25)) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                break
            }

            val preparedChunk = prepareLocalPushChunk(chunk, whById, extraWhById)
            val chunkEndItemNum = preparedChunk.last().itemNum
            val chunkHashes = preparedChunk.flatMap { it.payload.item.imageHashes.map { img -> img.hash } }
            lifecycleCoordinator.syncMissingImages(
                baseUrl = baseUrl,
                token = token,
                imageHashes = chunkHashes,
                onMissingFound = { missingCount ->
                    updateProgress(
                        "Uploading images to Storefront ($chunkEndItemNum/$totalToPush)",
                        "$missingCount image(s)",
                        chunkEndItemNum,
                        totalToPush,
                    )
                },
            )

            val batchCount = if (preparedChunk.size >= 5) {
                publishChunkBatch(baseUrl, token, preparedChunk, chunkEndItemNum, totalToPush, whAvailable) { err ->
                    lastPushError = err
                }
            } else {
                null
            }

            if (batchCount != null) {
                pushedCount += batchCount
            } else {
                val (individualCount, aborted) = publishChunkIndividually(
                    baseUrl = baseUrl,
                    token = token,
                    preparedChunk = preparedChunk,
                    totalToPush = totalToPush,
                    whAvailable = whAvailable,
                    onError = { err -> lastPushError = err },
                )
                pushedCount += individualCount
                if (aborted) break
            }
        }

        return LocalPushSummary(
            pushedCount = pushedCount,
            totalToPush = totalToPush,
            lastPushError = lastPushError,
        )
    }

    private fun prepareLocalPushChunk(
        chunk: List<IndexedValue<Storefront_listing>>,
        whById: Map<String, WarehouseItemSummary>,
        extraWhById: Map<String, WarehouseItemSummary>,
    ): List<PreparedLocalPush> {
        return chunk.map { (index, local) ->
            val itemNum = index + 1
            val itemId = local.inventory_item_id
            val whItem = whById[itemId] ?: extraWhById[itemId]
            val effectivePrice = local.asking_price ?: whItem?.askingPrice ?: whItem?.purchasePrice ?: 0.0
            val payload = if (whItem != null) {
                StorefrontPayloadBuilder.buildListingPayload(
                    item = whItem,
                    options = StorefrontPayloadBuilder.ListingPayloadOptions(
                        sku = local.sku,
                        targetChannel = local.target_channel,
                        askingPrice = effectivePrice,
                    ),
                ).copy(
                    storefrontListingId = local.storefront_listing_id,
                    status = local.listing_status.uppercase(),
                )
            } else {
                val decoded = runCatchingNonFatal("StorefrontCatalogSync", "Failed to decode local listing payload for $itemId", null) {
                    if (local.payload_json.isNotBlank() && local.payload_json != "{}") {
                        json.decodeFromString(ListingPayload.serializer(), local.payload_json)
                    } else null
                }
                (decoded ?: ListingPayload(
                    inventoryItemId = itemId,
                    targetChannel = local.target_channel,
                    pricing = ListingPricing(askingPrice = effectivePrice, currency = local.currency),
                    item = ListingItemDetails(
                        title = local.listing_title_override ?: local.sku,
                        sku = local.sku,
                        sellerNotes = local.seller_notes,
                    ),
                    sku = local.sku,
                    storefrontListingId = local.storefront_listing_id,
                    status = local.listing_status.uppercase(),
                )).copy(
                    sku = local.sku,
                    storefrontListingId = local.storefront_listing_id,
                    status = local.listing_status.uppercase(),
                )
            }
            PreparedLocalPush(
                itemNum = itemNum,
                local = local,
                effectivePrice = effectivePrice,
                payload = payload,
            )
        }
    }

    private suspend fun publishChunkBatch(
        baseUrl: String,
        token: String,
        preparedChunk: List<PreparedLocalPush>,
        chunkEndItemNum: Int,
        totalToPush: Int,
        whAvailable: Boolean,
        onError: (String) -> Unit,
    ): Int? {
        updateProgress(
            "Publishing items to Storefront ($chunkEndItemNum/$totalToPush)",
            "${preparedChunk.first().local.sku} .. ${preparedChunk.last().local.sku}",
            chunkEndItemNum,
            totalToPush,
        )
        val batchRes = apiClient.publishListingsBatch(baseUrl, token, preparedChunk.map { it.payload })
        if (!batchRes.isSuccess) return null

        val batchBody = batchRes.getOrThrow()
        if (batchBody.results.isEmpty() && batchBody.errors.isEmpty()) return null

        val resultByItemId = batchBody.results.associateBy { it.inventoryItemId }
        val whTrackBatch = mutableListOf<WarehouseTrackingUpdate>()
        var pushedCount = 0

        repository.transaction {
            for (prep in preparedChunk) {
                val resItem = resultByItemId[prep.local.inventory_item_id] ?: continue
                val remoteId = resolveRemoteListingId(resItem.storefrontListingId, prep.local.storefront_listing_id)
                persistPublishedListing(
                    prep = prep,
                    remoteId = remoteId,
                    externalListingId = resItem.channelResult?.externalListingId ?: prep.local.external_listing_id,
                    externalListingUrl = resItem.channelResult?.externalUrl ?: prep.local.external_listing_url,
                    showcaseUrl = resItem.showcaseUrl ?: prep.local.showcase_url,
                )
                if (whAvailable) {
                    whTrackBatch.add(
                        WarehouseTrackingUpdate(
                            inventoryItemId = prep.local.inventory_item_id,
                            storefrontListingId = remoteId,
                            sku = prep.local.sku,
                            status = prep.local.listing_status,
                            askingPrice = prep.effectivePrice,
                            showcaseUrl = resItem.showcaseUrl ?: prep.local.showcase_url,
                        ),
                    )
                }
                pushedCount++
            }
        }

        for (prep in preparedChunk) {
            val resItem = resultByItemId[prep.local.inventory_item_id] ?: continue
            syncReservedStatusIfNeeded(baseUrl, token, prep, resItem.storefrontListingId)
        }

        if (whAvailable && whTrackBatch.isNotEmpty()) {
            runCatchingNonFatal("StorefrontCatalogSync", "Failed to batch-sync local warehouse tracking (${whTrackBatch.size} items)", Unit) {
                warehouseGateway.updateStorefrontTrackingBatch(whTrackBatch)
            }
        }
        if (batchBody.errors.isNotEmpty()) {
            onError(batchBody.errors.first().error)
        }
        syncGeneration.update { it + 1L }
        return pushedCount
    }

    private suspend fun publishChunkIndividually(
        baseUrl: String,
        token: String,
        preparedChunk: List<PreparedLocalPush>,
        totalToPush: Int,
        whAvailable: Boolean,
        onError: (String) -> Unit,
    ): Pair<Int, Boolean> {
        var pushedCount = 0
        for (prep in preparedChunk) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return pushedCount to true
            }
            val local = prep.local
            updateProgress(
                "Publishing items to Storefront (${prep.itemNum}/$totalToPush)",
                "${local.sku} — ${prep.payload.item.title}",
                prep.itemNum,
                totalToPush,
            )
            val pubRes = apiClient.publishListing(baseUrl, token, prep.payload)
            if (pubRes.isSuccess) {
                val resp = pubRes.getOrThrow()
                val remoteId = resolveRemoteListingId(resp.storefrontListingId, local.storefront_listing_id)
                syncReservedStatusIfNeeded(baseUrl, token, prep, remoteId)
                val resolvedShowcaseUrl = resp.showcaseUrl ?: local.showcase_url
                persistPublishedListing(
                    prep = prep,
                    remoteId = remoteId,
                    externalListingId = local.external_listing_id,
                    externalListingUrl = local.external_listing_url,
                    showcaseUrl = resolvedShowcaseUrl,
                )
                if (whAvailable) {
                    runCatchingNonFatal("StorefrontCatalogSync", "Failed to update warehouse storefront tracking for ${local.inventory_item_id}", Unit) {
                        warehouseGateway.updateStorefrontTracking(
                            inventoryItemId = local.inventory_item_id,
                            storefrontListingId = remoteId,
                            sku = local.sku,
                            status = local.listing_status,
                            askingPrice = prep.effectivePrice,
                            showcaseUrl = resolvedShowcaseUrl,
                            targetChannel = local.target_channel,
                        )
                    }
                }
                pushedCount++
                if (prep.itemNum % 5 == 0) {
                    syncGeneration.update { it + 1L }
                }
            } else {
                val err = pubRes.exceptionOrNull()?.message ?: "Publish failed"
                onError(err)
                if (isFatalPushAbortError(err)) {
                    return pushedCount to true
                }
            }
        }
        return pushedCount to false
    }

    private fun resolveRemoteListingId(remoteId: String, localFallback: String?): String =
        remoteId.ifBlank { localFallback ?: "lst_${PlatformCrypto.randomHexId(10)}" }

    private fun persistPublishedListing(
        prep: PreparedLocalPush,
        remoteId: String,
        externalListingId: String?,
        externalListingUrl: String?,
        showcaseUrl: String?,
    ) {
        val local = prep.local
        val updatedPayloadJson = json.encodeToString(
            ListingPayload.serializer(),
            prep.payload.copy(storefrontListingId = remoteId),
        )
        repository.saveListing(
            SaveListingParams(
                inventoryItemId = local.inventory_item_id,
                storefrontListingId = remoteId,
                sku = local.sku,
                targetChannel = local.target_channel,
                channelCustomName = local.channel_custom_name,
                externalListingId = externalListingId,
                externalListingUrl = externalListingUrl,
                showcaseUrl = showcaseUrl,
                listingStatus = local.listing_status,
                askingPrice = prep.effectivePrice,
                currency = local.currency,
                allowBestOffer = local.allow_best_offer == 1L,
                autoAcceptPrice = local.auto_accept_price,
                minimumOfferPrice = local.minimum_offer_price,
                listingTitleOverride = local.listing_title_override,
                sellerNotes = local.seller_notes,
                payloadJson = updatedPayloadJson,
                createdAt = local.created_at,
            ),
        )
    }

    private suspend fun syncReservedStatusIfNeeded(
        baseUrl: String,
        token: String,
        prep: PreparedLocalPush,
        remoteId: String,
    ) {
        if (BackofficeListingStatus.fromRaw(prep.local.listing_status) != BackofficeListingStatus.RESERVED) return
        runCatchingNonFatal("StorefrontCatalogSync", "Failed to sync RESERVED status for listing $remoteId", Unit) {
            apiClient.updateListing(
                baseUrl,
                token,
                remoteId,
                prep.payload.copy(storefrontListingId = remoteId, status = BackofficeListingStatus.RESERVED.name),
            )
        }
    }

    private fun isFatalPushAbortError(err: String): Boolean =
        isConnectivityFailure(err) ||
            err.contains("HTTP 401") ||
            err.contains("HTTP 403") ||
            err.contains("HTTP 301") ||
            err.contains("HTTP 302") ||
            err.contains("HTTP 307") ||
            err.contains("HTTP 308")

    internal val warehousePushService = WarehouseCatalogPushService(
        repository = repository,
        warehouseGateway = warehouseGateway,
        lifecycleCoordinator = lifecycleCoordinator,
        json = json,
        isStopped = isStopped,
        updateProgress = updateProgress,
        resolveHumanItemLabel = resolveHumanItemLabel,
        onBatchPublished = { syncGeneration.update { it + 1L } },
    )

    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
        skipItemIds: Set<String> = emptySet(),
    ): Result<Int> = warehousePushService.propagateWarehouseRevisions(
        baseUrl = baseUrl,
        token = token,
        preloadedWarehouseItems = preloadedWarehouseItems,
        skipItemIds = skipItemIds,
    )

    suspend fun publishStagedWarehouseItems(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
        publishedItemIdsOut: MutableSet<String>? = null,
    ): Result<Int> = warehousePushService.publishStagedWarehouseItems(
        baseUrl = baseUrl,
        token = token,
        preloadedWarehouseItems = preloadedWarehouseItems,
        publishedItemIdsOut = publishedItemIdsOut,
    )

    internal fun isConnectivityFailure(errorMessage: String): Boolean =
        ListingLifecycleCoordinator.isConnectivityFailure(errorMessage)
}
