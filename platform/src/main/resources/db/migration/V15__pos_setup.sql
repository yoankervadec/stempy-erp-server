-- The POS setup (docs/ARCHITECTURE.md §33.2, §33.5, §33.15 step 4a): the company's POS accounts, its tender types,
-- its stores (one per STORE site) and their registers (one per workstation).

-- One live row per company: the accounts the POS posts to beyond the tenders' and the tills' own.
CREATE TABLE `pos_setup` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- where counted cash goes at a session's close (§33.3)
  `safe_account_id` BIGINT UNSIGNED NULL,
  `over_short_account_id` BIGINT UNSIGNED NULL,
  -- the difference when cash is rounded to $0.05 (§33.1)
  `rounding_account_id` BIGINT UNSIGNED NULL,
  -- payments on orders and layaways, a liability until invoiced (§33.6)
  `deposits_account_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_setup_live` (`company_id`, `live_key`),
  UNIQUE KEY `uq_pos_setup_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `safe_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `over_short_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `rounding_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `deposits_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- How a customer pays (§33.5). kind: CASH, CHEQUE, CARD, GIFT_CARD, STORE_CREDIT. A card brand is a CARD tender
-- type of its own. gl_account_id: null for CASH (the register's till account); the clearing or liability account
-- of the others.
CREATE TABLE `tender_types` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `kind` VARCHAR(32) NOT NULL,
  `gl_account_id` BIGINT UNSIGNED NULL,
  -- counted at a session's close (blind count, §33.3)
  `is_counted` BOOLEAN NOT NULL,
  `opens_drawer` BOOLEAN NOT NULL,
  `gives_change` BOOLEAN NOT NULL,
  `may_refund` BOOLEAN NOT NULL,
  `sort_order` INT NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_tender_types_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_tender_types_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `gl_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A STORE site that sells at registers, with its POS policies. One per site.
CREATE TABLE `pos_stores` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `site_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  -- who a cash and carry sale without a customer is invoiced to
  `walk_in_customer_id` BIGINT UNSIGNED NOT NULL,
  -- who a sale goes to when nothing else says (§33.11)
  `default_sales_staff_id` BIGINT UNSIGNED NULL,
  `return_days` INT NOT NULL,
  `price_adjustment_days` INT NOT NULL,
  -- of an order's or layaway's total; NULL: no minimum
  `minimum_deposit_percent` DECIMAL(9, 6) NULL,
  -- above it a cash refund needs an approval; NULL: no limit
  `max_cash_refund` DECIMAL(19, 4) NULL,
  `receipt_header_fr` VARCHAR(500) NULL,
  `receipt_header_en` VARCHAR(500) NULL,
  `receipt_footer_fr` VARCHAR(500) NULL,
  `receipt_footer_en` VARCHAR(500) NULL,
  -- put on every entry the POS posts for the store, so the GL reports by store (§22)
  `gl_dimension_value_id` BIGINT UNSIGNED NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_stores_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_pos_stores_site` (`company_id`, `site_id`, `live_key`),
  UNIQUE KEY `uq_pos_stores_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `site_id`) REFERENCES `sites`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `walk_in_customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `default_sales_staff_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `gl_dimension_value_id`) REFERENCES `gl_dimension_values`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A till of a store: the workstation it runs on (one register per workstation) and its cash drawer's account.
CREATE TABLE `pos_registers` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `store_id` BIGINT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  -- NULL until the computer is set up; a register sells only on its workstation
  `workstation_id` BIGINT UNSIGNED NULL,
  -- the drawer is counted, opened and closed (§33.3); without one, cash isn't taken
  `has_cash_drawer` BOOLEAN NOT NULL,
  -- the till: where cash is while it is in the drawer
  `cash_account_id` BIGINT UNSIGNED NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_registers_company_code` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_pos_registers_workstation` (`company_id`, `workstation_id`, `live_key`),
  UNIQUE KEY `uq_pos_registers_company_id_id` (`company_id`, `id`),
  KEY `ix_pos_registers_store` (`company_id`, `store_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `store_id`) REFERENCES `pos_stores`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `workstation_id`) REFERENCES `workstations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `cash_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
