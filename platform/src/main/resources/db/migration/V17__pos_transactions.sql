-- The cart (docs/ARCHITECTURE.md §33.4, §33.15 step 4c): a POS transaction and its lines, from the first scan to
-- its completion (step 4d) or its void. Written by the POS only; kept once completed or voided, never deleted.

-- A transaction at a register. At most one OPEN per register: open_key is 1 while OPEN, NULL otherwise. A
-- SUSPENDED one waits for any register of its store; resuming it moves it to that register and its session.
CREATE TABLE `pos_transactions` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `store_id` BIGINT UNSIGNED NOT NULL,
  -- the register and its drawer session it is open on, or was last
  `register_id` BIGINT UNSIGNED NOT NULL,
  `session_id` BIGINT UNSIGNED NOT NULL,
  -- OPEN, SUSPENDED, COMPLETED, VOIDED
  `status` VARCHAR(32) NOT NULL,
  `open_key` TINYINT NULL,
  -- who started it
  `opened_by_employee_id` BIGINT UNSIGNED NOT NULL,
  -- NULL: a walk-in, invoiced to the store's walk-in customer at completion
  `customer_id` BIGINT UNSIGNED NULL,
  -- who the sale is allocated to: each line's default (§33.11)
  `sales_staff_id` BIGINT UNSIGNED NULL,
  -- the company's base currency; the store's place of supply ("CA-QC") and default location, when it started
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `place_of_supply` VARCHAR(10) NULL,
  `location_id` BIGINT UNSIGNED NULL,
  -- what the cashier noted, say for whom a suspended cart waits
  `note` VARCHAR(255) NULL,
  `subtotal` DECIMAL(19, 4) NOT NULL,
  `gst_amount` DECIMAL(19, 4) NOT NULL,
  `hst_amount` DECIMAL(19, 4) NOT NULL,
  `qst_amount` DECIMAL(19, 4) NOT NULL,
  `pst_amount` DECIMAL(19, 4) NOT NULL,
  `tax_total` DECIMAL(19, 4) NOT NULL,
  `total` DECIMAL(19, 4) NOT NULL,
  `suspended_at` DATETIME NULL,
  `suspended_by_employee_id` BIGINT UNSIGNED NULL,
  `voided_at` DATETIME NULL,
  `voided_by_employee_id` BIGINT UNSIGNED NULL,
  -- a VOID reason code (§32.5); NULL when a cart without lines was dropped
  `void_reason_code` VARCHAR(20) NULL,
  `void_note` VARCHAR(255) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_transactions_register_open` (`company_id`, `register_id`, `open_key`, `live_key`),
  UNIQUE KEY `uq_pos_transactions_company_id_id` (`company_id`, `id`),
  KEY `ix_pos_transactions_store_status` (`company_id`, `store_id`, `status`),
  KEY `ix_pos_transactions_session` (`company_id`, `session_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `store_id`) REFERENCES `pos_stores`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `register_id`) REFERENCES `pos_registers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `session_id`) REFERENCES `pos_sessions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `opened_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `sales_staff_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `location_id`) REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `suspended_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `voided_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A line of a transaction. line_kind: SALE (cash and carry) for now; RETURN, ORDER, PICKUP... come with their
-- steps. The unit and its conversion to the product's stock unit are the ones in force when the line was made
-- (§33.17): the stock unit, 1 = 1, until units with conversions (step 6).
CREATE TABLE `pos_transaction_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `transaction_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  `line_kind` VARCHAR(32) NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  -- the barcode scanned, as stored; NULL when the product was searched or typed
  `barcode` VARCHAR(48) NULL,
  `description` VARCHAR(255) NOT NULL,
  `quantity` DECIMAL(19, 4) NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NOT NULL,
  -- unit_quantity of the line's unit = stock_quantity of the product's stock unit
  `unit_quantity` DECIMAL(19, 4) NOT NULL,
  `stock_quantity` DECIMAL(19, 4) NOT NULL,
  -- the product's price on the business date, in its price unit; then converted to the line's unit, to the cent
  `price_unit_price` DECIMAL(19, 4) NULL,
  `list_price` DECIMAL(19, 4) NULL,
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL,
  `line_amount` DECIMAL(19, 4) NOT NULL,
  `tax_amount` DECIMAL(19, 4) NOT NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  KEY `ix_pos_transaction_lines_transaction` (`transaction_id`, `line_no`),
  KEY `ix_pos_transaction_lines_product` (`company_id`, `product_id`),
  UNIQUE KEY `uq_pos_transaction_lines_company_id_id` (`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `transaction_id`) REFERENCES `pos_transactions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `sales_staff_id`) REFERENCES `employees`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- The register catalog (§33.17) reads what changed since a point, deleted rows included.
ALTER TABLE `products` ADD KEY `ix_products_changed` (`company_id`, `updated_at`, `id`);
ALTER TABLE `product_barcodes` ADD KEY `ix_product_barcodes_changed` (`company_id`, `updated_at`, `id`);
