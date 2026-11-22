package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveListingParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate

internal class StorefrontCatalogSyncService(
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

        repository.transaction {
            for (remote in remoteListings) {
                val itemId = remote.inventoryItemId
                if (itemId.isNullOrBlank()) continue

                val existing = existingById[itemId]
                val sku = remote.sku ?: remote.item?.sku ?: existing?.sku
                if (sku.isNullOrBlank()) continue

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

    private fun normalizeRemoteListingStatus(rawStatusInput: String, hasNoImages: Boolean): String {
        val rawStatus = rawStatusInput.uppercase()
        if (hasNoImages && rawStatus in listOf("ACTIVE", "QUEUED", "FOR_SALE")) {
            return "ERROR"
        }
        return when (rawStatus) {
            "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
            else -> "ACTIVE"
        }
    }

    private fun buildNormalizedRemotePayload(
        itemId: String,
        remote: StorefrontRemoteListing,
        existing: Storefront_listing?,
        whItem: WarehouseItemSummary?,
        sku: String,
        channel: String,
        status: String,
        price: Double?,
        title: String?,
        sellerNotes: String?,
    ): ListingPayload {
        if (whItem != null) {
            return StorefrontPayloadBuilder.buildListingPayload(
                item = whItem,
                sku = sku,
                targetChannel = channel,
                askingPrice = price ?: 0.0,
            ).copy(
                storefrontListingId = remote.storefrontListingId,
                status = status,
            )
        }
        val existingPayload = existing?.payload_json
            ?.takeIf { it.isNotBlank() && it != "{}" }
            ?.let { raw ->
                runCatchingNonFatal("StorefrontCatalogSync", "Failed to decode cached listing payload for $itemId", null) {
                    json.decodeFromString(ListingPayload.serializer(), raw)
                }
            }
        if (existingPayload != null) {
            return existingPayload.copy(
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
        return ListingPayload(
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

    private suspend fun backfillActiveListingImages(
        baseUrl: String,
        token: String,
        remoteListings: List<StorefrontRemoteListing>,
    ) {
        val activeHashes = remoteListings
            .filter { it.status.equals("ACTIVE", ignoreCase = true) }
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
                val status = normalizeRemoteListingStatus(wh.storefrontStatus ?: "ACTIVE", hasNoImages)
                val sellerNotes = if (hasNoImages && wh.sellerNotes.isNullOrBlank()) "Missing Image(s)" else wh.sellerNotes
                repository.saveListing(
                    SaveListingParams(
                        inventoryItemId = itemId,
                        storefrontListingId = wh.storefrontListingId,
                        sku = wh.sku,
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
            it.listing_status.uppercase() in listOf("ACTIVE", "RESERVED") &&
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
                    sku = local.sku,
                    targetChannel = local.target_channel,
                    askingPrice = effectivePrice,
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
        remoteId.ifBlank { localFallback ?: "lst_${java.util.UUID.randomUUID().toString().take(10)}" }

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
        if (!prep.local.listing_status.equals("RESERVED", ignoreCase = true)) return
        runCatchingNonFatal("StorefrontCatalogSync", "Failed to sync RESERVED status for listing $remoteId", Unit) {
            apiClient.updateListing(
                baseUrl,
                token,
                remoteId,
                prep.payload.copy(storefrontListingId = remoteId, status = "RESERVED"),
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

        val warehouseItems = preloadedWarehouseItems ?: runCatchingNonFatal(
            "StorefrontCatalogSync",
            "Failed to load warehouse items for revision propagation",
            emptyList(),
        ) {
            warehouseGateway.getItemsForSale()
        }
        val whById = warehouseItems.associateBy { it.inventoryItemId }.toMutableMap()
        val missingActiveIds = activeListings
            .map { it.inventory_item_id }
            .filter { it !in whById }
            .distinct()
        if (missingActiveIds.isNotEmpty()) {
            runCatchingNonFatal("StorefrontCatalogSync", "Failed to load ${missingActiveIds.size} active warehouse item(s) for revision propagation", Unit) {
                whById.putAll(warehouseGateway.getItemsByIds(missingActiveIds))
            }
        }

        val allowZeroPrice = lifecycleCoordinator.isZeroPriceAllowed()
        var revisionsCount = 0

        for (listing in activeListings) {
            val whItem = whById[listing.inventory_item_id] ?: continue

            if (whItem.status !in listOf("FOR_SALE", "RESERVED")) {
                val displayStatus = if (whItem.status.equals("RESERVED", ignoreCase = true)) "HELD" else whItem.status
                val nowStr = BackofficeRepository.currentIsoTimestamp()
                lifecycleCoordinator.transitionToEnded(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingIdOverride = listing.storefront_listing_id,
                    warehouseStatusOnEnd = null,
                    timestamp = nowStr,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_delist_${listing.inventory_item_id}",
                    timestamp = nowStr,
                    eventType = "LISTING_ENDED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} because item status changed to $displayStatus.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            val currentPrice = whItem.askingPrice ?: whItem.purchasePrice ?: 0.0
            if (currentPrice <= 0.0 && !allowZeroPrice) {
                val nowStr = BackofficeRepository.currentIsoTimestamp()
                lifecycleCoordinator.transitionToEnded(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingIdOverride = listing.storefront_listing_id,
                    warehouseStatusOnEnd = WarehouseItemStatus.FOR_SALE_INVALID.name,
                    askingPriceOverride = 0.0,
                    timestamp = nowStr,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Asking price reduced to £0.00 and zero-price listings are not permitted by policy.",
                    title = "Listing Withdrawn: £0.00 Price",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_val_${listing.inventory_item_id}",
                    timestamp = nowStr,
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: price reduced to £0.00.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            if (whItem.images.isEmpty()) {
                val nowStr = BackofficeRepository.currentIsoTimestamp()
                lifecycleCoordinator.transitionToEnded(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingIdOverride = listing.storefront_listing_id,
                    warehouseStatusOnEnd = WarehouseItemStatus.FOR_SALE_INVALID.name,
                    timestamp = nowStr,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Item has no images attached. At least one image is required by validation policy.",
                    title = "Listing Withdrawn: Missing Images",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_noimg_${listing.inventory_item_id}",
                    timestamp = nowStr,
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: item has no images attached.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            val priceDiffers = whItem.askingPrice != null &&
                whItem.askingPrice > 0.0 &&
                (listing.asking_price == null || kotlin.math.abs(whItem.askingPrice - listing.asking_price) >= 0.01)

            val existingPayload = if (listing.payload_json.isNotBlank() && listing.payload_json != "{}") {
                runCatchingNonFatal("StorefrontCatalogSync", "Failed to decode listing payload for revision check (${listing.inventory_item_id})", null) {
                    json.decodeFromString(ListingPayload.serializer(), listing.payload_json)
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
                ).copy(
                    storefrontListingId = listing.storefront_listing_id,
                    status = listing.listing_status,
                )

                val outcome = lifecycleCoordinator.updateListingPayload(
                    payload = updatedPayload,
                    storefrontListingIdHint = listing.storefront_listing_id,
                    validateInput = false,
                    syncImages = imagesDiffer,
                    failOnRemoteError = true,
                    listingTitleOverride = listing.listing_title_override,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                    eventType = "LISTING_REVISED",
                    eventId = "evt_wh_rev_${listing.inventory_item_id}",
                    eventSummaryBuilder = { _, _, payloadJson ->
                        when {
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
                    },
                )
                if (outcome is ListingUpdateOutcome.Updated) {
                    revisionsCount++
                }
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

        val warehouseItems = preloadedWarehouseItems ?: runCatchingNonFatal(
            "StorefrontCatalogSync",
            "Failed to load warehouse items for staged publishing",
            emptyList(),
        ) {
            warehouseGateway.getItemsForSale()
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
            val outcome = lifecycleCoordinator.publishWarehouseItem(
                item = item,
                requireCatalogMetadata = true,
                skipDuplicateInvalidMarking = true,
                markInvalidOnConnectivityFailure = false,
                validationNotePrefix = "Auto-publish validation failed",
                rejectionNotePrefix = "Auto-publish rejected by storefront",
                baseUrlOverride = baseUrl,
                tokenOverride = token,
                eventId = "evt_autopub_${item.inventoryItemId}",
                eventSummaryBuilder = { _, assignedSku, payloadJson ->
                    val itemLabel = resolveHumanItemLabel(
                        item.inventoryItemId,
                        payloadJson,
                        assignedSku,
                    )
                    "Auto-published item $itemLabel with SKU $assignedSku."
                },
                onBeforeUploadImages = { assignedSku, missingCount ->
                    updateProgress(
                        "Uploading images to Storefront ($itemNum/$totalCandidates)",
                        "$assignedSku — $missingCount image(s)",
                        itemNum,
                        totalCandidates,
                    )
                },
                onBeforePublish = { assignedSku ->
                    updateProgress(
                        "Publishing items to Storefront ($itemNum/$totalCandidates)",
                        "$assignedSku — ${item.title}",
                        itemNum,
                        totalCandidates,
                    )
                },
            )
            when (outcome) {
                is ListingPublishOutcome.Published -> publishedCount++
                is ListingPublishOutcome.ValidationFailed -> continue
                is ListingPublishOutcome.RemoteRejected -> {
                    if (outcome.isConnectivityFailure) {
                        break
                    }
                }
            }
        }

        return Result.success(publishedCount)
    }

    internal fun isConnectivityFailure(errorMessage: String): Boolean =
        ListingLifecycleCoordinator.isConnectivityFailure(errorMessage)
}
