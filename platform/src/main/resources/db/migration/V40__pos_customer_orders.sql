-- Customer orders taken at the register (docs/ARCHITECTURE.md §33.8, §33.15 step 9d1). A cart switched to an order
-- (is_order) completes into a customer order, what the customer sees, numbered per store ({STORE:4}{SEQ:6}, series
-- CO, gaps allowed), and one sales order per source location, which does the work: reserved at its source, posted
-- when its lines leave. The sales orders keep the cart's prices, discounts and shares of its discount. Nothing is
-- paid when it is taken (deposits come with step 9d2). Picked up at the taking store, or delivered.

ALTER TABLE `pos_transactions`
  ADD COLUMN `is_order` BOOLEAN NULL AFTER `quoted_on`,
  -- an order's: PICKUP (at the taking store) or DELIVERY, when the customer wants it, and where it goes
  ADD COLUMN `fulfillment` VARCHAR(32) NULL AFTER `is_order`,
  ADD COLUMN `requested_date` DATE NULL AFTER `fulfillment`,
  ADD COLUMN `delivery_address_line1` VARCHAR(255) NULL AFTER `requested_date`,
  ADD COLUMN `delivery_address_line2` VARCHAR(255) NULL AFTER `delivery_address_line1`,
  ADD COLUMN `delivery_city` VARCHAR(100) NULL AFTER `delivery_address_line2`,
  ADD COLUMN `delivery_province_code` VARCHAR(10) NULL AFTER `delivery_city`,
  ADD COLUMN `delivery_postal_code` VARCHAR(20) NULL AFTER `delivery_province_code`,
  ADD COLUMN `delivery_country_code` VARCHAR(2) NULL AFTER `delivery_postal_code`,
  -- the customer order its completion made
  ADD COLUMN `customer_order_id` BIGINT UNSIGNED NULL AFTER `register_entry_id`;

UPDATE `pos_transactions` SET `is_order` = FALSE;
ALTER TABLE `pos_transactions` MODIFY `is_order` BOOLEAN NOT NULL;

-- The customer order: taken and changed at the register only; the back office reads it. Its amounts are its cart's.
CREATE TABLE `pos_customer_orders` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `order_no` VARCHAR(50) NOT NULL,
  -- OPEN for now; the readiness and fulfilment statuses come with step 9e, CANCELLED with 9f
  `status` VARCHAR(32) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  -- where it was taken: its pickup store
  `store_id` BIGINT UNSIGNED NOT NULL,
  -- the cart that took it, and who
  `transaction_id` BIGINT UNSIGNED NOT NULL,
  `taken_by_employee_id` BIGINT UNSIGNED NOT NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  -- its session's business date
  `order_date` DATE NOT NULL,
  `fulfillment` VARCHAR(32) NOT NULL,
  `requested_date` DATE NULL,
  `delivery_address_line1` VARCHAR(255) NULL,
  `delivery_address_line2` VARCHAR(255) NULL,
  `delivery_city` VARCHAR(100) NULL,
  `delivery_province_code` VARCHAR(10) NULL,
  `delivery_postal_code` VARCHAR(20) NULL,
  `delivery_country_code` VARCHAR(2) NULL,
  `currency_id` BIGINT UNSIGNED NOT NULL,
  `place_of_supply` VARCHAR(10) NULL,
  `tax_exemption_code` VARCHAR(20) NULL,
  `tax_exemption_number` VARCHAR(50) NULL,
  `tax_exemption_holder` VARCHAR(255) NULL,
  `note` VARCHAR(255) NULL,
  `discount_percent` DECIMAL(9, 6) NULL,
  `discount_amount` DECIMAL(19, 4) NULL,
  `discount_reason_code` VARCHAR(20) NULL,
  `subtotal` DECIMAL(19, 4) NOT NULL,
  `line_discount_total` DECIMAL(19, 4) NOT NULL,
  `order_discount_total` DECIMAL(19, 4) NOT NULL,
  `gst_amount` DECIMAL(19, 4) NOT NULL,
  `hst_amount` DECIMAL(19, 4) NOT NULL,
  `qst_amount` DECIMAL(19, 4) NOT NULL,
  `pst_amount` DECIMAL(19, 4) NOT NULL,
  `tax_total` DECIMAL(19, 4) NOT NULL,
  `total` DECIMAL(19, 4) NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_customer_orders_no` (`company_id`, `order_no`, `live_key`),
  UNIQUE KEY `uq_pos_customer_orders_company_id_id` (`company_id`, `id`),
  KEY `ix_pos_customer_orders_customer` (`company_id`, `customer_id`, `order_date`),
  KEY `ix_pos_customer_orders_store` (`company_id`, `store_id`, `status`),
  CONSTRAINT `fk_pos_customer_orders_store` FOREIGN KEY (`company_id`, `store_id`)
    REFERENCES `pos_stores`(`company_id`, `id`),
  CONSTRAINT `fk_pos_customer_orders_transaction` FOREIGN KEY (`company_id`, `transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`),
  CONSTRAINT `fk_pos_customer_orders_taken_by` FOREIGN KEY (`company_id`, `taken_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_pos_customer_orders_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_pos_customer_orders_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- A line as its cart line was, with its source location and the sales order line that carries it. The sales order
