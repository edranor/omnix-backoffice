# Omnix BackOffice (`omnix-backoffice`)

**Commercial Operations, Immutable SKU Authority, Fulfillment, Accounting & Storefront CMS Desk for the Omnix Ecosystem**

`omnix-backoffice` is a Kotlin & Compose Multiplatform desktop application (plus optional headless `--daemon` background tray service) that bridges the offline **Omnix Desktop** SQLite catalog (`~/Documents/Omnix/Data/Databases`) with the public **Omnix Storefront** (`omnix-storefront`) and **Omnix Pulse** mobile monitor (`omnix-pulse`).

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

### 3. Always-On Sync Orchestrator, Local IPC Server (`:8090`) & Background Daemon
- **Local Single-Instance & Omnix IPC Server (`BackofficeLocalApiServer.kt`):** Listens strictly on `127.0.0.1:8090` (enforcing loopback `Host` header validation, rejecting browser `Origin`/`Referer`/`Sec-Fetch-*` headers with `403`, and optionally requiring `Authorization: Bearer <local_ipc_token>` on mutating/listing/sync routes):
  - `GET /api/v1/health`
  - `GET /api/v1/adapters/capabilities`
  - `POST /api/v1/local/show-window` (focuses existing instance from tray/CLI or Omnix Desktop)
  - `GET|POST /api/v1/listings`, `PUT|DELETE /api/v1/listings/{id}`
  - `GET /api/v1/sync/updates`, `POST /api/v1/sync/ack`
- **Daemon & OS Login Autostart (`Main.kt`, `AutostartManager.jvm.kt`):** Supports `--daemon` / `--minimized` system tray operation with desktop notifications and autostart registration on Linux (`~/.config/autostart/omnix-backoffice.desktop`), macOS (`~/Library/LaunchAgents/org.edranor.omnix.backoffice.plist`), and Windows (`HKCU\...\Run\OmnixBackOffice`).
- **Real-Time Sync (`StorefrontSyncOrchestrator.kt`):** Combines SSE wakeups (`GET /api/v1/sync/stream`) and periodic polling, drains remote `QUEUED` listings (`drainHoldingQueue`), pulls/acknowledges `sync_events`, mirrors Storefront orders/customers/CMS assets locally, auto-publishes staged warehouse items, detects warehouse edits via SHA-256 revision hashing, runs scheduled local/off-PC auto-backups + daily Storefront Vault uploads, and reports parity + split backup telemetry (`lastBackupAt`, `localBackupStatus`, `offPcBackupStatus`, `lastOffPcBackupAt`, `backupEncrypted`) via `POST /api/v1/sync/heartbeat`.

---

### 4. Seven Top-Level Workspaces (`App.kt`)
1. **Dashboard (`DashboardScreen.kt`):** Operational KPIs, clickable Off-PC Disaster Backup status bar (when non-`GREEN`), Storefront Pulse summary banner (including `Off-PC Backup` status chip), recent sync audit feed, and quick-sync trigger.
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
   - **Connectivity:** Storefront URL & API key, **API Key Rotation** (`omnix_sk_...` & `omnix_pk_...`), **Pair Omnix Pulse App** (`QrCodeGenerator.jvm.kt` ZXing QR encoding `omnixpulse://pair?...`), Omnix Warehouse DB folder picker, background autostart daemon toggle, split **Local Rollback** vs **Off-PC Disaster Backup** health cards, hybrid `.omnixbak` setup wizard & key rotation, **Print / Save Emergency Recovery Sheet (PDF)**, scheduled local/off-PC auto-backups (with mandatory off-site encryption gate and optional `FULL_SUITE` warehouse bundling), **Zero-Knowledge Storefront Vault** controls, **Export Backup...**, **Create Fair / Complete Backup...**, **Quick Snapshot**, passphrase/suite **Restore Backup...**, **Rebuild Storefront from Local Master**, **External & Legacy Data Import (OCF)** (`omnix_common_v1` / `omnix_catalog_v1`), **Open Shop Data Export (OCF & CSV)** (`ShopDataExporter.kt`), and guarded Storefront tracking reset.
   - **Channels & Plugins:** Adapter capability inspection and live Storefront Shipping (`shipping:flat-rate`) / Tax (`tax:noop`, `tax:fixed-rate`) configuration.
   - **Policies:** Allow £0.00 listings, Minimum Order/Basket Value, Sold & Archive retention window, and OFAC jurisdiction policy view.
   - **Printers:** `VIEWER` vs `DIRECT` OS/CUPS printer routing + test prints for A4 Documents, A4 Invoices, and 4"×6" Thermal Labels.
   - **Templates:** Live template editors & previews for 4"×6" Shipping Labels, A4 Packing Slips, A4 Commercial Invoices, and Transactional/Reply Emails.
   - **Sync Check (`DriftAuditorTab`):** Detects and resolves `PRICE_DRIFT`, `ORPHAN_LISTING`, and `GHOST_HOLD` across Storefront and Warehouse.
- **Persistent Footer (`HealthIndicatorBar.kt`):** Live Local Service, Omnix DB, Storefront Cloud (`StorefrontPulseDrawer` with `Off-PC Backup` parity row), and `Off-PC Backup` (`Protected` / `Drive Unplugged` / `Local Only`) status pills plus ambient action badges.

---

## Project Structure

- `/backoffice-core` — Compose-free core engine: SQLDelight database (`BackofficeDatabase.sq`, `BackofficeDatabaseFactory.jvm.kt`), `BackofficeRepository`, `SqliteWarehouseGateway`, `SqliteDatabaseBackupManager`, `OmnixBackupCrypto`, `FilesystemPermissionHardener`, `StorefrontApiClient`, `StorefrontSyncOrchestrator`, `BackofficeServiceHost`, `BackofficeLocalApiServer`, `PdfOrderSlipPrinter`, and `ShopDataExporter`.
- `/backoffice-ui` — Compose Multiplatform UI screens, ViewModels, `BackofficeAppSession`, design tokens, and Compose resources (`App.kt`, `AppNavigationShell.kt`).
- `/backoffice-daemon` — Headless JVM daemon entrypoint (`HeadlessMain.kt`) depending solely on `:backoffice-core` (zero Compose dependencies) for NAS, Docker, and systemd deployments.
- `/desktopApp` — Compose Desktop JVM entry point (`Main.kt`), System Tray integration, single-instance lock, and native packaging configuration (`mainClass = "org.edranor.omnix.backoffice.MainKt"`).

---

## Running, Packaging & Testing

```bash
# Run Omnix BackOffice desktop UI
./gradlew :desktopApp:run

# Run minimized in background system tray (--daemon)
./gradlew :desktopApp:run --args="--daemon"

# Run pure headless daemon (no Compose/UI)
./gradlew :backoffice-daemon:run

# Run desktop UI as a thin remote client connected to a headless daemon (LAN/NAS/Tailscale)
./gradlew :desktopApp:run --args="--remote-url=http://127.0.0.1:8090 --remote-token=<token>"

# Package native OS installer (.deb, .dmg, or .msi)
./gradlew :desktopApp:packageDistributionForCurrentOS

# Run all unit tests across core, UI, and daemon modules
./gradlew check

# Compile desktop JVM target
./gradlew :desktopApp:compileKotlin
```
