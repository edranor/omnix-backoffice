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

package org.edranor.omnix.backoffice.runtime

import java.io.File

/**
 * Runtime configuration for [BackofficeServiceHost], resolved from CLI arguments,
 * environment variables, and JVM system properties without any UI/AWT dependencies.
 */
data class BackofficeRuntimeConfig(
    val dbFile: File,
    val apiHost: String = DEFAULT_API_HOST,
    val apiPort: Int = DEFAULT_API_PORT,
    val apiToken: String? = null,
    val headless: Boolean = false,
    val minimized: Boolean = false,
    val remoteUrl: String? = null,
    val remoteToken: String? = null,
    val openConnectScreen: Boolean = false,
    val bootstrapWarehouseDbPath: String? = null,
    val bootstrapStorefrontUrl: String? = null,
    val bootstrapStorefrontToken: String? = null,
    val enableStartupAutoBackup: Boolean = true,
    val enableSyncLoop: Boolean = true,
    val registerShutdownHook: Boolean = true,
    val failOnApiPortConflict: Boolean = false,
    val allowSameOriginBrowserRequests: Boolean = false,
) {
    companion object {
        const val DEFAULT_API_HOST: String = "127.0.0.1"
        const val DEFAULT_API_PORT: Int = 8090

        fun fromArgsAndEnv(
            args: Array<String> = emptyArray(),
            env: Map<String, String> = System.getenv(),
            dbPathProperty: String? = System.getProperty("backoffice.db.path"),
            userHome: String = System.getProperty("user.home") ?: "",
            osName: String = System.getProperty("os.name", ""),
        ): BackofficeRuntimeConfig {
            val argHeadless = args.any { it == "--headless" }
            val envHeadless = env["OMNIX_HEADLESS"]?.trim()?.lowercase() in setOf("1", "true", "yes")
            val isMinimized = args.any { it == "--daemon" || it == "--minimized" }

            val argDataDir = extractArgValue(args, "--data-dir")
            val envDataDir = env["OMNIX_DATA_DIR"]?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedDbFile = resolveDbFile(
                explicitDbPath = dbPathProperty,
                dataDirOverride = argDataDir ?: envDataDir,
                userHome = userHome,
                osName = osName,
                appDataEnv = env["APPDATA"],
            )

            val apiHost = (extractArgValue(args, "--api-host") ?: env["OMNIX_API_HOST"])
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_API_HOST

            val parsedPort = (extractArgValue(args, "--api-port") ?: env["OMNIX_API_PORT"])
                ?.trim()
                ?.toIntOrNull()
            val apiPort = when {
                parsedPort == null -> DEFAULT_API_PORT
                parsedPort in 1..65535 -> parsedPort
                else -> DEFAULT_API_PORT
            }

            val apiToken = (extractArgValue(args, "--api-token") ?: env["OMNIX_API_TOKEN"])
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val remoteUrl = (extractArgValue(args, "--remote-url") ?: env["OMNIX_REMOTE_URL"])
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val remoteToken = (extractArgValue(args, "--remote-token") ?: env["OMNIX_REMOTE_TOKEN"])
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val openConnectScreen = args.any { it == "--connect" } ||
                env["OMNIX_CONNECT"]?.trim()?.lowercase() in setOf("1", "true", "yes")
            val allowBrowserSameOrigin = args.any { it == "--allow-browser-same-origin" } ||
                env["OMNIX_ALLOW_BROWSER_SAME_ORIGIN"]?.trim()?.lowercase() in setOf("1", "true", "yes")

            return BackofficeRuntimeConfig(
                dbFile = resolvedDbFile,
                apiHost = apiHost,
                apiPort = apiPort,
                apiToken = apiToken,
                headless = argHeadless || envHeadless,
                minimized = isMinimized,
                remoteUrl = remoteUrl,
                remoteToken = remoteToken,
                openConnectScreen = openConnectScreen,
                bootstrapWarehouseDbPath = env["OMNIX_WAREHOUSE_DB_PATH"]?.trim()?.takeIf { it.isNotEmpty() },
                bootstrapStorefrontUrl = env["OMNIX_STOREFRONT_URL"]?.trim()?.takeIf { it.isNotEmpty() },
                bootstrapStorefrontToken = env["OMNIX_STOREFRONT_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() },
                allowSameOriginBrowserRequests = allowBrowserSameOrigin,
            )
        }

        fun resolveDbFile(
            explicitDbPath: String? = System.getProperty("backoffice.db.path"),
            dataDirOverride: String? = null,
            userHome: String = System.getProperty("user.home") ?: "",
            osName: String = System.getProperty("os.name", ""),
            appDataEnv: String? = System.getenv("APPDATA"),
        ): File {
            if (!explicitDbPath.isNullOrBlank()) {
                return File(explicitDbPath.trim())
            }
            if (!dataDirOverride.isNullOrBlank()) {
                return File(File(dataDirOverride.trim()), "backoffice.db")
            }
            val os = osName.lowercase()
            val dir = when {
                os.contains("win") -> {
                    val appData = appDataEnv ?: "$userHome/AppData/Roaming"
                    File(appData, "omnix-backoffice")
                }
                os.contains("mac") -> {
                    File(userHome, "Library/Application Support/omnix-backoffice")
                }
                else -> {
                    File(userHome, ".local/share/omnix-backoffice")
                }
            }
            return File(dir, "backoffice.db")
        }

        private fun extractArgValue(args: Array<String>, flag: String): String? {
            val prefix = "$flag="
            for (i in args.indices) {
                val arg = args[i]
                if (arg.startsWith(prefix)) {
                    return arg.removePrefix(prefix).trim().takeIf { it.isNotEmpty() }
                }
                if (arg == flag && i + 1 < args.size) {
                    return args[i + 1].trim().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }
    }
}
