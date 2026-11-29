# Omnix BackOffice (`omnix-backoffice`)

> **Looking for how to use the app?** Start with the plain-English **[User Guide](docs/USER_GUIDE.md)** for setup, day-to-day workflows, backups, and troubleshooting.  
> The rest of this `README.md` covers technical architecture, security internals, and developer build instructions.

**Commercial Operations, Immutable SKU Authority, Fulfillment, Accounting & Storefront CMS Desk for the Omnix Ecosystem**

`omnix-backoffice` is a Kotlin & Compose Multiplatform desktop application—with an optional standalone headless daemon (`:backoffice-daemon`) and remote thin-client mode (`--remote-url`)—that bridges the offline **Omnix Desktop** SQLite catalog (`~/Documents/Omnix/Data/Databases`) with the public **Omnix Storefront** (`omnix-storefront`) and **Omnix Pulse** mobile monitor (`omnix-pulse`).

---

## Architecture Philosophy: "Local Master, Disposable Public Edge"

* **Omnix Desktop + Omnix BackOffice (Local System of Record):** Runs locally on the collector's workstation as the authoritative master (`backoffice.db` + Omnix warehouse SQLite databases). Purchase cost basis, acquisition provenance notes, Margin Scheme VAT ledgers, and **physical cabinet/tray storage locations** remain strictly inside the local databases and are never published to the public edge.
* **Omnix Storefront (`omnix-storefront`, Disposable Edge):** A minimal, zero-web-admin public storefront handling 24/7 browsing, buyer accounts, enquiries, and checkout. All administrative mutations flow outbound from `StorefrontSyncOrchestrator`; there is no WordPress/PHP-style admin back-end to patch in the browser, and a fresh Storefront instance can be rebuilt end-to-end via **"Rebuild Storefront from Master"** (`StorefrontSyncOrchestrator.restoreStorefrontFromLocalMaster`).
* **Omnix Pulse (`omnix-pulse`, Read-Only Telemetry):** Receives read-only shop-floor, parity, and split backup status updates using a scoped `omnix_pk_...` API key.
* **Intended Product Boundary & Field Mobility:** Designed for **individual collectors and small-scale single-operator hobby sellers** (with sequential local SKU minting and zero server DB administration, while supporting offline fair/show mobility with the complete catalog and sales desk on a laptop). Multi-operator concurrent desks belong in a distinct client–server PostgreSQL tier (`OmnixPro`). Orders placed while the BackOffice PC is powered off sit safely on Storefront until the next sync cycle and are surfaced via `BackofficeSyncMetricsDto` (`daemonOnline`, `unpulledOrdersCount`, `unpulledCustomersCount`).

---

## Architecture & Key Capabilities

### 1. Dual SQLite Architecture, Permission Hardening & PII Isolation
- **BackOffice Commercial DB (`backoffice.db`):** Stored in the OS user application data directory (overridable via `-Dbackoffice.db.path=<path>`):
  - **Linux:** `~/.local/share/omnix-backoffice/backoffice.db`
  - **macOS:** `~/Library/Application Support/omnix-backoffice/backoffice.db`
  - **Windows:** `%APPDATA%\omnix-backoffice\backoffice.db`
  - **8 SQLDelight Tables (`BackofficeDatabase.sq`):** `storefront_listing`, `storefront_inquiry`, `storefront_reservation`, `sync_event_log`, `backoffice_settings`, `storefront_customer`, `storefront_order`, and `storefront_cms_asset`.
  - **Immutable SKU Trigger (`trg_prevent_sku_mutation`):** SQLite trigger blocks modifying a listing SKU once assigned; sequential human-readable SKUs are minted by `SkuGenerator` (`COIN-10001`, `NOTE-10001`, `STMP-10001`, `CARD-10001`, `ITEM-10001`).
