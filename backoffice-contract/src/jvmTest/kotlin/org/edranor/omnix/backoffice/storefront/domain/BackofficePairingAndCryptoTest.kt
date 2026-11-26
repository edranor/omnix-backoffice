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

import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformUrl
import org.edranor.omnix.backoffice.util.PureKmpCryptoAndUrl
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BackofficePairingAndCryptoTest {

    @Test
    fun `buildPairingUri and parsePairingInput round-trip Unicode names, tokens, and URLs`() {
        val uri = BackofficePairingCodec.buildPairingUri(
            baseUrl = "https://studio-nas.tailnet.ts.net:8443/",
            token = "tok_abc+123/456=xyz",
            name = "Robert's Studio & Vault £1",
        )
        assertTrue(uri.startsWith("omnixbackoffice://pair?v=1&"))

        val parsed = BackofficePairingCodec.parsePairingInput(uri)
        assertTrue(parsed.isSuccess, "Expected pairing URI to parse cleanly: $parsed")
        val payload = parsed.getOrThrow()
        assertEquals("https://studio-nas.tailnet.ts.net:8443", payload.baseUrl)
        assertEquals("tok_abc+123/456=xyz", payload.token)
        assertEquals("Robert's Studio & Vault £1", payload.name)

        // Generated QR matrix for this pairing URI must be valid and square
        val qr = generateQrCodeMatrix(uri, 0)
        assertNotNull(qr)
        assertTrue(qr.size >= 21)
        assertEquals(qr.size, qr[0].size)
    }

    @Test
    fun `parsePairingInput supports alternate scheme and JSON payloads`() {
        val alt = BackofficePairingCodec.parsePairingInput(
            "omnix-backoffice://pair?url=http%3A%2F%2F192.168.1.42%3A8090&token=secret-token&name=Office+PC",
        ).getOrThrow()
        assertEquals("http://192.168.1.42:8090", alt.baseUrl)
        assertEquals("secret-token", alt.token)
        assertEquals("Office PC", alt.name)

        val fromJson = BackofficePairingCodec.parsePairingInput(
            """{"url":"192.168.1.50:8090/","token":"json-tok","name":"NAS"}""",
        ).getOrThrow()
        assertEquals("http://192.168.1.50:8090", fromJson.baseUrl)
        assertEquals("json-tok", fromJson.token)
        assertEquals("NAS", fromJson.name)
    }

    @Test
    fun `normalizeDaemonUrl handles implicit http, IPv6, and rejects unsafe or malformed URLs`() {
        assertEquals("http://192.168.1.50:8090", BackofficePairingCodec.normalizeDaemonUrl("192.168.1.50:8090").getOrThrow())
        assertEquals("http://nas.local:8090", BackofficePairingCodec.normalizeDaemonUrl("nas.local:8090/").getOrThrow())
        assertEquals("http://[::1]:8090", BackofficePairingCodec.normalizeDaemonUrl("http://[::1]:8090/").getOrThrow())
        assertEquals("https://bo.example.com", BackofficePairingCodec.normalizeDaemonUrl("HTTPS://bo.example.com///").getOrThrow())

        val rejected = listOf(
            "",
            "   ",
            "ftp://192.168.1.50:8090",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "http://user:pass@192.168.1.50:8090",
            "http://192.168.1.50:99999",
            "http://192.168.1.50:0",
            "http://192.168.1.50:8090/bad path",
            "http://...:8090",
            "http://---:8090",
            "http://.example.com:8090",
            "http://bad..host:8090",
        )
        rejected.forEach { bad ->
            assertTrue(
                BackofficePairingCodec.normalizeDaemonUrl(bad).isFailure,
                "Expected URL '$bad' to be rejected",
            )
        }
    }

    @Test
    fun `parsePairingInput rejects blank, unknown scheme, wrong action, and missing token`() {
        val invalidInputs = listOf(
            "",
            "https://192.168.1.50:8090",
            "omnixbackoffice://connect?url=http://192.168.1.50:8090&token=abc",
            "omnixbackoffice://pair?url=http://192.168.1.50:8090",
            "omnixbackoffice://pair?token=abc",
            """{"url":"http://192.168.1.50:8090"}""",
            "{not valid json",
        )
        invalidInputs.forEach { bad ->
            assertTrue(
                BackofficePairingCodec.parsePairingInput(bad).isFailure,
                "Expected pairing input '$bad' to fail",
            )
        }
    }

    @Test
    fun `isLoopbackUrl distinguishes loopback hosts from LAN and Tailscale hosts`() {
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://127.0.0.1:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://127.0.0.2:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://localhost:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://localhost.:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://[::1]:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://[::]:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://0.0.0.0:8090"))
        assertTrue(BackofficePairingCodec.isLoopbackUrl("http://127.0.0.1#frag"))

        assertFalse(BackofficePairingCodec.isLoopbackUrl("http://192.168.1.50:8090"))
        assertFalse(BackofficePairingCodec.isLoopbackUrl("https://nas.tailnet.ts.net"))
    }

    @Test
    fun `decodeQueryComponent iteratively handles raw Unicode, surrogate-pair emojis, and percent escapes`() {
        val raw = "Studio+Shop+🏪+日本語+%26+%C2%A3100"
        assertEquals("Studio Shop 🏪 日本語 & £100", BackofficePairingCodec.decodeQueryComponent(raw))

        val longUnicode = "日本語🏪".repeat(500)
        assertEquals(longUnicode, BackofficePairingCodec.decodeQueryComponent(longUnicode))
    }

    @Test
    fun `PureKmpCryptoAndUrl SHA-256 and query encoding match NIST vectors and JVM implementations`() {
        // NIST FIPS 180-4 test vectors
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            PureKmpCryptoAndUrl.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            PureKmpCryptoAndUrl.sha256Hex("abc".encodeToByteArray()),
        )
        val multiBlock = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".repeat(3)
        assertEquals(
            PlatformCrypto.sha256Hex(multiBlock),
            PureKmpCryptoAndUrl.sha256Hex(multiBlock.encodeToByteArray()),
        )

        val querySamples = listOf(
            "Coins & Stamps",
            "https://192.168.1.50:8090",
            "Robert's Studio £100 + 5%",
            "plain_token-123.45*",
        )
        querySamples.forEach { sample ->
            assertEquals(
                PlatformUrl.encodeQueryComponent(sample),
                PureKmpCryptoAndUrl.encodeQueryComponent(sample),
                "Query encoding mismatch for '$sample'",
            )
        }

        val passphrase = PureKmpCryptoAndUrl.formatRecoveryPassphraseFromRandomBytes(ByteArray(24) { it.toByte() })
        assertTrue(Regex("""^[A-Z2-9]{4}(-[A-Z2-9]{4}){5}$""").matches(passphrase), "Unexpected passphrase format: $passphrase")
        assertFailsWith<IllegalArgumentException> {
            PureKmpCryptoAndUrl.formatRecoveryPassphraseFromRandomBytes(ByteArray(0))
        }
        assertFailsWith<IllegalArgumentException> {
            PureKmpCryptoAndUrl.formatRecoveryPassphraseFromRandomBytes(ByteArray(15) { it.toByte() })
        }
    }
}
