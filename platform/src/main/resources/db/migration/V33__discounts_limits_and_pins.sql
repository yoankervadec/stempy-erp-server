-- Discounts, reason codes, limits per role and approvals by PIN (docs/ARCHITECTURE.md §32.5, §32.7, §32.9 step 3).

-- ---- reason codes: why a discount, a price override, a return... (shared with the POS, §33) ----

CREATE TABLE `reason_codes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  -- DISCOUNT, PRICE_OVERRIDE, RETURN, PAID_OUT, NO_SALE, VOID, PRICE_ADJUSTMENT
  `kind` VARCHAR(20) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_reason_codes_live` (`company_id`, `code`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- what each role may take off a price, install-wide as roles are (§16) ----
-- A user's limit is the highest of their enabled roles in the company; no row: nothing.

CREATE TABLE `discount_limits` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `role_id` BIGINT UNSIGNED NOT NULL,
  `max_line_discount_percent` DECIMAL(5, 2) NOT NULL DEFAULT 0,
  `max_document_discount_percent` DECIMAL(5, 2) NOT NULL DEFAULT 0,
  `may_override_price` BOOLEAN NOT NULL DEFAULT FALSE,
  -- how far below the list price an override may go
  `max_price_override_percent` DECIMAL(5, 2) NOT NULL DEFAULT 0,
  `may_sell_below_cost` BOOLEAN NOT NULL DEFAULT FALSE,
  `may_use_historical_price` BOOLEAN NOT NULL DEFAULT FALSE,
  `may_adjust_price` BOOLEAN NOT NULL DEFAULT FALSE,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  CONSTRAINT `chk_discount_limits_percents` CHECK (
    `max_line_discount_percent` BETWEEN 0 AND 100
    AND `max_document_discount_percent` BETWEEN 0 AND 100
    AND `max_price_override_percent` BETWEEN 0 AND 100),
  UNIQUE KEY `uq_discount_limits_live` (`role_id`, `live_key`),
  FOREIGN KEY (`role_id`) REFERENCES `roles`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- a user's PIN: to approve above someone's limit, and later to switch cashiers ----

ALTER TABLE `users`
  ADD COLUMN `pin_hash` VARCHAR(255) NULL AFTER `name`,
  ADD COLUMN `pin_set_at` DATETIME NULL AFTER `pin_hash`;

-- ---- discounts on sales invoices and credit notes (§32.5) ----

ALTER TABLE `sales_invoice_lines`
  -- what PricingApi gave, when the product is priced in the invoice's currency
  ADD COLUMN `list_price` DECIMAL(19, 4) NULL AFTER `unit_of_measure_id`,
  ADD COLUMN `price_override_reason_code` VARCHAR(20) NULL AFTER `unit_price`,
  -- one or the other
  ADD COLUMN `discount_percent` DECIMAL(5, 2) NULL AFTER `price_override_reason_code`,
  ADD COLUMN `discount_amount` DECIMAL(19, 4) NULL AFTER `discount_percent`,
  ADD COLUMN `discount_reason_code` VARCHAR(20) NULL AFTER `discount_amount`,
  -- the line's share of the document's discount
  ADD COLUMN `order_discount_amount` DECIMAL(19, 4) NOT NULL DEFAULT 0 AFTER `discount_reason_code`,
  ADD COLUMN `approved_by_user_id` BIGINT UNSIGNED NULL AFTER `tax_amount`,
  ADD CONSTRAINT `chk_sales_invoice_lines_discount` CHECK (
    (`discount_percent` IS NULL OR `discount_percent` BETWEEN 0 AND 100)
    AND (`discount_amount` IS NULL OR `discount_amount` >= 0)),
  ADD CONSTRAINT `fk_sales_invoice_lines_approved_by` FOREIGN KEY (`approved_by_user_id`) REFERENCES `users`(`id`);

ALTER TABLE `sales_invoices`
  ADD COLUMN `discount_percent` DECIMAL(5, 2) NULL AFTER `notes`,
  ADD COLUMN `discount_amount` DECIMAL(19, 4) NULL AFTER `discount_percent`,
  ADD COLUMN `discount_reason_code` VARCHAR(20) NULL AFTER `discount_amount`,
  ADD COLUMN `discount_approved_by_user_id` BIGINT UNSIGNED NULL AFTER `discount_reason_code`,
  ADD COLUMN `line_discount_total` DECIMAL(19, 4) NOT NULL DEFAULT 0 AFTER `subtotal`,
  ADD COLUMN `order_discount_total` DECIMAL(19, 4) NOT NULL DEFAULT 0 AFTER `line_discount_total`,
  ADD CONSTRAINT `chk_sales_invoices_discount` CHECK (
    (`discount_percent` IS NULL OR `discount_percent` BETWEEN 0 AND 100)
    AND (`discount_amount` IS NULL OR `discount_amount` >= 0)),
  ADD CONSTRAINT `fk_sales_invoices_discount_approved_by` FOREIGN KEY (`discount_approved_by_user_id`)
    REFERENCES `users`(`id`);