- **Owner-Only Filesystem Permissions (`FilesystemPermissionHardener.jvm.kt`):** Enforced at database startup (`BackofficeDatabaseFactory.jvm.kt`) and on every backup/staging/PDF write:
  - **Linux / macOS:** POSIX `0600` on `backoffice.db`, `-wal`/`-shm` sidecars, and backup files; `0700` on data and backup directories.
  - **Windows:** `AclFileAttributeView` restricting ACL access to the current user principal (and `NT AUTHORITY\SYSTEM` where present).
- **Omnix Warehouse SQLite Gateway (`WarehouseGateway.kt`, `SqliteWarehouseGateway.jvm.kt`):**
  - Reads `.db`/`.sqlite`/`.sqlite3` databases from the configured Omnix Databases folder in WAL mode (`busy_timeout = 5000`), supporting both single-database and multi-database folder scanning (`<dbKey>::<itemId>` ID namespacing).
  - Respects `selling.enabled` in `omnix_settings`, prioritizes specimen photographs (`inventory_image`) with `reference_item_image` fallback when configured, writes back `sale_status`, `sold_price`, and `sold_date`, and supports WAL-safe point-in-time `VACUUM INTO` + `PRAGMA integrity_check` snapshots via `snapshotConnectedDatabases`.
- **GDPR / PII Boundary:** Collector names, emails, home postal addresses, password hashes, payment/order histories, and cached payment/SMTP credentials live exclusively in `backoffice.db` and `omnix-storefront`, never in catalog reference exports.

---

### 2. Tiered Backup Security, Encryption & Disaster Recovery

`DatabaseBackupController.kt`, `SqliteDatabaseBackupManager.jvm.kt`, and `OmnixBackupCrypto.jvm.kt` protect single-workstation users against hardware loss, laptop theft, cloud-sync exposure, and incomplete "half-backups" with **zero unnecessary day-one friction**.

#### Tiered Encryption Policy
| Target / Workflow | Encryption Policy | Details & Rationale |
| :--- | :--- | :--- |
| **Default Local Rollback & Pre-Restore Snapshots** (`defaultBackupDir` inside OS app-data) | **Optional** (unencrypted `.db` by default; opt-in `.omnixbak`) | Hardened with owner-only `0600`/`0700` or Windows user ACLs. Keeps routine accidental-edit rollback effortless with zero passphrase-lockout risk; can be toggled via `backup_encrypt_local`. |
| **Custom Auto-Backup Directory** (`auto_backup_dir` outside `defaultBackupDir`) | **Mandatory** (`.omnixbak`) | Configuring or running scheduled backups outside the private app-data directory enforces hybrid `.omnixbak` encryption (`SettingsViewModel.saveAutoBackupSettings`, `SqliteDatabaseBackupManager.ensureScheduledAutoBackup`, `Main.kt`). |
| **Zero-Knowledge Storefront Vault** (`storefront_vault_enabled`) | **Mandatory** (`.omnixbak`) | Archives are encrypted locally before any HTTP upload (`StorefrontApiClient.uploadVaultBackup`). Plaintext uploads are rejected. |
| **Manual Exports** (`Export Backup...` & `Create Fair / Complete Backup...`) | **Optional** (`.omnixbak` default when configured; `.db` / plain `.zip` opt-out) | Exporting unencrypted files to a `CLOUD_SYNCED_FOLDER` or `SEPARATE_OR_REMOVABLE_VOLUME` triggers a PII/API-token exposure warning with a one-click **"Set Up Encryption First"** action. `.omnixbak` is strictly reserved for encrypted archives. |

#### Pure-JDK Hybrid Cryptography & Self-Contained `.omnixbak` Envelope (`OmnixBackupCrypto.jvm.kt`)
Built strictly on standard JVM `javax.crypto` / `java.security` APIs (zero native JNI packaging dependencies across `.deb`, `.dmg`, and `.msi`):
* **Unattended Scheduled Encryption + Passphrase-Gated Restore:**
  * One-time key setup generates an `RSA-3072` keypair (`backup_public_key`), derives a 256-bit key-wrapping key via `PBKDF2WithHmacSHA256` (**600,000 iterations**, 16-byte salt), wraps the private key with `AES/GCM/NoPadding` (`backup_privkey_wrapped`), and zeroizes plaintext private key/char buffers immediately.
  * Background startup/daemon backups use only the public key to wrap a fresh random 256-bit `AES` DEK per archive (`RSA/ECB/OAEPPadding` with explicit `SHA-256` + `MGF1(SHA-256)`), requiring **no interactive passphrase** to run unattended.
  * Restoring an `.omnixbak` archive requires the interactive **Recovery Passphrase** (verified via AEAD tag checks).
