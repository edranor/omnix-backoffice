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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.edranor.omnix.backoffice.platform

import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.edranor.omnix.backoffice.util.BackofficeLogEntry
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.PureKmpCryptoAndUrl
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateComponents
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSLog
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSTimeZone
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneWithAbbreviation
import platform.Foundation.writeToFile
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault
import platform.UIKit.UIPasteboard
import platform.posix.memcpy
import kotlin.random.Random

actual object PlatformDispatchers {
    actual val io: CoroutineDispatcher = Dispatchers.IO
}

actual class PlatformLock actual constructor() {
    private val lock = NSRecursiveLock()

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
    actual fun sha256Hex(bytes: ByteArray): String = PureKmpCryptoAndUrl.sha256Hex(bytes)

    actual fun sha256Hex(text: String): String = PureKmpCryptoAndUrl.sha256Hex(text.encodeToByteArray())

    actual fun secureRandomBytes(size: Int): ByteArray {
        if (size <= 0) return ByteArray(0)
        val out = ByteArray(size)
        val status = out.usePinned { pinned ->
            SecRandomCopyBytes(kSecRandomDefault, size.convert(), pinned.addressOf(0))
        }
        if (status != errSecSuccess) {
            BackofficeLogger.warn("PlatformCrypto", "SecRandomCopyBytes failed with status $status; falling back to Kotlin Random")
            Random.nextBytes(out)
        }
        return out
    }

    actual fun randomHexId(length: Int): String {
        val byteLen = (length + 1) / 2
        return PureKmpCryptoAndUrl.toLowerHex(secureRandomBytes(byteLen)).take(length)
    }
}

actual object PlatformTime {
    private fun posixLocale(): NSLocale = NSLocale("en_US_POSIX")

    private fun formatter(pattern: String, utc: Boolean = false): NSDateFormatter = NSDateFormatter().apply {
        dateFormat = pattern
        locale = posixLocale()
        if (utc) {
            timeZone = NSTimeZone.timeZoneWithAbbreviation("UTC") ?: timeZone
        }
    }

    actual fun currentEpochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    actual fun currentIsoTimestamp(): String = NSISO8601DateFormatter().stringFromDate(NSDate())

    actual fun currentUtcCompactStamp(): String = formatter("yyyyMMdd_HHmmss", utc = true).stringFromDate(NSDate())

    actual fun currentLocalDateIso(): String = formatter("yyyy-MM-dd").stringFromDate(NSDate())

    actual fun currentLocalDateTimeIso(): String = formatter("yyyy-MM-dd'T'HH:mm:ss").stringFromDate(NSDate())

    actual fun addDaysToNowLocalDateTimeIso(days: Long): String {
        val cal = NSCalendar.currentCalendar
        val comps = NSDateComponents().apply { day = days.convert() }
        val target = cal.dateByAddingComponents(comps, toDate = NSDate(), options = 0u) ?: NSDate()
        return formatter("yyyy-MM-dd'T'HH:mm:ss").stringFromDate(target)
    }

    actual fun minusDaysToLocalDateTimeIso(days: Long): String = addDaysToNowLocalDateTimeIso(-days)

    actual fun addDaysToLocalDateIso(baseIsoDate: String?, days: Long): String {
        val dateFmt = formatter("yyyy-MM-dd")
        val baseDate = baseIsoDate?.take(10)?.let { dateFmt.dateFromString(it) } ?: NSDate()
        val cal = NSCalendar.currentCalendar
        val comps = NSDateComponents().apply { day = days.convert() }
        val target = cal.dateByAddingComponents(comps, toDate = baseDate, options = 0u) ?: baseDate
        return dateFmt.stringFromDate(target)
    }

    actual fun daysBetweenLocalDates(startIsoDate: String, endIsoDate: String): Long? {
        val dateFmt = formatter("yyyy-MM-dd")
        val start = dateFmt.dateFromString(startIsoDate.take(10)) ?: return null
        val end = dateFmt.dateFromString(endIsoDate.take(10)) ?: return null
        val diff = NSCalendar.currentCalendar.components(
            unitFlags = NSCalendarUnitDay,
            fromDate = start,
            toDate = end,
            options = 0u,
        )
        return diff.day
    }

    actual fun formatEpochMillisIso(epochMs: Long): String {
        val date = NSDate.dateWithTimeIntervalSince1970(epochMs.toDouble() / 1000.0)
        return NSISO8601DateFormatter().stringFromDate(date)
    }

    actual fun formatEpochMillisLocalDateTime(epochMs: Long): String {
        val date = NSDate.dateWithTimeIntervalSince1970(epochMs.toDouble() / 1000.0)
        return formatter("yyyy-MM-dd HH:mm").stringFromDate(date)
    }
}

private class SynchronizedMutableMap<K : Any, V : Any>(
    private val delegate: MutableMap<K, V> = LinkedHashMap(),
) : MutableMap<K, V> {
    private val lock = PlatformLock()

    override val size: Int get() = lock.withLock { delegate.size }
    override fun isEmpty(): Boolean = lock.withLock { delegate.isEmpty() }
    override fun containsKey(key: K): Boolean = lock.withLock { delegate.containsKey(key) }
    override fun containsValue(value: V): Boolean = lock.withLock { delegate.containsValue(value) }
    override operator fun get(key: K): V? = lock.withLock { delegate[key] }
    override fun put(key: K, value: V): V? = lock.withLock { delegate.put(key, value) }
    override fun remove(key: K): V? = lock.withLock { delegate.remove(key) }
    override fun putAll(from: Map<out K, V>) = lock.withLock { delegate.putAll(from) }
    override fun clear() = lock.withLock { delegate.clear() }
    override val keys: MutableSet<K> get() = lock.withLock { delegate.keys.toMutableSet() }
    override val values: MutableCollection<V> get() = lock.withLock { delegate.values.toMutableList() }
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = lock.withLock { delegate.entries.toMutableSet() }
}

