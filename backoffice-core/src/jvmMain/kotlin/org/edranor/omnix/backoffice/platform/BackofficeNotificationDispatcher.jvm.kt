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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.SmtpServerConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotification
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotificationType
import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.util.concurrent.ConcurrentHashMap

/**
 * Central notification router for both the desktop GUI shell and headless daemon.
 *
 * Respects user preferences for:
 * - Desktop notifications (`notifications_desktop_enabled`, default `true`)
 * - Email alerts (`notifications_email_enabled`, `notifications_email_recipient`, `notifications_email_scope`)
 *   with automatic cooldown deduplication for repeated WARNING/ERROR alerts.
 */
class BackofficeNotificationDispatcher(
    private val repository: BackofficeRepository,
    private val scope: CoroutineScope,
    private val warningEmailCooldownMs: Long = DEFAULT_WARNING_COOLDOWN_MS,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val emailSender: (SmtpServerConfig, String, String, String) -> Result<Unit> = SmtpAlertMailer::send,
) {
    @Volatile
    var desktopHandler: ((StorefrontNotification) -> Unit)? = { notif ->
        LinuxDesktopNotifier.send(notif.title, notif.message, notif.type)
    }

    private val lastWarningEmailSentMs = ConcurrentHashMap<String, Long>()

    fun dispatch(notification: StorefrontNotification) {
        val desktopEnabled = repository.getBooleanSetting(BackofficeSettingKeys.NOTIFICATIONS_DESKTOP_ENABLED, true)
        if (desktopEnabled) {
            try {
                desktopHandler?.invoke(notification)
            } catch (e: Exception) {
                BackofficeLogger.warn(
                    "NotificationDispatcher",
                    "Desktop notification handler failed: ${e.message ?: e::class.simpleName}",
                    e,
                )
            }
        }

        if (isEmailAlertEligible(notification)) {
            val smtpConfig = SmtpAlertMailer.resolveSmtpConfig(repository) ?: return
            val recipient = repository.getSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_RECIPIENT)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: SmtpAlertMailer.extractEnvelopeAddress(smtpConfig.from)
                ?: SmtpAlertMailer.extractEnvelopeAddress(smtpConfig.user)
                ?: return

            val dedupeKey = warningCooldownKey(notification)
            val nowMs = nowMsProvider()
            if (dedupeKey != null) {
                val previousMs = lastWarningEmailSentMs[dedupeKey]
                if (previousMs != null && (nowMs - previousMs) < warningEmailCooldownMs) {
                    return
                }
                lastWarningEmailSentMs[dedupeKey] = nowMs
            }

            val storeName = repository.getSetting(BackofficeSettingKeys.STOREFRONT_NAME)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Omnix BackOffice"
            val severityPrefix = when (notification.type) {
                StorefrontNotificationType.ERROR -> "[ALERT] "
                StorefrontNotificationType.WARNING -> "[WARNING] "
                StorefrontNotificationType.INFO -> ""
            }
            val subject = "$severityPrefix$storeName — ${notification.title}"
            val body = buildString {
                append(notification.message)
                append("\n\n---\nSent by Omnix BackOffice Alert Service.")
            }

            scope.launch {
                val result = emailSender(smtpConfig, recipient, subject, body)
                if (result.isFailure) {
                    if (dedupeKey != null) {
                        lastWarningEmailSentMs.remove(dedupeKey, nowMs)
                    }
                    BackofficeLogger.warn(
                        "NotificationDispatcher",
                        "Failed to send alert email to $recipient: ${result.exceptionOrNull()?.message}",
                    )
                }
            }
        }
    }

    private fun warningCooldownKey(notification: StorefrontNotification): String? =
        if (notification.type == StorefrontNotificationType.WARNING || notification.type == StorefrontNotificationType.ERROR) {
            "${notification.type.name}:${notification.title.trim().lowercase()}"
        } else {
            null
        }

    internal fun isEmailAlertEligible(notification: StorefrontNotification): Boolean {
        val emailEnabled = repository.getBooleanSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_ENABLED, false)
        if (!emailEnabled) return false

        val scopeSetting = repository.getSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_SCOPE)
            ?.trim()
            ?.uppercase()
            ?: SCOPE_ALL
        if (scopeSetting == SCOPE_WARNINGS_ONLY && notification.type == StorefrontNotificationType.INFO) {
            return false
        }
        return true
    }

    companion object {
        const val SCOPE_ALL = "ALL"
        const val SCOPE_WARNINGS_ONLY = "WARNINGS_ONLY"
        const val DEFAULT_WARNING_COOLDOWN_MS = 24L * 60L * 60L * 1000L
    }
}
