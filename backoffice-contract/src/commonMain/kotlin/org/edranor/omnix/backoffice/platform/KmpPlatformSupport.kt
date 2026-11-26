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

package org.edranor.omnix.backoffice.platform

import kotlinx.coroutines.CoroutineDispatcher
import org.edranor.omnix.backoffice.util.BackofficeLogEntry

expect object PlatformDispatchers {
    val io: CoroutineDispatcher
}

/**
 * Multiplatform closeable contract for ViewModels and coordinators managed by Compose [DisposableEffect].
 */
interface BackofficeCloseable {
    fun close()
}

expect class PlatformLock() {
    fun <T> withLock(block: () -> T): T
}

expect object PlatformCrypto {
    fun sha256Hex(bytes: ByteArray): String
    fun sha256Hex(text: String): String
    fun secureRandomBytes(size: Int): ByteArray
    fun randomHexId(length: Int): String
}

expect object PlatformTime {
    fun currentEpochMillis(): Long
    fun currentIsoTimestamp(): String
    fun currentUtcCompactStamp(): String
    fun currentLocalDateIso(): String
    fun currentLocalDateTimeIso(): String
    fun addDaysToNowLocalDateTimeIso(days: Long): String
    fun minusDaysToLocalDateTimeIso(days: Long): String
    fun addDaysToLocalDateIso(baseIsoDate: String?, days: Long): String
    fun daysBetweenLocalDates(startIsoDate: String, endIsoDate: String): Long?
    fun formatEpochMillisIso(epochMs: Long): String
    fun formatEpochMillisLocalDateTime(epochMs: Long): String
}

expect object PlatformCollections {
    fun <K : Any, V : Any> createConcurrentMap(): MutableMap<K, V>
    fun <T : Any> createConcurrentSet(): MutableSet<T>
}

expect object PlatformUrl {
    fun encodeQueryComponent(value: String): String
}

expect object PlatformFiles {
    fun exists(path: String): Boolean
    fun isFile(path: String): Boolean
    fun isDirectory(path: String): Boolean
    fun absolutePath(path: String): String
    fun canonicalPath(path: String): String
    fun parentCanonicalPath(path: String): String?
    fun lastModifiedMillis(path: String): Long
    fun readText(path: String): String
    fun readBytes(path: String): ByteArray
    fun writeText(path: String, content: String)
    fun writeBytes(path: String, bytes: ByteArray)
    fun mkdirs(path: String)
    fun createTempFile(prefix: String, suffix: String): String
    fun createTempDirectory(prefix: String): String
    fun deleteIfExists(path: String)
    fun deleteRecursively(path: String)
    fun resolveChild(basePath: String, child: String): String
    fun userHomePath(): String
    fun writeZipArchiveFromDirectory(sourceDirPath: String, zipOutputPath: String, rootPrefix: String)
}

expect fun logToPlatformStderr(entry: BackofficeLogEntry)

expect fun copyTextToClipboard(text: String)

expect fun suggestLocalLanHost(): String?
