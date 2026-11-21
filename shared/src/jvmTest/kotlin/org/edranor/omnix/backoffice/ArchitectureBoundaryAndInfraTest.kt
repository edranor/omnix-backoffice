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

package org.edranor.omnix.backoffice

import kotlinx.serialization.Serializable
import org.edranor.omnix.backoffice.platform.PlatformCollections
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogEntry
import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ArchitectureBoundaryAndInfraTest {

    @Serializable
    private data class SamplePayload(
        val name: String = "default",
        val count: Int = 1,
        val note: String? = null,
    )

    @Test
    fun `commonMain has no direct java or javax imports`() {
        val candidates = listOf(
            File("src/commonMain/kotlin"),
            File("shared/src/commonMain/kotlin"),
        )
        val commonMainRoot = candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate commonMain/kotlin directory from ${File("").absolutePath}")

        val offending = mutableListOf<String>()
        commonMainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("import java.") ||
                        trimmed.startsWith("import javax.") ||
                        trimmed.contains("java.time.") ||
                        trimmed.contains("java.io.") ||
                        trimmed.contains("java.security.")
                    ) {
                        offending += "${file.relativeTo(commonMainRoot).path}:${idx + 1}: $trimmed"
                    }
                }
            }

        assertTrue(
            offending.isEmpty(),
            "commonMain must not reference JVM-only java.*/javax.* APIs:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `BackofficeJson presets preserve expected serialization flags`() {
        val decoded = BackofficeJson.Default.decodeFromString(
            SamplePayload.serializer(),
            """{"name":"amber","unknownField":123}""",
        )
        assertEquals(SamplePayload(name = "amber", count = 1, note = null), decoded)

        val encodedDefault = BackofficeJson.Default.encodeToString(SamplePayload.serializer(), SamplePayload())
        assertTrue(encodedDefault.contains(""""count":1"""))

        val encodedPretty = BackofficeJson.Pretty.encodeToString(SamplePayload.serializer(), SamplePayload())
        assertTrue(encodedPretty.contains("\n"))
        assertTrue(!encodedPretty.contains(""""note":null"""))
    }

    @Test
    fun `BackofficeLogger installDefaultConsoleSinkIfUnset preserves existing test listener`() {
        val original = BackofficeLogger.listener
        try {
            val captured = mutableListOf<BackofficeLogEntry>()
            val testSink: (BackofficeLogEntry) -> Unit = { captured += it }
            BackofficeLogger.listener = testSink

            BackofficeLogger.installDefaultConsoleSinkIfUnset()
            assertSame(testSink, BackofficeLogger.listener)

            BackofficeLogger.listener = null
            BackofficeLogger.installDefaultConsoleSinkIfUnset()
            assertNotNull(BackofficeLogger.listener)
        } finally {
            BackofficeLogger.listener = original
        }
    }

    @Test
    fun `KmpPlatformSupport primitives behave consistently`() {
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            PlatformCrypto.sha256Hex("hello"),
        )
        assertEquals(16, PlatformCrypto.secureRandomBytes(16).size)

        val iso = PlatformTime.currentIsoTimestamp()
        assertTrue(iso.contains("T"))
        assertEquals(10, PlatformTime.currentLocalDateIso().length)
        assertEquals("2026-01-15", PlatformTime.addDaysToLocalDateIso("2026-01-10", 5))
        assertEquals(5L, PlatformTime.daysBetweenLocalDates("2026-01-10", "2026-01-15"))

        val map = PlatformCollections.createConcurrentMap<String, Int>()
        map["a"] = 1
        assertEquals(1, map["a"])

        val temp = PlatformFiles.createTempFile("omnix-kmp-test-", ".txt")
        try {
            PlatformFiles.writeText(temp, "ok")
            assertTrue(PlatformFiles.exists(temp))
            assertTrue(PlatformFiles.isFile(temp))
            assertEquals("ok", PlatformFiles.readText(temp))
        } finally {
            File(temp).delete()
        }
    }
}
