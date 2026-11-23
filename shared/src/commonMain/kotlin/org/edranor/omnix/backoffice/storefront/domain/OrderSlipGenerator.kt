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
    val storageLocation: String? = null,
    val conditionGrade: String? = null,
    val orderRef: String? = null,
    val buyerName: String? = null,
)

@Serializable
data class OrderSlipData(
    val storeName: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME,
    val storeTagline: String? = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_TAGLINE,
    val sellerPostalAddress: String? = null,
    val sellerPaymentInstructions: String? = null,
    val reservationId: String,
    val date: String,
    val sku: String,
    val specimenTitle: String = "",
    val agreedPrice: Double,
    val postageAmount: Double = 0.0,
    val taxAmount: Double = 0.0,
    val taxLabel: String? = null,
    val showTaxOnSlip: Boolean = false,
    val currency: String = "GBP",
    val buyerName: String,
    val buyerEmail: String? = null,
    val buyerPostalAddress: String? = null,
    val paymentMethod: String = "CHEQUE",
    val paymentReference: String? = null,
    val holdExpiresAt: String,
    val lineItems: List<OrderSlipLineItem> = emptyList(),
    val orderRef: String = paymentReference?.takeIf { it.isNotBlank() } ?: reservationId,
    val isPaid: Boolean = false,
    val deliveryMethod: String? = null,
    val packingSlipFooterNote: String? = null,
    val returnAddressEnabled: Boolean = true,
    val shippingLabelFooterNote: String? = null,
    val shippingLabelPrintOrderRef: Boolean = true,
    val packingSlipRemittanceForHoldsOnly: Boolean = true,
    val isInvoice: Boolean = false,
    val invoiceNumber: String? = null,
    val invoiceDate: String? = null,
    val invoiceDueDate: String? = null,
    val vatRegistrationNumber: String? = null,
    val bankDetails: String? = null,
    val invoiceFooterNote: String? = null,
) {
    val itemTitle: String get() = specimenTitle
    val effectiveLineItems: List<OrderSlipLineItem>
        get() = lineItems.ifEmpty {
            listOf(OrderSlipLineItem(sku = sku, title = itemTitle, price = agreedPrice))
        }
    val effectiveItemsTotal: Double
        get() = if (lineItems.isNotEmpty()) lineItems.sumOf { it.price } else agreedPrice
    val totalAmount: Double get() = effectiveItemsTotal + postageAmount + (if (showTaxOnSlip) taxAmount else 0.0)
    val currencySymbol: String get() = if (currency == "GBP") "£" else if (currency == "EUR") "€" else "$"
}

object OrderSlipGenerator {

