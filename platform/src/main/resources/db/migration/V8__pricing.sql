-- Pricing: prices, price changes, reason codes and discount limits.

CREATE TABLE `product_prices` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `price_type` VARCHAR(10) NOT NULL,
  -- In the product's currency (products.currency_id, which no longer changes once the product exists).
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `starts_on` DATE NOT NULL,
  -- NULL: until a later price replaces it.
  `ends_on` DATE NULL,
  -- INITIAL (the product's first price), PRICE_CHANGE (source_id: price_changes.id); later PROMOTION.
  `source_type` VARCHAR(20) NOT NULL,
  `source_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_product_prices_lookup` (`company_id`, `product_id`, `price_type`, `starts_on`),
  KEY `ix_product_prices_source` (`source_type`, `source_id`),
  CONSTRAINT `chk_product_prices_dates` CHECK (`ends_on` IS NULL OR `ends_on` >= `starts_on`),
  CONSTRAINT `chk_product_prices_price` CHECK (`unit_price` >= 0),
  CONSTRAINT `chk_product_prices_type` CHECK (`price_type` IN ('REGULAR', 'SALE')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `price_changes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  -- Taken at approval (gapless series PC-{SEQ:6}).
  `change_no` VARCHAR(50) NULL,
  `status` VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
  `effective_date` DATE NOT NULL,
  `description` VARCHAR(255) NULL,
  `approved_at` DATETIME NULL,
  `approved_by` BIGINT UNSIGNED NULL,
  `applied_at` DATETIME NULL,
  `cancelled_at` DATETIME NULL,
  `cancelled_by` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  UNIQUE KEY `uq_price_changes_no` (`company_id`, `change_no`),
  KEY `ix_price_changes_due` (`status`, `effective_date`),
  CONSTRAINT `chk_price_changes_status` CHECK (`status` IN ('DRAFT', 'APPROVED', 'APPLIED', 'CANCELLED')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`approved_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`cancelled_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `price_change_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `change_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL DEFAULT 0,
  `product_id` BIGINT UNSIGNED NOT NULL,
  -- The product's currency, which every price of the line is in.
  `currency_id` BIGINT UNSIGNED NULL,
  -- While a draft: the price at the effective date as things stand; once applied: the price it replaced.
  `current_price` DECIMAL(19, 4) NULL,
  `new_price` DECIMAL(19, 4) NOT NULL,
  `change_percent` DECIMAL(9, 2) NULL,
  -- The product's fallback cost (base currency) and the margin at the new price, for reading only.
  `unit_cost` DECIMAL(19, 6) NULL,
  `margin_percent` DECIMAL(9, 2) NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,

  KEY `ix_price_change_lines_change` (`change_id`, `line_no`),
  KEY `ix_price_change_lines_product` (`product_id`),
  CONSTRAINT `chk_price_change_lines_price` CHECK (`new_price` >= 0),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`change_id`) REFERENCES `price_changes`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`currency_id`) REFERENCES `currencies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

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
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_reason_codes_live` (`company_id`, `code`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `discount_limits` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `role_id` BIGINT UNSIGNED NOT NULL,
  `max_line_discount_percent` DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
  `max_document_discount_percent` DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
  `may_override_price` BOOLEAN NOT NULL DEFAULT FALSE,
  -- how far below the list price an override may go
  `max_price_override_percent` DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
  `may_sell_below_cost` BOOLEAN NOT NULL DEFAULT FALSE,
  `may_use_historical_price` BOOLEAN NOT NULL DEFAULT FALSE,
  `may_adjust_price` BOOLEAN NOT NULL DEFAULT FALSE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_discount_limits_live` (`role_id`, `live_key`),
  CONSTRAINT `chk_discount_limits_percents` CHECK ( `max_line_discount_percent` BETWEEN 0 AND 100 AND `max_document_discount_percent` BETWEEN 0 AND 100 AND `max_price_override_percent` BETWEEN 0 AND 100),
  FOREIGN KEY (`role_id`) REFERENCES `roles`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
