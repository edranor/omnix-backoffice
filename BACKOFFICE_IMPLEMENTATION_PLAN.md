# Omnix BackOffice (`omnix-backoffice`): Architecture & Implementation Plan

**Status:** Approved Implementation Specification (Final Review Complete)  
**Date:** November 2026  
**Target Platforms:**  
- **Desktop (Service + Interactive GUI):** Windows (`.msi`), Linux (`.deb`), macOS (`.dmg`) (`jvmMain`)  
- **Tablet / Remote Console (Interactive GUI Ready):** iPad (`iosArm64` / `iosSimulatorArm64` via pure KMP `commonMain`)  
**Target Stack:** Kotlin Multiplatform, Compose Multiplatform (Material 3), SQLDelight (SQLite WAL), Ktor (Client in `commonMain`, Embedded Server in `jvmMain`), Kotlinx Serialization, Koin DI  
**Companion Projects:**  
- **Warehouse & Collector Catalog:** [`omnix`](../omnix)  
- **Public Web Showcase & Marketplace Gateway:** [`omnix-storefront`](../omnix-storefront)

---

## 1. Executive Summary & Ecosystem Architecture

The Omnix commerce ecosystem separates **Collection & Warehouse Management** (`Omnix`), **Commercial Authority & Back-Office Operations** (`Omnix BackOffice`), and **24/7 Public Web & Marketplace Syndication** (`Omnix Storefront`) into three cohesive components with zero UI bloat and zero workflow friction.

### Core Architectural Principles

1. **Minimal "Selling" Client in `Omnix` (Zero Bloat, Hidden Until Configured):**
   - **Omnix Desktop (`omnix`)** is the primary—and for pure collectors, the *only*—application. In a commerce context, `Omnix` plays the role of the **Inventory and Warehouse**.
   - If no BackOffice connection is configured in `Omnix | Settings -> Selling`, all selling tabs, badges, and actions are **100% hidden**.
   - When configured, the collector/seller stays right inside `Omnix` for day-to-day cataloging and listing:
     1. Open a coin/stamp in `Omnix` (e.g., an EF45 1902 Sovereign).
     2. Switch to the **Selling** tab in the item editor, confirm price/channel, and click **Publish** (or **Update**).
     3. `Omnix` dispatches the item payload and SHA-256 images over the standard REST API to `Omnix BackOffice` (or any API-compatible back-office service) for SKU assignment and activation.
   - All website CMS and back-office clutter (Store Identity, Logo/Banner uploads, Theme Presets, `/about`, `/terms`, `/contact` Markdown editors, Price Bands, and Remote Orphan Maintenance) is **removed from `Omnix`** and lives exclusively in `Omnix BackOffice`.

2. **`Omnix BackOffice` as Sole Commercial Authority (Background Service + On-Demand GUI):**
   - **Sole Authority for SKUs & Listing Activation:** `Omnix BackOffice` is the single authority that assigns sequential category SKUs (`COIN-10001`, `NOTE-10002`), enforces OFAC/sanctions jurisdiction routing (`DIRECT` vs `EBAY`), activates listings on `omnix-storefront` / eBay / Colnect, and reconciles sales and inquiries.
   - **Always-On Background Service (`--daemon` / System Tray on Windows, Linux, macOS):**
     - Runs a lightweight local Ktor HTTP server (default `http://127.0.0.1:8090`) and background sync worker without keeping a heavy GUI window open.
     - Immediately accepts **Publish / Update / Withdraw** requests from `Omnix`, assigns SKUs, uploads missing SHA-256 images to `omnix-storefront`, activates the listing, and returns the live result to `Omnix`.
     - Continuously polls `omnix-storefront` (`/api/v1/sync/updates` & `/api/v1/queue`), draining any remotely queued listings and reconciling `ITEM_SOLD` events back into `omnix.db`.
   - **On-Demand Interactive GUI (Windows, Linux, macOS, and iPad-Ready):**
     - Opened only when the seller wants to carry out interactive back-office tasks: replying to **Buyer Inquiries**, managing **Offline Orders & Specimen Reservations (`RESERVED`)**, printing **Postal Order Slips / Invoices**, editing **Storefront CMS & Price Bands**, or running **Bulk Merchandising & Audits**.

3. **Three-Level Resilient Publish Cascade (`Primary BackOffice` $\rightarrow$ `Alternate Website Queue` $\rightarrow$ `Local Outbox`):**
   - In `Omnix | Settings -> Selling`, the user configures:
     - **Primary BackOffice URL:** e.g. `http://127.0.0.1:8090` (or LAN IP of the BackOffice service).
     - **Alternate Publish Queue URL (Optional):** e.g. `https://coins.example.co.uk` (`omnix-storefront` holding queue).
   - If the user clicks **Publish** in `Omnix` while away from their home BackOffice service (e.g., on a laptop at a coin fair, or if the local service is stopped):
     1. `Omnix` attempts the **Primary BackOffice URL** first.
     2. If unreachable, `Omnix` automatically fails over to the **Alternate Publish Queue URL** on `omnix-storefront`, which stores the payload + SHA-256 images in a server-side holding queue (`status = 'QUEUED'`).
     3. If completely offline (no internet), `Omnix` marks the item `QUEUED` in its local outbox and flushes it automatically when connectivity returns.
     4. When the **Omnix BackOffice Service** is running, it automatically pulls all `QUEUED` items from the website holding queue, assigns their official SKUs, and activates them!

