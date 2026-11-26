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

package org.edranor.omnix.backoffice.warehouse

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.edranor.omnix.backoffice.util.BackofficeJson
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OmnixDesktopApiClientTest {

    @Test
    fun `stripWarehouseNamespace unpacks multi-db prefix and preserves raw IDs`() {
        assertEquals("inv-123", OmnixDesktopApiClient.stripWarehouseNamespace("coins_db::inv-123"))
        assertEquals("inv-456", OmnixDesktopApiClient.stripWarehouseNamespace("inv-456"))
        assertEquals("inv-789", OmnixDesktopApiClient.stripWarehouseNamespace("  stamps::inv-789  "))
        assertNull(OmnixDesktopApiClient.stripWarehouseNamespace("   "))
        assertNull(OmnixDesktopApiClient.stripWarehouseNamespace(null))
    }

    @Test
    fun `openItem sends POST to api open-item with stripped ID and parses success`() = runBlocking {
        var receivedMethod: String? = null
        var receivedPath: String? = null
        var receivedBody: String? = null

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/open-item") { exchange ->
            receivedMethod = exchange.requestMethod
            receivedPath = exchange.requestURI.path
            receivedBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":true,"inventoryItemId":"inv-42","referenceItemId":"ref-9","title":"1937 Crown","message":"Opened inventory item in Omnix"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = OmnixDesktopApiClient()
        try {
            val res = client.openItem(
                port = server.address.port,
                inventoryItemId = "british_coins::inv-42",
                referenceItemId = "ref-9",
                sku = "COIN-10042",
                edit = true,
            )
            assertTrue(res.isSuccess, "Expected success, got ${res.exceptionOrNull()}")
            val payload = res.getOrThrow()
            assertEquals(true, payload.success)
            assertEquals("inv-42", payload.inventoryItemId)
            assertEquals("1937 Crown", payload.title)
            assertEquals("POST", receivedMethod)
            assertEquals("/api/open-item", receivedPath)

            val decodedReq = BackofficeJson.Default.decodeFromString(OmnixOpenItemRequest.serializer(), receivedBody.orEmpty())
            assertEquals("inv-42", decodedReq.inventoryItemId)
            assertEquals("ref-9", decodedReq.referenceItemId)
            assertEquals("COIN-10042", decodedReq.sku)
            assertEquals(true, decodedReq.edit)
        } finally {
            client.close()
            server.stop(0)
        }
    }

    @Test
    fun `openItem returns server error message on 404`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/open-item") { exchange ->
            val resp = """{"success":false,"error":"Item not found in the active Omnix database"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(404, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = OmnixDesktopApiClient()
        try {
            val res = client.openItem(port = server.address.port, inventoryItemId = "missing-1")
            assertTrue(res.isFailure)
            assertTrue(
                res.exceptionOrNull() !is OmnixDesktopUnreachableException,
                "404 from a reachable Omnix Desktop must not be classified as unreachable",
            )
            assertTrue(
                res.exceptionOrNull()?.message?.contains("Item not found in the active Omnix database") == true,
                "Unexpected error: ${res.exceptionOrNull()?.message}",
            )
        } finally {
            client.close()
            server.stop(0)
        }
    }

    @Test
    fun `openItem returns actionable error when Omnix Desktop is unreachable`() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val client = OmnixDesktopApiClient()
        try {
            val res = client.openItem(port = closedPort, inventoryItemId = "inv-1")
            assertTrue(res.isFailure)
            assertTrue(
                res.exceptionOrNull() is OmnixDesktopUnreachableException,
                "Expected OmnixDesktopUnreachableException, got ${res.exceptionOrNull()?.javaClass?.name}",
            )
            val msg = res.exceptionOrNull()?.message.orEmpty()
            assertTrue(msg.contains("Cannot reach Omnix Desktop"), "Unexpected error: $msg")
            assertTrue(msg.contains("$closedPort"), "Expected port in error: $msg")
        } finally {
            client.close()
        }
    }

    @Test
    fun `openItem rejects call with no identifiers`() = runBlocking {
        val client = OmnixDesktopApiClient()
        try {
            val res = client.openItem(inventoryItemId = null, referenceItemId = "  ", sku = "")
            assertTrue(res.isFailure)
        } finally {
            client.close()
        }
    }
}
