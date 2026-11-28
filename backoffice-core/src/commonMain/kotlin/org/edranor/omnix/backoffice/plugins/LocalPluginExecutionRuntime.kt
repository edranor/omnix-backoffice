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

/**
 * Platform abstraction for discovering bundled `LOCAL_PLUGIN` manifests and executing
 * external plugin processes over JSON stdin/stdout IPC.
 */
interface LocalPluginExecutionRuntime {
    fun loadBundledDescriptors(): List<BackofficePluginDescriptor>

    suspend fun executeLocalPlugin(
        descriptor: BackofficePluginDescriptor,
        request: BackofficePluginRequest,
    ): Result<BackofficePluginResponse>
}
