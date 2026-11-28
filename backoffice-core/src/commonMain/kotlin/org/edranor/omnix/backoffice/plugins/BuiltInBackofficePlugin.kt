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

import kotlinx.serialization.json.JsonObject

/**
 * Service Provider Interface (SPI) for in-process `BUILT_IN` BackOffice plugins
 * registered inside `:backoffice-core`.
 */
interface BuiltInBackofficePlugin {
    val descriptor: BackofficePluginDescriptor

    fun validateConfig(raw: JsonObject): Result<JsonObject> = Result.success(raw)

    suspend fun execute(request: BackofficePluginRequest): BackofficePluginResponse
}
