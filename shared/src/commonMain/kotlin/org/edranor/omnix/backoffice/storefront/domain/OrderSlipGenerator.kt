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

@Serializable
data class OrderSlipLineItem(
    val sku: String,
    val title: String,
    val price: Double,
)

@Serializable
data class OrderSlipData(
    val storeName: String = "Omnix Collectibles",
    val storeTagline: String? = "Curated Rare Collectibles & Ephemera",
    val sellerPostalAddress: String? = null,
    val sellerPaymentInstructions: String? = null,
    val reservationId: String,
    val date: String,
    val sku: String,
    val specimenTitle: String,
    val agreedPrice: Double,
    val postageAmount: Double = 0.0,
    val currency: String = "GBP",
    val buyerName: String,
    val buyerEmail: String? = null,
    val buyerPostalAddress: String? = null,
    val paymentMethod: String = "CHEQUE",
    val paymentReference: String? = null,
    val holdExpiresAt: String,
    val lineItems: List<OrderSlipLineItem> = emptyList(),
) {
    val effectiveLineItems: List<OrderSlipLineItem>
        get() = lineItems.ifEmpty {
            listOf(OrderSlipLineItem(sku = sku, title = specimenTitle, price = agreedPrice))
        }
    val effectiveItemsTotal: Double
        get() = if (lineItems.isNotEmpty()) lineItems.sumOf { it.price } else agreedPrice
    val totalAmount: Double get() = effectiveItemsTotal + postageAmount
    val currencySymbol: String get() = if (currency == "GBP") "£" else if (currency == "EUR") "€" else "$"
}

object OrderSlipGenerator {

