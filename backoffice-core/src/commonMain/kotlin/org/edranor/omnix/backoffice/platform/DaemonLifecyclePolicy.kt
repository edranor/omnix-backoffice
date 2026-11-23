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

import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository

enum class WindowCloseAction {
    MINIMIZE_TO_TRAY,
    EXIT_APPLICATION,
}

object DaemonLifecyclePolicy {
    fun resolveWindowCloseAction(isDaemonServiceActive: Boolean): WindowCloseAction {
        return if (isDaemonServiceActive) {
            WindowCloseAction.MINIMIZE_TO_TRAY
        } else {
            WindowCloseAction.EXIT_APPLICATION
        }
    }

    fun resolveWindowCloseAction(repository: BackofficeRepository): WindowCloseAction {
        return resolveWindowCloseAction(isDaemonServiceActive = repository.isDaemonServiceActive())
    }
}
