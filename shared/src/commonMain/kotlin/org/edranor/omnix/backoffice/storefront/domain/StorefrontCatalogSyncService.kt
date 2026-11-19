package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate
import org.edranor.omnix.backoffice.warehouse.validationIssues

internal class StorefrontCatalogSyncService(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val json: Json,
    private val syncGeneration: MutableStateFlow<Long>,
    private val isStopped: () -> Boolean,
    private val updateProgress: (String, String, Int, Int) -> Unit,
    private val resolveHumanItemLabel: suspend (String?, String?, String?) -> String,
) {
    suspend fun reconcileCatalog(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        return try {
            var reconciledCount = 0

            val whAvailable = warehouseGateway.isAvailable()
            val warehouseItems = preloadedWarehouseItems ?: if (whAvailable) {
                try {
                    warehouseGateway.getItemsForSale()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            } else emptyList()
            val whById = warehouseItems.associateBy { it.inventoryItemId }
            val existingById = repository.getAllListings().associateBy { it.inventory_item_id }.toMutableMap()

            // 1. Ingest all listings from Storefront API
            updateProgress("Reconciling catalog...", "Fetching listings from Storefront", 0, 0)
            val remoteRes = apiClient.getListings(baseUrl, token, status = null)
            if (remoteRes.isFailure) {
                return Result.failure(remoteRes.exceptionOrNull() ?: Exception("Failed to fetch remote listings"))
            }
            val remoteListings = remoteRes.getOrThrow()
            val remoteItemIds = remoteListings.mapNotNull { it.inventoryItemId?.takeIf { id -> id.isNotBlank() } }.toSet()
            val warehouseUpdates = mutableListOf<WarehouseTrackingUpdate>()

            if (remoteListings.isNotEmpty()) {
                updateProgress(
                    "Importing Storefront items...",
                    "${remoteListings.size} remote item(s)",
                    0,
                    remoteListings.size,
                )
            }

            repository.transaction {
                for (remote in remoteListings) {
                    val itemId = remote.inventoryItemId
                    if (itemId.isNullOrBlank()) continue

                    val existing = existingById[itemId]
                    val sku = remote.sku ?: remote.item?.sku ?: existing?.sku
                    if (sku.isNullOrBlank()) continue

                    val rawChannel = remote.targetChannel.ifBlank { existing?.target_channel ?: "DIRECT" }
                    val channel = if (rawChannel.equals("COLNECT", ignoreCase = true)) "COLNECT" else "DIRECT"
                    val rawStatus = remote.status.uppercase()
                    val whItem = whById[itemId]
                    val hasNoImages = whItem != null && whItem.images.isEmpty()
                    val status = if (hasNoImages && rawStatus in listOf("ACTIVE", "QUEUED", "FOR_SALE")) {
                        "ERROR"
                    } else {
                        when (rawStatus) {
                            "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
                            else -> "ACTIVE"
                        }
                    }
                    val price = whItem?.askingPrice ?: remote.pricing?.askingPrice ?: existing?.asking_price
                    val title = whItem?.title?.takeIf { it.isNotBlank() } ?: remote.item?.title ?: existing?.listing_title_override
                    val extListingId = remote.channelResult?.externalListingId ?: existing?.external_listing_id
                    val extListingUrl = remote.channelResult?.externalUrl ?: existing?.external_listing_url

                    val sellerNotes = if (hasNoImages && (remote.item?.sellerNotes.isNullOrBlank() && existing?.seller_notes.isNullOrBlank())) {
                        "Missing Image(s)"
                    } else {
                        remote.item?.sellerNotes ?: existing?.seller_notes
                    }

                    val existingPayload = existing?.payload_json
                        ?.takeIf { it.isNotBlank() && it != "{}" }
                        ?.let { raw ->
                            try {
                                json.decodeFromString(ListingPayload.serializer(), raw)
                            } catch (_: Exception) {
                                null
                            }
                        }
                    val normalizedPayload = when {
                        whItem != null -> {
                            StorefrontPayloadBuilder.buildListingPayload(
                                item = whItem,
                                sku = sku,
                                targetChannel = channel,
                                askingPrice = price ?: 0.0,
                            ).copy(
                                storefrontListingId = remote.storefrontListingId,
                                status = status,
                            )
                        }
                        existingPayload != null -> {
                            existingPayload.copy(
                                inventoryItemId = itemId,
                                targetChannel = channel.lowercase(),
                                pricing = remote.pricing ?: existingPayload.pricing.copy(
                                    askingPrice = price ?: existingPayload.pricing.askingPrice,
                                ),
                                item = remote.item ?: existingPayload.item,
                                sku = sku,
                                storefrontListingId = remote.storefrontListingId,
                                status = status,
                            )
                        }
                        else -> {
                            ListingPayload(
                                inventoryItemId = itemId,
                                targetChannel = channel.lowercase(),
                                pricing = remote.pricing ?: ListingPricing(
                                    askingPrice = price ?: 0.0,
                                    currency = remote.pricing?.currency ?: "GBP",
                                ),
                                item = remote.item ?: ListingItemDetails(
                                    title = title ?: sku,
                                    sku = sku,
                                    sellerNotes = sellerNotes,
                                ),
                                sku = sku,
                                storefrontListingId = remote.storefrontListingId,
                                status = status,
                            )
                        }
                    }
                    val normalizedPayloadJson = json.encodeToString(ListingPayload.serializer(), normalizedPayload)

                    repository.saveListing(
                        inventoryItemId = itemId,
                        storefrontListingId = remote.storefrontListingId,
                        sku = sku,
                        targetChannel = channel,
                        channelCustomName = existing?.channel_custom_name,
                        externalListingId = extListingId,
                        externalListingUrl = extListingUrl,
                        showcaseUrl = remote.showcaseUrl ?: existing?.showcase_url,
                        listingStatus = status,
                        askingPrice = price,
                        currency = remote.pricing?.currency ?: "GBP",
                        listingTitleOverride = title,
                        sellerNotes = sellerNotes,
                        payloadJson = normalizedPayloadJson,
                        lastSyncedAt = remote.updatedAt,
                        createdAt = remote.createdAt,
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
                try {
                    warehouseGateway.updateStorefrontTrackingBatch(warehouseUpdates)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }

            // 2. Backfill any missing image binaries on Storefront for active listings
            if (whAvailable) {
                val activeHashes = remoteListings
                    .filter { it.status.equals("ACTIVE", ignoreCase = true) }
                    .flatMap { it.item?.imageHashes ?: emptyList() }
                    .map { it.hash.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()

                if (activeHashes.isNotEmpty()) {
                    val missingOnStorefront = apiClient.checkImages(baseUrl, token, activeHashes).getOrDefault(emptyList())
                    if (missingOnStorefront.isNotEmpty()) {
                        updateProgress(
                            "Backfilling missing Storefront images...",
                            "${missingOnStorefront.size} image(s)",
                            0,
                            missingOnStorefront.size,
                        )
                        val bytesByHash = try {
                            warehouseGateway.getImageBytesBatch(missingOnStorefront)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyMap()
                        }
                        for (missingHash in missingOnStorefront) {
                            val bytes = bytesByHash[missingHash] ?: continue
                            try {
                                apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            }

            // 3. Also ensure warehouse inventory items with pre-existing storefront tracking are ingested
            if (whAvailable) {
                val updatedBoIds = repository.getAllListings().map { it.inventory_item_id }.toSet()
                repository.transaction {
                    for (wh in warehouseItems) {
                        val itemId = wh.inventoryItemId
                        if (itemId.isBlank()) continue
                        if (!updatedBoIds.contains(itemId) && !wh.sku.isNullOrBlank() && wh.storefrontListingId != null) {
                            val hasNoImages = wh.images.isEmpty()
                            val rawStatus = wh.storefrontStatus?.uppercase() ?: "ACTIVE"
                            val status = if (hasNoImages && rawStatus in listOf("ACTIVE", "QUEUED", "FOR_SALE")) {
                                "ERROR"
                            } else {
                                when (rawStatus) {
                                    "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
                                    else -> "ACTIVE"
                                }
                            }
                            val rawChannel = wh.targetChannel?.uppercase() ?: "DIRECT"
                            val channel = if (rawChannel == "COLNECT") "COLNECT" else "DIRECT"
                            val sellerNotes = if (hasNoImages && wh.sellerNotes.isNullOrBlank()) "Missing Image(s)" else wh.sellerNotes
                            repository.saveListing(
                                inventoryItemId = itemId,
                                storefrontListingId = wh.storefrontListingId,
                                sku = wh.sku,
                                targetChannel = channel,
                                listingStatus = status,
                                askingPrice = wh.askingPrice,
                                listingTitleOverride = wh.title,
                                sellerNotes = sellerNotes,
                                payloadJson = "{}",
                            )
                            reconciledCount++
                        }
                    }
                }
            }

            // 3. Push any local ACTIVE or RESERVED listings that are missing on the remote Storefront
            // (e.g., after switching Storefront URL or pointing at a freshly deployed Storefront server)
            val localActiveOrReserved = repository.getAllListings().filter {
                it.listing_status.uppercase() in listOf("ACTIVE", "RESERVED") &&
                    !remoteItemIds.contains(it.inventory_item_id)
            }
            val totalToPush = localActiveOrReserved.size
            var failedPushCount = 0
            var lastPushError: String? = null

            data class PreparedLocalPush(
                val itemNum: Int,
                val local: org.edranor.omnix.backoffice.database.Storefront_listing,
                val effectivePrice: Double,
                val payload: ListingPayload,
            )

            for (chunk in localActiveOrReserved.withIndex().chunked(25)) {
                if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                    break
                }

                val preparedChunk = chunk.map { (index, local) ->
                    val itemNum = index + 1
                    val itemId = local.inventory_item_id
                    val whItem = whById[itemId] ?: if (whAvailable) {
                        try {
                            warehouseGateway.getItemById(itemId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    } else null

                    val effectivePrice = local.asking_price ?: whItem?.askingPrice ?: whItem?.purchasePrice ?: 0.0
                    val payload = if (whItem != null) {
                        StorefrontPayloadBuilder.buildListingPayload(
                            item = whItem,
                            sku = local.sku,
                            targetChannel = local.target_channel,
                            askingPrice = effectivePrice,
                        ).copy(
                            storefrontListingId = local.storefront_listing_id,
                            status = local.listing_status.uppercase(),
                        )
                    } else {
                        val decoded = try {
                            if (local.payload_json.isNotBlank() && local.payload_json != "{}") {
                                json.decodeFromString(ListingPayload.serializer(), local.payload_json)
                            } else null
                        } catch (_: Exception) {
                            null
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

                val chunkEndItemNum = preparedChunk.last().itemNum
                val chunkHashes = preparedChunk
                    .flatMap { it.payload.item.imageHashes.map { img -> img.hash } }
                    .filter { it.isNotBlank() }
                    .distinct()

                if (chunkHashes.isNotEmpty() && whAvailable) {
                    val missing = apiClient.checkImages(baseUrl, token, chunkHashes).getOrDefault(emptyList())
                    if (missing.isNotEmpty()) {
                        updateProgress(
                            "Uploading images to Storefront ($chunkEndItemNum/$totalToPush)",
                            "${missing.size} image(s)",
                            chunkEndItemNum,
                            totalToPush,
                        )
                        val bytesByHash = try {
                            warehouseGateway.getImageBytesBatch(missing)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyMap()
                        }
                        coroutineScope {
                            for (uploadGroup in missing.chunked(6)) {
                                uploadGroup.mapNotNull { missingHash ->
                                    val bytes = bytesByHash[missingHash] ?: return@mapNotNull null
                                    async {
                                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                                    }
                                }.awaitAll()
                            }
                        }
                    }
                }

                // Use batch publishing for multi-item chunks (>= 5 items), with fallback to single-item publish
                val useBatch = preparedChunk.size >= 5
                var handledByBatch = false
                if (useBatch) {
                    updateProgress(
                        "Publishing items to Storefront ($chunkEndItemNum/$totalToPush)",
                        "${preparedChunk.first().local.sku} .. ${preparedChunk.last().local.sku}",
                        chunkEndItemNum,
                        totalToPush,
                    )
                    val batchRes = apiClient.publishListingsBatch(baseUrl, token, preparedChunk.map { it.payload })
                    if (batchRes.isSuccess) {
                        val batchBody = batchRes.getOrThrow()
                        if (batchBody.results.isNotEmpty() || batchBody.errors.isNotEmpty()) {
                            handledByBatch = true
                            val resultByItemId = batchBody.results.associateBy { it.inventoryItemId }
                            val whTrackBatch = mutableListOf<WarehouseTrackingUpdate>()

                            repository.transaction {
                                for (prep in preparedChunk) {
                                    val local = prep.local
                                    val itemId = local.inventory_item_id
                                    val resItem = resultByItemId[itemId] ?: continue
                                    val remoteId = resItem.storefrontListingId.ifBlank {
                                        local.storefront_listing_id ?: "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                                    }
                                    val updatedPayloadJson = json.encodeToString(
                                        ListingPayload.serializer(),
                                        prep.payload.copy(storefrontListingId = remoteId),
                                    )
                                    repository.saveListing(
                                        inventoryItemId = itemId,
                                        storefrontListingId = remoteId,
                                        sku = local.sku,
                                        targetChannel = local.target_channel,
                                        channelCustomName = local.channel_custom_name,
                                        externalListingId = resItem.channelResult?.externalListingId ?: local.external_listing_id,
                                        externalListingUrl = resItem.channelResult?.externalUrl ?: local.external_listing_url,
                                        showcaseUrl = resItem.showcaseUrl ?: local.showcase_url,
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
                                    )
                                    if (whAvailable) {
                                        whTrackBatch.add(
                                            WarehouseTrackingUpdate(
                                                inventoryItemId = itemId,
                                                storefrontListingId = remoteId,
                                                sku = local.sku,
                                                status = local.listing_status,
                                                askingPrice = prep.effectivePrice,
                                                showcaseUrl = resItem.showcaseUrl ?: local.showcase_url,
                                            ),
                                        )
                                    }
                                    reconciledCount++
                                }
                            }

                            for (prep in preparedChunk) {
                                val resItem = resultByItemId[prep.local.inventory_item_id] ?: continue
                                if (prep.local.listing_status.equals("RESERVED", ignoreCase = true)) {
                                    try {
                                        apiClient.updateListing(
                                            baseUrl,
                                            token,
                                            resItem.storefrontListingId,
                                            prep.payload.copy(storefrontListingId = resItem.storefrontListingId, status = "RESERVED"),
                                        )
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                    }
                                }
                            }

                            if (whAvailable && whTrackBatch.isNotEmpty()) {
                                try {
                                    warehouseGateway.updateStorefrontTrackingBatch(whTrackBatch)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Best-effort local warehouse tracking sync
                                }
                            }
                            if (batchBody.errors.isNotEmpty()) {
                                failedPushCount += batchBody.errors.size
                                lastPushError = batchBody.errors.first().error
                            }
                            syncGeneration.update { it + 1L }
                        }
                    }
                }

                if (!handledByBatch) {
                    var abortAll = false
                    for (prep in preparedChunk) {
                        if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                            abortAll = true
                            break
                        }
                        val local = prep.local
                        val itemId = local.inventory_item_id
                        val payload = prep.payload
                        val effectivePrice = prep.effectivePrice

                        updateProgress(
                            "Publishing items to Storefront (${prep.itemNum}/$totalToPush)",
                            "${local.sku} — ${payload.item.title}",
                            prep.itemNum,
                            totalToPush,
                        )
                        val pubRes = apiClient.publishListing(baseUrl, token, payload)
                        if (pubRes.isSuccess) {
                            val resp = pubRes.getOrThrow()
                            val remoteId = resp.storefrontListingId.ifBlank {
                                local.storefront_listing_id ?: "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                            }
                            if (local.listing_status.equals("RESERVED", ignoreCase = true)) {
                                try {
                                    apiClient.updateListing(
                                        baseUrl,
                                        token,
                                        remoteId,
                                        payload.copy(storefrontListingId = remoteId, status = "RESERVED"),
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                }
                            }
                            val updatedPayloadJson = json.encodeToString(
                                ListingPayload.serializer(),
                                payload.copy(storefrontListingId = remoteId),
                            )
                            repository.saveListing(
                                inventoryItemId = itemId,
                                storefrontListingId = remoteId,
                                sku = local.sku,
                                targetChannel = local.target_channel,
                                channelCustomName = local.channel_custom_name,
                                externalListingId = local.external_listing_id,
                                externalListingUrl = local.external_listing_url,
                                showcaseUrl = resp.showcaseUrl ?: local.showcase_url,
                                listingStatus = local.listing_status,
                                askingPrice = effectivePrice,
                                currency = local.currency,
                                allowBestOffer = local.allow_best_offer == 1L,
                                autoAcceptPrice = local.auto_accept_price,
                                minimumOfferPrice = local.minimum_offer_price,
                                listingTitleOverride = local.listing_title_override,
                                sellerNotes = local.seller_notes,
                                payloadJson = updatedPayloadJson,
                                createdAt = local.created_at,
                            )
                            if (whAvailable) {
                                try {
                                    warehouseGateway.updateStorefrontTracking(
                                        inventoryItemId = itemId,
                                        storefrontListingId = remoteId,
                                        sku = local.sku,
                                        status = local.listing_status,
                                        askingPrice = effectivePrice,
                                        showcaseUrl = resp.showcaseUrl ?: local.showcase_url,
                                        targetChannel = local.target_channel,
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                }
                            }
                            reconciledCount++
                            if (prep.itemNum % 5 == 0) {
                                syncGeneration.update { it + 1L }
                            }
                        } else {
                            failedPushCount++
                            val err = pubRes.exceptionOrNull()?.message ?: "Publish failed"
                            lastPushError = err
                            if (isConnectivityFailure(err) ||
                                err.contains("HTTP 401") ||
                                err.contains("HTTP 403") ||
                                err.contains("HTTP 301") ||
                                err.contains("HTTP 302") ||
                                err.contains("HTTP 307") ||
                                err.contains("HTTP 308")
                            ) {
                                abortAll = true
                                break
                            }
                        }
                    }
                    if (abortAll) break
                }
            }

            if (totalToPush > 0 && reconciledCount == 0 && lastPushError != null) {
                return Result.failure(IllegalStateException(lastPushError))
            }

            Result.success(reconciledCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val activeListings = repository.getAllListings().filter {
            it.listing_status in listOf("ACTIVE", "RESERVED")
        }
        if (activeListings.isEmpty()) return Result.success(0)

        val warehouseItems = preloadedWarehouseItems ?: try {
            warehouseGateway.getItemsForSale()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val whById = warehouseItems.associateBy { it.inventoryItemId }

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
        var revisionsCount = 0

        for (listing in activeListings) {
            val whItem = whById[listing.inventory_item_id]
                ?: warehouseGateway.getItemById(listing.inventory_item_id)
                ?: continue

            // 1. If merchant marked the item as OWNED, DISPOSAL, or anything other than FOR_SALE / RESERVED
            if (whItem.status !in listOf("FOR_SALE", "RESERVED")) {
                val displayStatus = if (whItem.status.equals("RESERVED", ignoreCase = true)) "HELD" else whItem.status
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = listing.asking_price,
                    showcaseUrl = listing.showcase_url,
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_delist_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ENDED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} because item status changed to $displayStatus.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 2. If price was reduced to <= 0.0 and zero-price listings are not permitted
            val currentPrice = whItem.askingPrice ?: whItem.purchasePrice ?: 0.0
            if (currentPrice <= 0.0 && !allowZeroPrice) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_INVALID")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = 0.0,
                    showcaseUrl = listing.showcase_url,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Asking price reduced to £0.00 and zero-price listings are not permitted by policy.",
                    title = "Listing Withdrawn: £0.00 Price",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_val_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: price reduced to £0.00.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 3. If item has no images attached (at least one image required)
            if (whItem.images.isEmpty()) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_INVALID")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = listing.asking_price,
                    showcaseUrl = listing.showcase_url,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Item has no images attached. At least one image is required by validation policy.",
                    title = "Listing Withdrawn: Missing Images",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_noimg_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: item has no images attached.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 4. If asking price or attached images in warehouse were modified
            val priceDiffers = whItem.askingPrice != null &&
                whItem.askingPrice > 0.0 &&
                (listing.asking_price == null || kotlin.math.abs(whItem.askingPrice - listing.asking_price) >= 0.01)

            val existingPayload = if (listing.payload_json.isNotBlank() && listing.payload_json != "{}") {
                try {
                    json.decodeFromString(ListingPayload.serializer(), listing.payload_json)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            val existingImageHashes = existingPayload?.item?.imageHashes?.map { it.hash }
            val currentImageHashes = whItem.images.map { it.hash }
            val imagesDiffer = existingImageHashes != null &&
                currentImageHashes.isNotEmpty() &&
                currentImageHashes != existingImageHashes

            if (priceDiffers || imagesDiffer) {
                val effectiveAskingPrice = whItem.askingPrice?.takeIf { it > 0.0 }
                    ?: listing.asking_price
                    ?: whItem.purchasePrice
                val updatedPayload = StorefrontPayloadBuilder.buildListingPayload(
                    item = whItem,
                    sku = listing.sku,
                    targetChannel = listing.target_channel,
                    askingPrice = effectiveAskingPrice,
                )
                if (imagesDiffer) {
                    val missingHashes = apiClient.checkImages(baseUrl, token, currentImageHashes).getOrDefault(emptyList())
                    for (missingHash in missingHashes) {
                        val bytes = warehouseGateway.getImageBytes(missingHash)
                        if (bytes != null) {
                            apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                        }
                    }
                }
                if (listing.storefront_listing_id != null) {
                    val updRes = apiClient.updateListing(baseUrl, token, listing.storefront_listing_id, updatedPayload)
                    if (!updRes.isSuccess) {
                        continue
                    }
                }
                val payloadJson = json.encodeToString(ListingPayload.serializer(), updatedPayload)
                repository.saveListing(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    targetChannel = listing.target_channel,
                    showcaseUrl = listing.showcase_url,
                    listingStatus = listing.listing_status,
                    askingPrice = effectiveAskingPrice,
                    currency = updatedPayload.pricing.currency,
                    listingTitleOverride = listing.listing_title_override,
                    sellerNotes = listing.seller_notes,
                    payloadJson = payloadJson,
                )
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = listing.listing_status,
                    askingPrice = effectiveAskingPrice,
                    showcaseUrl = listing.showcase_url,
                )
                val revisionSummary = when {
                    priceDiffers && imagesDiffer -> {
                        val itemRef = listing.sku.takeIf { it.isNotBlank() }
                            ?: resolveHumanItemLabel(listing.inventory_item_id, payloadJson, listing.sku)
                        "Revised asking price (£${listing.asking_price} -> £${whItem.askingPrice}) and synced ${currentImageHashes.size} image(s) for $itemRef."
                    }
                    imagesDiffer -> {
                        val itemRef = listing.sku.takeIf { it.isNotBlank() }
                            ?: resolveHumanItemLabel(listing.inventory_item_id, payloadJson, listing.sku)
                        "Synced ${currentImageHashes.size} image(s) for $itemRef."
                    }
                    else -> "Revised asking price for ${listing.sku} from £${listing.asking_price} to £${whItem.askingPrice}."
                }
                repository.logSyncEvent(
                    eventId = "evt_wh_rev_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_REVISED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = revisionSummary,
                    rawPayloadJson = payloadJson,
                )
                revisionsCount++
            }
        }

        return Result.success(revisionsCount)
    }

    suspend fun publishStagedWarehouseItems(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val existingBoIds = repository.getAllListings()
            .filter { it.listing_status in listOf("ACTIVE", "RESERVED", "SOLD", "ENDED") }
            .map { it.inventory_item_id }
            .toSet()

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
        val warehouseItems = preloadedWarehouseItems ?: try {
            warehouseGateway.getItemsForSale()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

        val candidates = warehouseItems.filter {
            !existingBoIds.contains(it.inventoryItemId) &&
                it.storefrontStatus != "ACTIVE" &&
                it.storefrontStatus != "ENDED" &&
                it.storefrontStatus != "SOLD"
        }

        var publishedCount = 0
        val totalCandidates = candidates.size
        for ((index, item) in candidates.withIndex()) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return Result.success(publishedCount)
            }
            val itemNum = index + 1
            val effectivePrice = item.askingPrice ?: item.purchasePrice ?: 0.0

            // 1. Validate zero asking price policy
            if (effectivePrice <= 0.0 && !allowZeroPrice) {
                if (item.status != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                        title = "Validation Failed: £0.00 Price",
                    )
                }
                continue
            }

            // 2. Validate mandatory images policy
            if (item.images.isEmpty()) {
                if (item.status != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item has no images attached. At least one image is required.",
                        title = "Validation Failed: Missing Images",
                    )
                }
                continue
            }

            // 3. Validate mandatory catalog metadata (Year, Country, Denomination/Title)
            val metadataIssues = item.validationIssues(allowZeroPrice = allowZeroPrice)
                .filterNot { it == "Missing Image(s)" || it == "£0.00 Asking Price" || it == item.lastErrorMessage?.trim() }
            if (metadataIssues.isNotEmpty()) {
                if (item.status != "FOR_SALE_INVALID") {
                    val reasonStr = metadataIssues.joinToString(", ")
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item is missing required catalog data ($reasonStr).",
                        title = "Validation Failed: $reasonStr",
                    )
                }
                continue
            }

            if (item.status == "FOR_SALE_INVALID") {
                continue
            }

            val prefix = SkuGenerator.resolveCategoryPrefix(
                categoryCode = item.categoryCode,
                categoryName = item.categoryName,
            )
            val existing = repository.getListing(item.inventoryItemId)
            val highestSeq = repository.getMaxSkuNumber(prefix)
            val assignedSku = SkuGenerator.resolveOrGenerateSku(
                inventoryItemId = item.inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existing?.sku ?: item.sku,
                highestSequenceNumberForPrefix = highestSeq,
            )

            val channelRes = ChannelPolicy.resolveForItem(
                item = item,
                askingPriceOverride = effectivePrice,
            )
            val resolvedChannel = channelRes.effectiveChannel
            val payload = StorefrontPayloadBuilder.buildListingPayload(
                item = item,
                sku = assignedSku,
                targetChannel = resolvedChannel,
                askingPrice = effectivePrice,
            )

            val imageHashes = payload.item.imageHashes.map { it.hash }
            if (imageHashes.isNotEmpty()) {
                val missing = apiClient.checkImages(baseUrl, token, imageHashes).getOrDefault(emptyList())
                if (missing.isNotEmpty()) {
                    updateProgress(
                        "Uploading images to Storefront ($itemNum/$totalCandidates)",
                        "$assignedSku — ${missing.size} image(s)",
                        itemNum,
                        totalCandidates,
                    )
                }
                for (missingHash in missing) {
                    val bytes = warehouseGateway.getImageBytes(missingHash)
                    if (bytes != null) {
                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                    }
                }
            }

            updateProgress(
                "Publishing items to Storefront ($itemNum/$totalCandidates)",
                "$assignedSku — ${item.title}",
                itemNum,
                totalCandidates,
            )
            val pubRes = apiClient.publishListing(baseUrl, token, payload)
            if (pubRes.isSuccess) {
                val resp = pubRes.getOrThrow()
                val remoteId = resp.storefrontListingId.ifBlank {
                    "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                }
                val payloadJson = json.encodeToString(ListingPayload.serializer(), payload)

                repository.saveListing(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    targetChannel = payload.targetChannel,
                    showcaseUrl = resp.showcaseUrl,
                    listingStatus = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    currency = payload.pricing.currency,
                    listingTitleOverride = item.title,
                    sellerNotes = item.sellerNotes,
                    payloadJson = payloadJson,
                )

                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    status = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    showcaseUrl = resp.showcaseUrl,
                    targetChannel = payload.targetChannel,
                )

                val itemLabel = resolveHumanItemLabel(
                    item.inventoryItemId,
                    payloadJson,
                    assignedSku,
                )
                repository.logSyncEvent(
                    eventId = "evt_autopub_${item.inventoryItemId}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "ITEM_PUBLISHED",
                    inventoryItemId = item.inventoryItemId,
                    channel = payload.targetChannel,
                    summary = "Auto-published item $itemLabel with SKU $assignedSku.",
                    rawPayloadJson = payloadJson,
                )
                publishedCount++
            } else {
                val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                if (isConnectivityFailure(errorDetail)) {
                    // Storefront is unreachable/offline: do not mark item as validation exception or spam Publishing Error notes
                    break
                }
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Auto-publish rejected by storefront: $errorDetail",
                    title = "Publishing Error",
                )
            }
        }

        return Result.success(publishedCount)
    }

    internal fun isConnectivityFailure(errorMessage: String): Boolean {
        val lower = errorMessage.lowercase()
        return lower.contains("failed to connect") ||
            lower.contains("connection refused") ||
            lower.contains("connectexception") ||
            lower.contains("sockettimeoutexception") ||
            lower.contains("socket timeout") ||
            lower.contains("connect timeout") ||
            lower.contains("timed out") ||
            lower.contains("timeout") ||
            lower.contains("unresolvedaddressexception") ||
            lower.contains("connection reset") ||
            lower.contains("eofexception") ||
            lower.contains("network is unreachable") ||
            lower.contains("no route to host") ||
            lower.contains("storefront offline")
    }
}