```mermaid
flowchart TD
    subgraph OmnixClient ["1. Omnix (Catalog & Warehouse)"]
        Editor["Item Editor -> 'Selling' Tab\n(Confirm Price/Channel -> Click Publish)"]
        Settings["Settings -> Selling\n• Primary BackOffice URL (127.0.0.1:8090)\n• Alternate Publish Queue URL (Website)\n• Bearer Token & Sync Interval"]
    end

    subgraph BackOffice ["2. Omnix BackOffice (Sole Activation & SKU Authority)"]
        direction TB
        Daemon["Background Service / Tray Daemon (Win / Linux / macOS)\n• Local Ktor API Server (:8090)\n• Drains Website Holding Queue (/api/v1/queue)\n• Assigns Sequential SKUs (COIN-10001)\n• Enforces OFAC & Image Hygiene Rules\n• Activates Listings on Storefront / eBay / Colnect\n• Polls Sync Events & Reconciles SOLD to omnix.db"]
        BODB[("backoffice.db\n(Listings, SKUs, Inquiries,\nReservations, Sync Log)")]
        GUI["On-Demand Interactive GUI (Desktop & iPad KMP)\n• Buyer Inquiries Inbox\n• Reservations & Printable Postal Slips\n• Storefront CMS (About, Terms, Contact, Price Bands)\n• Bulk Merchandising & Remote Drift Audit"]
        
        Daemon <--> BODB
        GUI <--> Daemon
        GUI <--> BODB
    end

    subgraph Storefront ["3. Omnix Storefront (24/7 Edge Gateway)"]
        Queue["Holding Queue (/api/v1/queue)\n(Holds QUEUED items when BackOffice is offline)"]
        LiveAPI["Live Listings & CMS (/api/v1/listings, /storefront)\n+ Adapters (Showcase, eBay, Colnect)"]
        SyncQ["Sync Event Stream (/api/v1/sync/updates)\n(ITEM_SOLD, ITEM_RESERVED, INQUIRY_RECEIVED)"]
    end

    Editor -->|"1a. Primary: POST to BackOffice (:8090)"| Daemon
    Editor -.->|"1b. Fallback (if BO offline):\nPOST to Website Holding Queue"| Queue
    Queue -->|"2. BackOffice Service pulls QUEUED items"| Daemon
    Daemon -->|"3. Assign SKU & Activate Listing"| LiveAPI
    SyncQ -->|"4. Pull Events & Ack Cursor"| Daemon
```

---

## 2. Cross-Platform & Multiplatform Strategy (Windows, Linux, macOS, and iPad)

### A. Strict KMP Source Set Boundary (`commonMain` vs. `jvmMain` / `iosMain`)

To ensure `Omnix BackOffice` runs natively on **Windows, Linux, and macOS** while keeping **iPad (`iosMain`)** support 100% unlocked as a remote interactive BackOffice console:

| Layer / Capability | `shared/src/commonMain` (Desktop + iPad) | `shared/src/jvmMain` (Windows, Linux, macOS) | `shared/src/iosMain` (Future iPad Target) |
| :--- | :--- | :--- | :--- |
| **UI & Presentation** | All Compose Multiplatform screens (`Dashboard`, `Listings`, `Fulfillment`, `Storefront CMS`, `Audit & Settings`) + ViewModels | Desktop `Window`, `Tray` icon, keyboard shortcuts | iPad full-screen `ComposeUIViewController` |
| **HTTP Networking** | `Ktor Client` (`StorefrontApiClient`, `BackofficePeerClient`) | `ktor-client-okhttp` + **Embedded `Ktor Server` (`:8090` Daemon)** | `ktor-client-darwin` (connects to Desktop BackOffice Daemon or Storefront API) |
| **Database** | `SQLDelight` queries & repositories (`BackofficeDatabase.sq`) | `sqlite-driver` (`backoffice.db` + `WarehouseConnector` to `omnix.db` in WAL mode) | `native-driver` (local cache synced with Desktop BackOffice) |
| **OS Service / Autostart** | `expect interface BackgroundServiceController` | `actual` implementations for Windows Registry, macOS `LaunchAgents`, and Linux XDG Autostart | No-op (`supportsBackgroundDaemon = false`) |
| **Postal Order Slip / Invoice Output** | Multiplatform HTML/Markdown printable slip builder (`OrderSlipGenerator`) | Native PDF generation (`Apache PDFBox`) + Desktop print/browser trigger | Native iOS `UIPrintInteractionController` / Share Sheet |

### B. Cross-Platform Desktop Service & Login Autostart (`Windows`, `Linux`, `macOS`)

`Omnix BackOffice` on Desktop requires **zero administrator/root privileges** to run as a background service:

