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

package org.edranor.omnix.backoffice.plugins

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.FilesystemPermissionHardener
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * JVM implementation of [LocalPluginExecutionRuntime]:
 * - Loads bundled `LOCAL_PLUGIN` descriptors from classpath `backoffice/plugins/manifest.json`.
 * - Extracts bundled plugin files into [pluginsDir] with owner-only directory permissions.
 * - Executes external plugin commands with JSON stdin/stdout IPC, sanitized environment variables,
 *   bounded output buffers, and a hard process timeout.
 */
class JvmLocalBackofficePluginRuntime(
    private val pluginsDir: File,
    private val resourceBasePath: String = "backoffice/plugins",
    private val json: Json = BackofficeJson.Default,
    private val timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS,
    private val maxStdoutBytes: Int = DEFAULT_MAX_STDOUT_BYTES,
    private val maxStderrBytes: Int = DEFAULT_MAX_STDERR_BYTES,
) : LocalPluginExecutionRuntime {

    override fun loadBundledDescriptors(): List<BackofficePluginDescriptor> {
        val manifestPath = "$resourceBasePath/manifest.json"
        val stream = javaClass.classLoader.getResourceAsStream(manifestPath) ?: return emptyList()
        return runCatchingNonFatal(
            tag = TAG,
            context = "Failed to load bundled BackOffice plugin manifest from $manifestPath",
            fallback = emptyList(),
        ) {
            val raw = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            json.decodeFromString(ListSerializer(BackofficePluginDescriptor.serializer()), raw)
        }
    }

    /**
     * Extracts bundled files declared in [descriptor] into [pluginsDir], preserving existing
     * files when unchanged. Guards against path traversal in manifest file paths.
     */
    fun ensureBundledFilesExtracted(descriptor: BackofficePluginDescriptor, overwrite: Boolean = false) {
        if (!descriptor.isBundled || descriptor.files.isEmpty()) return
        if (!pluginsDir.exists()) {
            pluginsDir.mkdirs()
        }
        FilesystemPermissionHardener.hardenDirectoryOwnerOnly(pluginsDir)
        val canonicalRoot = pluginsDir.canonicalFile

        for (relPath in descriptor.files) {
            val trimmed = relPath.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("/") || trimmed.contains("..")) {
                BackofficeLogger.warn(TAG, "Skipping unsafe bundled plugin path '$relPath' for ${descriptor.id}")
                continue
            }
            val target = File(pluginsDir, trimmed).canonicalFile
            if (!target.path.startsWith(canonicalRoot.path + File.separator)) {
                BackofficeLogger.warn(TAG, "Skipping escaping bundled plugin path '$relPath' for ${descriptor.id}")
                continue
            }
            val resourcePath = "$resourceBasePath/$trimmed"
            val bytes = javaClass.classLoader.getResourceAsStream(resourcePath)?.use { it.readBytes() }
            if (bytes == null) {
                BackofficeLogger.warn(TAG, "Bundled plugin resource not found: $resourcePath")
                continue
            }
            target.parentFile?.mkdirs()
            if (!overwrite && target.exists() && target.readBytes().contentEquals(bytes)) {
                continue
            }
            target.writeBytes(bytes)
            FilesystemPermissionHardener.hardenFileOwnerOnly(target)
        }
    }

    override suspend fun executeLocalPlugin(
        descriptor: BackofficePluginDescriptor,
        request: BackofficePluginRequest,
    ): Result<BackofficePluginResponse> = withContext(Dispatchers.IO) {
        val executable = descriptor.executable?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@withContext Result.failure(
                IllegalStateException("Plugin '${descriptor.id}' has no executable configured."),
            )

        try {
            if (!pluginsDir.exists()) {
                pluginsDir.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(pluginsDir)
            }
            ensureBundledFilesExtracted(descriptor)

            val pluginDirAbs = pluginsDir.canonicalFile.absolutePath
            val hookName = request.hook.name
            val resolvedArgs = if (descriptor.arguments.isNotBlank()) {
                // Tokenize BEFORE placeholder expansion so spaces in {plugin_dir} or {output_path}
                // (e.g. macOS "Application Support" or Windows user directories) stay intact as one arg.
                tokenizeCommandLine(descriptor.arguments.trim()).map { token ->
                    token
                        .replace("{plugin_dir}", pluginDirAbs)
                        .replace("{plugin_id}", descriptor.id)
                        .replace("{hook}", hookName)
                        .replace("{hook_name}", hookName)
                        .replace("{event}", hookName)
                        .replace("{event_name}", hookName)
                        .replace("{output_path}", request.outputPath ?: "")
                }
            } else {
                emptyList()
            }

            val stdinJson = json.encodeToString(BackofficePluginRequest.serializer(), request)
            val candidates = resolveExecutableCandidates(executable)
            var lastStartError: IOException? = null

            for ((candidateIndex, executablePrefix) in candidates.withIndex()) {
                val hasNextCandidate = candidateIndex < candidates.lastIndex
                val command = executablePrefix + resolvedArgs
                val pb = ProcessBuilder(command)
                pb.directory(pluginsDir.canonicalFile)

                // Strip BackOffice secrets from child process environment
                val env = pb.environment()
                SENSITIVE_ENV_KEYS.forEach { env.remove(it) }
                env["OMNIX_EVENT_NAME"] = hookName
                env["OMNIX_HOOK_NAME"] = hookName
                env["OMNIX_PLUGIN_ID"] = descriptor.id
                env["OMNIX_PLUGIN_DIR"] = pluginDirAbs
                request.outputPath?.takeIf { it.isNotBlank() }?.let { env["OMNIX_OUTPUT_PATH"] = it }

                val process = try {
                    pb.start()
                } catch (io: IOException) {
                    lastStartError = io
                    if (hasNextCandidate) {
                        BackofficeLogger.warn(
                            TAG,
                            "Executable '${executablePrefix.joinToString(" ")}' unavailable for plugin '${descriptor.id}'; trying fallback.",
                        )
                        continue
                    }
                    throw io
                }

                var stdoutBytes = ByteArray(0)
                var stderrBytes = ByteArray(0)
                var stdoutTruncated = false

                val outThread = thread(start = true, isDaemon = true, name = "omnix-plugin-stdout") {
                    val (bytes, truncated) = readBounded(process.inputStream, maxStdoutBytes)
                    stdoutBytes = bytes
                    stdoutTruncated = truncated
                }
                val errThread = thread(start = true, isDaemon = true, name = "omnix-plugin-stderr") {
                    val (bytes, _) = readBounded(process.errorStream, maxStderrBytes)
                    stderrBytes = bytes
                }

                try {
                    process.outputStream.use { os ->
                        os.write(stdinJson.toByteArray(StandardCharsets.UTF_8))
                        os.flush()
                    }
                } catch (e: Exception) {
                    BackofficeLogger.warn(TAG, "Failed writing stdin to plugin '${descriptor.id}': ${e.message}", e)
                }

                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    outThread.join(1_000)
                    errThread.join(1_000)
                    return@withContext Result.failure(
                        IllegalStateException("Plugin '${descriptor.name}' timed out after ${timeoutSeconds}s."),
                    )
                }

                outThread.join(2_000)
                errThread.join(2_000)

                if (stdoutTruncated) {
                    return@withContext Result.failure(
                        IllegalStateException("Plugin '${descriptor.name}' exceeded maximum stdout size ($maxStdoutBytes bytes)."),
                    )
                }

                val stdoutText = stdoutBytes.toString(StandardCharsets.UTF_8).trim()
                val stderrText = stderrBytes.toString(StandardCharsets.UTF_8).trim()
                val exitCode = process.exitValue()

                if (hasNextCandidate && isWindowsPythonStubFailure(stdoutText, stderrText, exitCode)) {
                    BackofficeLogger.warn(
                        TAG,
                        "Executable '${executablePrefix.joinToString(" ")}' hit Windows alias/missing interpreter (exit $exitCode); trying fallback.",
                    )
                    continue
                }

                if (stdoutText.isBlank()) {
                    val detail = stderrText.ifBlank { "exit code $exitCode with empty stdout" }
                    return@withContext Result.failure(
                        IllegalStateException("Plugin '${descriptor.name}' failed: $detail"),
                    )
                }

                val parsed = json.decodeFromString(BackofficePluginResponse.serializer(), stdoutText)
                if (exitCode != 0 && parsed.success) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "Plugin '${descriptor.name}' exited with code $exitCode: ${stderrText.ifBlank { "non-zero exit" }}",
                        ),
                    )
                }
                return@withContext Result.success(parsed)
            }

            Result.failure(
                IllegalStateException(
                    "Failed to execute plugin '${descriptor.name}': ${lastStartError?.message ?: "no runnable executable found"}",
                    lastStartError,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Failed to execute plugin '${descriptor.name}': ${e.message}", e),
            )
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): Pair<ByteArray, Boolean> {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        var truncated = false
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val remaining = maxBytes - total
                if (remaining > 0) {
                    val toWrite = minOf(n, remaining)
                    out.write(buf, 0, toWrite)
                    total += toWrite
                    if (toWrite < n) truncated = true
                } else {
                    truncated = true
                }
            }
        }
        return out.toByteArray() to truncated
    }

    internal fun tokenizeCommandLine(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                quote != null -> {
                    if (ch == quote) {
                        quote = null
                    } else if (ch == '\\' && quote == '"' && i + 1 < input.length) {
                        i++
                        current.append(input[i])
                    } else {
                        current.append(ch)
                    }
                }
                ch == '"' || ch == '\'' -> quote = ch
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }

    companion object {
        private const val TAG = "JvmLocalBackofficePluginRuntime"
        const val DEFAULT_TIMEOUT_SECONDS: Long = 30L
        const val DEFAULT_MAX_STDOUT_BYTES: Int = 10 * 1024 * 1024
        const val DEFAULT_MAX_STDERR_BYTES: Int = 256 * 1024

        private val SENSITIVE_ENV_KEYS = listOf(
            "OMNIX_API_TOKEN",
            "OMNIX_STOREFRONT_TOKEN",
            "OMNIX_REMOTE_TOKEN",
            "OMNIX_PULSE_API_KEY",
        )

        internal fun isWindowsOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
            osName.contains("win", ignoreCase = true)

        /**
         * On Windows, `python3` is frequently missing or points to the Microsoft Store stub,
         * while `python` or `py -3` is installed. Fall back automatically when launching `python3`.
         */
        internal fun resolveExecutableCandidates(
            executable: String,
            isWindows: Boolean = isWindowsOs(),
        ): List<List<String>> {
            val trimmed = executable.trim()
            return if (isWindows && trimmed.equals("python3", ignoreCase = true)) {
                listOf(listOf("python3"), listOf("python"), listOf("py", "-3"))
            } else {
                listOf(listOf(trimmed))
            }
        }

        internal fun isWindowsPythonStubFailure(
            stdoutText: String,
            stderrText: String,
            exitCode: Int,
        ): Boolean {
            if (stdoutText.isNotBlank() || exitCode == 0) return false
            return exitCode == 9009 ||
                stderrText.contains("Microsoft Store", ignoreCase = true) ||
                stderrText.contains("Python was not found", ignoreCase = true)
        }
    }
}