* **Binary Format (`OMNIXBAK` v1):**
  ```text
  +--------------------+--------+------------------+----------------------------+----------------------------------+
  | Magic: "OMNIXBAK"  | Ver: 1 | HeaderLen (uint32)| Header JSON (UTF-8, AAD)   | AES-256-GCM Ciphertext + 16B Tag |
  | (8 bytes)          | (1 B)  | (4 bytes, BE)    | (Cleartext metadata + keys)| (Compressed ZIP payload + SHA256)|
  +--------------------+--------+------------------+----------------------------+----------------------------------+
  ```
  * **Header JSON (`OmnixBakHeader`, authenticated as GCM AAD):** Holds non-sensitive counts/metadata (`createdAt`, `appVersion`, `bundleType`, `listingCount`, `customerCount`, `orderCount`, `assetCount`, `warehouseDbNames`) for lock-free UI inspection plus self-contained key-recovery blocks (`keyFingerprint`, `keyAlgorithm`, `kdfAlgorithm`, `kdfSalt`, `kdfIterations`, `publicKey`, `wrappedPrivateKey`, `wrappedDek`, `gcmIv`). Any single `.omnixbak` file is **100% self-contained** for fresh-machine recovery—and restoring recovers the stored `BackupEncryptionConfig` automatically.
  * **Encrypted Payload (streaming DEFLATE ZIP):** Contains `backoffice.db` (`VACUUM INTO`), optional `warehouse/<name>.db` snapshots (`FULL_SUITE`), and `manifest.json` with per-entry byte sizes and SHA-256 digests verified prior to live database mutation (with path-traversal / zip-slip protection).

#### Printable A4 Emergency Recovery Sheet (`PdfOrderSlipPrinter.jvm.kt`)
* Generated via Apache PDFBox (`generateEmergencyRecoverySheetPdf`): prints store name, Storefront URL, `keyFingerprint` ID, creation date, generated recovery passphrase or handwritten write-in box, and plain-English step-by-step new-laptop recovery instructions.

#### Storage Topology (`Files.getFileStore`), Split Health & Unplugged Drive Resilience
* **Topology Classification:** `SqliteDatabaseBackupManager` classifies targets using `Files.getFileStore`, removable mount roots (`/Volumes/...`, `/media/...`, `/run/media/...`, drive letters), and sync-folder segments (`OneDrive`, `Dropbox`, `iCloud Drive` / `Mobile Documents`, `Google Drive`, `Nextcloud`, `Proton Drive`, `pCloud`, `Syncthing`, `MEGA`) into `DEFAULT_LOCAL_APPDATA`, `SAME_VOLUME_LOCAL`, `CLOUD_SYNCED_FOLDER`, `SEPARATE_OR_REMOVABLE_VOLUME`, or `DISCONNECTED_TARGET`.
* **Split Backup Health (`BackupHealthSummary`):** Surfaced separately across **Settings → Connectivity**, **Dashboard** warning banner & `StorefrontPulseBanner`, the persistent **Footer (`HealthIndicatorBar.kt` — `Off-PC Backup` pill + `StorefrontPulseDrawer`)**, and **Heartbeat telemetry (`SyncHeartbeatRequest`)**:
  * **Local Rollback Snapshots (`OK` / `STALE` / `NONE`):** Freshness within 48 hours of `.db` or `.omnixbak` local snapshots.
  * **Off-PC Disaster Backup (`GREEN` / `AMBER` / `DISCONNECTED`):** `GREEN` only when a verified encrypted `.omnixbak` copy has been written within 7 days to a `CLOUD_SYNCED_FOLDER`, `SEPARATE_OR_REMOVABLE_VOLUME`, or the Storefront Vault.
