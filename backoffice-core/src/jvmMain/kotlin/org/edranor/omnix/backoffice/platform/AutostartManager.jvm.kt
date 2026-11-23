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

class AutostartManager(
    private val appPathOverride: String? = null,
    private val customAutostartDir: File? = null,
) : BackgroundServiceController {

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
                if (f.exists() && !cmd.endsWith("java") && !cmd.endsWith("java.exe")) {
                    return f.absolutePath
                }
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "ProcessHandle executable lookup failed: ${e.message ?: e::class.simpleName}", e)
        }

        // 3. Fallback to jar location
        try {
            val codeSource = this::class.java.protectionDomain?.codeSource
            val location = codeSource?.location?.toURI()?.path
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

    private fun getOs(): String = System.getProperty("os.name", "").lowercase()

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
            val process = ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", "OmnixBackOffice").start()
            process.waitFor() == 0
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "Windows registry autostart query failed: ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    private fun setWindowsRegistryAutostart(enabled: Boolean): Boolean {
        return try {
            if (enabled) {
                val cmd = getAutostartCommand()
                val process = ProcessBuilder(
                    "reg", "add", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                    "/v", "OmnixBackOffice",
                    "/t", "REG_SZ",
                    "/d", cmd,
                    "/f"
                ).start()
                process.waitFor() == 0
            } else {
                val process = ProcessBuilder(
                    "reg", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                    "/v", "OmnixBackOffice",
                    "/f"
                ).start()
                process.waitFor() == 0
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("AutostartManager", "Windows registry autostart update failed (enabled=$enabled): ${e.message ?: e::class.simpleName}", e)
            false
        }
    }
}
