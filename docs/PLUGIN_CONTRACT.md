# Omnix BackOffice Plugin Contract

> **Status:** Contract specification, RPC wiring, `BackofficePluginRegistry` (built-in, bundled, and custom user-installed `LOCAL_PLUGIN` persistence), `JvmLocalBackofficePluginRuntime` (including Windows `python3` → `python` / `py -3` fallback), `BackofficePluginHookCoordinator` (all 6 lifecycle hooks wired), Settings → Plugins UI, Reports **Plugins** export menu, and built-in CSV (`report:sales-ledger-csv`), built-in Printable HTML (`report:sales-ledger-html`), and bundled Python (`report:sample-margin-vat-py`) plugins are implemented and verified end-to-end.  
> **Optional future domains:** Fulfillment (`FULFILLMENT_EXPORTER`), Data Exporter (`DATA_EXPORTER`), and `MANUAL` interactive UI triggers.

---

## 1. Design Goals & Ecosystem Consistency

`omnix-backoffice` sits between **Omnix Desktop** (`omnix`) and **Omnix Storefront** (`omnix-storefront`). Its plugin contract deliberately aligns with both:

| Ecosystem Component | Pattern Adopted by BackOffice |
| :--- | :--- |
| **Omnix Desktop** (`CustomTool`, `BuiltInPluginDefinition`, `ToolHook`, `PluginResponse`, `PluginHookCoordinator`) | Manifest-driven bundled/user scripts (`LOCAL_PLUGIN`), JSON over `stdin`/`stdout`, `OMNIX_*` environment variables, `{placeholder}` argument templates, lifecycle hooks (`REPORT_EXPORTER`, `ON_BACKUP_COMPLETED`, etc.), and response fields (`success`, `action`, `displayMessage`, `errorMessage`). |
| **Omnix Storefront** (`PluginRegistry`, `PluginStateDto`, `ConfigFieldSchema`) | Namespaced plugin IDs (`report:*`, `carrier:*`, `export:*`), typed `PluginConfigFieldSchema` (`string`, `number`, `boolean`, `string_array`) for schema-driven Settings UI forms, and explicit config validation. |

### Key BackOffice-Specific Constraints

1. **Engine-Side Execution (KMP & Thin-Client Safe):**  
   `:backoffice-ui` is pure Compose Multiplatform (including remote desktop and iOS/iPad thin clients connected over `RemoteBackofficeEngine`). All plugin discovery, validation, and execution happen behind `BackofficeEngine` in `:backoffice-core` (JVM). The UI only consumes `BackofficePluginDescriptor` metadata, `PluginConfigFieldSchema`, and `BackofficePluginResponse` payloads.
2. **Strict PII & Secret Isolation:**  
   Unlike Omnix Desktop's catalog plugins, BackOffice manages customer addresses, emails, acquisition cost basis, payment/SMTP credentials, and Storefront API keys. Therefore:
   - `LOCAL_PLUGIN` processes are **never** passed the `backoffice.db` file path, Storefront/Pulse API tokens, or payment/SMTP secrets.
   - Input payloads on `stdin` are **capability-filtered JSON snapshots** matching only the `PluginCapability` flags declared by the plugin and approved by the user.
3. **Core Integrity Boundary:**  
   Immutable SKU minting, order state transitions, warehouse write-back, sync orchestration, and `.omnixbak` backup/restore remain strictly in `:backoffice-core` and are not pluggable.

---

## 2. Module Boundaries

- **`:backoffice-contract`** (`org.edranor.omnix.backoffice.plugins`):  
  Pure KMP serializable contract models (`BackofficePluginHook`, `BackofficePluginRuntime`, `PluginCapability`, `BackofficePluginDescriptor`, `BackofficePluginRequest`, `BackofficePluginResponse`, `BackofficePluginConfigUpdate`, `BackofficePluginExecutionRequest`), `BackofficePluginPort` (part of `BackofficeEngine`), and `RemoteBackofficeEngine` RPC client bindings.
