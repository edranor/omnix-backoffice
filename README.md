# Omnix BackOffice (`omnix-backoffice`)

**Commercial Operations, Immutable SKU Authority, Fulfillment, Accounting & Storefront CMS Desk for the Omnix Ecosystem**

`omnix-backoffice` is a Kotlin & Compose Multiplatform desktop application (plus optional headless `--daemon` background tray service) that bridges the offline **Omnix Desktop** SQLite catalog (`~/Documents/Omnix/Data/Databases`) with the public **Omnix Storefront** (`omnix-storefront`) and **Omnix Pulse** mobile monitor (`omnix-pulse`).

---

## Architecture & Key Capabilities

### 1. Dual SQLite Architecture & PII Isolation
- **BackOffice Commercial DB (`backoffice.db`):** Stored in the user application data directory (`~/.omnix-backoffice/backoffice.db` on Linux, `~/Library/Application Support/OmnixBackOffice/backoffice.db` on macOS, `%APPDATA%\OmnixBackOffice\backoffice.db` on Windows). Contains 9 SQLDelight tables (`listing_record`, `reservation_hold`, `sync_cursor`, `holding_queue`, `audit_log`, `backoffice_setting`, `storefront_customer`, `storefront_order`, `storefront_cms_asset`, plus `sku_counter`).
  - **Immutable SKU Trigger (`trg_prevent_sku_mutation`):** SQLite trigger blocks modifying a listing SKU once assigned; sequential human-readable SKUs are minted by `SkuGenerator` (`COIN-10001`, `NOTE-10001`, `STMP-10001`, `CARD-10001`, `ITEM-10001`).
- **Omnix Warehouse SQLite Gateway (`SqliteWarehouseGateway.jvm.kt`):**
  - Reads `.db`/`.sqlite`/`.sqlite3` databases from the configured Omnix Databases folder in WAL mode (`busy_timeout = 5000`), supporting both single-database and multi-database folder scanning (`<dbKey>::<itemId>` ID namespacing).
  - Respects `selling.enabled` in `omnix_settings`, prioritizes specimen photographs (`inventory_image`) with `reference_item_image` fallback when configured, and writes back `sale_status`, `sold_price`, and `sold_date` when items are held or sold.
- **GDPR / PII Boundary:** Collector names, emails, addresses, and payment/order histories live exclusively in `backoffice.db` and `omnix-storefront`, never in catalog reference exports.

### 2. Always-On Sync Orchestrator, Local IPC Server (`:8090`) & Background Daemon
- **Local Single-Instance & Omnix IPC Server (`BackofficeLocalApiServer.kt`):** Listens on `127.0.0.1:8090`:
  - `GET /api/v1/local/status`
  - `POST /api/v1/local/show-window` (focuses existing instance from tray/CLI or Omnix Desktop)
  - `POST /api/v1/local/sync-now`
  - `POST /api/v1/local/stage-items`
- **Daemon & OS Login Autostart (`Main.kt`, `AutostartManager.jvm.kt`):** Supports `--daemon` / `--minimized` system tray operation with desktop notifications and autostart registration on Linux (`~/.config/autostart/omnix-backoffice.desktop`), macOS (`~/Library/LaunchAgents/org.edranor.omnix.backoffice.plist`), and Windows (`HKCU\...\Run\OmnixBackOffice`).
- **Real-Time Sync (`StorefrontSyncOrchestrator.kt`):** Combines SSE wakeups (`GET /api/v1/sync/stream`) and periodic polling, drains offline `holding_queue` entries, pulls/acknowledges `sync_events`, mirrors Storefront orders/customers/CMS assets locally, auto-publishes staged warehouse items, detects warehouse edits via SHA-256 revision hashing, and reports parity + backup age via `POST /api/v1/sync/heartbeat`.

### 3. Seven Top-Level Workspaces (`App.kt`)
1. **Dashboard (`DashboardScreen.kt`):** Operational KPIs, action queues, recent sync audit feed, and quick-sync trigger.
2. **Listings (`ListingsManagerScreen.kt`, `BulkPublishDialog.kt`):**
   - **3 Tabs:** `Active Listings`, optional `Sold & Archive` (configurable 30d/60d/90d/1y/All Time retention + relisting), and `Exceptions & Unpublished` (`FOR_SALE_STAGED`, `FOR_SALE_INVALID`, OFAC restricted).
   - **Batch Publish:** Pre-checks SHA-256 image hashes via `/api/v1/images/check`, enforces **OFAC Restricted Jurisdiction** checks (`JurisdictionPolicy.kt`), and publishes atomically via `POST /api/v1/listings/batch`.