    fun generateOrderSlipHtml(data: OrderSlipData): String {
        val totalFormatted = "%.2f".format(data.totalAmount)
        val priceFormatted = "%.2f".format(data.effectiveItemsTotal)
        val postageFormatted = "%.2f".format(data.postageAmount)
        val sym = data.currencySymbol
        val rowsHtml = data.effectiveLineItems.joinToString("\n") { li ->
            val liPrice = "%.2f".format(li.price)
            """
                <tr>
                    <td><strong>${li.sku}</strong></td>
                    <td>${li.title}</td>
                    <td class="amount-col">$sym$liPrice</td>
                </tr>
            """.trimIndent()
        }

        val paymentMethodName = when (data.paymentMethod.uppercase()) {
            "CHEQUE" -> "Cheque"
            "POSTAL_ORDER" -> "Postal Order"
            "PAYPAL_INVOICE" -> "PayPal Invoice / Request"
            "BACS" -> "BACS Bank Transfer"
            else -> data.paymentMethod
        }

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta charset="UTF-8">
                <title>Order Reservation Slip - ${data.reservationId}</title>
                <style>
                    body {
                        font-family: 'Helvetica Neue', Arial, sans-serif;
                        color: #1a1a1a;
                        margin: 0;
                        padding: 30px;
                        background: #fff;
                    }
                    .slip-container {
                        max-width: 800px;
                        margin: 0 auto;
                        border: 1px solid #ccc;
                        padding: 40px;
                        border-radius: 8px;
                    }
                    .header {
                        display: flex;
                        justify-content: space-between;
                        border-bottom: 2px solid #041E49;
                        padding-bottom: 20px;
                        margin-bottom: 24px;
                    }
                    .brand h1 {
                        margin: 0;
                        color: #041E49;
                        font-size: 26px;
                        letter-spacing: 0.5px;
                    }
                    .brand p {
                        margin: 4px 0 0 0;
                        color: #666;
                        font-size: 13px;
                    }
                    .order-meta {
                        text-align: right;
                        font-size: 13px;
                    }
                    .order-meta h2 {
                        margin: 0 0 6px 0;
                        color: #041E49;
                        font-size: 18px;
                    }
                    .parties {
                        display: flex;
                        justify-content: space-between;
                        margin-bottom: 28px;
                        font-size: 14px;
                    }
                    .party-block {
                        width: 48%;
                    }
                    .party-title {
                        font-weight: bold;
                        color: #041E49;
                        text-transform: uppercase;
                        font-size: 12px;
                        margin-bottom: 6px;
                    }
                    table {
                        width: 100%;
                        border-collapse: collapse;
                        margin-bottom: 24px;
                    }
                    th {
                        background: #F0F4FA;
                        color: #041E49;
                        text-align: left;
                        padding: 10px 12px;
                        font-size: 13px;
                        border-bottom: 1px solid #ccc;
                    }
                    td {
                        padding: 12px;
                        border-bottom: 1px solid #eee;
                        font-size: 14px;
                    }
                    .amount-col {
                        text-align: right;
                    }
                    .totals {
                        width: 320px;
                        margin-left: auto;
                        margin-bottom: 28px;
                    }
                    .totals-row {
                        display: flex;
                        justify-content: space-between;
                        padding: 6px 0;
                        font-size: 14px;
                    }
                    .totals-row.grand-total {
                        font-size: 18px;
                        font-weight: bold;
                        color: #041E49;
                        border-top: 2px solid #041E49;
                        padding-top: 10px;
                    }
                    .instructions {
                        background: #F8FAFD;
                        border-left: 4px solid #1976D2;
                        padding: 16px;
                        border-radius: 4px;
                        margin-bottom: 30px;
                        font-size: 13px;
                    }
                    .instructions h3 {
                        margin: 0 0 6px 0;
                        font-size: 14px;
                        color: #041E49;
                    }
                    .remittance-slip {
                        border-top: 2px dashed #999;
                        padding-top: 24px;
                        margin-top: 30px;
                    }
                    .cut-notice {
                        text-align: center;
                        font-size: 11px;
                        color: #777;
                        margin-bottom: 16px;
                    }
                    @media print {
                        body { padding: 0; }
                        .slip-container { border: none; padding: 0; }
                    }
                </style>
            </head>
            <body>
                <div class="slip-container">
                    <div class="header">
                        <div class="brand">
                            <h1>${data.storeName}</h1>
                            ${if (!data.storeTagline.isNullOrBlank()) "<p>${data.storeTagline}</p>" else ""}
                        </div>
                        <div class="order-meta">
                            <h2>ORDER / HOLD SLIP</h2>
                            <p><strong>Hold Reference:</strong> ${data.reservationId}</p>
                            <p><strong>Date:</strong> ${data.date}</p>
                            <p><strong>Hold Expires:</strong> ${data.holdExpiresAt}</p>
                        </div>
                    </div>

                    <div class="parties">
                        <div class="party-block">
                            <div class="party-title">Buyer Information</div>
                            <div><strong>${data.buyerName}</strong></div>
                            ${if (!data.buyerEmail.isNullOrBlank()) "<div>Email: ${data.buyerEmail}</div>" else ""}
                            ${if (!data.buyerPostalAddress.isNullOrBlank()) "<div>Address:<br>${data.buyerPostalAddress.replace("\n", "<br>")}</div>" else ""}
                        </div>
                        <div class="party-block">
                            <div class="party-title">Seller Remittance Address</div>
                            <div><strong>${data.storeName}</strong></div>
                            ${if (!data.sellerPostalAddress.isNullOrBlank()) "<div>${data.sellerPostalAddress.replace("\n", "<br>")}</div>" else ""}
                            <div><strong>Payment Method:</strong> $paymentMethodName</div>
                            ${if (!data.paymentReference.isNullOrBlank()) "<div><strong>Reference:</strong> ${data.paymentReference}</div>" else ""}
                        </div>
                    </div>

                    <table>
                        <thead>
                            <tr>
                                <th>SKU</th>
                                <th>Item Description</th>
                                <th class="amount-col">Price</th>
                            </tr>
                        </thead>
                        <tbody>
                            $rowsHtml
                        </tbody>
                    </table>

                    <div class="totals">
                        <div class="totals-row">
                            <span>${if (data.effectiveLineItems.size > 1) "Items Subtotal (${data.effectiveLineItems.size}):" else "Item Agreed Price:"}</span>
                            <span>$sym$priceFormatted</span>
                        </div>
                        <div class="totals-row">
                            <span>Postage & Packaging:</span>
                            <span>$sym$postageFormatted</span>
                        </div>
                        <div class="totals-row grand-total">
                            <span>Total Due:</span>
                            <span>$sym$totalFormatted</span>
                        </div>
                    </div>

                    <div class="instructions">
                        <h3>Payment & Fulfillment Instructions:</h3>
                        <p>${data.sellerPaymentInstructions ?: "Please send payment with the reference <strong>${data.reservationId}</strong>. Once payment clears, the item will be dispatched via insured post."}</p>
                    </div>

                    <div class="remittance-slip">
                        <div class="cut-notice">✂ Please detach and enclose this slip with your Cheque or Postal Order payment ✂</div>
                        <div class="parties">
                            <div class="party-block">
                                <div><strong>Buyer:</strong> ${data.buyerName}</div>
                                <div><strong>Hold Ref:</strong> ${data.reservationId}</div>
                                <div><strong>Item SKU:</strong> ${data.sku}</div>
                            </div>
                            <div class="party-block order-meta">
                                <div><strong>Total Enclosed:</strong> $sym$totalFormatted</div>
                                <div><strong>Method:</strong> $paymentMethodName</div>
                            </div>
                        </div>
                    </div>
                </div>
            </body>
            </html>
        """.trimIndent()
    }
}
