# Omnix BackOffice — User Guide

Welcome to **Omnix BackOffice** — your personal sales desk, listing manager, order tracker, and website editor for selling items from your Omnix collection online.

---

## How the Pieces Fit Together

Think of the Omnix ecosystem as three parts:

1. **Omnix Desktop** — Your private collection catalog (coins, banknotes, stamps, etc.), including your purchase prices, provenance notes, and cabinet/tray storage locations.
2. **Omnix BackOffice** *(this app)* — Your selling desk. It reads the items you mark **For Sale** in Omnix Desktop, publishes them to your online shop, tracks orders, holds, enquiries, and sales reports, and keeps automatic backups.
3. **Omnix Storefront** — Your public website where buyers browse, ask questions, and place orders 24/7 (even while your computer is turned off).

> **Your private data stays private:** Purchase prices, profit margins, provenance notes, and physical storage locations stay on your computer and are never published to your public website.

---

## First-Time Setup (4 Quick Steps)

### Step 1 — Connect Your Omnix Database
1. Open **Settings → Data & Backups → Omnix Database**.
2. Click **Pick File** (e.g., `coins.db`) or **Pick Folder** (e.g., `~/Documents/Omnix/Data/Databases` to include all of your collection databases).
3. Check that the status pill turns green (**CONNECTED**) and lists your database(s).

### Step 2 — Connect Your Storefront
1. Open **Settings → Connectivity → Storefront & Pulse**.
2. Enter your **Storefront URL** (e.g., `https://yourshop.example.co.uk`) and **Storefront API Token**.
3. Click **Save Connectivity**.
4. *(Optional)* To pair the **Omnix Pulse** mobile app, click **Pair Omnix Pulse (QR)** and scan the code.

### Step 3 — Link Omnix Desktop *(Optional, for instant push)*
If you want Omnix Desktop to push changes directly to BackOffice while both apps are open:
1. Open **Settings → Connectivity → Daemon & Local API**.
2. Copy the **Local API Bearer Token** (click the copy icon).
3. Paste it into Omnix Desktop's BackOffice integration settings.

### Step 4 — Turn On Backups
1. Open **Settings → Data & Backups → Backups & Vault**.
2. Local rollback snapshots are created automatically in your computer's private app folder.
3. For off-PC protection (cloud drive, USB stick, or Storefront Vault), click **Set Up Encryption...**, save or print your **Recovery PDF** somewhere safe, choose your backup folder or enable **Storefront Vault**, and click **Save Backup Settings**.

> **Important:** Keep your **Recovery Passphrase** safe (print the Recovery PDF or store it in a password manager). Encrypted `.omnixbak` backups cannot be opened without it.

---

## Day-to-Day Guide

### Dashboard
Your home screen for checking everything at a glance:
- **Getting Started Checklist:** On a fresh install, a compact 3-step checklist guides you through connecting your Omnix database, connecting your Storefront, and turning on Off-PC Backups (it disappears automatically once complete, or you can click **Dismiss**).
- **Status Pills:** Shows whether the background sync daemon, your Omnix database, and your Storefront are online.
- **Key Numbers:** Active listings & total value, Exceptions needing attention, Active Holds & Orders needing dispatch, Unread Enquiries, and Recent Sales (automatically matching the time window you choose in **Listings → Sold & Archive** — 30/60/90/365 days or All Time).
- **Sync Now:** Runs an immediate sync with your Storefront (normally this happens automatically in the background).

### Listings
Manage everything you have for sale:
- **Active:** Items currently live on your Storefront. You can view details, adjust status, or open their public link.
- **Exceptions & Unpublished:** Items marked **For Sale** in Omnix Desktop that couldn't be published yet (for example, missing a photo, missing a £ price, or missing required catalog details). Click an item to fix it directly or use **Bulk Publish** once fixed.
- **Sold Archive:** History of sold and ended listings, filterable by time window (30/60/90/365 days or All).

### Fulfillment (Orders, Holds & Enquiries)
Handle buyer activity in one place:
- **Enquiries:** Read buyer messages and reply or convert an enquiry into a reserved hold.
- **Orders & Holds:** View active holds awaiting payment and paid orders awaiting dispatch.
  - **New Manual Order:** Click **New Manual Order** to record an in-person, coin fair, phone, or email sale (single or multi-item), either as **Paid Now** (optionally marked handed over/dispatched immediately) or as a **Hold** awaiting payment.
  - Mark holds as **Paid** when payment arrives, extend a hold by 7 days, or release an unpaid hold.
  - **Overdue Holds:** Holds past their expiry date are highlighted as **OVERDUE**, with a one-click **Release Expired Holds** banner to restore unclaimed items back to Active.
  - Enter tracking details and mark orders as **Dispatched** (or **Undo Dispatch** if needed).
  - **Refund / Cancel Paid Order:** Expand any paid or dispatched order and click **Refund / Cancel** to record a return or cancellation, exclude it from Sales & VAT reports, and choose whether to relist the item(s) as Active or mark them Ended (see **Making Refunds** below).
  - Print **Picking Lists**, **Packing Slips**, **Invoices**, and **Shipping Labels** straight from the order.

### Making Refunds
By design, **Omnix BackOffice and Omnix Storefront do not initiate PayPal refunds via API**. Keeping actual money movement in PayPal ensures that even if a Storefront API key were ever compromised, no funds can be moved out of your PayPal account, and every refund stays protected by PayPal's 2FA, dispute/chargeback checks, and fee adjustments.

