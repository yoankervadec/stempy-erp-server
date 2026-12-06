-- Staff and sales staff on sales invoices, commission plans and entries (docs/ARCHITECTURE.md §33.11).

-- ---- commission plans: what a sales staff member earns on what they sell ----
-- basis NET_SALES (excluding tax: the lines' amounts after every discount); earned when INVOICED, i.e. when the
-- invoice or credit note posts. MARGIN and PAID wait for the cost of goods sold (inventory step 6) and payments.

CREATE TABLE `commission_plans` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `basis` VARCHAR(20) NOT NULL DEFAULT 'NET_SALES',
  `earned_on` VARCHAR(20) NOT NULL DEFAULT 'INVOICED',
  -- for what no line below names
  `default_rate_percent` DECIMAL(7, 4) NOT NULL DEFAULT 0,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  CONSTRAINT `chk_commission_plans_rate` CHECK (`default_rate_percent` BETWEEN 0 AND 100),
  UNIQUE KEY `uq_commission_plans_live` (`company_id`, `code`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- a rate for a product category or for one product (the product's wins over its category's)
CREATE TABLE `commission_plan_rates` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `plan_id` BIGINT UNSIGNED NOT NULL,
  `product_category_id` BIGINT UNSIGNED NULL,
  `product_id` BIGINT UNSIGNED NULL,
  `rate_percent` DECIMAL(7, 4) NOT NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  CONSTRAINT `chk_commission_plan_rates_target` CHECK ((`product_category_id` IS NULL) <> (`product_id` IS NULL)),
  CONSTRAINT `chk_commission_plan_rates_rate` CHECK (`rate_percent` BETWEEN 0 AND 100),
  UNIQUE KEY `uq_commission_plan_rates_category` (`plan_id`, `product_category_id`, `live_key`),
  UNIQUE KEY `uq_commission_plan_rates_product` (`plan_id`, `product_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`plan_id`) REFERENCES `commission_plans`(`id`),
  FOREIGN KEY (`product_category_id`) REFERENCES `product_categories`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- sales staff: who a sale is allocated to (not always a user: an outside rep may not be) ----

CREATE TABLE `sales_staff` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  -- typed or scanned at the register (a badge)
  `code` VARCHAR(20) NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `user_id` BIGINT UNSIGNED NULL,
  `commission_plan_id` BIGINT UNSIGNED NULL,
  `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  UNIQUE KEY `uq_sales_staff_live` (`company_id`, `code`, `live_key`),
  UNIQUE KEY `uq_sales_staff_user` (`company_id`, `user_id`, `live_key`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`user_id`) REFERENCES `users`(`id`),
  FOREIGN KEY (`commission_plan_id`) REFERENCES `commission_plans`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- ---- the two people on a sales invoice or credit note ----

ALTER TABLE `sales_invoices`
  -- who the sale is allocated to: each line's when the line names no one
  ADD COLUMN `sales_staff_id` BIGINT UNSIGNED NULL AFTER `customer_reference`,
  -- who made the sale: the user who posted it
  ADD COLUMN `staff_id` BIGINT UNSIGNED NULL AFTER `posted_by`,
  ADD CONSTRAINT `fk_sales_invoices_sales_staff` FOREIGN KEY (`sales_staff_id`) REFERENCES `sales_staff`(`id`),
  ADD CONSTRAINT `fk_sales_invoices_staff` FOREIGN KEY (`staff_id`) REFERENCES `users`(`id`);

ALTER TABLE `sales_invoice_lines`
  ADD COLUMN `sales_staff_id` BIGINT UNSIGNED NULL AFTER `approved_by_user_id`,
  ADD CONSTRAINT `fk_sales_invoice_lines_sales_staff` FOREIGN KEY (`sales_staff_id`) REFERENCES `sales_staff`(`id`);

-- ---- commission entries: written when an invoice or credit note posts, never changed ----
-- One per line, in the base currency, with the rate as it was. A credit note's are negative (a claw-back);
-- a reassignment writes the old one's negative and the new one's (kind REASSIGNMENT).

CREATE TABLE `commission_entries` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `sales_staff_id` BIGINT UNSIGNED NOT NULL,
  `invoice_id` BIGINT UNSIGNED NOT NULL,
  `line_id` BIGINT UNSIGNED NOT NULL,
  -- the document's date: the period it counts in
  `entry_date` DATE NOT NULL,
  -- POSTING, REASSIGNMENT
  `kind` VARCHAR(20) NOT NULL,
  `commission_plan_id` BIGINT UNSIGNED NULL,
  `basis_amount` DECIMAL(19, 4) NOT NULL,
  `rate_percent` DECIMAL(7, 4) NOT NULL,
  `commission_amount` DECIMAL(19, 4) NOT NULL,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,

  KEY `ix_commission_entries_staff_date` (`company_id`, `sales_staff_id`, `entry_date`),
  KEY `ix_commission_entries_line` (`line_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`sales_staff_id`) REFERENCES `sales_staff`(`id`),
  FOREIGN KEY (`invoice_id`) REFERENCES `sales_invoices`(`id`),
  FOREIGN KEY (`line_id`) REFERENCES `sales_invoice_lines`(`id`),
  FOREIGN KEY (`commission_plan_id`) REFERENCES `commission_plans`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
