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
import kotlinx.coroutines.Dispatchers
import org.edranor.omnix.backoffice.util.BackofficeLogEntry
import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

actual object PlatformDispatchers {
    actual val io: CoroutineDispatcher = Dispatchers.IO
}

actual class PlatformLock actual constructor() {
    private val lock = ReentrantLock()

    actual fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}

actual object PlatformCrypto {
    private val secureRandom = SecureRandom()

    actual fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    actual fun sha256Hex(text: String): String =
        sha256Hex(text.toByteArray(Charsets.UTF_8))

    actual fun secureRandomBytes(size: Int): ByteArray =
        ByteArray(size).also { secureRandom.nextBytes(it) }

    actual fun randomHexId(length: Int): String {
        val byteLen = (length + 1) / 2
        return secureRandomBytes(byteLen).joinToString("") { "%02x".format(it) }.take(length)
    }
}

actual object PlatformTime {
    private val utcStampFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC)

    actual fun currentEpochMillis(): Long = System.currentTimeMillis()

    actual fun currentIsoTimestamp(): String = Instant.now().toString()

    actual fun currentUtcCompactStamp(): String = utcStampFormatter.format(Instant.now())

    actual fun currentLocalDateIso(): String = LocalDate.now().toString()

    actual fun currentLocalDateTimeIso(): String =
        LocalDateTime.now().withNano(0).toString()

    actual fun addDaysToNowLocalDateTimeIso(days: Long): String =
        LocalDateTime.now().plusDays(days).withNano(0).toString()

    actual fun minusDaysToLocalDateTimeIso(days: Long): String =
        LocalDateTime.now().minusDays(days).withNano(0).toString()

    actual fun addDaysToLocalDateIso(baseIsoDate: String?, days: Long): String {
        val base = try {
            if (!baseIsoDate.isNullOrBlank()) LocalDate.parse(baseIsoDate.take(10)) else LocalDate.now()
        } catch (e: Exception) {
            BackofficeLogger.warn("PlatformTime", "Invalid ISO date '$baseIsoDate' in addDaysToLocalDateIso: ${e.message ?: e::class.simpleName}", e)
            LocalDate.now()
        }
        return base.plusDays(days).toString()
    }

    actual fun daysBetweenLocalDates(startIsoDate: String, endIsoDate: String): Long? =
        try {
            val start = LocalDate.parse(startIsoDate.take(10))
            val end = LocalDate.parse(endIsoDate.take(10))
            ChronoUnit.DAYS.between(start, end)
        } catch (e: Exception) {
            BackofficeLogger.warn("PlatformTime", "Invalid ISO dates ('$startIsoDate', '$endIsoDate') in daysBetweenLocalDates: ${e.message ?: e::class.simpleName}", e)
            null
        }

    actual fun formatEpochMillisIso(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).toString()

    private val localDisplayFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    actual fun formatEpochMillisLocalDateTime(epochMs: Long): String =
        try {
            Instant.ofEpochMilli(epochMs)
                .atZone(java.time.ZoneId.systemDefault())
                .format(localDisplayFormatter)
        } catch (e: Exception) {
            BackofficeLogger.warn("PlatformTime", "Failed to format epoch $epochMs: ${e.message ?: e::class.simpleName}", e)
            epochMs.toString()
        }
}

actual object PlatformCollections {
    actual fun <K : Any, V : Any> createConcurrentMap(): MutableMap<K, V> = ConcurrentHashMap()

    actual fun <T : Any> createConcurrentSet(): MutableSet<T> = ConcurrentHashMap.newKeySet()
}

actual object PlatformUrl {
    actual fun encodeQueryComponent(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
}

actual object PlatformFiles {
    actual fun exists(path: String): Boolean = File(path).exists()

    actual fun isFile(path: String): Boolean = File(path).isFile

    actual fun isDirectory(path: String): Boolean = File(path).isDirectory

    actual fun absolutePath(path: String): String = File(path).absolutePath

    actual fun canonicalPath(path: String): String = File(path).canonicalPath

    actual fun parentCanonicalPath(path: String): String? = File(path).parentFile?.canonicalPath

    actual fun lastModifiedMillis(path: String): Long = File(path).lastModified()

    actual fun readText(path: String): String = File(path).readText()

    actual fun readBytes(path: String): ByteArray = File(path).readBytes()

    actual fun writeText(path: String, content: String) {
        val f = File(path)
        f.parentFile?.mkdirs()
        f.writeText(content)
    }

    actual fun writeBytes(path: String, bytes: ByteArray) {
        val f = File(path)
        f.parentFile?.mkdirs()
        f.writeBytes(bytes)
    }

    actual fun mkdirs(path: String) {
        File(path).mkdirs()
    }

    actual fun createTempFile(prefix: String, suffix: String): String =
        Files.createTempFile(prefix, suffix).toFile().absolutePath

    actual fun createTempDirectory(prefix: String): String =
        Files.createTempDirectory(prefix).toFile().absolutePath

    actual fun deleteIfExists(path: String) {
        try {
            File(path).delete()
        } catch (e: Exception) {
            BackofficeLogger.warn("PlatformFiles", "Failed to delete file '$path': ${e.message ?: e::class.simpleName}", e)
        }
    }

    actual fun deleteRecursively(path: String) {
        try {
            File(path).deleteRecursively()
        } catch (e: Exception) {
            BackofficeLogger.warn("PlatformFiles", "Failed to delete directory '$path': ${e.message ?: e::class.simpleName}", e)
        }
    }

    actual fun resolveChild(basePath: String, child: String): String =
        File(basePath, child).path

    actual fun userHomePath(): String = System.getProperty("user.home").orEmpty()

    actual fun writeZipArchiveFromDirectory(sourceDirPath: String, zipOutputPath: String, rootPrefix: String) {
        val sourceDir = File(sourceDirPath)
        val zipFile = File(zipOutputPath)
        zipFile.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            sourceDir.walkTopDown()
                .filter { it.isFile }
                .forEach { file ->
                    val rel = file.relativeTo(sourceDir).invariantSeparatorsPath
                    val entryName = if (rootPrefix.isNotBlank()) "$rootPrefix/$rel" else rel
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
        }
    }
}

actual fun logToPlatformStderr(entry: BackofficeLogEntry) {
    System.err.println("[${entry.level}] [${entry.tag}] ${entry.message}")
    entry.throwable?.printStackTrace(System.err)
}

actual fun copyTextToClipboard(text: String) {
    try {
        val selection = java.awt.datatransfer.StringSelection(text)
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, null)
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
            "PlatformClipboard",
            "Failed to copy text to system clipboard: ${e.message ?: e::class.simpleName}",
            e,
        )
    }
}

actual fun suggestLocalLanHost(): String? {
    return try {
        val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
        var fallbackCandidate: String? = null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is java.net.Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (addr.isSiteLocalAddress) return ip
                    if (fallbackCandidate == null) fallbackCandidate = ip
                }
            }
        }
        fallbackCandidate
    } catch (e: Exception) {
        BackofficeLogger.warn(
            "PlatformNetwork",
            "Failed to detect local LAN host: ${e.message ?: e::class.simpleName}",
            e,
        )
        null
    }
}