-- ids have no foreign key: a done sales order moves to posted_sales_orders, keeping its ids (§35.9).
CREATE TABLE `pos_customer_order_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `order_id` BIGINT UNSIGNED NOT NULL,
  `line_no` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `description` VARCHAR(255) NOT NULL,
  `quantity` DECIMAL(19, 4) NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NOT NULL,
  `unit_quantity` DECIMAL(19, 4) NOT NULL,
  `stock_quantity` DECIMAL(19, 4) NOT NULL,
  `list_price` DECIMAL(19, 4) NULL,
  `unit_price` DECIMAL(19, 4) NOT NULL,
  `price_override_reason_code` VARCHAR(20) NULL,
  `discount_percent` DECIMAL(9, 6) NULL,
  `discount_amount` DECIMAL(19, 4) NULL,
  `discount_reason_code` VARCHAR(20) NULL,
  `order_discount_amount` DECIMAL(19, 4) NOT NULL,
  `tax_category_code` VARCHAR(50) NOT NULL,
  `line_amount` DECIMAL(19, 4) NOT NULL,
  `tax_amount` DECIMAL(19, 4) NOT NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
  `source_location_id` BIGINT UNSIGNED NOT NULL,
  `sales_order_id` BIGINT UNSIGNED NOT NULL,
  `sales_order_line_id` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_pos_customer_order_lines_company_id_id` (`company_id`, `id`),
  KEY `ix_pos_customer_order_lines_order` (`order_id`, `line_no`),
  KEY `ix_pos_customer_order_lines_sales_order` (`company_id`, `sales_order_id`),
  CONSTRAINT `fk_pos_customer_order_lines_order` FOREIGN KEY (`company_id`, `order_id`)
    REFERENCES `pos_customer_orders`(`company_id`, `id`),
  CONSTRAINT `fk_pos_customer_order_lines_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_pos_customer_order_lines_source` FOREIGN KEY (`company_id`, `source_location_id`)
    REFERENCES `locations`(`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_category_code`) REFERENCES `tax_categories`(`company_id`, `code`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

ALTER TABLE `pos_transactions`
  ADD CONSTRAINT `fk_pos_transactions_customer_order` FOREIGN KEY (`company_id`, `customer_order_id`)
    REFERENCES `pos_customer_orders`(`company_id`, `id`);

-- A sales order made by a customer order (no foreign key, as above: either may move to its posted table). The back
-- office reads such an order and posts it (a delivery), but changes, deletes and closes it only through the customer
-- order.
ALTER TABLE `sales_orders`
  ADD COLUMN `customer_order_id` BIGINT UNSIGNED NULL AFTER `notes`,
  ADD COLUMN `customer_order_no` VARCHAR(50) NULL AFTER `customer_order_id`,
  ADD KEY `ix_sales_orders_customer_order` (`company_id`, `customer_order_id`);
ALTER TABLE `posted_sales_orders`
  ADD COLUMN `customer_order_id` BIGINT UNSIGNED NULL AFTER `notes`,
  ADD COLUMN `customer_order_no` VARCHAR(50) NULL AFTER `customer_order_id`,
  ADD KEY `ix_posted_sales_orders_customer_order` (`company_id`, `customer_order_id`);
