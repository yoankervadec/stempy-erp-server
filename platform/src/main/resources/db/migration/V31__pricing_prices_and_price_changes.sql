-- Pricing, steps 1 and 2 (docs/ARCHITECTURE.md §32.2, §32.4, §32.9): dated prices and price changes.
--
-- 1. product_prices: what a product sold for from a date on. Rows are written by postings (a product's first
--    price, an applied price change), never edited, so the table is the price history. A REGULAR row starting
--    later closes the one before it (ends_on); on a day two rows share, the newer one (higher id) wins.
--    SALE rows arrive with promotions (§32.6).
-- 2. price_changes and their lines: new regular prices prepared ahead, approved, then applied on their
--    effective date by the job pricing.apply-price-changes (or at approval when the date is today).
-- 3. Every live product gets its current price as an INITIAL row, dated the day it was created.

-- ---- 1. prices ----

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

  CONSTRAINT `chk_product_prices_type` CHECK (`price_type` IN ('REGULAR', 'SALE')),
  CONSTRAINT `chk_product_prices_price` CHECK (`unit_price` >= 0),
  CONSTRAINT `chk_product_prices_dates` CHECK (`ends_on` IS NULL OR `ends_on` >= `starts_on`),
  KEY `ix_product_prices_lookup` (`company_id`, `product_id`, `price_type`, `starts_on`),
  KEY `ix_product_prices_source` (`source_type`, `source_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- ---- 2. price changes ----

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
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_price_changes_status` CHECK (`status` IN ('DRAFT', 'APPROVED', 'APPLIED', 'CANCELLED')),
  UNIQUE KEY `uq_price_changes_no` (`company_id`, `change_no`),
  -- what the job looks for: approved changes that are due
  KEY `ix_price_changes_due` (`status`, `effective_date`),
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
  `deleted_at` DATETIME NULL DEFAULT NULL,

  CONSTRAINT `chk_price_change_lines_price` CHECK (`new_price` >= 0),
  KEY `ix_price_change_lines_change` (`change_id`, `line_no`),
  KEY `ix_price_change_lines_product` (`product_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`change_id`) REFERENCES `price_changes`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`currency_id`) REFERENCES `currencies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- 3. the prices products have today ----

INSERT INTO `product_prices` (`company_id`, `product_id`, `price_type`, `unit_price`, `starts_on`, `source_type`,
                              `created_at`, `created_by`)
SELECT `company_id`, `id`, 'REGULAR', `unit_amount`, DATE(`created_at`), 'INITIAL', `created_at`, `created_by`
FROM `products`
WHERE `deleted_at` IS NULL;