- **`:backoffice-core`** (`org.edranor.omnix.backoffice.plugins` & `server/BackofficeEngineRpcRoutes.kt`):  
  `BuiltInBackofficePlugin` SPI for in-process JVM plugins, `BackofficePluginRegistry`, `JvmLocalBackofficePluginRuntime`, `BackofficePluginHookCoordinator`, built-in report plugins (`SalesLedgerCsvReportPlugin`, `SalesLedgerHtmlReportPlugin`), and `BackofficeEngineRpcRoutes` dispatch for `BackofficePluginPort`.
- **`:backoffice-ui`**:  
  Schema-driven Settings → Plugins UI (`BackofficePluginsSection`, `AddCustomPluginDialog`) and Reports **Plugins** export menu (`ReportsViewModel`).

---

## 3. Contract Data Models

### 3.1 Hooks (`BackofficePluginHook`)

| Hook | Mode | Purpose |
| :--- | :--- | :--- |
| `REPORT_EXPORTER` | Interactive | Export filtered sales/profit/VAT ledger (CSV, XLSX, Xero, HMRC, PDF, HTML, etc.). |
| `FULFILLMENT_EXPORTER` | Interactive | Export selected orders for carrier dispatch (Royal Mail Click & Drop, Pirate Ship, DHL, CN22/CN23). |
| `DATA_EXPORTER` | Interactive | Custom shop, catalog, or accounting archive exports. |
| `MANUAL` | Interactive | User-triggered toolbar/context action on selected orders, listings, or reports. |
| `ON_ORDER_CREATED` | Lifecycle (async) | Triggered when a new order is recorded/pulled. |
| `ON_ORDER_PAID` | Lifecycle (async) | Triggered when an order transitions to paid. |
| `ON_ORDER_DISPATCHED` | Lifecycle (async) | Triggered when an order is marked dispatched. |
| `ON_REPORT_COMPLETED` | Lifecycle (async) | Triggered after a report export completes. |
| `ON_BACKUP_COMPLETED` | Lifecycle (async) | Triggered after a local or off-PC backup snapshot completes. |
| `ON_SYNC_COMPLETED` | Lifecycle (async) | Triggered after a Storefront sync cycle completes. |

### 3.2 Runtimes (`BackofficePluginRuntime`)

- `BUILT_IN` — In-process Kotlin implementation registered in `:backoffice-core` (`BuiltInBackofficePlugin`).
- `LOCAL_PLUGIN` — External executable or script (Python, Node.js, shell, native binary) invoked via JSON `stdin`/`stdout` IPC on the engine/daemon host.

### 3.3 Capabilities (`PluginCapability`)

Plugins declare the minimum set of capabilities they require; the engine enforces these both when constructing `BackofficePluginRequest.payload` and when applying any mutations from `BackofficePluginResponse`:

| Capability | Effect |
| :--- | :--- |
| `READ_SALES_LEDGER` | Receives anonymized sales line items (date, order number, SKU, title, category, country, sale price, postage, tax, currency). |
| `READ_COST_BASIS` | Includes `purchaseCost`, `grossProfit`, `marginPercent`, and `marginSchemeVat` on line items. |
| `READ_CUSTOMER_PII` | Includes `customerName`, `customerEmail`, and postal shipping address fields. |
| `READ_LISTINGS` | Receives BackOffice catalog listings and statuses. |
| `WRITE_ORDER_METADATA` | Permitted to return constrained `trackingUpdates` (`orderId -> trackingNumber`) or `orderNotes` (`orderId -> note`) in `BackofficePluginResponse`. |

### 3.4 Descriptor (`BackofficePluginDescriptor`)

Unified metadata for both `BUILT_IN` and `LOCAL_PLUGIN` entries (compatible with bundled `manifest.json` files):