private class SynchronizedMutableSet<T : Any>(
    private val delegate: MutableSet<T> = LinkedHashSet(),
) : MutableSet<T> {
    private val lock = PlatformLock()

    override val size: Int get() = lock.withLock { delegate.size }
    override fun isEmpty(): Boolean = lock.withLock { delegate.isEmpty() }
    override fun contains(element: T): Boolean = lock.withLock { delegate.contains(element) }
    override fun containsAll(elements: Collection<T>): Boolean = lock.withLock { delegate.containsAll(elements) }
    override fun add(element: T): Boolean = lock.withLock { delegate.add(element) }
    override fun remove(element: T): Boolean = lock.withLock { delegate.remove(element) }
    override fun addAll(elements: Collection<T>): Boolean = lock.withLock { delegate.addAll(elements) }
    override fun removeAll(elements: Collection<T>): Boolean = lock.withLock { delegate.removeAll(elements) }
    override fun retainAll(elements: Collection<T>): Boolean = lock.withLock { delegate.retainAll(elements) }
    override fun clear() = lock.withLock { delegate.clear() }
    override fun iterator(): MutableIterator<T> = lock.withLock { delegate.toMutableList().iterator() }
}

actual object PlatformCollections {
    actual fun <K : Any, V : Any> createConcurrentMap(): MutableMap<K, V> = SynchronizedMutableMap()

    actual fun <T : Any> createConcurrentSet(): MutableSet<T> = SynchronizedMutableSet()
}

actual object PlatformUrl {
    actual fun encodeQueryComponent(value: String): String = PureKmpCryptoAndUrl.encodeQueryComponent(value)
}

actual object PlatformFiles {
    private val fm: NSFileManager get() = NSFileManager.defaultManager

    actual fun exists(path: String): Boolean = fm.fileExistsAtPath(path)

    actual fun isFile(path: String): Boolean = memScoped {
        val isDir = alloc<BooleanVar>()
        val found = fm.fileExistsAtPath(path, isDirectory = isDir.ptr)
        found && !isDir.value
    }

    actual fun isDirectory(path: String): Boolean = memScoped {
        val isDir = alloc<BooleanVar>()
        val found = fm.fileExistsAtPath(path, isDirectory = isDir.ptr)
        found && isDir.value
    }

    actual fun absolutePath(path: String): String = NSURL.fileURLWithPath(path).path ?: path

    actual fun canonicalPath(path: String): String =
        NSURL.fileURLWithPath(path).URLByResolvingSymlinksInPath?.path ?: absolutePath(path)

    actual fun parentCanonicalPath(path: String): String? =
        NSURL.fileURLWithPath(path).URLByDeletingLastPathComponent?.URLByResolvingSymlinksInPath?.path

    actual fun lastModifiedMillis(path: String): Long {
        val attrs = fm.attributesOfItemAtPath(path, error = null) ?: return 0L
        val modDate = attrs[NSFileModificationDate] as? NSDate ?: return 0L
        return (modDate.timeIntervalSince1970 * 1000.0).toLong()
    }

    actual fun readText(path: String): String =
        NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
            ?: error("Unable to read text file at '$path'")

    actual fun readBytes(path: String): ByteArray {
        val data = NSData.dataWithContentsOfFile(path) ?: error("Unable to read binary file at '$path'")
        val len = data.length.toInt()
        if (len == 0) return ByteArray(0)
        val out = ByteArray(len)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), data.bytes, data.length)
        }
        return out
    }

    actual fun writeText(path: String, content: String) {
        writeBytes(path, content.encodeToByteArray())
    }

    actual fun writeBytes(path: String, bytes: ByteArray) {
        parentCanonicalPath(path)?.let { mkdirs(it) }
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())
            }
        }
        if (!data.writeToFile(path, atomically = true)) {
            error("Unable to write binary file at '$path'")
        }
    }

    actual fun mkdirs(path: String) {
        fm.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    }

    actual fun createTempFile(prefix: String, suffix: String): String {
        val dir = NSTemporaryDirectory().trimEnd('/')
        val path = "$dir/$prefix${NSUUID().UUIDString}$suffix"
        fm.createFileAtPath(path, contents = null, attributes = null)
        return path
    }

    actual fun createTempDirectory(prefix: String): String {
        val dir = NSTemporaryDirectory().trimEnd('/')
        val path = "$dir/$prefix${NSUUID().UUIDString}"
        mkdirs(path)
        return path
    }

    actual fun deleteIfExists(path: String) {
        if (exists(path)) {
            fm.removeItemAtPath(path, error = null)
        }
    }

    actual fun deleteRecursively(path: String) {
        deleteIfExists(path)
    }

    actual fun resolveChild(basePath: String, child: String): String {
        val cleanBase = basePath.trimEnd('/')
        val cleanChild = child.trimStart('/')
        return if (cleanBase.isEmpty()) cleanChild else "$cleanBase/$cleanChild"
    }

    actual fun userHomePath(): String = NSHomeDirectory()

    actual fun writeZipArchiveFromDirectory(sourceDirPath: String, zipOutputPath: String, rootPrefix: String) {
        throw UnsupportedOperationException(
            "Local ZIP directory packaging runs on the BackOffice daemon host, not on iOS thin clients.",
        )
    }
}

actual fun logToPlatformStderr(entry: BackofficeLogEntry) {
    NSLog("%@", "[${entry.level}] [${entry.tag}] ${entry.message}")
}

actual fun copyTextToClipboard(text: String) {
    UIPasteboard.generalPasteboard.string = text
}

actual fun suggestLocalLanHost(): String? = null
