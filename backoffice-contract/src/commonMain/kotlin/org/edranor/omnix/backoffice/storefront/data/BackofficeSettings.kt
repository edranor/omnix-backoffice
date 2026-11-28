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

package org.edranor.omnix.backoffice.storefront.data

import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig

/**
 * Single source of truth for all backoffice key-value setting names stored in `app_settings`.
 */
object BackofficeSettingKeys {
    // Connectivity & Sync
    const val STOREFRONT_URL = "storefront_url"
    const val STOREFRONT_TOKEN = "storefront_token"
    const val STOREFRONT_KEY_AUTO_ROTATE_DAYS = "storefront_key_auto_rotate_days"
    const val STOREFRONT_KEY_LAST_ROTATED_AT = "storefront_key_last_rotated_at"
    const val PULSE_API_KEY = "pulse_api_key"
    const val LOCAL_IPC_TOKEN = "local_ipc_token"
    const val STOREFRONT_SYNC_INTERVAL = "storefront_sync_interval"
    const val STOREFRONT_SYNC_CURSOR = "storefront_sync_cursor"
    const val LAST_SYNCED_STOREFRONT_URL = "last_synced_storefront_url"
    const val SYNC_DAEMON_PAUSED = "sync_daemon_paused"
    const val WAREHOUSE_DB_PATH = "warehouse_db_path"
    const val OMNIX_DESKTOP_API_PORT = "omnix_desktop_api_port"

    // Storefront Branding & CMS
    const val STOREFRONT_NAME = "storefront_name"
    const val STOREFRONT_TAGLINE = "storefront_tagline"
    const val STOREFRONT_PUBLIC_URL = "storefront_public_url"
    const val STOREFRONT_THEME = "storefront_theme"
    const val STOREFRONT_ACCENT = "storefront_accent"
    const val STOREFRONT_LOGO_HASH = "storefront_logo_hash"
    const val STOREFRONT_BANNER_HASH = "storefront_banner_hash"
    const val STOREFRONT_CONFIG_JSON = "storefront_config_json"
    const val STOREFRONT_PLUGINS_JSON = "storefront_plugins_json"
    const val BACKOFFICE_PLUGINS_CONFIG_JSON = "backoffice_plugins_config_json"
    const val BACKOFFICE_CUSTOM_PLUGINS_JSON = "backoffice_custom_plugins_json"
    const val DEFAULT_REPORT_EXPORT_DIR = "default_report_export_dir"
    const val STOREFRONT_CONFIG_DIRTY = "storefront_config_dirty"

    // Publishing Policies & Listings
    const val ALLOW_ZERO_PRICE_ITEMS = "allow_zero_price_items"
    const val MINIMUM_BUNDLE_VALUE = "minimum_bundle_value"
    const val LISTINGS_SHOW_SOLD_TAB = "listings_show_sold_tab"
    const val LISTINGS_ARCHIVE_WINDOW = "listings_archive_window"

    // Shipping & Payments
    const val SHIPPING_RATE_OPTIONS_JSON = "shipping_rate_options_json"
    const val SHIPPING_RATE_UK = "shipping_rate_uk"
    const val SHIPPING_RATE_EUROPE = "shipping_rate_europe"
    const val SHIPPING_RATE_ROW = "shipping_rate_row"
    const val SHIPPING_RESTRICTED_NOTICE = "shipping_restricted_notice"
    const val PAYMENT_ENABLE_STRIPE = "payment_enable_stripe"
    const val PAYMENT_ENABLE_PAYPAL = "payment_enable_paypal"
    const val PAYMENT_ENABLE_INVOICE = "payment_enable_invoice"
    const val PAYMENT_PAYPAL_ENV = "payment_paypal_env"
    const val PAYMENT_PAYPAL_CLIENT_ID = "payment_paypal_client_id"
    const val PAYMENT_PAYPAL_SECRET = "payment_paypal_secret"
    const val PAYMENT_STRIPE_PUB = "payment_stripe_pub"
    const val PAYMENT_STRIPE_SEC = "payment_stripe_sec"

    // SMTP
    const val SMTP_HOST = "smtp_host"
    const val SMTP_PORT = "smtp_port"
    const val SMTP_SECURE = "smtp_secure"
    const val SMTP_USER = "smtp_user"
    const val SMTP_PASS = "smtp_pass"
    const val SMTP_FROM = "smtp_from"

    // Printers & Documents
    const val PRINTER_DOCUMENT = "printer_document"
    const val PRINTER_LABEL = "printer_label"
    const val PRINTER_INVOICE = "printer_invoice"
    const val PRINT_OUTPUT_MODE = "print_output_mode"
    const val PRINT_TARGET = "print_target"

    // Shipping Label & Packing Slip Templates
    const val SHIPPING_LABEL_RETURN_ENABLED = "shipping_label_return_enabled"
    const val SHIPPING_LABEL_RETURN_NAME = "shipping_label_return_name"
    const val SHIPPING_LABEL_RETURN_ADDRESS = "shipping_label_return_address"
    const val SHIPPING_LABEL_FOOTER_NOTE = "shipping_label_footer_note"
    const val SHIPPING_LABEL_PRINT_ORDER_REF = "shipping_label_print_order_ref"
    const val PACKING_SLIP_HEADER = "packing_slip_header"
    const val PACKING_SLIP_TAGLINE = "packing_slip_tagline"
    const val PACKING_SLIP_INSTRUCTIONS = "packing_slip_instructions"
    const val PACKING_SLIP_FOOTER_NOTE = "packing_slip_footer_note"
    const val PACKING_SLIP_REMITTANCE_HOLDS_ONLY = "packing_slip_remittance_holds_only"
    const val PACKING_SLIP_SHOW_TAX = "packing_slip_show_tax"
    const val SELLER_POSTAL_ADDRESS = "seller_postal_address"
    const val SELLER_PAYMENT_INSTRUCTIONS = "seller_payment_instructions"

