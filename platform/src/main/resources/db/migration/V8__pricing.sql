-- Pricing: prices, price changes, reason codes and discount limits.

CREATE TABLE `product_prices` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `price_type` VARCHAR(32) NOT NULL,
  -- In the product's currency (products.currency_id, which no longer changes once the product exists).
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `starts_on` DATE NOT NULL,
  -- NULL: until a later price replaces it.
  `ends_on` DATE NULL,
  -- INITIAL (the product's first price), PRICE_CHANGE (source_id: price_changes.id); later PROMOTION.
  `source_type` VARCHAR(32) NOT NULL,
  `source_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_product_prices_lookup` (`company_id`, `product_id`, `price_type`, `starts_on`),
  KEY `ix_product_prices_source` (`source_type`, `source_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `price_changes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  -- Taken at approval (gapless series PC-{SEQ:6}).
  `change_no` VARCHAR(50) NULL,
  `status` VARCHAR(32) NOT NULL,
  `effective_date` DATE NOT NULL,
  `description` VARCHAR(255) NULL,
  `approved_at` DATETIME NULL,
  `approved_by` BIGINT UNSIGNED NULL,
  `applied_at` DATETIME NULL,
  `cancelled_at` DATETIME NULL,
  `cancelled_by` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_price_changes_no` (`company_id`, `change_no`, `live_key`),
  KEY `ix_price_changes_due` (`status`, `effective_date`),
  UNIQUE KEY `uq_price_changes_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`approved_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`cancelled_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `price_change_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `change_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  -- The product's currency, which every price of the line is in.
  `currency_id` BIGINT UNSIGNED NULL,
  -- While a draft: the price at the effective date as things stand; once applied: the price it replaced.
  `current_price` DECIMAL(19, 4) NULL,
  `new_price` DECIMAL(19, 4) NOT NULL,
  `change_percent` DECIMAL(9, 6) NULL,
  -- The product's fallback cost (base currency) and the margin at the new price, for reading only.
  `unit_cost` DECIMAL(19, 6) NULL,
  `margin_percent` DECIMAL(9, 6) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  KEY `ix_price_change_lines_change` (`change_id`, `line_no`),
  KEY `ix_price_change_lines_product` (`company_id`, `product_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `change_id`) REFERENCES `price_changes`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `reason_codes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  -- DISCOUNT, PRICE_OVERRIDE, RETURN, PAID_OUT, NO_SALE, VOID, PRICE_ADJUSTMENT
  `kind` VARCHAR(32) NOT NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_reason_codes_live` (`company_id`, `code`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `discount_limits` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `role_id` BIGINT UNSIGNED NOT NULL,
  `max_line_discount_percent` DECIMAL(9, 6) NOT NULL,
  `max_document_discount_percent` DECIMAL(9, 6) NOT NULL,
  `may_override_price` BOOLEAN NOT NULL,
  -- how far below the list price an override may go
  `max_price_override_percent` DECIMAL(9, 6) NOT NULL,
  `may_sell_below_cost` BOOLEAN NOT NULL,
  `may_use_historical_price` BOOLEAN NOT NULL,
  `may_adjust_price` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `is_enabled` BOOLEAN NOT NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_discount_limits_live` (`company_id`, `role_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  CONSTRAINT `fk_discount_limits_role` FOREIGN KEY (`company_id`, `role_id`) REFERENCES `roles`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
