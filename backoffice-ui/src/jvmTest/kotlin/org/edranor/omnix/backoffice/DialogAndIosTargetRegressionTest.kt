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

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class DialogAndIosTargetRegressionTest {

    private fun repoRoot(): File {
        val cwd = File(".").canonicalFile
        return if (File(cwd, "backoffice-core").exists()) cwd else cwd.parentFile
    }

    @Test
    fun `all custom modal dialogs use OmnixDialogSurface, responsive sizing, and platform-default-width override`() {
        val root = repoRoot()
        val dialogFiles = listOf(
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/BulkPublishDialog.kt",
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ZeroPriceWarningDialog.kt",
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/InventoryDetailsDialog.kt",
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ValidationFixDialog.kt",
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/ReservationHoldDialog.kt",
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/ManualOrderDialog.kt",
            "backoffice-ui/src/commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/DaemonPairingModalDialog.kt",
        )

        dialogFiles.forEach { relPath ->
            val file = File(root, relPath)
            assertTrue(file.exists(), "Expected dialog file to exist: $relPath")
            val text = file.readText()
            assertTrue(text.contains("OmnixDialogSurface"), "$relPath must use OmnixDialogSurface")
            assertTrue(text.contains("OmnixDialogDefaults.dialogProperties"), "$relPath must use OmnixDialogDefaults.dialogProperties")
            assertTrue(text.contains("omnixDialogSize("), "$relPath must use responsive omnixDialogSize(...)")
        }
    }

    @Test
    fun `backoffice-contract and backoffice-ui declare iOS targets and iosMain actuals`() {
        val root = repoRoot()
        val contractBuild = File(root, "backoffice-contract/build.gradle.kts").readText()
        val uiBuild = File(root, "backoffice-ui/build.gradle.kts").readText()

        assertTrue(contractBuild.contains("iosArm64()"), "backoffice-contract must declare iosArm64()")
        assertTrue(contractBuild.contains("iosSimulatorArm64()"), "backoffice-contract must declare iosSimulatorArm64()")
        assertTrue(contractBuild.contains("ktor.client.darwin"), "backoffice-contract iosMain must depend on ktor-client-darwin")

        assertTrue(uiBuild.contains("iosArm64()"), "backoffice-ui must declare iosArm64()")
        assertTrue(uiBuild.contains("iosSimulatorArm64()"), "backoffice-ui must declare iosSimulatorArm64()")
        assertTrue(uiBuild.contains("OmnixBackofficeUI"), "backoffice-ui must configure iOS framework baseName")

        val expectedIosFiles = listOf(
            "backoffice-contract/src/iosMain/kotlin/org/edranor/omnix/backoffice/platform/KmpPlatformSupport.ios.kt",
            "backoffice-contract/src/iosMain/kotlin/org/edranor/omnix/backoffice/platform/OmnixBackupCrypto.ios.kt",
            "backoffice-contract/src/iosMain/kotlin/org/edranor/omnix/backoffice/util/QrCodeGenerator.ios.kt",
            "backoffice-ui/src/iosMain/kotlin/org/edranor/omnix/backoffice/IosBackofficeEntryPoint.kt",
        )
        expectedIosFiles.forEach { relPath ->
            assertTrue(File(root, relPath).exists(), "Expected iOS source file to exist: $relPath")
        }

        // Guard against iOS NSLog format-string crash (must use NSLog("%@", ...))
        val iosPlatformText = File(
            root,
            "backoffice-contract/src/iosMain/kotlin/org/edranor/omnix/backoffice/platform/KmpPlatformSupport.ios.kt",
        ).readText()
        assertTrue(
            iosPlatformText.contains("""NSLog("%@","""),
            "iosMain logToPlatformStderr must pass \"%@\" format string to NSLog to prevent printf crashes on '%' characters",
        )

        // Guard against CoreImage bottom-left origin QR vertical inversion
        val iosQrText = File(
            root,
            "backoffice-contract/src/iosMain/kotlin/org/edranor/omnix/backoffice/util/QrCodeGenerator.ios.kt",
        ).readText()
        assertTrue(
            iosQrText.contains("height - 1 - y"),
            "iosMain QR generator must invert CoreImage Y-axis so QR finder pattern chirality matches top-left QrCodeCanvas",
        )
    }
}
