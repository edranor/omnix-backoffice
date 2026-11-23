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

package org.edranor.omnix.backoffice.ui.cms

import org.edranor.omnix.backoffice.util.getOrWarn

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.PlatformCollections
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.util.BackofficeLogger

internal class CmsAssetAndMediaCoordinator(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val uiState: MutableStateFlow<StorefrontCmsUiState>,
    private val scope: CoroutineScope,
) {
    private val imageCache = PlatformCollections.createConcurrentMap<String, ByteArray>()

    suspend fun cacheMissingCmsAssets(
        baseUrl: String,
        payload: StorefrontConfigPayload,
    ) {
        val hashes = linkedSetOf<String>()
        fun addHash(raw: String?) {
            val cleaned = raw?.trim()
                ?.removePrefix("/api/v1/images/")
                ?.substringBefore("?")
                ?.trim()
                ?: return
            if (cleaned.length >= 16 && !cleaned.contains('/')) {
                hashes.add(cleaned)
            }
        }
        addHash(payload.branding.logoImageHash)
        addHash(payload.branding.heroBannerImageHash)
        val regex = Regex("/api/v1/images/([A-Za-z0-9_-]{16,128})")
        listOf(
            payload.aboutPage.bodyMarkdown,
            payload.termsPage.termsMarkdown,
            payload.termsPage.shippingAndReturnsMarkdown,
            payload.contactPage.bodyMarkdown,
        ).forEach { md ->
            regex.findAll(md).forEach { addHash(it.groupValues[1]) }
        }
        for (hash in hashes) {
            if (repository.getCmsAssetBytes(hash) == null) {
                val bytes = apiClient.fetchImageBytes(baseUrl, hash)
                    .getOrWarn("CmsAssetCoordinator", "Failed to fetch CMS image $hash")
                if (bytes != null && bytes.isNotEmpty()) {
                    repository.saveCmsAsset(hash = hash, data = bytes)
                }
            }
        }
    }

    suspend fun loadPreviewImageBytes(pathOrUrl: String): ByteArray? {
        val key = pathOrUrl.trim()
        if (key.isEmpty()) return null
        imageCache[key]?.let { return it }

        val cleanHash = key.removePrefix("/api/v1/images/").substringBefore("?").trim()
        if (cleanHash.isNotEmpty()) {
            val localAsset = repository.getCmsAssetBytes(cleanHash)
            if (localAsset != null && localAsset.isNotEmpty()) {
                imageCache[key] = localAsset
                imageCache[cleanHash] = localAsset
                imageCache["/api/v1/images/$cleanHash"] = localAsset
                return localAsset
            }
        }

        val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.takeIf { it.isNotBlank() } ?: "http://localhost:5173"
        val fetched = apiClient.fetchImageBytes(baseUrl, key)
            .getOrWarn("CmsAssetCoordinator", "Failed to fetch preview image '$key'")
        if (fetched != null && fetched.isNotEmpty()) {
            imageCache[key] = fetched
            if (cleanHash.length >= 16 && !cleanHash.contains('/')) {
                repository.saveCmsAsset(hash = cleanHash, data = fetched)
            }
            return fetched
        }

        // Local static fallback if path starts with "/" (confined to sibling static directory)
        if (key.startsWith("/")) {
            val staticRoot = "../omnix-storefront/static"
            if (PlatformFiles.exists(staticRoot) && PlatformFiles.isDirectory(staticRoot)) {
                try {
                    val canonicalRoot = PlatformFiles.canonicalPath(staticRoot)
                    val candidatePath = PlatformFiles.canonicalPath(PlatformFiles.resolveChild(staticRoot, key.removePrefix("/")))
                    val isInsideRoot = candidatePath == canonicalRoot ||
                        candidatePath.startsWith("$canonicalRoot/") ||
                        candidatePath.startsWith("$canonicalRoot\\")
                    if (isInsideRoot && PlatformFiles.exists(candidatePath) && PlatformFiles.isFile(candidatePath)) {
                        val bytes = PlatformFiles.readBytes(candidatePath)
                        imageCache[key] = bytes
                        return bytes
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BackofficeLogger.warn("CmsAssetAndMediaCoordinator", "Failed to read local CMS static image '$key': ${e.message ?: e::class.simpleName}", e)
                    return null
                }
            }
        }
        return null
    }

    private fun computeSha256Hex(bytes: ByteArray): String =
        PlatformCrypto.sha256Hex(bytes)

    private fun detectMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            else -> "image/jpeg"
        }
    }

    fun uploadAndInsertMarkdownImage(
        filePath: String,
        caption: String = "",
        floatRight: Boolean = true,
    ) {
        scope.launch {
            val cleanPath = filePath.trim()
            if (!PlatformFiles.exists(cleanPath) || !PlatformFiles.isFile(cleanPath)) {
                uiState.update {
                    it.copy(
                        feedbackMessage = "Selected image file not found: $filePath",
                        isError = true,
                    )
                }
                return@launch
            }

            uiState.update {
                it.copy(
                    isUploadingImage = true,
                    feedbackMessage = "Uploading image to Storefront...",
                    isError = false,
                )
            }

            try {
                val bytes = PlatformFiles.readBytes(cleanPath)
                val hash = computeSha256Hex(bytes)
                val fileName = cleanPath.substringAfterLast('/').substringAfterLast('\\')
                val mimeType = detectMimeType(fileName)
                val imagePath = "/api/v1/images/$hash"

                // Persist locally in BackOffice DB + memory cache immediately
                repository.saveCmsAsset(hash = hash, contentType = mimeType, data = bytes)
                imageCache[imagePath] = bytes
                imageCache[hash] = bytes

                val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                    val uploadRes = apiClient.uploadImage(baseUrl, token, hash, bytes, mimeType)
                    if (uploadRes.isFailure) {
                        uiState.update {
                            it.copy(
                                isUploadingImage = false,
                                feedbackMessage = "Failed to upload image to Storefront: ${uploadRes.exceptionOrNull()?.message}",
                                isError = true,
                            )
                        }
                        return@launch
                    }
                }

                val cleanCaption = caption.trim().ifBlank {
                    fileName.substringBeforeLast('.').replace('-', ' ').replace('_', ' ')
                }
                val altSpec = if (floatRight) "$cleanCaption|float" else cleanCaption
                val markdownTag = "![$altSpec]($imagePath)"

                uiState.update { current ->
                    when (current.selectedPageTab) {
                        0 -> {
                            val updatedMd = if (current.aboutMarkdown.isBlank()) {
                                markdownTag
                            } else {
                                "$markdownTag\n\n${current.aboutMarkdown.trimStart()}"
                            }
                            current.copy(
                                aboutMarkdown = updatedMd,
                                isUploadingImage = false,
                                feedbackMessage = "Image uploaded and inserted into About Us page. Click 'Save & Publish' to publish.",
                                isError = false,
                            )
                        }
                        1 -> {
                            val updatedMd = if (current.termsMarkdown.isBlank()) {
                                markdownTag
                            } else {
                                "${current.termsMarkdown.trimEnd()}\n\n$markdownTag"
                            }
                            current.copy(
                                termsMarkdown = updatedMd,
                                isUploadingImage = false,
                                feedbackMessage = "Image uploaded and inserted into Terms page. Click 'Save & Publish' to publish.",
                                isError = false,
                            )
                        }
                        else -> {
                            val updatedMd = if (current.contactMarkdown.isBlank()) {
                                markdownTag
                            } else {
                                "${current.contactMarkdown.trimEnd()}\n\n$markdownTag"
                            }
                            current.copy(
                                contactMarkdown = updatedMd,
                                isUploadingImage = false,
                                feedbackMessage = "Image uploaded and inserted into Contact page. Click 'Save & Publish' to publish.",
                                isError = false,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        isUploadingImage = false,
                        feedbackMessage = "Error reading or uploading image: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun uploadBrandingImage(
        filePath: String,
        isHeroBanner: Boolean,
    ) {
        scope.launch {
            val cleanPath = filePath.trim()
            if (!PlatformFiles.exists(cleanPath) || !PlatformFiles.isFile(cleanPath)) {
                uiState.update {
                    it.copy(
                        feedbackMessage = "Selected image file not found: $filePath",
                        isError = true,
                    )
                }
                return@launch
            }

            uiState.update {
                it.copy(
                    isUploadingImage = true,
                    feedbackMessage = "Uploading ${if (isHeroBanner) "hero banner" else "logo"} image to Storefront...",
                    isError = false,
                )
            }

            try {
                val bytes = PlatformFiles.readBytes(cleanPath)
                val hash = computeSha256Hex(bytes)
                val fileName = cleanPath.substringAfterLast('/').substringAfterLast('\\')
                val mimeType = detectMimeType(fileName)
                repository.saveCmsAsset(hash = hash, contentType = mimeType, data = bytes)
                imageCache[hash] = bytes
                imageCache["/api/v1/images/$hash"] = bytes

                val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                    val uploadRes = apiClient.uploadImage(baseUrl, token, hash, bytes, mimeType)
                    if (uploadRes.isFailure) {
                        uiState.update {
                            it.copy(
                                isUploadingImage = false,
                                feedbackMessage = "Failed to upload image to Storefront: ${uploadRes.exceptionOrNull()?.message}",
                                isError = true,
                            )
                        }
                        return@launch
                    }
                }

                uiState.update { current ->
                    if (isHeroBanner) {
                        current.copy(
                            heroBannerImageHash = hash,
                            isUploadingImage = false,
                            feedbackMessage = "Hero Banner uploaded (Hash: ${hash.take(12)}...). Click 'Save & Publish' to apply.",
                            isError = false,
                        )
                    } else {
                        current.copy(
                            logoImageHash = hash,
                            isUploadingImage = false,
                            feedbackMessage = "Logo uploaded (Hash: ${hash.take(12)}...). Click 'Save & Publish' to apply.",
                            isError = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        isUploadingImage = false,
                        feedbackMessage = "Error reading or uploading image: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }
}