    private fun escapeHtml(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }
    }

    private fun escapeHtmlLines(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return raw.split("\n").joinToString("<br>") { escapeHtml(it) }
    }

    fun interpolateSlipText(template: String?, data: OrderSlipData): String? {
        if (template == null) return null
        val sym = data.currencySymbol
        return template
            .replace("{taxAmount}", "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.taxAmount)}")
            .replace("{taxLabel}", data.taxLabel ?: "Exempt")
            .replace("{totalAmount}", "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.totalAmount)}")
            .replace("{postageAmount}", "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.postageAmount)}")
            .replace("{orderRef}", data.orderRef)
            .replace("{orderNumber}", data.orderRef)
            .replace("{buyerName}", data.buyerName)
            .replace("{storeName}", data.storeName)
            .replace("{sku}", data.sku)
    }

    private const val ORDER_SLIP_CSS = """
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
                    .status-paid {
                        color: #2E7D32;
                        font-weight: bold;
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
    """

    private fun formatPaymentMethodLabel(paymentMethod: String, isPaid: Boolean): String =
        when (paymentMethod.trim().uppercase()) {
            "CHEQUE" -> "Cheque"
            "POSTAL_ORDER" -> "Postal Order"
            "PAYPAL_INVOICE" -> if (isPaid) "PayPal" else "PayPal Invoice / Request"
            "PAYPAL" -> "PayPal"
            "STRIPE", "CARD" -> "Credit/Debit Card (Stripe)"
            "BACS", "BANK_TRANSFER" -> "BACS Bank Transfer"
            "CASH" -> "Cash"
            else -> paymentMethod.replace('_', ' ')
        }

    private fun buildOrderSlipLineItemRowsHtml(data: OrderSlipData): String {
        val sym = data.currencySymbol
        return data.effectiveLineItems.joinToString("\n") { li ->
            val liPrice = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(li.price)
            """
                <tr>
                    <td><strong>${escapeHtml(li.sku)}</strong></td>
                    <td>${escapeHtml(li.title)}</td>
                    <td class="amount-col">${escapeHtml(sym)}$liPrice</td>
                </tr>
            """.trimIndent()
        }
    }

    private fun buildOrderSlipInstructionsHtml(
        data: OrderSlipData,
        paymentMethodName: String,
        safeOrderRef: String,
    ): String {
        val heading = if (data.isPaid) "Dispatch & Fulfillment Information:" else "Payment & Fulfillment Instructions:"
        val body = if (data.isPaid) {
            val customNote = escapeHtmlLines(interpolateSlipText(data.packingSlipFooterNote, data)?.takeIf { it.isNotBlank() })
            val baseMsg = "Payment received with thanks via <strong>$paymentMethodName</strong>. This order is prepared for dispatch to the delivery address shown above. If you have any queries, please quote order reference <strong>$safeOrderRef</strong>."
            if (customNote.isNotEmpty()) "$baseMsg<br>$customNote" else baseMsg
        } else {
            escapeHtmlLines(interpolateSlipText(data.sellerPaymentInstructions, data))
                .ifEmpty { "Please send payment with the reference <strong>$safeOrderRef</strong>. Once payment clears, the item will be dispatched via insured post." }
        }
        return """
            <div class="instructions">
                <h3>$heading</h3>
                <p>$body</p>
            </div>
        """.trimIndent()
    }

    private fun buildOrderSlipFooterHtml(
        data: OrderSlipData,
        paymentMethodName: String,
        safeStoreName: String,
        safeOrderRef: String,
        safeBuyerName: String,
        safeSku: String,
        safeSym: String,
        totalFormatted: String,
    ): String = if (!data.isPaid) {
        """
            <div class="remittance-slip">
                <div class="cut-notice">✂ Please detach and enclose this slip with your Cheque or Postal Order payment ✂</div>
                <div class="parties">
                    <div class="party-block">
                        <div><strong>Buyer:</strong> $safeBuyerName</div>
                        <div><strong>Order Ref:</strong> $safeOrderRef</div>
                        <div><strong>Item SKU:</strong> $safeSku</div>
                    </div>
                    <div class="party-block order-meta">
                        <div><strong>Total Enclosed:</strong> $safeSym$totalFormatted</div>
                        <div><strong>Method:</strong> $paymentMethodName</div>
                    </div>
                </div>
            </div>
        """.trimIndent()
    } else {
        """
            <div style="border-top: 1px solid #eee; padding-top: 16px; text-align: center; font-size: 12px; color: #666;">
                Thank you for your order with $safeStoreName! Returns accepted within 10 days of receipt.
            </div>
        """.trimIndent()
    }

    fun generateOrderSlipHtml(data: OrderSlipData): String {
        val totalFormatted = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.totalAmount)
        val priceFormatted = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.effectiveItemsTotal)
        val postageFormatted = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.postageAmount)
        val taxFormatted = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(data.taxAmount)
        val rowsHtml = buildOrderSlipLineItemRowsHtml(data)
        val paymentMethodName = escapeHtml(formatPaymentMethodLabel(data.paymentMethod, data.isPaid))

        val safeStoreName = escapeHtml(data.storeName)
        val safeOrderRef = escapeHtml(data.orderRef)
        val safeDate = escapeHtml(data.date)
        val safeBuyerName = escapeHtml(data.buyerName)
        val safeSku = escapeHtml(data.sku)
        val safeSym = escapeHtml(data.currencySymbol)
        val documentTitle = if (data.isPaid) "ORDER PACKING SLIP & RECEIPT" else "ORDER / HOLD SLIP"
        val instructionsHtml = buildOrderSlipInstructionsHtml(data, paymentMethodName, safeOrderRef)
        val footerHtml = buildOrderSlipFooterHtml(
            data, paymentMethodName, safeStoreName, safeOrderRef, safeBuyerName, safeSku, safeSym, totalFormatted,
        )

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta charset="UTF-8">
                <title>$documentTitle - $safeOrderRef</title>
                <style>