* **Unplugged USB / Offline NAS Resilience:** When a custom external `auto_backup_dir` is disconnected/unmounted, scheduled backups fall back to writing an encrypted `.omnixbak` snapshot in `defaultBackupDir` without overwriting the user's configured external folder (`AMBER`/`DISCONNECTED` notice) and automatically sync fallback snapshots to the external drive once reconnected, pruning to `auto_backup_max_retained`.

#### Complete Suite / Fair-Ready Bundles & Verified Live Restore
* **"Create Fair / Complete Backup..." & Scheduled Full Suite (`FULL_SUITE`):** Bundles `backoffice.db` alongside WAL-safe `VACUUM INTO` snapshots of all connected Omnix warehouse `.db` files into a single encrypted `.omnixbak` (or optional unencrypted `.zip`), with optional scheduled off-PC suite bundling (`backup_include_warehouse_db`).
* **Transactional Restore (`restoreFromBackup`):** Validates headers, SQLite 3 magic, `PRAGMA integrity_check`, and ZIP SHA-256 manifests; always captures a pre-restore safety snapshot (`backoffice-pre-restore-*`) and copies existing warehouse DBs to `warehouse-pre-restore-*`; executes single-connection `ATTACH DATABASE` → `BEGIN IMMEDIATE` → table-intersection copy → `COMMIT` → `DETACH DATABASE` → `PRAGMA wal_checkpoint(TRUNCATE)`; and reloads all restored settings into UI state. Full backward compatibility is retained for unencrypted `.db` and `.zip` backups.

#### Optional Zero-Knowledge Storefront Vault (`StorefrontApiClient.kt`)
* Opt-in daily encrypted upload (`storefront_vault_enabled`) encrypts `backoffice.db` locally as `.omnixbak` before upload, tracks `storefront_vault_last_uploaded_ms`, and supports immediate **Upload to Vault Now** and fresh-machine **Restore from Storefront Vault...** (requiring only Storefront URL, `omnix_sk_...` API key, and Recovery Passphrase).
* **Companion `omnix-storefront` Vault API Contract:**
  - `PUT /api/v1/backup/vault` (headers `Authorization: Bearer <token>`, `X-Backup-Sha256`, `X-Backup-Key-Fingerprint`; body `application/octet-stream` `.omnixbak` ciphertext)
  - `GET /api/v1/backup/vault/status` (`VaultSnapshotStatusDto`: `available`, `uploadedAt`, `sizeBytes`, `sha256`, `keyFingerprint`, `snapshotCount`)
  - `GET /api/v1/backup/vault/latest` (downloads raw `.omnixbak` ciphertext verified against `"OMNIXBAK"` header before decryption)

---

### 3. Always-On Sync Orchestrator, Local IPC & Remote Engine API (`:8090`)
- **HTTP IPC & Remote Engine API (`BackofficeLocalApiServer.kt`, `BackofficeEngineRpcRoutes.kt`):** Defaults to `127.0.0.1:8090` (enforcing loopback `Host` header validation) and supports non-loopback binds (`--api-host 0.0.0.0` / `OMNIX_API_HOST`) for LAN, NAS, Tailscale, or cloud daemon deployments. Enforces `Authorization: Bearer <token>` on listing, sync, and engine RPC routes (and on `/api/v1/local/show-window` when bound to a non-loopback host), with explicit token provisioning via `OMNIX_API_TOKEN` / `--api-token`. Blocks cross-origin browser requests (`Origin`/`Referer`/`Sec-Fetch-*`) with `403`, with opt-in same-origin browser support (`--allow-browser-same-origin` / `OMNIX_ALLOW_BROWSER_SAME_ORIGIN`) that verifies `Sec-Fetch-Site` + `http`/`https` `Origin`/`Referer` against `Host` while keeping Bearer auth enforced:
  - `GET /api/v1/health`
  - `GET /api/v1/adapters/capabilities`
  - `POST /api/v1/local/show-window` (focuses existing instance from tray/CLI or Omnix Desktop)
  - `GET|POST /api/v1/listings`, `PUT|DELETE /api/v1/listings/{id}`
  - `GET /api/v1/sync/updates`, `POST /api/v1/sync/ack`
  - `POST /api/v1/engine/rpc` (authenticated JSON-RPC dispatch over the full `BackofficeEngine` contract)
  - `GET /api/v1/engine/state` (authenticated live `syncGeneration`, `syncProgress`, and `customers` snapshot with `ETag` / `304 Not Modified` support)
