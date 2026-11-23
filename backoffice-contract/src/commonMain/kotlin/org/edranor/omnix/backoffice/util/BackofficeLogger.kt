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

package org.edranor.omnix.backoffice.util

import kotlinx.coroutines.CancellationException
import org.edranor.omnix.backoffice.platform.logToPlatformStderr
import kotlin.concurrent.Volatile

enum class BackofficeLogLevel {
    DEBUG,
    WARN,
    ERROR,
}

data class BackofficeLogEntry(
    val level: BackofficeLogLevel,
    val tag: String,
    val message: String,
    val throwable: Throwable? = null,
)

/**
 * Lightweight structured logger for non-fatal failures and diagnostic warnings.
 * Allows tests to install a temporary listener to verify that errors are surfaced rather than silently swallowed.
 */
object BackofficeLogger {
    @Volatile
    var listener: ((BackofficeLogEntry) -> Unit)? = null

    fun installDefaultConsoleSinkIfUnset() {
        if (listener == null) {
            listener = { entry -> logToPlatformStderr(entry) }
        }
    }

    fun debug(tag: String, message: String, throwable: Throwable? = null) {
        emit(BackofficeLogLevel.DEBUG, tag, message, throwable)
    }

    fun warn(tag: String, message: String, throwable: Throwable? = null) {
        emit(BackofficeLogLevel.WARN, tag, message, throwable)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        emit(BackofficeLogLevel.ERROR, tag, message, throwable)
    }

    private fun emit(level: BackofficeLogLevel, tag: String, message: String, throwable: Throwable?) {
        val entry = BackofficeLogEntry(level = level, tag = tag, message = message, throwable = throwable)
        listener?.invoke(entry)
    }
}

/**
 * Executes [block] and returns [fallback] on non-cancellation [Exception]s after logging via [BackofficeLogger.warn].
 * Always rethrows [CancellationException] to preserve structured concurrency.
 */
inline fun <T> runCatchingNonFatal(
    tag: String,
    context: String,
    fallback: T,
    block: () -> T,
): T {
    return try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        BackofficeLogger.warn(tag, "$context: ${e.message ?: e::class.simpleName}", e)
        fallback
    }
}

/**
 * Returns the encapsulated value if this [Result] is a success, or logs the failure via
 * [BackofficeLogger.warn] (rethrowing [CancellationException] if present) and returns `null`.
 */
fun <T> Result<T>.getOrWarn(
    tag: String,
    context: String,
): T? {
    val err = exceptionOrNull() ?: return getOrNull()
    if (err is CancellationException) throw err
    BackofficeLogger.warn(tag, "$context: ${err.message ?: err::class.simpleName}", err)
    return null
}