```json
{
  "id": "report:de-margin-vat-csv",
  "name": "German § 25a UStG Margin VAT (CSV)",
  "description": "Exports sales ledger formatted for German Differenzbesteuerung.",
  "version": "1.0.0",
  "runtime": "LOCAL_PLUGIN",
  "hook": "REPORT_EXPORTER",
  "capabilities": ["READ_SALES_LEDGER", "READ_COST_BASIS"],
  "isEnabled": false,
  "isBundled": true,
  "executable": "python3",
  "arguments": "{plugin_dir}/de_margin_vat.py",
  "outputExtension": ".csv",
  "outputMimeType": "text/csv",
  "files": ["de_margin_vat.py"],
  "configSchema": [
    {
      "key": "vatRatePercent",
      "label": "VAT Rate (%)",
      "type": "number",
      "required": true,
      "defaultValue": 19.0
    }
  ],
  "config": {
    "vatRatePercent": 19.0
  }
}
```

---

## 4. `LOCAL_PLUGIN` Wire Protocol (JSON `stdin` / `stdout`)

### 4.1 Request (`stdin`)

The engine writes a single UTF-8 JSON object (`BackofficePluginRequest`) to the process `stdin` and closes `stdin`:

```json
{
  "protocolVersion": 1,
  "pluginId": "report:de-margin-vat-csv",
  "hook": "REPORT_EXPORTER",
  "config": { "vatRatePercent": 19.0 },
  "parameters": {
    "datePreset": "THIS_YEAR",
    "startDate": "2026-01-01",
    "endDate": "2026-12-31"
  },
  "storeName": "Omnix BackOffice",
  "currency": "EUR",
  "outputPath": null,
  "payload": {
    "lineItems": [
      {
        "date": "2026-04-12",
        "orderNumber": "ORD-1042",
        "sku": "COIN-10012",
        "itemTitle": "1901 Silver Florin",
        "categoryName": "Coins",
        "countryName": "United Kingdom",
        "salePrice": 120.0,
        "purchaseCost": 60.0,
        "allocatedPostage": 4.0,
        "allocatedTax": 0.0,
        "currency": "EUR"
      }
    ]
  }
}
```

### 4.2 Response (`stdout`)

The process writes a single UTF-8 JSON object (`BackofficePluginResponse`) to `stdout` and exits with code `0` on success (non-zero on failure; `stderr` is captured for diagnostics):

```json
{
  "success": true,
  "action": "WRITE_FILE",
  "suggestedFileName": "margin_vat_eur_2026.csv",
  "mimeType": "text/csv",
  "outputContentText": "Date,Order,SKU,Title,Cost,Sale,Margin,VAT\n...",
  "displayMessage": "Exported 1 line item."
}
```

Supported standard `action` values (`BackofficePluginActions`):
- `WRITE_FILE` — Plugin produced a file (`outputContentText`, `outputContentBase64`, or `outputFilePath`). Inline text/base64 is preferred so remote thin clients (`RemoteBackofficeEngine`) can download and save the output locally.
- `DISPLAY_TABLE` — Plugin returned tabular preview data (`previewColumns` + `previewRows`).
- `UPDATE_ORDER_METADATA` — Plugin returned `trackingUpdates` and/or `orderNotes` (applied only when `WRITE_ORDER_METADATA` is granted).
- `NOOP` — Lifecycle hook completed without client-visible output.

> **Remote Daemon Path Safety:** When `executeBackofficePlugin` is invoked over `/api/v1/engine/rpc` from a remote thin client, the daemon strips any client-supplied `outputPath` (`outputPath = null`) to prevent host path traversal. Interactive exporter plugins should return `outputContentText` or `outputContentBase64` + `suggestedFileName`, which the client writes to its configured `default_report_export_dir` (defaulting to `~/Documents/Omnix/Reports`) or a user-selected Save-As target.

### 4.3 Environment Variables & Argument Placeholders

Consistent with Omnix Desktop's `PluginHookCoordinator`:
- **Environment variables:** `OMNIX_EVENT_NAME`, `OMNIX_HOOK_NAME`, `OMNIX_PLUGIN_ID`, `OMNIX_PLUGIN_DIR`, `OMNIX_OUTPUT_PATH` (when provided).
- **Argument placeholders:** `{event}`, `{event_name}`, `{hook}`, `{hook_name}`, `{plugin_id}`, `{plugin_dir}`, `{output_path}`.
- **Sanitization:** Engine runtime strips sensitive `OMNIX_API_TOKEN`, `OMNIX_STOREFRONT_TOKEN`, and `OMNIX_REMOTE_TOKEN` from child process environments and enforces execution timeouts and output size caps.