**Recommended refund workflow:**
1. **Locate the payment reference** on the order in **Fulfillment → Orders & Holds** (for PayPal orders, this is stored as `paypal_<captureId>`).
2. **Issue the refund externally:**
   - **PayPal:** Open the transaction in your PayPal Business dashboard (directly via `https://www.paypal.com/activity/payment/<captureId>`, or by searching the Order Number / Capture ID) and issue the full or partial refund.
   - **Bank Transfer / Invoice:** Send the refund directly from your bank account.
3. **Record the refund in BackOffice:** Expand the paid or dispatched order and click **Refund / Cancel** to exclude it from Sales & VAT Margin Scheme reports, record any notes, and choose whether to return the item(s) to **Active** stock or mark them **Ended**.

### Customers
Your buyer directory, synced with Storefront:
- View a customer's past orders and contact details.
- Approve trusted buyers for **Pay by Invoice** (bank transfer / cheque / postal order holds).

### Storefront
Customise your public website without touching server files — click **Save & Publish to Storefront** in the top-right corner when you finish editing:
- **Branding:** Store name, tagline, public URL, colour theme preset, logo, and hero banner.
- **Payments:** Turn on/off **PayPal**, **Stripe (Card)**, and **Pay by Invoice**, and enter your gateway keys.
- **Email:** Configure outbound SMTP settings for order confirmations and send a **Test Email**.
- **Content Pages:** Edit your About, Terms & Shipping, and Contact pages with a live preview.
- **Announcement:** Publish a temporary **Flash Announcement** banner on your Storefront (e.g., holiday dispatch dates or weekend offers) with an optional expiry date and link.
- **Price Bands:** Define the price filter ranges shown to buyers on your website.

### Reports
Track performance and prepare tax figures:
- **Templates:** Sales & Margin Ledger, UK Tax Year summary, VAT Margin Scheme, and **Collection Performance & Margin** (breakdown by Country, Category, Value Band, Month, and Channel).
- **Date Range:** Quick periods (Month, Quarter, UK Tax Year, Year) or a custom date range.
- **Export:** Save any report directly to **CSV** for Excel, LibreOffice, or your accountant.

### Settings
Six focused tabs to configure BackOffice:
- **Connectivity:** Storefront URL/token, Pulse pairing, background sync daemon, autostart, Local IPC token, and **Notifications & Email Alerts** (toggle desktop popups and optional SMTP email alerts for orders, enquiries, and backup/sync warnings).
- **Data & Backups:**
  - *Omnix Database* — Choose your database file/folder and run **Sync Check** or **Reconcile Catalog** to spot any drift between Omnix and Storefront.
  - *Backups & Vault* — Local snapshots, scheduled off-PC backups, encryption, and Storefront Vault restore.
  - *Import, Export & Reset* — OCF archive import, Open Shop Data Export, and the collapsed **Danger Zone** reset tool.
- **Plugins:** Configure shipping rates and tax plugins synced to Storefront.
- **Policies:** Zero-price rules, hold durations, and minimum bundle value.
- **Printers:** Default printer and label/slip settings.
- **Templates:** Packing slip header, invoice footer, and email templates.
- **About:** Click **About** at the bottom of the left sidebar (or click the Omnix logo) to view your app version, database schema version, and open-source credits.
- **Quit:** When running in background daemon or system tray mode, click **Quit** at the bottom of the left sidebar (or **Exit** in the system tray menu) to stop the background service and exit completely.

---

## Common Questions & Troubleshooting

**Why are some of my For Sale items in "Exceptions" instead of "Active"?**
BackOffice checks that every item has at least one photo and a price above £0.00 (unless zero-price items are enabled in **Settings → Policies**). Open **Listings → Exceptions & Unpublished** to see the exact reason on each item.

**My first full sync with thousands of items is taking a while — is that normal?**
Yes. On a fresh setup, BackOffice uploads all missing item photos and publishes listings in batches of 25. Once the initial upload finishes, everyday syncs only send changes and take a couple of seconds.

**I closed the window — is BackOffice still running?**
If the background daemon is enabled and either your desktop has a system tray or BackOffice was launched in daemon/autostart mode (`--daemon`), closing the window hides BackOffice in the background so orders, enquiries, and backups keep running. Relaunch the app to bring the window back, or click **Quit** at the bottom of the left sidebar (or **Exit** in the tray menu) to stop the service completely. On desktops without a visible tray (such as stock Linux GNOME) when launched normally without `--daemon`, closing the window exits immediately.

**What happens if my computer is turned off when someone places an order?**
Orders and enquiries sit safely on your Storefront website. As soon as you open BackOffice again, they sync down automatically.

**I lost my backup encryption passphrase — what do I do?**
Encrypted `.omnixbak` files cannot be decrypted without the passphrase. If your local `backoffice.db` and `omnix.db` are still intact, go to **Settings → Data & Backups → Backups & Vault** and click **Rotate Key...** to create a new passphrase and print a fresh **Recovery PDF**.

**My Storefront API token stopped working after a key rotation or backup restore — how do I recover?**
Once you rotate your Storefront API key in BackOffice, Storefront saves the new key in its SQLite database and ignores the original `OMNIX_API_KEY` in `.env`. If BackOffice no longer has the latest rotated key, clear the DB-stored key on your Storefront server by following **Emergency API Key Recovery (Clearing DB-Stored Keys)** in `omnix-storefront/README.md`, then reconnect using your `.env` `OMNIX_API_KEY` in **Settings → Connectivity → Storefront & Pulse** and rotate the key again.