1. **CLI & Lifecycle Modes (`desktopApp/src/main/kotlin/org/edranor/omnix/backoffice/Main.kt`):**
   - **Normal Launch (No args):** Starts the background Ktor server (`:8090`) and `StorefrontSyncOrchestrator`, places the icon in the OS System Tray / Menu Bar, and opens the main Compose Desktop window.
   - **Daemon Launch (`--daemon` or `--minimized`):** Starts the background Ktor server (`:8090`), `backoffice.db`, and `StorefrontSyncOrchestrator` **without creating the Compose Desktop window** (`isWindowVisible = false`). Memory footprint remains minimal until the user clicks *"Open Omnix BackOffice"* from the tray icon or launches the app again.
   - **Single-Instance Activation:** If the user launches `Omnix BackOffice` while the `--daemon` process is already listening on `:8090`, the new invocation simply sends `POST http://127.0.0.1:8090/api/v1/local/show-window` to focus/open the existing process's GUI window and exits cleanly.
2. **User-Space Login Autostart (`AutostartManager.jvm.kt`):**
   - Controlled by a toggle in BackOffice Settings (*"Start BackOffice background service automatically at login"*):
     - **Linux:** Creates/removes `~/.config/autostart/omnix-backoffice.desktop` (`Exec=<app-path> --daemon`).
     - **macOS:** Creates/removes `~/Library/LaunchAgents/org.edranor.omnix.backoffice.plist` (`ProgramArguments = [<app-path>, "--daemon"]`, `RunAtLoad = true`).
     - **Windows:** Creates/removes the `OmnixBackOffice` value under `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` (`"<app-path>\omnix-backoffice.exe" --daemon`).

---

## 3. Database Architecture (`backoffice.db` + `omnix.db`)

### A. What Lives in `omnix.db` vs. `backoffice.db`

1. **`omnix.db` (Owned by `Omnix` Warehouse):**
   - Core collector tables (`reference_item`, `inventory_item`, `inventory_item_financial`, `inventory_item_certification`, `inventory_item_image`, `images`, `inventory_item_note`).
   - Minimal `inventory_item_storefront` tracking row so `Omnix`'s **Selling** tab can display the item's current status badge (`QUEUED`, `ACTIVE`, `RESERVED`, `SOLD`, `ERROR`), SKU, asking price, and live links without needing to query `backoffice.db` directly when on a separate machine.
2. **`backoffice.db` (Owned by `Omnix BackOffice`):**
   - Complete commercial, SKU sequence, inquiry inbox, reservation hold, and audit state (`BackofficeDatabase.sq`).

### B. `BackofficeDatabase.sq` Schema (`backoffice.db`)