---

## 5. Engine Port & JSON-RPC Methods

`BackofficePluginPort` is mixed into `BackofficeEngine` in `:backoffice-contract` with safe default implementations so non-plugin engines/test fakes continue working unchanged:

| Method | JSON-RPC `method` | Description |
| :--- | :--- | :--- |
| `getBackofficePlugins()` | `getBackofficePlugins` | Lists all registered built-in and local BackOffice plugins. |
| `saveBackofficePluginConfig(update)` | `saveBackofficePluginConfig` | Enables/disables a plugin and/or updates its validated JSON config. |
| `registerCustomBackofficePlugin(descriptor)` | `registerCustomBackofficePlugin` | Registers or updates a user-defined `LOCAL_PLUGIN` descriptor. |
| `removeCustomBackofficePlugin(pluginId)` | `removeCustomBackofficePlugin` | Removes a user-defined `LOCAL_PLUGIN` (built-in plugins cannot be deleted). |
| `executeBackofficePlugin(request)` | `executeBackofficePlugin` | Executes an enabled plugin on the engine host and returns `BackofficePluginResponse`. |

---

## 6. Example `REPORT_EXPORTER` Script (Python)

```python
#!/usr/bin/env python3
import csv
import io
import json
import sys

def main():
    req = json.loads(sys.stdin.read())
    rows = req.get("payload", {}).get("lineItems", [])
    vat_rate = float(req.get("config", {}).get("vatRatePercent", 19.0))

    buf = io.StringIO()
    writer = csv.writer(buf)
    writer.writerow(["Date", "Order", "SKU", "Title", "Cost", "Sale", "Margin", "VAT"])
    for row in rows:
        cost = float(row.get("purchaseCost") or 0.0)
        sale = float(row.get("salePrice") or 0.0)
        margin = max(0.0, sale - cost)
        vat = round(margin * vat_rate / (100.0 + vat_rate), 2)
        writer.writerow([
            row.get("date", ""),
            row.get("orderNumber", ""),
            row.get("sku", ""),
            row.get("itemTitle", ""),
            f"{cost:.2f}",
            f"{sale:.2f}",
            f"{margin:.2f}",
            f"{vat:.2f}",
        ])

    print(json.dumps({
        "success": True,
        "action": "WRITE_FILE",
        "suggestedFileName": f"margin_vat_{req.get('currency', 'EUR').lower()}.csv",
        "mimeType": "text/csv",
        "outputContentText": buf.getvalue(),
        "displayMessage": f"Exported {len(rows)} line item(s).",
    }))

if __name__ == "__main__":
    main()
```

---

## 7. Implementation Status

1. **Stage 1 (Complete):** Contract documentation (`docs/PLUGIN_CONTRACT.md`), `:backoffice-contract` models, `BackofficePluginPort`, `BuiltInBackofficePlugin` SPI in `:backoffice-core`, and JSON-RPC wiring across `RemoteBackofficeEngine` and `BackofficeEngineRpcRoutes`.
2. **Stage 2 (Complete):** `BackofficePluginRegistry`, `JvmLocalBackofficePluginRuntime` (capability-filtered JSON snapshots, sanitized `ProcessBuilder`, Windows `python3` → `python` / `py -3` fallback), `BackofficePluginHookCoordinator` (all 6 lifecycle hooks wired), and persistence in `backoffice.db`.
3. **Stage 3 (Complete):** Schema-driven Settings → Plugins UI (`BackofficePluginsSection`, `AddCustomPluginDialog`), Reports **Plugins** menu, built-in CSV (`report:sales-ledger-csv`) and Printable HTML (`report:sales-ledger-html`) plugins, and bundled Python (`report:sample-margin-vat-py`) sample plugin.
4. **Optional Future Extensions:** Interactive UI triggers for `FULFILLMENT_EXPORTER`, `DATA_EXPORTER`, and `MANUAL` hooks.