- **Decoupled `BackofficeEngine` & Optional Thin-Client Mode (`BackofficeEnginePorts.kt`, `LocalBackofficeEngine.kt`, `RemoteBackofficeEngine.kt`):** All 7 UI ViewModels and coordinators talk exclusively to the `suspend` `BackofficeEngine` contract in `:backoffice-contract`. Local desktop mode uses `LocalBackofficeEngine` in-process; remote thin-client mode (`--remote-url` / `OMNIX_REMOTE_URL`) connects `:desktopApp` via the pure KMP `RemoteBackofficeEngine` (with HTTP timeouts and `ETag` live-state polling) to a remote `:backoffice-daemon` with zero local SQLite or warehouse access on the client.
- **Daemon & OS Login Autostart (`Main.kt`, `HeadlessMain.kt`, `AutostartManager.jvm.kt`):** Supports `--daemon` / `--minimized` system tray operation with desktop notifications, pure headless JVM daemon execution via `:backoffice-daemon` (or `--headless`), and OS login autostart registration on Linux (`~/.config/autostart/omnix-backoffice.desktop`), macOS (`~/Library/LaunchAgents/org.edranor.omnix.backoffice.plist`), and Windows (`HKCU\...\Run\OmnixBackOffice`).
- **Real-Time Sync (`StorefrontSyncOrchestrator.kt`):** Combines SSE wakeups (`GET /api/v1/sync/stream`) and periodic polling, drains remote `QUEUED` listings (`drainHoldingQueue`), pulls/acknowledges `sync_events`, mirrors Storefront orders/customers/CMS assets locally, auto-publishes staged warehouse items, detects warehouse edits via SHA-256 revision hashing, runs scheduled local/off-PC auto-backups + daily Storefront Vault uploads, and reports parity + split backup telemetry (`lastBackupAt`, `localBackupStatus`, `offPcBackupStatus`, `lastOffPcBackupAt`, `backupEncrypted`) via `POST /api/v1/sync/heartbeat`.

---

### 4. Seven Top-Level Workspaces (`App.kt`)
1. **Dashboard (`DashboardScreen.kt`):** Operational KPIs, dismissible **First-Run Setup Checklist** (Omnix DB → Storefront → Off-PC Backup), clickable Off-PC Disaster Backup status bar (when non-`GREEN`), Storefront Pulse summary banner (including `Off-PC Backup` status chip), recent sync audit feed, and quick-sync trigger.
2. **Listings (`ListingsManagerScreen.kt`, `BulkPublishDialog.kt`):**
   - **3 Tabs:** `Active Listings`, optional `Sold & Archive` (configurable 30d/60d/90d/1y/All Time retention + relisting), and `Exceptions & Unpublished` (`FOR_SALE_STAGED`, `FOR_SALE_INVALID`, OFAC restricted).
   - **Batch Publish:** Pre-checks SHA-256 image hashes via `/api/v1/images/check`, enforces **OFAC Restricted Jurisdiction** checks (`JurisdictionPolicy.kt`), and publishes atomically via `POST /api/v1/listings/batch`.
