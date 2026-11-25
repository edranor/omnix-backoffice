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
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.SmtpServerConfig
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-JDK SMTP alert mailer supporting implicit TLS (port 465 / `secure = true`),
 * STARTTLS (port 587 / 25), and AUTH PLAIN / AUTH LOGIN with zero external dependencies.
 */
object SmtpAlertMailer {
    private const val TIMEOUT_MS = 10_000
    private val ANGLE_EMAIL_REGEX = Regex("<([^>\\s]+@[^>\\s]+)>")

    fun resolveSmtpConfig(repository: BackofficeRepository): SmtpServerConfig? {
        val snapshot = repository.getStorefrontConfigSnapshot()?.smtpConfig
        val host = repository.getSetting(BackofficeSettingKeys.SMTP_HOST)?.trim()?.takeIf { it.isNotEmpty() }
            ?: snapshot?.host?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val port = repository.getSetting(BackofficeSettingKeys.SMTP_PORT)?.trim()?.toIntOrNull()
            ?: snapshot?.port
            ?: 587
        val secure = repository.getSetting(BackofficeSettingKeys.SMTP_SECURE)?.trim()?.toBooleanStrictOrNull()
            ?: snapshot?.secure
            ?: (port == 465)
        val user = repository.getSetting(BackofficeSettingKeys.SMTP_USER)?.trim()?.takeIf { it.isNotEmpty() }
            ?: snapshot?.user?.trim()?.takeIf { it.isNotEmpty() }
        val pass = repository.getSetting(BackofficeSettingKeys.SMTP_PASS)?.takeIf { it.isNotEmpty() }
            ?: snapshot?.pass?.takeIf { it.isNotEmpty() }
        val from = repository.getSetting(BackofficeSettingKeys.SMTP_FROM)?.trim()?.takeIf { it.isNotEmpty() }
            ?: snapshot?.from?.trim()?.takeIf { it.isNotEmpty() }
            ?: user
        return SmtpServerConfig(
            host = host,
            port = port,
            secure = secure,
            user = user,
            pass = pass,
            from = from,
        )
    }

    internal fun extractEnvelopeAddress(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = ANGLE_EMAIL_REGEX.find(clean)
        val candidate = (match?.groupValues?.get(1) ?: clean).trim()
        return candidate.takeIf { it.contains('@') && !it.contains('\r') && !it.contains('\n') }
    }

    fun send(
        config: SmtpServerConfig,
        recipient: String,
        subject: String,
        body: String,
    ): Result<Unit> = runCatching {
        val host = config.host?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("SMTP host is not configured")
        val port = config.port ?: 587
        val useImplicitTls = config.secure == true || port == 465
        val fromHeader = config.from?.trim()?.takeIf { it.isNotEmpty() }
            ?: config.user?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("SMTP sender address is not configured")
        val fromEnvelope = extractEnvelopeAddress(fromHeader)
            ?: error("Invalid SMTP sender address: $fromHeader")
        val toEnvelope = extractEnvelopeAddress(recipient)
            ?: error("Invalid recipient email address: $recipient")

        val rawSocket = Socket()
        rawSocket.connect(InetSocketAddress(host, port), TIMEOUT_MS)
        rawSocket.soTimeout = TIMEOUT_MS

        var activeSocket: Socket = if (useImplicitTls) {
            wrapTlsSocket(rawSocket, host, port)
        } else {
            rawSocket
        }

        try {
            var reader = BufferedReader(InputStreamReader(activeSocket.getInputStream(), StandardCharsets.UTF_8))
            var writer = BufferedWriter(OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.UTF_8))

            expectCode(readResponse(reader), 220, context = "SMTP greeting")
            var ehloLines = sendCommand(writer, reader, "EHLO omnix-backoffice.local", 250)

            if (!useImplicitTls && ehloLines.any { it.contains("STARTTLS", ignoreCase = true) }) {
                sendCommand(writer, reader, "STARTTLS", 220)
                activeSocket = wrapTlsSocket(activeSocket, host, port)
                reader = BufferedReader(InputStreamReader(activeSocket.getInputStream(), StandardCharsets.UTF_8))
                writer = BufferedWriter(OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.UTF_8))
                ehloLines = sendCommand(writer, reader, "EHLO omnix-backoffice.local", 250)
            }

