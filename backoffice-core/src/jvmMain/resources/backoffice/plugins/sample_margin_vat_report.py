#!/usr/bin/env python3
# Copyright (C) 2026 Robert Scott
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.

"""
Omnix BackOffice Sample Report Exporter Plugin (Python)

Reads a BackofficePluginRequest JSON object from stdin, computes positive profit
margin and inclusive Margin Scheme VAT using `config.vatRatePercent`, and writes
a BackofficePluginResponse JSON object to stdout.
"""
import csv
import io
import json
import sys


def escape_formula(value):
    text = "" if value is None else str(value)
    if text and text[0] in ("=", "+", "-", "@", "\t", "\r"):
        try:
            float(text.strip())
        except ValueError:
            return "'" + text
    return text


def main():
    raw_input = sys.stdin.read().strip()
    if not raw_input:
        print(json.dumps({"success": False, "errorMessage": "No JSON input received on stdin."}))
        sys.exit(1)

    try:
        req = json.loads(raw_input)
        config = req.get("config") or {}
        params = req.get("parameters") or {}
        payload = req.get("payload") or {}
        rows = payload.get("lineItems") or []

        vat_rate = float(config.get("vatRatePercent", 20.0))
        if vat_rate < 0.0 or vat_rate > 100.0:
            print(json.dumps({"success": False, "errorMessage": f"Invalid vatRatePercent: {vat_rate}"}))
            sys.exit(1)

        currency = str(req.get("currency") or "GBP").upper()
        date_slug = str(params.get("dateSlug") or "export")

        buf = io.StringIO()
        writer = csv.writer(buf, lineterminator="\n")
        headers = ["Date", "Order #", "SKU", "Item Title", "Cost Price", "Sale Price", "Profit Margin", f"Margin VAT ({vat_rate:.1f}%)"]
        writer.writerow(headers)

        preview_rows = []
        for item in rows:
            sale = float(item.get("salePrice") or 0.0)
            raw_cost = item.get("purchaseCost")
            cost = float(raw_cost) if raw_cost is not None else 0.0
            margin = max(0.0, sale - cost) if raw_cost is not None else 0.0
            vat = round(margin * vat_rate / (100.0 + vat_rate), 2) if margin > 0.0 and vat_rate > 0.0 else 0.0

            row_vals = [
                escape_formula(item.get("date", "")),
                escape_formula(item.get("orderNumber", "")),
                escape_formula(item.get("sku", "")),
                escape_formula(item.get("itemTitle", "")),
                f"{cost:.2f}",
                f"{sale:.2f}",
                f"{margin:.2f}",
                f"{vat:.2f}",
            ]
            writer.writerow(row_vals)
            if len(preview_rows) < 20:
                preview_rows.append(row_vals)

        response = {
            "success": True,
            "action": "WRITE_FILE",
            "suggestedFileName": f"omnix_margin_vat_{currency.lower()}_{date_slug}.csv",
            "mimeType": "text/csv",
            "outputContentText": buf.getvalue(),
            "previewColumns": headers,
            "previewRows": preview_rows,
            "displayMessage": f"Exported {len(rows)} line item(s) via Python Margin VAT plugin ({vat_rate:.1f}%).",
        }
        print(json.dumps(response))
        sys.exit(0)
    except Exception as exc:
        print(json.dumps({"success": False, "errorMessage": str(exc)}))
        sys.exit(1)


if __name__ == "__main__":
    main()