3. **Orders / Fulfillment (`FulfillmentScreen.kt`, `ManualOrderDialog.kt`, `OrderSlipGenerator.kt`, `PdfOrderSlipPrinter.jvm.kt`):**
   - **2 Tabs:** `Buyer Enquiries` (templated replies, hold conversion, dismiss) and `Orders & Holds` (`Action Needed`, `Ready to Ship`, `Awaiting Payment`, `Dispatched`, `Released`, `Cancelled`, `All`).
   - **New Manual / Fair Orders:** Create single or multi-item offline/fair orders (Paid & Dispatched or Pending Hold) with custom agreed prices, postage, and automatic warehouse/Storefront/report sync.
   - **Lifecycle, Overdue Holds & Refunds:** Confirm payments, dispatch with tracking numbers & notification emails, undo dispatch, highlight overdue holds with one-click **Release Expired Holds**, **Refund / Cancel Paid Orders** (with optional relisting and immediate Sales/VAT report exclusion), send Commercial Invoices, and print **A4 Packing Slips**, **A4 Commercial Invoices**, **4"×6" Shipping Labels**, and cabinet-sorted **Single / Batch Picking Lists** via Apache PDFBox.
4. **Customers (`CustomersScreen.kt`):** Inspect verified collector accounts, saved postal addresses & order histories, approve/revoke **Pay by Invoice** access, block/unblock accounts, edit notes, and trigger password resets.
5. **Storefront CMS (`StorefrontCmsScreen.kt`):** Configure store branding, logo, 8 theme presets + custom hex accent, standalone **Payments** (AES-encrypted PayPal/Stripe/Invoice) and **Email** (encrypted SMTP relay + live test email diagnostics) tabs, Markdown **Content Pages** (`About`, `Terms & Guarantee`, `Contact`), **Flash Announcement** banner (headline, expiry date, CTA link), shipping rates, and price bands.
6. **Reports (`ReportsScreen.kt`):** Sales & Profit Ledger with date range filtering, cost basis vs gross revenue, net profit, UK/EU Margin Scheme VAT calculation, collector popularity analytics (country, category, value band, monthly, channel), and a **Plugins** export menu powered by built-in CSV/HTML report plugins and optional user-enabled local scripts.
7. **Settings (`AuditAndSettingsScreen.kt` — 6 Tabs):**
   - **Connectivity:** Sub-tabs for **Storefront & Pulse** (Storefront URL & API key, **API Key Rotation** for `omnix_sk_...` & `omnix_pk_...`, **Pair Omnix Pulse App** ZXing QR encoding `omnixpulse://pair?...`) and **Daemon & Local API** (background autostart daemon toggle, sync interval, Local IPC Bearer token). If a rotated Storefront API key is lost or out of sync with the server, see **Emergency API Key Recovery (Clearing DB-Stored Keys)** in `omnix-storefront/README.md` to clear the DB-stored key and revert to `.env`'s `OMNIX_API_KEY`.
   - **Data & Backups:** Sub-tabs for **Omnix Database** (warehouse DB file/folder picker and embedded **Sync Check / Drift Auditor** detecting and resolving `PRICE_DRIFT`, `ORPHAN_LISTING`, and `GHOST_HOLD`), **Backups & Vault** (split **Local Rollback** vs **Off-PC Disaster Backup** health cards, hybrid `.omnixbak` setup wizard & key rotation, **Print / Save Emergency Recovery Sheet (PDF)**, scheduled local/off-PC auto-backups with mandatory off-site encryption gate and optional `FULL_SUITE` warehouse bundling, **Zero-Knowledge Storefront Vault** controls, **Export Backup...**, **Create Fair / Complete Backup...**, **Quick Snapshot**, passphrase/suite **Restore Backup...**, and **Rebuild Storefront from Local Master**), and **Import, Export & Reset** (**External & Legacy Data Import (OCF)**, **Open Shop Data Export (OCF & CSV)**, and collapsible **Danger Zone** reset).
   - **Plugins:** Manage **BackOffice Plugins** (built-in CSV/HTML report exporters, bundled Python Margin VAT sample plugin, and custom local scripts with schema-driven config and lifecycle hooks—see **[Plugin Contract](docs/PLUGIN_CONTRACT.md)**) alongside Storefront adapter capability inspection and live Shipping (`shipping:flat-rate`) / Tax (`tax:noop`, `tax:fixed-rate`) configuration.
   - **Policies:** Allow £0.00 listings, Minimum Order/Basket Value, Sold & Archive retention window, and OFAC jurisdiction policy view.
   - **Printers:** `VIEWER` vs `DIRECT` OS/CUPS printer routing + test prints for A4 Documents, A4 Invoices, and 4"×6" Thermal Labels.
   - **Templates:** Live template editors & previews for 4"×6" Shipping Labels, A4 Packing Slips, A4 Commercial Invoices, and Transactional/Reply Emails.