            val user = config.user?.trim().orEmpty()
            val pass = config.pass.orEmpty()
            if (user.isNotEmpty() && pass.isNotEmpty()) {
                val supportsPlain = ehloLines.any { it.contains("AUTH", ignoreCase = true) && it.contains("PLAIN", ignoreCase = true) }
                if (supportsPlain) {
                    val token = Base64.getEncoder().encodeToString("\u0000$user\u0000$pass".toByteArray(StandardCharsets.UTF_8))
                    sendCommand(writer, reader, "AUTH PLAIN $token", 235)
                } else {
                    sendCommand(writer, reader, "AUTH LOGIN", 334)
                    sendCommand(writer, reader, Base64.getEncoder().encodeToString(user.toByteArray(StandardCharsets.UTF_8)), 334)
                    sendCommand(writer, reader, Base64.getEncoder().encodeToString(pass.toByteArray(StandardCharsets.UTF_8)), 235)
                }
            }

            sendCommand(writer, reader, "MAIL FROM:<$fromEnvelope>", 250)
            sendCommand(writer, reader, "RCPT TO:<$toEnvelope>", 250, 251)
            sendCommand(writer, reader, "DATA", 354)

            val cleanSubject = subject.replace("\r", " ").replace("\n", " ").trim()
            val dateHeader = ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.RFC_1123_DATE_TIME)
            val senderDomain = fromEnvelope.substringAfter('@', "omnix-backoffice.local")
            val messageId = "<${UUID.randomUUID()}@$senderDomain>"
            val payload = buildString {
                append("Date: ").append(dateHeader).append("\r\n")
                append("Message-ID: ").append(messageId).append("\r\n")
                append("From: ").append(fromHeader.replace("\r", "").replace("\n", "")).append("\r\n")
                append("To: ").append(toEnvelope).append("\r\n")
                append("Subject: ").append(cleanSubject).append("\r\n")
                append("MIME-Version: 1.0\r\n")
                append("Content-Type: text/plain; charset=UTF-8\r\n")
                append("\r\n")
                for (line in body.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
                    if (line.startsWith(".")) append('.')
                    append(line).append("\r\n")
                }
                append(".\r\n")
            }
            writer.write(payload)
            writer.flush()
            expectCode(readResponse(reader), 250, context = "SMTP DATA")

            runCatching { sendCommand(writer, reader, "QUIT", 221) }
        } finally {
            runCatching { activeSocket.close() }
        }
    }

    private fun wrapTlsSocket(underlying: Socket, host: String, port: Int): SSLSocket {
        val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        return (sslFactory.createSocket(underlying, host, port, true) as SSLSocket).apply {
            soTimeout = TIMEOUT_MS
            sslParameters = sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
            }
            startHandshake()
        }
    }

    private fun sendCommand(
        writer: BufferedWriter,
        reader: BufferedReader,
        command: String,
        vararg expectedCodes: Int,
    ): List<String> {
        writer.write(command)
        writer.write("\r\n")
        writer.flush()
        val lines = readResponse(reader)
        expectCode(lines, *expectedCodes, context = command.substringBefore(' '))
        return lines
    }

    private fun readResponse(reader: BufferedReader): List<String> {
        val lines = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: break
            lines += line
            if (line.length < 4 || line[3] == ' ') break
        }
        return lines
    }

    private fun expectCode(lines: List<String>, vararg expectedCodes: Int, context: String = "SMTP") {
        val last = lines.lastOrNull().orEmpty()
        val code = last.take(3).toIntOrNull()
        if (code == null || code !in expectedCodes) {
            error("$context failed: ${last.ifBlank { "empty response" }}")
        }
    }
}
