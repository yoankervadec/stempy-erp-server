-- Inventory, step 2 (docs/ARCHITECTURE.md §30.4, §30.7, §30.11): the ledger and the balances.
--
-- 1. inventory_entries: what moved, one row per movement of a product at a location. Append-only: never
--    updated or deleted; a mistake is corrected by another entry. Its id is the posting order, which the
--    moving average follows.
-- 2. inventory_value_entries: what it cost, in the base currency, signed and rounded. One DIRECT row per
--    entry, plus an ADJUSTMENT row on an incoming entry that fills stock sold below zero (§30.7).
-- 3. inventory_balances: one row per (product, location), the sums of the above, updated in the same
--    transaction as the entries: on hand, reserved (step 5), value and the average cost. The ledger is
--    the truth; the balances can be rebuilt from it.
--
-- Quantities in the product's base unit, DECIMAL(19, 4) as invoice quantities; amounts DECIMAL(19, 4);
-- the average cost at 6 decimals, as products.unit_cost.

-- ---- 1. inventory_entries ----

CREATE TABLE `inventory_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `entry_type` VARCHAR(20) NOT NULL,
  -- Signed: incoming above zero, outgoing below.
  `quantity` DECIMAL(19, 4) NOT NULL,
  `posting_date` DATE NOT NULL,
  -- The posting module's document type (e.g. inventory.journal, sales.invoice), its id, number and line.
  `source_type` VARCHAR(100) NOT NULL,
  `source_id` BIGINT UNSIGNED NULL,
  `source_no` VARCHAR(50) NULL,
  `source_line_id` BIGINT UNSIGNED NULL,
  -- A return: the outgoing entry it brings back, whose cost it reuses.
  `applies_to_entry_id` BIGINT UNSIGNED NULL,
  -- The entry took stock below zero: costed at an estimate (the average or the product's fallback).
  `costed_while_negative` BOOLEAN NOT NULL DEFAULT FALSE,
  -- Unused until lot and serial tracking (§30.12).
  `lot_no` VARCHAR(50) NULL,
  `serial_no` VARCHAR(50) NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_entries_product` (`company_id`, `product_id`, `location_id`, `id`),
  KEY `ix_inventory_entries_location` (`company_id`, `location_id`, `id`),
  KEY `ix_inventory_entries_source` (`company_id`, `source_type`, `source_id`),
  CONSTRAINT `chk_inventory_entries_type` CHECK (`entry_type` IN ('OPENING', 'POSITIVE_ADJ', 'NEGATIVE_ADJ',
    'COUNT', 'SALE', 'SALE_RETURN', 'TRANSFER_OUT', 'TRANSFER_IN')),
  CONSTRAINT `chk_inventory_entries_quantity` CHECK (`quantity` <> 0),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`location_id`) REFERENCES `locations`(`id`),
  FOREIGN KEY (`applies_to_entry_id`) REFERENCES `inventory_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- ---- 2. inventory_value_entries ----

CREATE TABLE `inventory_value_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `entry_id` BIGINT UNSIGNED NOT NULL,
  -- DIRECT: the movement's own cost. ADJUSTMENT: the difference between what stock sold below zero was
  -- costed at and what the stock that filled it cost. REVALUATION and LANDED come later.
  `kind` VARCHAR(20) NOT NULL,
  -- Base currency, signed (what the location's value changed by), rounded to the currency's minor unit.
  `cost_amount` DECIMAL(19, 4) NOT NULL,
  `posting_date` DATE NOT NULL,
  -- The GL entry that carries it, once inventory posts to the GL (§30.9, step 3).
  `journal_entry_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,

  KEY `ix_inventory_value_entries_entry` (`entry_id`),
  CONSTRAINT `chk_inventory_value_entries_kind` CHECK (`kind` IN ('DIRECT', 'ADJUSTMENT')),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`entry_id`) REFERENCES `inventory_entries`(`id`),
  FOREIGN KEY (`journal_entry_id`) REFERENCES `gl_journal_entries`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`)
);

-- ---- 3. inventory_balances ----

CREATE TABLE `inventory_balances` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `location_id` BIGINT UNSIGNED NOT NULL,
  `on_hand` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  `reserved` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  -- The sum of the location's value entries for the product.
  `value` DECIMAL(19, 4) NOT NULL DEFAULT 0,
  -- value / on_hand while on_hand isn't zero; the last one kept at zero. NULL: never had stock.
  `average_cost` DECIMAL(19, 6) NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

  -- Also the lock order of a posting: (product, location).
  UNIQUE KEY `uq_inventory_balances` (`product_id`, `location_id`),
  KEY `ix_inventory_balances_location` (`company_id`, `location_id`),
  CONSTRAINT `chk_inventory_balances_reserved` CHECK (`reserved` >= 0),
  CONSTRAINT `chk_inventory_balances_zero` CHECK (`on_hand` <> 0 OR `value` = 0),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`location_id`) REFERENCES `locations`(`id`)
);