- **Navigation Rail & Persistent Footer (`AppNavigationShell.kt`, `HealthIndicatorBar.kt`):** Left rail includes an **About** dialog (`AboutBackofficeDialog.kt`, styled to match Omnix Desktop and also accessible by clicking the Omnix logo) showing app version, database schema version, and third-party software credits, plus a **Quit** item when running in daemon/tray mode. Persistent footer shows live Local Service, Omnix DB, Storefront Cloud (`StorefrontPulseDrawer` with `Off-PC Backup` parity row), and `Off-PC Backup` (`Protected` / `Drive Unplugged` / `Local Only`) status pills plus ambient action badges.

---

## Project Structure

- `/backoffice-contract` — Pure Kotlin Multiplatform client/domain contract (zero SQLDelight, zero Ktor Server, zero `Dispatchers.IO`): `BackofficeEngine` port interfaces (`BackofficeEnginePorts.kt`), `RemoteBackofficeEngine`, JSON-RPC wire protocol (`BackofficeEngineRpcProtocol.kt`), domain models & DTOs, `BackofficeSettingKeys`, `OrderSlipGenerator`, `SkuGenerator`, `SpecimenDescriptionFormatter`, `PlatformDispatchers`, `KmpPlatformSupport`, `DatabaseBackupController`, `OmnixBackupCrypto`, `FilesystemPermissionHardener`, and `QrCodeGenerator`.
- `/backoffice-core` — Compose-free backend engine (depends on `:backoffice-contract`): SQLDelight database (`BackofficeDatabase.sq`, `BackofficeDatabaseFactory.jvm.kt`), `BackofficeRepository`, `LocalBackofficeEngine`, `SqliteWarehouseGateway`, `SqliteDatabaseBackupManager`, `StorefrontApiClient`, `StorefrontSyncOrchestrator`, `BackofficeServiceHost`, `BackofficeLocalApiServer`, `BackofficeEngineRpcRoutes`, `PdfOrderSlipPrinter`, and `ShopDataExporter`.
- `/backoffice-ui` — Pure Compose Multiplatform UI (`commonMain` depends solely on `:backoffice-contract` — zero SQLDelight or `:backoffice-core` dependency): all 7 screens, ViewModels, coordinators, `BackofficeAppSession`, design tokens, and Compose resources (`App.kt`, `AppNavigationShell.kt`).
- `/backoffice-daemon` — Headless JVM daemon entrypoint (`HeadlessMain.kt`) depending solely on `:backoffice-core` (zero Compose dependencies) for NAS, Docker, VPS, and systemd deployments.
- `/desktopApp` — Compose Desktop JVM entrypoint (`Main.kt`), System Tray integration, single-instance lock, optional remote thin-client launcher (`--remote-url` / `--remote-token`), and native packaging configuration (`mainClass = "org.edranor.omnix.backoffice.MainKt"`).

---

## Runtime Configuration (CLI Flags & Environment Variables)