```sql
-- 1. Master Storefront Listings & Immutable Specimen SKU Registry
CREATE TABLE IF NOT EXISTS storefront_listing (
    inventory_item_id TEXT PRIMARY KEY,    -- Bound 1-to-1 to a specific physical copy (inventory_item), NOT reference_item
    storefront_listing_id TEXT,            -- Remote ULID assigned by omnix-storefront (lst_01J9...)
    sku TEXT UNIQUE NOT NULL,              -- Immutable sequential SKU permanently bound to this inventory_item_id (e.g. COIN-10001)
    target_channel TEXT NOT NULL DEFAULT 'DIRECT' CHECK (target_channel IN ('DIRECT', 'EBAY', 'COLNECT')),
    channel_custom_name TEXT,
    external_listing_id TEXT,              -- e.g. eBay Item #123456789012
    external_listing_url TEXT,
    showcase_url TEXT,
    listing_status TEXT NOT NULL DEFAULT 'DRAFT' CHECK (listing_status IN ('DRAFT', 'QUEUED', 'ACTIVE', 'RESERVED', 'SOLD', 'ENDED', 'ERROR')),
    asking_price REAL CHECK (asking_price IS NULL OR asking_price >= 0),
    currency TEXT NOT NULL DEFAULT 'GBP',
    allow_best_offer INTEGER NOT NULL DEFAULT 0 CHECK (allow_best_offer IN (0, 1)),
    auto_accept_price REAL,
    minimum_offer_price REAL,
    listing_title_override TEXT,
    seller_notes TEXT,
    payload_json TEXT NOT NULL,            -- Full serialized ListingPayload for instant re-sync/audit
    last_error_message TEXT,
    last_synced_at TEXT,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_bo_listing_status ON storefront_listing(listing_status);
CREATE INDEX IF NOT EXISTS idx_bo_listing_storefront_id ON storefront_listing(storefront_listing_id);
CREATE INDEX IF NOT EXISTS idx_bo_listing_ext_id ON storefront_listing(external_listing_id);

-- Enforce strict SKU immutability once bound to an inventory_item_id
CREATE TRIGGER IF NOT EXISTS trg_prevent_sku_mutation
BEFORE UPDATE OF sku ON storefront_listing
FOR EACH ROW
WHEN OLD.sku IS NOT NULL AND OLD.sku != NEW.sku
BEGIN
    SELECT RAISE(ABORT, 'SKU is immutable once assigned to an inventory_item');
END;

-- 2. Buyer Inquiries Inbox (Item-Specific & General /contact Inquiries)
CREATE TABLE IF NOT EXISTS storefront_inquiry (
    inquiry_id TEXT PRIMARY KEY,           -- Matches sync_event event_id (evt_01J9...)
    inventory_item_id TEXT,                -- NULL for general /contact inquiries
    sku TEXT,
    item_title TEXT,
    channel TEXT NOT NULL DEFAULT 'showcase',
    sender_name TEXT NOT NULL,
    sender_email TEXT,
    message TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'UNREAD' CHECK (status IN ('UNREAD', 'READ', 'REPLIED', 'CONVERTED_TO_HOLD', 'ARCHIVED')),
    seller_reply_notes TEXT,
    received_at TEXT NOT NULL,
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_bo_inquiry_status ON storefront_inquiry(status);
CREATE INDEX IF NOT EXISTS idx_bo_inquiry_item ON storefront_inquiry(inventory_item_id);

-- 3. Specimen Reservations & Offline Order Fulfillment (Cheque / Postal Order / PayPal / BACS)
CREATE TABLE IF NOT EXISTS storefront_reservation (
    reservation_id TEXT PRIMARY KEY,       -- ULID (res_...)
    inventory_item_id TEXT NOT NULL,
    storefront_listing_id TEXT,
    sku TEXT NOT NULL,
    item_title TEXT NOT NULL,
    buyer_name TEXT NOT NULL,
    buyer_email TEXT,
    buyer_postal_address TEXT,
    payment_method TEXT NOT NULL DEFAULT 'CHEQUE' CHECK (payment_method IN ('CHEQUE', 'POSTAL_ORDER', 'PAYPAL_INVOICE', 'BACS', 'OTHER')),
    agreed_price REAL NOT NULL,
    postage_amount REAL NOT NULL DEFAULT 0.0,
    currency TEXT NOT NULL DEFAULT 'GBP',
    payment_reference TEXT,                -- Cheque #, Postal Order #, PayPal Invoice ID, or BACS Ref
    status TEXT NOT NULL DEFAULT 'PENDING_PAYMENT' CHECK (status IN ('PENDING_PAYMENT', 'PAID_SOLD', 'EXPIRED_RELEASED', 'CANCELLED')),
    reserved_at TEXT NOT NULL,
    hold_expires_at TEXT NOT NULL,         -- Default +7 or +10 days from reserved_at
    completed_at TEXT,
    notes TEXT,
    source_inquiry_id TEXT REFERENCES storefront_inquiry(inquiry_id) ON DELETE SET NULL
);

CREATE INDEX IF NOT EXISTS idx_bo_reservation_status ON storefront_reservation(status);
CREATE INDEX IF NOT EXISTS idx_bo_reservation_item ON storefront_reservation(inventory_item_id);

-- 4. Sync Event Audit Log
CREATE TABLE IF NOT EXISTS sync_event_log (
    event_id TEXT PRIMARY KEY,
    timestamp TEXT NOT NULL,
    event_type TEXT NOT NULL,              -- ITEM_SOLD, ITEM_RESERVED, INQUIRY_RECEIVED, LISTING_ERROR, QUEUE_DRAINED
    inventory_item_id TEXT,
    channel TEXT,
    summary TEXT NOT NULL,
    raw_payload_json TEXT NOT NULL,
    processed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 5. BackOffice Configuration & Cursors
CREATE TABLE IF NOT EXISTS backoffice_settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
```

---

## 4. End-to-End API & Queue Workflows

### A. Workflow 1: Direct Publish from `Omnix` $\rightarrow$ `Omnix BackOffice` Service (Primary Path)