$ORDER_SLIP_CSS
                </style>
            </head>
            <body>
                <div class="slip-container">
                    <div class="header">
                        <div class="brand">
                            <h1>$safeStoreName</h1>
                            ${if (!data.storeTagline.isNullOrBlank()) "<p>${escapeHtml(data.storeTagline)}</p>" else ""}
                        </div>
                        <div class="order-meta">
                            <h2>$documentTitle</h2>
                            <p><strong>Order Ref:</strong> $safeOrderRef</p>
                            <p><strong>Date:</strong> $safeDate</p>
                            ${if (data.isPaid) "<p class=\"status-paid\"><strong>Status:</strong> PAID IN FULL</p>" else "<p><strong>Hold Expires:</strong> ${escapeHtml(data.holdExpiresAt)}</p>"}
                            ${if (!data.deliveryMethod.isNullOrBlank()) "<p><strong>Delivery:</strong> ${escapeHtml(data.deliveryMethod)}</p>" else ""}
                        </div>
                    </div>

                    <div class="parties">
                        <div class="party-block">
                            <div class="party-title">Buyer / Delivery Address</div>
                            <div><strong>$safeBuyerName</strong></div>
                            ${if (!data.buyerEmail.isNullOrBlank()) "<div>Email: ${escapeHtml(data.buyerEmail)}</div>" else ""}
                            ${if (!data.buyerPostalAddress.isNullOrBlank()) "<div>Address:<br>${escapeHtmlLines(data.buyerPostalAddress)}</div>" else ""}
                        </div>
                        <div class="party-block">
                            <div class="party-title">Seller / Remittance Details</div>
                            <div><strong>$safeStoreName</strong></div>
                            ${if (!data.sellerPostalAddress.isNullOrBlank()) "<div>${escapeHtmlLines(data.sellerPostalAddress)}</div>" else ""}
                            <div><strong>Payment Method:</strong> $paymentMethodName</div>
                            ${if (data.isPaid) "<div class=\"status-paid\">Payment Cleared / Paid</div>" else ""}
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
                            <span>$safeSym$priceFormatted</span>
                        </div>
                        <div class="totals-row">
                            <span>Postage & Packaging:</span>
                            <span>$safeSym$postageFormatted</span>
                        </div>
                        ${if (data.showTaxOnSlip) """
                        <div class="totals-row">
                            <span>Tax / VAT${if (!data.taxLabel.isNullOrBlank()) " (${escapeHtml(data.taxLabel)})" else ""}:</span>
                            <span>$safeSym$taxFormatted</span>
                        </div>
                        """.trimIndent() else ""}
                        <div class="totals-row grand-total">
                            <span>Total Due:</span>
                            <span>$safeSym$totalFormatted</span>
                        </div>
                    </div>

                    $instructionsHtml

                    $footerHtml
                </div>
            </body>
            </html>
        """.trimIndent()
    }

    fun generatePickingListHtml(data: OrderSlipData): String {
        val sortedItems = data.effectiveLineItems.sortedBy { it.storageLocation ?: "ZZZ" }
        val safeOrderRef = escapeHtml(data.orderRef)
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta charset="UTF-8">
                <title>Picking List - $safeOrderRef</title>
                <style>
                    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif; margin: 0; padding: 24px; color: #1c1917; font-size: 13px; line-height: 1.4; }
                    .header { display: flex; justify-content: space-between; border-bottom: 2px solid #041E49; padding-bottom: 12px; margin-bottom: 20px; }
                    .store-title { font-size: 20px; font-weight: bold; color: #041E49; }
                    .doc-title { font-size: 14px; font-weight: bold; color: #041E49; text-align: right; }
                    .meta-row { display: flex; justify-content: space-between; margin-bottom: 20px; background: #f8fafc; padding: 12px; border-radius: 6px; }
                    table { width: 100%; border-collapse: collapse; margin-bottom: 30px; }
                    th { background: #f1f5f9; color: #041E49; font-weight: 700; text-align: left; padding: 8px 10px; border-bottom: 2px solid #cbd5e1; font-size: 11px; text-transform: uppercase; }
                    td { padding: 10px 10px; border-bottom: 1px solid #e2e8f0; vertical-align: middle; }
                    .checkbox { width: 16px; height: 16px; border: 1.5px solid #64748b; border-radius: 3px; display: inline-block; }
                    .loc-badge { background: #e0e7ff; color: #3730a3; padding: 3px 8px; border-radius: 4px; font-weight: bold; font-size: 11px; font-family: monospace; }
                    .sign-off { border: 1px dashed #94a3b8; border-radius: 6px; padding: 16px; display: flex; justify-content: space-between; margin-top: 40px; font-size: 12px; }
                    @media print { body { padding: 0; } .meta-row { background: none; border: 1px solid #e2e8f0; } }
                </style>
            </head>
            <body>
                <div class="header">
                    <div>
                        <div class="store-title">${escapeHtml(data.storeName)}</div>
                        <div style="color: #64748b; font-size: 11px;">Warehouse Picking & Fulfillment Sheet</div>
                    </div>
                    <div class="doc-title">
                        ORDER PICKING LIST<br>
                        <span style="font-size: 12px; font-weight: normal; color: #334155;">Ref: <strong>$safeOrderRef</strong></span>
                    </div>
                </div>

                <div class="meta-row">
                    <div><strong>Buyer:</strong> ${escapeHtml(data.buyerName)}</div>
                    <div><strong>Date:</strong> ${escapeHtml(data.date)}</div>
                    <div><strong>Delivery Method:</strong> ${escapeHtml(data.deliveryMethod ?: "Standard Post")}</div>
                    <div><strong>Total Items:</strong> ${sortedItems.size}</div>
                </div>

                <table>
                    <thead>
                        <tr>
                            <th style="width: 30px; text-align: center;">Pick</th>
                            <th style="width: 140px;">Storage Location</th>
                            <th style="width: 110px;">SKU</th>
                            <th>Description</th>
                            <th style="width: 80px;">Grade</th>
                            <th style="width: 40px; text-align: center;">Qty</th>
                        </tr>
                    </thead>
                    <tbody>
                        ${sortedItems.joinToString("\n") { item ->
                            """
                            <tr>
                                <td style="text-align: center;"><span class="checkbox"></span></td>
                                <td><span class="loc-badge">${escapeHtml(item.storageLocation ?: "Not Specified")}</span></td>
                                <td><strong>${escapeHtml(item.sku)}</strong></td>
                                <td>${escapeHtml(item.title)}</td>
                                <td>${escapeHtml(item.conditionGrade ?: "-")}</td>
                                <td style="text-align: center;"><strong>1</strong></td>
                            </tr>
                            """.trimIndent()
                        }}
                    </tbody>
                </table>

                <div class="sign-off">
                    <div>Picked By: __________________________ &nbsp;&nbsp;&nbsp;&nbsp; Date / Time: ________________</div>
                    <div>Inspected & Packed By: __________________________</div>
                </div>
            </body>
            </html>
        """.trimIndent()
    }
}
