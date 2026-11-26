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

package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.PlatformUrl
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

@Serializable
data class BackofficeDaemonPairingPayload(
    val baseUrl: String,
    val token: String,
    val name: String = BackofficePairingCodec.DEFAULT_NAME,
)

@Serializable
private data class JsonPairingPayloadDto(
    val url: String = "",
    val baseUrl: String = "",
    val token: String = "",
    val name: String = "",
)

/**
 * Pure-KMP encoder/decoder and validator for BackOffice remote daemon pairing URIs
 * (`omnixbackoffice://pair?v=1&name=...&url=...&token=...`) and JSON pairing payloads.
 */
object BackofficePairingCodec {
    const val PAIRING_SCHEME: String = "omnixbackoffice"
    const val PAIRING_ALT_SCHEME: String = "omnix-backoffice"
    const val DEFAULT_NAME: String = "Omnix BackOffice"

    private val schemePrefixRegex = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):""")
    private val hostPortWithoutSchemeRegex = Regex("""^[A-Za-z0-9.\-\[\]:]+:\d+(/.*)?$""")

    fun buildPairingUri(
        baseUrl: String,
        token: String,
        name: String = DEFAULT_NAME,
    ): String {
        val cleanUrl = normalizeDaemonUrl(baseUrl).getOrElse { baseUrl.trim().trimEnd('/') }
        val cleanToken = token.trim()
        val cleanName = name.trim().ifBlank { DEFAULT_NAME }
        val encName = PlatformUrl.encodeQueryComponent(cleanName)
        val encUrl = PlatformUrl.encodeQueryComponent(cleanUrl)
        val encToken = PlatformUrl.encodeQueryComponent(cleanToken)
        return "$PAIRING_SCHEME://pair?v=1&name=$encName&url=$encUrl&token=$encToken"
    }

    fun normalizeDaemonUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Daemon URL is required."))
        }
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) {
            return Result.failure(IllegalArgumentException("Daemon URL must not contain whitespace or control characters."))
        }

        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) -> "http://" + trimmed.substring(7)
            trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
            trimmed.contains("://") -> {
                val scheme = trimmed.substringBefore("://")
                return Result.failure(IllegalArgumentException("Unsupported URL scheme '$scheme'. Use http:// or https://."))
            }
            hostPortWithoutSchemeRegex.matches(trimmed) -> "http://$trimmed"
            schemePrefixRegex.containsMatchIn(trimmed) -> {
                val scheme = schemePrefixRegex.find(trimmed)?.groupValues?.get(1).orEmpty()
                return Result.failure(IllegalArgumentException("Unsupported URL scheme '$scheme'. Use http:// or https://."))
            }
            else -> "http://$trimmed"
        }

        val withoutQueryOrFragment = withScheme.substringBefore('#').substringBefore('?')
        val scheme = withoutQueryOrFragment.substringBefore("://")
        val remainder = withoutQueryOrFragment.substringAfter("://")
        val authority = remainder.substringBefore('/')
        val path = remainder.substringAfter('/', missingDelimiterValue = "").trimEnd('/')

        if (authority.isBlank()) {
            return Result.failure(IllegalArgumentException("Daemon URL is missing a host name or IP address."))
        }
        if (authority.contains('@')) {
            return Result.failure(IllegalArgumentException("Daemon URL must not include embedded userinfo credentials."))
        }

        val hostPortValid = validateAuthority(authority)
        if (!hostPortValid) {
            return Result.failure(IllegalArgumentException("Daemon URL has an invalid host or port: '$authority'."))
        }

        val normalized = if (path.isEmpty()) {
            "$scheme://$authority"
        } else {
            "$scheme://$authority/$path"
        }
        return Result.success(normalized)
    }

    fun parsePairingInput(
        raw: String,
        json: Json = BackofficeJson.Default,
    ): Result<BackofficeDaemonPairingPayload> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pairing code or link is empty."))
        }

        if (trimmed.startsWith("{")) {
            val dto = runCatchingNonFatal("BackofficePairingCodec", "Failed to parse JSON pairing payload", null) {
                json.decodeFromString(JsonPairingPayloadDto.serializer(), trimmed)
            } ?: return Result.failure(IllegalArgumentException("Invalid JSON pairing payload."))
            val candidateUrl = dto.url.ifBlank { dto.baseUrl }
            return buildValidatedPayload(candidateUrl, dto.token, dto.name)
        }

        val lower = trimmed.lowercase()
        val isPairingUri = lower.startsWith("$PAIRING_SCHEME://") || lower.startsWith("$PAIRING_ALT_SCHEME://")
        if (!isPairingUri) {
            return Result.failure(
                IllegalArgumentException(
                    "Unrecognized pairing link. Expected $PAIRING_SCHEME://pair?url=...&token=...",
                ),
            )
        }

        val afterScheme = trimmed.substringAfter("://")
        val pathPart = afterScheme.substringBefore('?').trimEnd('/').lowercase()
        if (pathPart != "pair") {
            return Result.failure(IllegalArgumentException("Unsupported pairing action '$pathPart'. Expected 'pair'."))
        }

        val query = afterScheme.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
        if (query.isBlank()) {
            return Result.failure(IllegalArgumentException("Pairing link is missing query parameters."))
        }

        val params = mutableMapOf<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = decodeQueryComponent(pair.substring(0, idx)).trim().lowercase()
                val value = decodeQueryComponent(pair.substring(idx + 1))
                params[key] = value
            }
        }

        val url = params["url"] ?: params["baseurl"] ?: ""
        val token = params["token"] ?: ""
        val name = params["name"] ?: DEFAULT_NAME
        return buildValidatedPayload(url, token, name)
    }

    fun isLoopbackUrl(baseUrl: String): Boolean {
        val authority = baseUrl.trim()
            .substringAfter("://", missingDelimiterValue = baseUrl.trim())
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .lowercase()
        val host = if (authority.startsWith("[")) {
            authority.substringAfter('[').substringBefore(']')
        } else {
            authority.substringBefore(':')
        }.trimEnd('.')
        return host == "localhost" ||
            host == "0.0.0.0" ||
            host == "::1" ||
            host == "::" ||
            host == "0:0:0:0:0:0:0:1" ||
            host.startsWith("127.")
    }

    fun decodeQueryComponent(encoded: String): String {
        var bytes = ByteArray(maxOf(encoded.length, 16))
        var outIdx = 0

        fun appendByte(b: Byte) {
            if (outIdx >= bytes.size) {
                bytes = bytes.copyOf(bytes.size * 2)
            }
            bytes[outIdx++] = b
        }

        var i = 0
        while (i < encoded.length) {
            when (val ch = encoded[i]) {
                '+' -> {
                    appendByte(' '.code.toByte())
                    i++
                }
                '%' -> {
                    if (i + 2 < encoded.length) {
                        val hi = hexDigit(encoded[i + 1])
                        val lo = hexDigit(encoded[i + 2])
                        if (hi >= 0 && lo >= 0) {
                            appendByte(((hi shl 4) or lo).toByte())
                            i += 3
                        } else {
                            appendByte('%'.code.toByte())
                            i++
                        }
                    } else {
                        appendByte('%'.code.toByte())
                        i++
                    }
                }
                else -> {
                    if (ch.code < 0x80) {
                        appendByte(ch.code.toByte())
                        i++
                    } else {
                        val end = if (ch.isHighSurrogate() && i + 1 < encoded.length && encoded[i + 1].isLowSurrogate()) {
                            i + 2
                        } else {
                            i + 1
                        }
                        val utf8 = encoded.substring(i, end).encodeToByteArray()
                        for (b in utf8) {
                            appendByte(b)
                        }
                        i = end
                    }
                }
            }
        }
        return bytes.copyOf(outIdx).decodeToString()
    }

    private fun buildValidatedPayload(
        rawUrl: String,
        rawToken: String,
        rawName: String,
    ): Result<BackofficeDaemonPairingPayload> {
        val normalizedUrl = normalizeDaemonUrl(rawUrl).getOrElse { return Result.failure(it) }
        val cleanToken = rawToken.trim()
        if (cleanToken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pairing payload is missing a bearer token."))
        }
        return Result.success(
            BackofficeDaemonPairingPayload(
                baseUrl = normalizedUrl,
                token = cleanToken,
                name = rawName.trim().ifBlank { DEFAULT_NAME },
            ),
        )
    }

    private fun validateAuthority(authority: String): Boolean {
        if (authority.startsWith("[")) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket <= 1) return false
            val ipv6 = authority.substring(1, closeBracket)
            if (ipv6.isBlank() || ipv6.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' && it != ':' }) {
                return false
            }
            val rest = authority.substring(closeBracket + 1)
            if (rest.isEmpty()) return true
            if (!rest.startsWith(":")) return false
            val port = rest.substring(1).toIntOrNull() ?: return false
            return port in 1..65535
        }

        val colonIdx = authority.lastIndexOf(':')
        val host: String
        if (colonIdx >= 0) {
            host = authority.substring(0, colonIdx)
            val port = authority.substring(colonIdx + 1).toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        } else {
            host = authority
        }
        if (host.isBlank()) return false
        if (host.startsWith('.') || host.startsWith('-') || host.endsWith('-') || host.contains("..")) return false
        return host.all { it.isLetterOrDigit() || it == '.' || it == '-' }
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