3. **Orders / Fulfillment (`FulfillmentScreen.kt`, `OrderSlipGenerator.kt`, `PdfOrderSlipPrinter.jvm.kt`):**
   - **2 Tabs:** `Buyer Enquiries` (templated replies, hold conversion, dismiss) and `Orders & Holds` (`Action Needed`, `Ready to Ship`, `Awaiting Payment`, `Dispatched`, `Active Holds`, `All`).
   - Confirm payments, dispatch with tracking numbers & notification emails, manage reservation holds, send Commercial Invoices, and print **A4 Packing Slips**, **A4 Commercial Invoices**, **4"×6" Shipping Labels**, and cabinet-sorted **Single / Batch Picking Lists** via Apache PDFBox.
4. **Customers (`CustomersScreen.kt`):** Inspect verified collector accounts, saved postal addresses & order histories, approve/revoke **Pay by Invoice** access, block/unblock accounts, edit notes, and trigger password resets.
5. **Storefront CMS (`StorefrontCmsScreen.kt`):** Configure store branding, logo, 8 theme presets + custom hex accent, Markdown pages (`About`, `Terms & Guarantee`, `Contact`), shipping rates, price bands, AES-encrypted payment gateways (PayPal/Stripe/Invoice), encrypted SMTP relay, and live test email diagnostics.
6. **Reports (`ReportsScreen.kt`):** Sales & Profit Ledger with date range filtering, cost basis vs gross revenue, net profit, UK/EU Margin Scheme VAT calculation, category/channel summaries, CSV export, and printable HTML reports.
7. **Settings (`AuditAndSettingsScreen.kt` — 6 Tabs):**
   - **Connectivity:** Storefront URL & API key, **API Key Rotation** (`omnix_sk_...` & `omnix_pk_...`), **Pair Omnix Pulse App** (`QrCodeGenerator.jvm.kt` ZXing QR encoding `omnixpulse://pair?...`), Omnix Warehouse DB folder picker, background autostart daemon toggle, WAL-safe `VACUUM INTO` manual/scheduled auto-backups + `ATTACH DATABASE` verified live restore, **Rebuild Storefront from Local Master**, **External & Legacy Data Import (OCF)** (`omnix_common_v1` / `omnix_catalog_v1`), **Open Shop Data Export (OCF & CSV)** (`ShopDataExporter.kt`), and guarded Storefront tracking reset.
   - **Channels & Plugins:** Adapter capability inspection and live Storefront Shipping (`shipping:flat-rate`) / Tax (`tax:noop`, `tax:fixed-rate`) configuration.
   - **Policies:** Allow £0.00 listings, Minimum Order/Basket Value, Sold & Archive retention window, and OFAC jurisdiction policy view.
   - **Printers:** `VIEWER` vs `DIRECT` OS/CUPS printer routing + test prints for A4 Documents, A4 Invoices, and 4"×6" Thermal Labels.
   - **Templates:** Live template editors & previews for 4"×6" Shipping Labels, A4 Packing Slips, A4 Commercial Invoices, and Transactional/Reply Emails.
   - **Sync Check (`DriftAuditorTab`):** Detects and resolves `PRICE_DRIFT`, `ORPHAN_LISTING`, and `GHOST_HOLD` across Storefront and Warehouse.
- **Persistent Footer (`HealthIndicatorBar.kt`):** Live Storefront health & latency pill and expandable `StorefrontPulseDrawer`.

---

## Project Structure

- `/desktopApp` — Compose Desktop JVM entry point, System Tray integration, single-instance lock, and native packaging configuration (`mainClass = "org.edranor.omnix.backoffice.MainKt"`).
- `/shared` — Koin DI, SQLDelight database (`BackofficeDatabase.sq`), `SqliteWarehouseGateway`, `StorefrontApiClient`, `StorefrontSyncOrchestrator`, `PdfOrderSlipPrinter`, `ShopDataExporter`, and all Compose Multiplatform UI screens/ViewModels.

---

## Running, Packaging & Testing

```bash
# Run Omnix BackOffice desktop UI
./gradlew :desktopApp:run

# Run minimized in background system tray (--daemon)
./gradlew :desktopApp:run --args="--daemon"

# Package native OS installer (.deb, .dmg, or .msi)
./gradlew :desktopApp:packageDistributionForCurrentOS

# Run unit and warehouse gateway tests
./gradlew :shared:jvmTest
```