1. User opens an item in `Omnix`, switches to the **Selling** tab, confirms price/channel, and clicks **Publish**.
2. `Omnix` sends `POST http://127.0.0.1:8090/api/v1/listings` (and any missing SHA-256 images to `/api/v1/images`) to the local `Omnix BackOffice` service.
3. The `Omnix BackOffice` service:
   - **Enforces Immutable Specimen-Level SKU Assignment (`SkuGenerator`):**
     - An SKU is bound **1-to-1 to the specific physical `inventory_item_id`** (never to the abstract catalog `reference_item_id`) and is **strictly immutable** once assigned.
     - If a second physical copy (`inventory_item`) of the same catalog `reference_item` is published, it always receives a brand-new, unique sequential SKU (e.g., `COIN-10001` for copy #1, `COIN-10002` for copy #2).
     - The **only** time a new SKU is not generated on publish is when that **exact same `inventory_item_id`** was previously published, updated, or withdrawn (`ENDED`) and is now being re-published—in which case it permanently retains its original immutable SKU (and SQLite triggers/repository rules forbid mutating `storefront_listing.sku` on existing `inventory_item_id` rows).
   - Verifies OFAC/sanctions jurisdiction routing and image rights.
   - Uploads any missing SHA-256 images to `omnix-storefront` (`POST /api/v1/images/check` $\rightarrow$ `POST /api/v1/images`).
   - Calls `POST /api/v1/listings` on `omnix-storefront` to activate the listing on the public showcase and selected marketplace (`eBay` / `Colnect` / `Direct`).
   - Persists the active listing in `backoffice.db` and returns `{ storefrontListingId, sku, status: "ACTIVE", showcaseUrl, channelResult }` to `Omnix`.

### B. Workflow 2: Fallback Publish via Website Holding Queue (`Omnix` $\rightarrow$ `omnix-storefront` $\rightarrow$ `Omnix BackOffice`)

When `Omnix` is running on a machine where the `Omnix BackOffice` service is unreachable:
1. `Omnix` fails over to the configured **Alternate Publish Queue URL** (`https://coins.example.co.uk`):
   - Uploads missing SHA-256 images via `POST /api/v1/images`.
   - Posts the listing to `POST /api/v1/listings?mode=queue` (or `POST /api/v1/queue`), which stores the listing on `omnix-storefront` with `status = 'QUEUED'` (not yet visible to buyers and not yet assigned a final SKU).
   - `Omnix` displays status **`QUEUED`** on the item's Selling tab.
2. When the `Omnix BackOffice` service runs:
   - Its polling loop checks `GET /api/v1/listings?status=QUEUED` on `omnix-storefront`.
   - For each `QUEUED` listing, `Omnix BackOffice` pulls the payload, assigns the official sequential SKU (`COIN-10001`), applies BackOffice rules, and calls `PUT /api/v1/listings/{id}` with `status = 'ACTIVE'` and the assigned `sku`.
   - `Omnix BackOffice` emits a sync update so `Omnix` transitions its badge from `QUEUED` $\rightarrow$ `ACTIVE`.

### C. Workflow 3: Sales, Inquiries & Reservation Reconciliation (`omnix-storefront` $\rightarrow$ `Omnix BackOffice` $\rightarrow$ `Omnix`)

1. `Omnix BackOffice` service polls `GET /api/v1/sync/updates?since={cursor}` on `omnix-storefront`:
   - **`ITEM_SOLD`:**
     - Marks `storefront_listing.listing_status = 'SOLD'` in `backoffice.db`.
     - Updates `omnix.db` via `WarehouseConnector` (`inventory_item.status = 'SOLD'`, `sold_date`, `sold_to`, `inventory_item_financial.sold_price`) and queues the event for any remote `Omnix` client polling `/api/v1/sync/updates` on the BackOffice service.
   - **`INQUIRY_RECEIVED`:**
     - Inserts into `storefront_inquiry` (`UNREAD`) in `backoffice.db`, increments the BackOffice tray/dashboard unread badge, raises a desktop notification, and appends a provenance note to `inventory_item_note` in `omnix.db`.
   - **`ITEM_RESERVED`:**
     - Marks `storefront_listing.listing_status = 'RESERVED'`, creates a `storefront_reservation` hold record (`PENDING_PAYMENT`), and raises a desktop notification.
   - **`LISTING_ERROR`:**
     - Marks `storefront_listing.listing_status = 'ERROR'` with `last_error_message`.
2. `Omnix BackOffice` acknowledges the cursor via `POST /api/v1/sync/ack`.

---

## 5. `Omnix BackOffice` Interactive GUI Workspaces

Built with Compose Multiplatform and the **Omnix Classic** Material 3 theme (`#D8E6FD` $\rightarrow$ `#EBF2FD` top bar gradient, `#041E49` navy titles, `#CCE8E4` / `#003730` active pills):

### Workspace 1: Operations Dashboard (`DashboardScreen.kt`)
- **Service & Connection Health Bar:** Displays Local Daemon status (`Listening on :8090`), Warehouse `omnix.db` status, Storefront Cloud status, and Channel Adapter badges (`Showcase`, `eBay`, `Colnect`).
- **KPI Cards:**
  - **Queued for Activation:** Items waiting in the holding queue or warehouse `FOR_SALE` staging.
  - **Active Listings:** Total count & value across `Direct`, `eBay`, and `Colnect`.
  - **Pending Reservations (`RESERVED`):** Active holds awaiting Cheque, Postal Order, PayPal Invoice, or BACS payment (with warning badge for holds expiring within 48 hours).
  - **Unread Buyer Inquiries:** Count of unread item and general `/contact` inquiries.
  - **Recent Sales (30d):** Sold specimen count and total revenue.
- **Recent Activity Stream:** Real-time log of published listings, inquiries, reservations, and sales.

### Workspace 2: Listings & Merchandising Manager (`ListingsManagerScreen.kt`)
- **Tab A — Staging & Queued Items:**
  - Lists items marked `FOR_SALE` in `omnix.db` or `QUEUED` from `Omnix` awaiting activation/review.
  - Supports inline price/channel editing and atomic **Batch Publish** (`BulkPublishDialog.kt`).
- **Tab B — Active & Historical Listings (`storefront_listing`):**
  - Searchable, filterable table (`ALL`, `ACTIVE`, `RESERVED`, `SOLD`, `ENDED`, `ERROR`; filter by Channel and Category) with pagination.
  - Row & bulk actions: **Edit Price / Best Offer / Channel**, **Place Reservation Hold (`RESERVED`)**, **Mark Sold**, **Withdraw / End Listing**, and external links (**View on Showcase ↗**, **View on eBay/Colnect ↗**).

### Workspace 3: Inquiries & Order Fulfillment Center (`FulfillmentScreen.kt`)
- **Tab A — Buyer Inquiries Inbox (`storefront_inquiry`):**
  - Master-detail view for both **Specimen Inquiries** (with thumbnail, SKU, title, price, and warehouse storage location from `omnix.db`) and **General `/contact` Inquiries** (`inventory_item_id == null`).
  - Actions: **Reply via Email (`mailto:`)**, record seller notes, **Convert Inquiry to Reservation Hold (`RESERVED`)**, and **Archive**.
- **Tab B — Specimen Reservations & Offline Orders (`storefront_reservation`):**
  - Manages traditional collector payment holds (**Cheque**, **Postal Order**, **PayPal Payment Request**, **BACS Bank Transfer**).
  - **Printable Postal Order Slip / Invoice Generator (`OrderSlipGenerator.kt`):** Generates a clean, printable HTML/PDF order slip with Store branding, Order ID, SKU (`COIN-10001`), Specimen Title, Agreed Price, Postage, Total, and Seller Postal/Payment Instructions.
  - **One-Click Fulfillment Actions:**
    - **"Payment Cleared -> Mark SOLD"** (updates `backoffice.db`, `omnix-storefront`, and `omnix.db` warehouse).
    - **"Extend Hold (+7 Days)"** or **"Release Expired Hold -> ACTIVE"**.

### Workspace 4: Storefront CMS & Branding Studio (`StorefrontCmsScreen.kt`)
- **Sub-Tab 1 — Store Identity & Theme:**
  - Store Name, Tagline, Theme Preset (`OMNIX_CLASSIC`, `HERITAGE_GOLD`, `ROYAL_NAVY`, `PHILATELIC_CRIMSON`, `MODERN_SLATE`), Accent Color Hex.
  - **Native Image File Picker for Logo & Hero Banner:** Selects image from disk, computes SHA-256 hash, uploads binary to `POST /api/v1/images`, previews locally, and sets `logoImageHash` / `heroBannerImageHash`.
  - Mandatory Co-Branding preview notice (*"Powered by Omnix Storefront"*).
- **Sub-Tab 2 — About Page (`/about`) Editor:** Headline + Markdown editor with side-by-side live preview.
- **Sub-Tab 3 — Terms & Conditions (`/terms`) & Shipping Editor:** Headline + Terms Markdown + Shipping & Returns Markdown + `requireTermsAcknowledgementOnInquiry` toggle with live preview.
- **Sub-Tab 4 — Contact & Bourse Schedule (`/contact`) Editor:** Headline + Contact Markdown + Public Email + Location Summary + `enableGeneralInquiryForm` toggle with live preview.
- **Sub-Tab 5 — Price Bands Configurator:** Preset tier buttons (`Budget`, `Mid-Tier`, `Premium`, `Dynamic`) + custom min/max price band table.
- **"Publish Storefront Settings" Button:** Pushes full `StorefrontConfigPayload` to `PUT /api/v1/storefront`.

### Workspace 5: Remote Audit & BackOffice Settings (`AuditAndSettingsScreen.kt`)
- **Service & Autostart Settings:**
  - Local BackOffice API port (default `8090`), `[✓] Start BackOffice background service at login`, and `[✓] Minimize to System Tray on close`.
- **Warehouse (`omnix.db`) & Storefront Cloud Connections:**
  - Warehouse `omnix.db` file path (auto-detected with manual file picker override).
  - Storefront Base URL (`https://coins.example.co.uk`), Bearer Token (`omnix_sk_...`), Sync Polling Interval, and **"Test Connection & Refresh Capabilities"**.
- **Remote Storefront Auditor & Drift Inspector:**
  - Audits `GET /api/v1/listings?status=all` against `backoffice.db` and `omnix.db` to detect and purge orphaned/sample listings (`lst_01J9A88B2C*`) or reconcile status/price drift.

---

## 6. Package & Module Structure (`omnix-backoffice`)

```text
omnix-backoffice/
├── BACKOFFICE_IMPLEMENTATION_PLAN.md
├── build.gradle.kts
├── settings.gradle.kts
├── gradle/
│   └── libs.versions.toml
├── desktopApp/
│   ├── build.gradle.kts
│   └── src/main/kotlin/org/edranor/omnix/backoffice/
│       └── Main.kt                                # CLI args (--daemon), Single-instance check, System Tray, Window host
└── shared/
    ├── build.gradle.kts
    ├── src/commonMain/                            # 100% Pure KMP (Desktop + iPad Ready)
    │   ├── sqldelight/org/edranor/omnix/backoffice/database/
    │   │   └── BackofficeDatabase.sq              # storefront_listing, storefront_inquiry, storefront_reservation, sync_event_log, backoffice_settings
    │   └── kotlin/org/edranor/omnix/backoffice/
    │       ├── App.kt                             # Main Compose shell, NavigationRail, Sync Status Bar
    │       ├── di/
    │       │   └── BackofficeModule.kt            # Common Koin DI definitions
    │       ├── platform/
    │       │   ├── BackgroundServiceController.kt # expect interface for Daemon & Autostart control
    │       │   └── DocumentPrinter.kt             # expect interface for PDF/HTML Order Slip printing
    │       ├── theme/
    │       │   ├── OmnixBackofficeTheme.kt        # Omnix Classic Material 3 palette & typography
    │       │   └── Dimens.kt
    │       ├── warehouse/
    │       │   ├── WarehouseGateway.kt            # Common interface for reading/reconciling warehouse items
    │       │   └── WarehouseModels.kt             # WarehouseItemSummary, WarehouseImageInfo
    │       ├── storefront/
    │       │   ├── data/
    │       │   │   ├── StorefrontApiClient.kt     # Ktor client for /api/v1/*
    │       │   │   └── BackofficeRepository.kt    # SQLDelight repository for backoffice.db
    │       │   └── domain/
    │       │       ├── StorefrontModels.kt
    │       │       ├── StorefrontPayloadBuilder.kt
    │       │       ├── SkuGenerator.kt
    │       │       ├── JurisdictionPolicy.kt
    │       │       ├── BulkPublishUseCase.kt
    │       │       ├── StorefrontSyncOrchestrator.kt
    │       │       └── OrderSlipGenerator.kt
    │       └── ui/
    │           ├── components/                    # Shared badges, form fields, live Markdown preview
    │           ├── dashboard/
    │           │   ├── DashboardScreen.kt
    │           │   └── DashboardViewModel.kt
    │           ├── listings/
    │           │   ├── ListingsManagerScreen.kt
    │           │   ├── BulkPublishDialog.kt
    │           │   └── ListingsViewModel.kt
    │           ├── fulfillment/
    │           │   ├── FulfillmentScreen.kt
    │           │   ├── ReservationHoldDialog.kt
    │           │   └── FulfillmentViewModel.kt
    │           ├── cms/
    │           │   ├── StorefrontCmsScreen.kt
    │           │   └── StorefrontCmsViewModel.kt
    │           └── settings/
    │               ├── AuditAndSettingsScreen.kt
    │               └── SettingsViewModel.kt
    ├── src/jvmMain/kotlin/org/edranor/omnix/backoffice/
    │   ├── server/
    │   │   └── BackofficeLocalApiServer.kt        # Embedded Ktor HTTP server (:8090) receiving Omnix publish requests
    │   ├── warehouse/
    │   │   └── SqliteWarehouseGateway.jvm.kt      # Direct SQLite WAL connector to local omnix.db
    │   └── platform/
    │       ├── AutostartManager.jvm.kt            # Windows Registry, macOS LaunchAgent, Linux XDG .desktop
    │       └── PdfOrderSlipPrinter.jvm.kt         # Apache PDFBox & Desktop print/open handler
    └── src/commonTest/kotlin/org/edranor/omnix/backoffice/
        ├── storefront/SkuGeneratorTest.kt
        ├── storefront/StorefrontPayloadBuilderTest.kt
        ├── storefront/StorefrontSyncOrchestratorTest.kt
        ├── storefront/BulkPublishUseCaseTest.kt
        ├── storefront/OrderSlipGeneratorTest.kt
        └── warehouse/SqliteWarehouseGatewayTest.kt
```

---

## 7. Phased Implementation Roadmap

### Phase 1: KMP Foundation, Dual-Database Layer & Cross-Platform Service Shell
1. Configure `omnix-backoffice/gradle/libs.versions.toml`, `shared/build.gradle.kts`, and `desktopApp/build.gradle.kts` with:
   - `sqldelight` (`2.0.2`), `ktor-client-core`, `ktor-client-okhttp`, `ktor-server-core`, `ktor-server-cio` (or `netty` in `jvmMain`), `kotlinx-serialization-json`, `koin-core`, `koin-compose`, `compose-material-icons-extended`, and `pdfbox`.
2. Migrate template package `com.example.omnix_backoffice` $\rightarrow$ `org.edranor.omnix.backoffice`.
3. Create `BackofficeDatabase.sq` (`backoffice.db`) and `BackofficeRepository`.
4. Implement `SqliteWarehouseGateway.jvm.kt` (`omnix.db` WAL reader/reconciler with auto-discovery of Omnix's database location) and `AutostartManager.jvm.kt` (Windows, Linux, macOS login autostart).
5. Implement `Main.kt` supporting `--daemon` headless/tray startup and single-instance window activation.

### Phase 2: Embedded BackOffice API Server, Storefront Client & Sync Orchestrator
1. Implement `StorefrontModels.kt`, `SkuGenerator.kt` (`COIN-10001`), `JurisdictionPolicy.kt`, and `StorefrontPayloadBuilder.kt` in `commonMain`.
2. Implement `StorefrontApiClient.kt` (supporting `/api/v1/storefront` with `aboutPage` and `priceBands`, `/api/v1/images`, `/api/v1/listings`, `/api/v1/listings/batch`, and `/api/v1/sync/*`).
3. Implement `BackofficeLocalApiServer.kt` in `jvmMain` (`http://127.0.0.1:8090/api/v1/*`) so `Omnix` can publish/update/withdraw listings and check capabilities through the local BackOffice daemon.
4. Implement `StorefrontSyncOrchestrator.kt` to:
   - Drain any `QUEUED` listings from the `omnix-storefront` holding queue, assign SKUs, and activate them.
   - Pull `/api/v1/sync/updates` (`ITEM_SOLD`, `INQUIRY_RECEIVED`, `ITEM_RESERVED`, `LISTING_ERROR`) and reconcile state across `backoffice.db` and `omnix.db`.
5. Write comprehensive unit tests (`SkuGeneratorTest` — verifying unique SKU assignment per `inventory_item_id` for multiple copies of the same `reference_item_id`, retention of SKU when a withdrawn `inventory_item_id` is re-published, and strict SKU immutability; `StorefrontPayloadBuilderTest`; `StorefrontSyncOrchestratorTest`; `SqliteWarehouseGatewayTest`).

### Phase 3: Desktop / iPad-Ready Compose UI — Dashboard & Listings Manager
1. Implement `OmnixBackofficeTheme.kt` and `App.kt` (NavigationRail, status bar sync pill, toast notifications).
2. Build `DashboardScreen.kt` (Daemon status, KPI cards, adapter readiness badges, sync event feed).
3. Build `ListingsManagerScreen.kt` (Staging/Queued tab + Active/Historical Listings tab) and `BulkPublishDialog.kt`.

### Phase 4: Inquiries Inbox, Reservation Fulfillment & Storefront CMS Studio
1. Build `FulfillmentScreen.kt` (Buyer Inquiries Inbox, Reservation Hold Manager for Cheque/Postal Order/PayPal/BACS, **"Payment Cleared -> Mark SOLD"**, and **"Release Hold -> ACTIVE"**).
2. Implement `OrderSlipGenerator.kt` and `PdfOrderSlipPrinter.jvm.kt` for printable Postal Order Slips and Invoices, with unit tests (`OrderSlipGeneratorTest`).
3. Build `StorefrontCmsScreen.kt` (Store Identity, native Logo/Banner file picker with automatic SHA-256 upload, `/about`, `/terms`, `/contact` Markdown editors with live preview, and **Price Bands** configurator).
4. Build `AuditAndSettingsScreen.kt` (Daemon/Autostart toggles, Warehouse DB selector, Storefront connection settings, and Remote Orphan/Drift Auditor).

### Phase 5: Streamlining `Omnix` (`omnix` Repository Alignment)
1. **In `Omnix` (`Settings -> Selling`):**
   - Replace the 1,015-line `SettingsStorefrontTab.kt` with a streamlined **Selling / BackOffice Connection** tab (~180 lines) containing only:
     - Enable Selling Integration toggle (hides all Selling UI in `Omnix` when off).
     - **Primary BackOffice URL** (`http://127.0.0.1:8090`) + **Alternate Publish Queue URL** (`https://coins.example.co.uk`).
     - API Bearer Token, Sync Polling Interval, **"Test Connection"**, and **"Open Omnix BackOffice"** button.
   - Remove all Storefront CMS editors (Branding, Theme, About/Terms/Contact Markdown, Price Bands) and Remote Orphan Maintenance from `Omnix`.
2. **In `Omnix` (`StorefrontApiClient` & Item Editor):**
   - Label the item editor panel **"Selling"** (visible only when Selling Integration is enabled).
   - Add automatic failover in `Omnix`'s `StorefrontApiClient`: try `primaryBackofficeUrl` $\rightarrow$ fallback to `alternateQueueUrl` (`?mode=queue`) $\rightarrow$ fallback to local `QUEUED` outbox.

---

## 8. Final Review Checklist & Verification Matrix

| Requirement / Concern | Resolution in Plan | Verified |
| :--- | :--- | :---: |
| **Zero bloat for pure collectors in `Omnix`** | Selling tab & actions in `Omnix` are completely hidden unless BackOffice URL is configured; all CMS/Admin editors removed from `Omnix`. | ✅ |
| **Zero workflow friction when listing/editing a coin** | Seller stays in `Omnix` Item Editor $\rightarrow$ **Selling** tab $\rightarrow$ confirms price/channel $\rightarrow$ clicks **Publish/Update**. | ✅ |
| **`Omnix BackOffice` is sole SKU & activation authority** | Only `Omnix BackOffice` assigns sequential SKUs (`COIN-10001`) and transitions listings to `ACTIVE` on `omnix-storefront` / eBay / Colnect. | ✅ |
| **Works without manually opening BackOffice GUI** | `Omnix BackOffice` runs a lightweight `--daemon` background service (with login autostart on Windows, Linux, macOS). | ✅ |
| **Resilient when `Omnix` is away from BackOffice PC** | 3-tier cascade: Primary BackOffice URL $\rightarrow$ Alternate Website Holding Queue URL (`QUEUED`) $\rightarrow$ Local Outbox; BackOffice service drains queue automatically. | ✅ |
| **Cross-platform Desktop + iPad readiness** | Windows, Linux, macOS supported in `jvmMain`; `commonMain` kept 100% pure KMP so iPad (`iosMain`) can run the full interactive BackOffice UI. | ✅ |
| **Strict Unit Testing** | Dedicated unit test suite in `shared/src/commonTest` covering SKU generation, payload building, sync reconciliation, warehouse WAL gateway, and order slips. | ✅ |