    // Invoicing
    const val INVOICE_PREFIX = "invoice_prefix"
    const val INVOICE_DUE_DAYS = "invoice_due_days"
    const val INVOICE_VAT_NUMBER = "invoice_vat_number"
    const val INVOICE_BANK_NAME = "invoice_bank_name"
    const val INVOICE_BANK_ACCOUNT_NAME = "invoice_bank_account_name"
    const val INVOICE_BANK_SORT_CODE = "invoice_bank_sort_code"
    const val INVOICE_BANK_ACCOUNT_NUMBER = "invoice_bank_account_number"
    const val INVOICE_BANK_IBAN = "invoice_bank_iban"
    const val INVOICE_FOOTER_NOTE = "invoice_footer_note"

    // Email Templates
    const val TEMPLATE_EMAIL_DISPATCHED_SUBJECT = "template_email_dispatched_subject"
    const val TEMPLATE_EMAIL_DISPATCHED_BODY = "template_email_dispatched_body"
    const val TEMPLATE_EMAIL_INVOICE_SUBJECT = "template_email_invoice_subject"
    const val TEMPLATE_EMAIL_INVOICE_BODY = "template_email_invoice_body"
    const val TEMPLATE_EMAIL_PAYMENT_SUBJECT = "template_email_payment_subject"
    const val TEMPLATE_EMAIL_PAYMENT_BODY = "template_email_payment_body"
    const val TEMPLATE_EMAIL_ENQUIRY_SUBJECT = "template_email_enquiry_subject"
    const val TEMPLATE_EMAIL_ENQUIRY_BODY = "template_email_enquiry_body"

    // Backup & Vault
    const val AUTO_BACKUP_ENABLED = "auto_backup_enabled"
    const val AUTO_BACKUP_DIR = "auto_backup_dir"
    const val AUTO_BACKUP_INTERVAL_HOURS = "auto_backup_interval_hours"
    const val AUTO_BACKUP_MAX_RETAINED = "auto_backup_max_retained"
    const val BACKUP_PUBLIC_KEY = "backup_public_key"
    const val BACKUP_PRIVKEY_WRAPPED = "backup_privkey_wrapped"
    const val BACKUP_KDF_SALT = "backup_kdf_salt"
    const val BACKUP_KDF_ITERATIONS = "backup_kdf_iterations"
    const val BACKUP_KEY_FINGERPRINT = "backup_key_fingerprint"
    const val BACKUP_ENCRYPT_LOCAL = "backup_encrypt_local"
    const val BACKUP_INCLUDE_WAREHOUSE_DB = "backup_include_warehouse_db"
    const val STOREFRONT_VAULT_ENABLED = "storefront_vault_enabled"
    const val LAST_OFFPC_ENCRYPTED_BACKUP_MS = "last_offpc_encrypted_backup_ms"
    const val STOREFRONT_VAULT_LAST_UPLOADED_MS = "storefront_vault_last_uploaded_ms"

    // Import / Export
    const val OCF_IMPORT_PATH = "ocf_import_path"
    const val DRUPAL_ARCHIVE_ORDERS_PATH = "drupal_archive_orders_path"
    const val SHOP_EXPORT_PATH = "shop_export_path"

    // Desktop Window Geometry
    const val WINDOW_X_DP = "window_x_dp"
    const val WINDOW_Y_DP = "window_y_dp"
    const val WINDOW_WIDTH_DP = "window_width_dp"
    const val WINDOW_HEIGHT_DP = "window_height_dp"
    const val WINDOW_PLACEMENT = "window_placement"

    // First-Run Onboarding
    const val ONBOARDING_CHECKLIST_DISMISSED = "onboarding_checklist_dismissed"

    // Notifications & Email Alerts
    const val NOTIFICATIONS_DESKTOP_ENABLED = "notifications_desktop_enabled"
    const val NOTIFICATIONS_EMAIL_ENABLED = "notifications_email_enabled"
    const val NOTIFICATIONS_EMAIL_RECIPIENT = "notifications_email_recipient"
    const val NOTIFICATIONS_EMAIL_SCOPE = "notifications_email_scope"
}

/**
 * Neutral, non-PII fallback defaults used when merchant profile settings have not yet been configured.
 */
object MerchantDefaults {
    const val STORE_NAME = "Omnix Storefront"
    const val STORE_TAGLINE = "Curated Collectibles"
    const val RETURN_ADDRESS = ""
    const val SHIPPING_LABEL_FOOTER_NOTE = "FRAGILE — PLEASE DO NOT BEND"
    const val PACKING_SLIP_INSTRUCTIONS = "Please quote your order reference with your payment."
    const val PACKING_SLIP_FOOTER_NOTE = "Thank you for collecting with us! 14-day return privilege on original holders."
    const val INVOICE_FOOTER_NOTE = "Payment due within 7 days. Please quote invoice number as payment reference."
    const val SAMPLE_BUYER_NAME = "Alex Collector"
    const val SAMPLE_BUYER_ADDRESS_LINE_1 = "10 Sample Street"
    const val SAMPLE_BUYER_ADDRESS_LINE_2 = "Sampleton"
    const val SAMPLE_BUYER_POSTCODE = "AB1 2CD"
    const val SAMPLE_BUYER_COUNTRY = "United Kingdom"
    const val SAMPLE_BUYER_ADDRESS = "$SAMPLE_BUYER_ADDRESS_LINE_1\n$SAMPLE_BUYER_ADDRESS_LINE_2, $SAMPLE_BUYER_POSTCODE"

    val EMAIL_TEMPLATES = EmailTemplatesConfig()
}
