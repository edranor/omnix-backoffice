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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotification
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotificationType
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class BackofficeNotificationDispatcherTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        repository.setSetting(BackofficeSettingKeys.SMTP_HOST, "smtp.example.com")
        repository.setSetting(BackofficeSettingKeys.SMTP_PORT, "587")
        repository.setSetting(BackofficeSettingKeys.SMTP_USER, "shop@example.com")
        repository.setSetting(BackofficeSettingKeys.SMTP_PASS, "secret")
        repository.setSetting(BackofficeSettingKeys.SMTP_FROM, "\"Omnix Shop\" <shop@example.com>")
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun desktopNotificationsRespectToggle() {
        val dispatcher = BackofficeNotificationDispatcher(
            repository = repository,
            scope = TestScope(StandardTestDispatcher()),
            emailSender = { _, _, _, _ -> Result.success(Unit) },
        )
        val received = mutableListOf<StorefrontNotification>()
        dispatcher.desktopHandler = { received += it }

        // Enabled by default
        dispatcher.dispatch(StorefrontNotification("New Order", "ORD-1001", StorefrontNotificationType.INFO))
        assertEquals(1, received.size)

        // Disabled via setting
        repository.setSetting(BackofficeSettingKeys.NOTIFICATIONS_DESKTOP_ENABLED, "false")
        dispatcher.dispatch(StorefrontNotification("New Order", "ORD-1002", StorefrontNotificationType.INFO))
        assertEquals(1, received.size)
    }

    @Test
    fun emailAlertsRespectScopeAndWarningCooldown() = runTest {
        val sentEmails = mutableListOf<Triple<String, String, String>>()
        var fakeNowMs = 1_000_000L
        val dispatcher = BackofficeNotificationDispatcher(
            repository = repository,
            scope = this,
            warningEmailCooldownMs = 60_000L,
            nowMsProvider = { fakeNowMs },
            emailSender = { _, recipient, subject, body ->
                sentEmails += Triple(recipient, subject, body)
                Result.success(Unit)
            },
        )
        dispatcher.desktopHandler = {}

        // Off by default
        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(0, sentEmails.size)

        // Enable email alerts for WARNINGS_ONLY (uses SMTP from fallback recipient)
        repository.setSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_ENABLED, "true")
        repository.setSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_SCOPE, BackofficeNotificationDispatcher.SCOPE_WARNINGS_ONLY)

        dispatcher.dispatch(StorefrontNotification("New Order", "ORD-1001", StorefrontNotificationType.INFO))
        advanceUntilIdle()
        assertEquals(0, sentEmails.size)

        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(1, sentEmails.size)
        assertEquals("shop@example.com", sentEmails[0].first)
        assertEquals(true, sentEmails[0].second.contains("[WARNING]"))

        // Duplicate warning within cooldown is suppressed
        fakeNowMs += 30_000L
        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive still unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(1, sentEmails.size)

        // After cooldown expires, warning sends again
        fakeNowMs += 31_000L
        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive still unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(2, sentEmails.size)

        // Switching scope to ALL and setting explicit recipient sends INFO alerts immediately
        repository.setSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_SCOPE, BackofficeNotificationDispatcher.SCOPE_ALL)
        repository.setSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_RECIPIENT, "owner@example.org")
        dispatcher.dispatch(StorefrontNotification("New Enquiry", "Question on COIN-10001", StorefrontNotificationType.INFO))
        advanceUntilIdle()
        assertEquals(3, sentEmails.size)
        assertEquals("owner@example.org", sentEmails[2].first)
    }

    @Test
    fun failedSmtpSendDoesNotBurnWarningCooldown() = runTest {
        repository.setSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_ENABLED, "true")
        var attemptCount = 0
        var shouldFail = true
        val dispatcher = BackofficeNotificationDispatcher(
            repository = repository,
            scope = this,
            warningEmailCooldownMs = 60_000L,
            nowMsProvider = { 1_000_000L },
            emailSender = { _, _, _, _ ->
                attemptCount++
                if (shouldFail) Result.failure(IllegalStateException("Transient SMTP error")) else Result.success(Unit)
            },
        )
        dispatcher.desktopHandler = {}

        // First attempt fails -> cooldown rolled back
        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(1, attemptCount)

        // Second attempt immediately after succeeds because cooldown was not burned
        shouldFail = false
        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(2, attemptCount)

        // Third attempt within cooldown is now suppressed
        dispatcher.dispatch(StorefrontNotification("Backup Warning", "Drive unplugged", StorefrontNotificationType.WARNING))
        advanceUntilIdle()
        assertEquals(2, attemptCount)
    }

    @Test
    fun extractEnvelopeAddressParsesDisplayNameAndPlainEmail() {
        assertEquals("shop@example.com", SmtpAlertMailer.extractEnvelopeAddress("\"Omnix Shop\" <shop@example.com>"))
        assertEquals("owner@example.org", SmtpAlertMailer.extractEnvelopeAddress("  owner@example.org  "))
        assertNull(SmtpAlertMailer.extractEnvelopeAddress("not-an-email"))
        assertNull(SmtpAlertMailer.extractEnvelopeAddress("bad\r\nheader@example.com"))
    }
}