| CLI Flag | Environment Variable | Default | Purpose |
| :--- | :--- | :--- | :--- |
| `--headless` | `OMNIX_HEADLESS` | `false` | Run without Compose/AWT UI (`BackofficeServiceHost.awaitShutdown()`). |
| `--daemon` / `--minimized` | — | `false` | Start desktop UI in daemon mode (minimized to tray where available; closing the window keeps the service running in the background even on Linux GNOME without a tray, with a sidebar **Quit** button to exit). |
| — | `OMNIX_FORCE_TRAY` | `false` | Force system tray minimize-on-close on Linux GNOME if an XEmbed tray extension is installed. |
| `--data-dir=<path>` | `OMNIX_DATA_DIR` | OS app-data dir | Directory for `backoffice.db` (also overridable via `-Dbackoffice.db.path=<file>`). |
| `--api-host=<host>` | `OMNIX_API_HOST` | `127.0.0.1` | Bind address for `BackofficeLocalApiServer` (use `0.0.0.0` for LAN/NAS/cloud daemon). |
| `--api-port=<port>` | `OMNIX_API_PORT` | `8090` | HTTP port for IPC and `/api/v1/engine/*` endpoints. |
| `--api-token=<token>` | `OMNIX_API_TOKEN` | auto-generated | Explicit Bearer token for `/api/v1/*` routes (prefer env var over CLI arg in production). |
| `--allow-browser-same-origin` | `OMNIX_ALLOW_BROWSER_SAME_ORIGIN` | `false` | Allow same-origin browser requests while still rejecting cross-origin (`403`) and enforcing Bearer auth. |
| `--remote-url=<url>` | `OMNIX_REMOTE_URL` | unset | Launch `:desktopApp` as a thin client connected to a remote `:backoffice-daemon`. |
| `--remote-token=<token>` | `OMNIX_REMOTE_TOKEN` | unset | Bearer token used by `RemoteBackofficeEngine` when connecting to `--remote-url`. |
| — | `OMNIX_WAREHOUSE_DB_PATH` | unset | One-time bootstrap path for Omnix Warehouse SQLite DB/folder if not yet configured. |
| — | `OMNIX_STOREFRONT_URL` / `OMNIX_STOREFRONT_TOKEN` | unset | One-time bootstrap Storefront URL and `omnix_sk_...` API key if not yet configured. |

---

## Running, Packaging & Testing

```bash
# Run Omnix BackOffice desktop UI (local embedded engine)
./gradlew :desktopApp:run

# Run minimized in background system tray (--daemon)
./gradlew :desktopApp:run --args="--daemon"

# Run pure headless daemon (no Compose/UI) for NAS / Docker / systemd
OMNIX_API_HOST=0.0.0.0 OMNIX_API_TOKEN=<secret-token> ./gradlew :backoffice-daemon:run

# Optional Linux systemd --user service (auto-restart, journalctl logs, GNOME notify-send toasts;
# launching Omnix BackOffice GUI automatically attaches to the running local service)
mkdir -p ~/.config/systemd/user && cp docs/omnix-backoffice.service ~/.config/systemd/user/
systemctl --user daemon-reload && systemctl --user enable --now omnix-backoffice

# Optional system-wide Linux server template (NAS / VPS; see docs/omnix-backoffice-system.service)
sudo cp docs/omnix-backoffice-system.service /etc/systemd/system/omnix-backoffice.service
# For Linux (systemd), macOS (launchd), and Windows (Task Scheduler / WinSW) service guides, see docs/BACKGROUND_SERVICES.md

# Run desktop UI as a thin remote client connected to a headless daemon (LAN/NAS/Tailscale/Cloud)
OMNIX_REMOTE_URL=http://<daemon-host>:8090 OMNIX_REMOTE_TOKEN=<secret-token> ./gradlew :desktopApp:run

# Run the packaged jlink desktop app image (closest to installed release)
./gradlew :desktopApp:runDistributable

# Package native OS installer (.deb, .dmg, or .msi)
./gradlew :desktopApp:packageDistributionForCurrentOS

# Run all unit, integration, and architecture guard tests across all 5 modules
./gradlew check

# Compile desktop JVM target
./gradlew :desktopApp:compileKotlin
```
