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

package org.edranor.omnix.backoffice.daemon

import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.runtime.BackofficeServiceHost
import kotlin.system.exitProcess

internal fun startHeadlessHostOrFail(config: BackofficeRuntimeConfig): BackofficeServiceHost =
    BackofficeServiceHost.start(config.copy(headless = true, failOnApiPortConflict = true))

/**
 * Pure headless daemon entrypoint for NAS, Docker, and systemd deployments.
 * Depends solely on `:backoffice-core` with zero Compose dependencies and an AWT-free runtime boot path.
 */
fun main(args: Array<String>) {
    val config = BackofficeRuntimeConfig.fromArgsAndEnv(args).copy(headless = true)
    val host = try {
        startHeadlessHostOrFail(config)
    } catch (e: IllegalStateException) {
        System.err.println(e.message)
        exitProcess(1)
    }
    host.awaitShutdown()
}
