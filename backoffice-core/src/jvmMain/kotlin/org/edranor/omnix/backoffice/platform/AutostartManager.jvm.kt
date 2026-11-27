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

import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.io.File

class AutostartManager internal constructor(
    private val appPathOverride: String?,
    private val customAutostartDir: File?,
    private val osNameProvider: () -> String,
    private val windowsCommandRunner: (List<String>) -> ProcessResult,
) : BackgroundServiceController {

    constructor(
        appPathOverride: String? = null,
        customAutostartDir: File? = null,
    ) : this(
        appPathOverride = appPathOverride,
        customAutostartDir = customAutostartDir,
        osNameProvider = { System.getProperty("os.name", "") },
        windowsCommandRunner = ::runSystemCommand,
    )

    internal data class ProcessResult(val exitCode: Int, val output: String)

    override val isAutostartSupported: Boolean = true

    fun resolveAppExecutablePath(): String {
        if (!appPathOverride.isNullOrBlank()) {
            return appPathOverride
        }

        // 1. Check jpackage standard property
        val jpackagePath = System.getProperty("jpackage.app-path")
        if (!jpackagePath.isNullOrBlank()) {
            return jpackagePath
        }

        // 2. Check Java 9+ ProcessHandle
        try {
            val cmd = ProcessHandle.current().info().command().orElse(null)
            if (!cmd.isNullOrBlank()) {
                val f = File(cmd)
                val isJavaLauncher = f.name.equals("java", ignoreCase = true) ||
                    f.name.equals("java.exe", ignoreCase = true) ||
                    f.name.equals("javaw.exe", ignoreCase = true)
                if (f.exists() && !isJavaLauncher) {
                    return f.absolutePath
                }
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "ProcessHandle executable lookup failed: ${e.message ?: e::class.simpleName}", e)
        }

        // 3. Fallback to jar location
        try {
            val codeSource = this::class.java.protectionDomain?.codeSource
            val uri = codeSource?.location?.toURI()
            if (uri != null && uri.scheme.equals("file", ignoreCase = true)) {
                return File(uri).absolutePath
            }
            val location = uri?.path
            if (!location.isNullOrBlank()) {
                return File(location).absolutePath
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "CodeSource location lookup failed: ${e.message ?: e::class.simpleName}", e)
        }

        return "omnix-backoffice"
    }

    override fun getAutostartCommand(): String {
        val exe = resolveAppExecutablePath()
        val quote = if (exe.contains(" ") && !exe.startsWith("\"")) "\"$exe\"" else exe
        return "$quote --daemon"
    }

    private fun getOs(): String = osNameProvider().lowercase()

    // Linux Desktop File
    fun getLinuxAutostartFile(): File {
        if (customAutostartDir != null) {
            return File(customAutostartDir, "omnix-backoffice.desktop")
        }
        val userHome = System.getProperty("user.home") ?: ""
        val dir = File(userHome, ".config/autostart")
        return File(dir, "omnix-backoffice.desktop")
    }

    // macOS LaunchAgent plist
    fun getMacLaunchAgentFile(): File {
        if (customAutostartDir != null) {
            return File(customAutostartDir, "org.edranor.omnix.backoffice.plist")
        }
        val userHome = System.getProperty("user.home") ?: ""
        val dir = File(userHome, "Library/LaunchAgents")
        return File(dir, "org.edranor.omnix.backoffice.plist")
    }

    override fun isAutostartEnabled(): Boolean {
        val os = getOs()
        return when {
            os.contains("linux") -> {
                getLinuxAutostartFile().exists()
            }
            os.contains("mac") -> {
                getMacLaunchAgentFile().exists()
            }
            os.contains("win") -> {
                if (customAutostartDir != null) {
                    File(customAutostartDir, "omnix-backoffice.bat").exists()
                } else {
                    isWindowsRegistryAutostartEnabled()
                }
            }
            else -> false
        }
    }

    override fun setAutostartEnabled(enabled: Boolean): Boolean {
        val os = getOs()
        return try {
            when {
                os.contains("linux") -> {
                    val file = getLinuxAutostartFile()
                    if (enabled) {
                        file.parentFile?.mkdirs()
                        val content = """
                            [Desktop Entry]
                            Type=Application
                            Name=Omnix BackOffice Daemon
                            Comment=Omnix BackOffice Background Commerce Authority
                            Exec=${getAutostartCommand()}
                            Terminal=false
                            X-GNOME-Autostart-enabled=true
                        """.trimIndent()
                        file.writeText(content)
                        true
                    } else {
                        if (file.exists()) file.delete() else true
                    }
                }
                os.contains("mac") -> {
                    val file = getMacLaunchAgentFile()
                    if (enabled) {
                        file.parentFile?.mkdirs()
                        val exe = resolveAppExecutablePath()
                        val content = """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                            <plist version="1.0">
                            <dict>
                                <key>Label</key>
                                <string>org.edranor.omnix.backoffice</string>
                                <key>ProgramArguments</key>
                                <array>
                                    <string>$exe</string>
                                    <string>--daemon</string>
                                </array>
                                <key>RunAtLoad</key>
                                <true/>
                                <key>KeepAlive</key>
                                <false/>
                            </dict>
                            </plist>
                        """.trimIndent()
                        file.writeText(content)
                        true
                    } else {
                        if (file.exists()) file.delete() else true
                    }
                }
                os.contains("win") -> {
                    if (customAutostartDir != null) {
                        val file = File(customAutostartDir, "omnix-backoffice.bat")
                        if (enabled) {
                            file.parentFile?.mkdirs()
                            file.writeText(getAutostartCommand())
                            true
                        } else {
                            if (file.exists()) file.delete() else true
                        }
                    } else {
                        setWindowsRegistryAutostart(enabled)
                    }
                }
                else -> false
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "Failed to update autostart state (enabled=$enabled): ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    private fun isWindowsRegistryAutostartEnabled(): Boolean {
        return try {
            val result = windowsCommandRunner(
                listOf(
                    resolveWindowsRegExecutable(),
                    "query",
                    WINDOWS_RUN_REG_KEY,
                    "/v",
                    WINDOWS_RUN_REG_VALUE,
                ),
            )
            result.exitCode == 0
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "Windows registry autostart query failed: ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    private fun setWindowsRegistryAutostart(enabled: Boolean): Boolean {
        return try {
            val regExe = resolveWindowsRegExecutable()
            if (enabled) {
                val cmd = getAutostartCommand()
                val escapedCmd = escapeWindowsProcessArg(cmd)
                val result = windowsCommandRunner(
                    listOf(
                        regExe,
                        "add",
                        WINDOWS_RUN_REG_KEY,
                        "/v",
                        WINDOWS_RUN_REG_VALUE,
                        "/t",
                        "REG_SZ",
                        "/d",
                        escapedCmd,
                        "/f",
                    ),
                )
                if (result.exitCode != 0) {
                    BackofficeLogger.warn(
                        "AutostartManager",
                        "Windows registry autostart add failed (exit=${result.exitCode}): ${result.output}",
                    )
                }
                result.exitCode == 0
            } else {
                val queryResult = windowsCommandRunner(
                    listOf(
                        regExe,
                        "query",
                        WINDOWS_RUN_REG_KEY,
                        "/v",
                        WINDOWS_RUN_REG_VALUE,
                    ),
                )
                if (queryResult.exitCode != 0) {
                    if (queryResult.output.contains("access is denied", ignoreCase = true)) {
                        BackofficeLogger.warn(
                            "AutostartManager",
                            "Windows registry autostart query failed during disable (exit=${queryResult.exitCode}): ${queryResult.output}",
                        )
                        return false
                    }
                    return true
                }
                val result = windowsCommandRunner(
                    listOf(
                        regExe,
                        "delete",
                        WINDOWS_RUN_REG_KEY,
                        "/v",
                        WINDOWS_RUN_REG_VALUE,
                        "/f",
                    ),
                )
                if (result.exitCode != 0) {
                    BackofficeLogger.warn(
                        "AutostartManager",
                        "Windows registry autostart delete failed (exit=${result.exitCode}): ${result.output}",
                    )
                }
                result.exitCode == 0
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "Windows registry autostart update failed (enabled=$enabled): ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    companion object {
        internal const val WINDOWS_RUN_REG_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        internal const val WINDOWS_RUN_REG_VALUE = "OmnixBackOffice"

        internal fun resolveWindowsRegExecutable(): String {
            val systemRoot = System.getenv("SystemRoot")?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
            val regExe = File(systemRoot, "System32\\reg.exe")
            return if (regExe.isFile) regExe.absolutePath else "reg"
        }

        /**
         * Java's ProcessBuilder on Windows wraps arguments containing spaces in quotes without
         * escaping embedded double quotes, causing `reg.exe` to reject quoted paths (such as
         * `"C:\Program Files\Omnix BackOffice\Omnix BackOffice.exe" --daemon`) with
         * `ERROR: Invalid syntax.`. Escape embedded quotes (and any immediately preceding
         * backslashes) per Windows CRT command-line parsing rules.
         */
        internal fun escapeWindowsProcessArg(value: String): String {
            val sb = StringBuilder(value.length + 8)
            var backslashes = 0
            for (ch in value) {
                when (ch) {
                    '\\' -> {
                        backslashes++
                        sb.append('\\')
                    }
                    '"' -> {
                        repeat(backslashes) { sb.append('\\') }
                        sb.append("\\\"")
                        backslashes = 0
                    }
                    else -> {
                        backslashes = 0
                        sb.append(ch)
                    }
                }
            }
            return sb.toString()
        }

        private fun runSystemCommand(command: List<String>): ProcessResult {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            process.outputStream.close()
            val output = process.inputStream.bufferedReader().use { it.readText().trim() }
            val exitCode = process.waitFor()
            return ProcessResult(exitCode = exitCode, output = output)
        }
    }
}
