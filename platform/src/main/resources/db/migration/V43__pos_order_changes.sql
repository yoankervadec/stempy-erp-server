-- Changing and ending customer orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9f1). A change at the till is a cart
-- of its own: it picks a customer order, cancels some of its open lines (or all of them, the whole order) for a
-- reason, and gives back what the order's deposits hold beyond what its open lines still need: refunded in tenders,
-- or transferred to another open order of the same customer. Cancelling is final. A cancelled line's sales order
-- line is marked cancelled, its reservation released; a sales order with nothing left to post closes. An order whose
-- every line is fulfilled or cancelled, and whose deposits are all applied, refunded or transferred, moves to
-- posted_customer_orders with its lines, keeping their ids (§35.9).

-- a sales order line cancelled with its customer order line: kept, not posted, nothing reserved
ALTER TABLE `sales_order_lines` ADD COLUMN `cancelled_at` DATETIME NULL AFTER `posted_at`;
ALTER TABLE `posted_sales_order_lines` ADD COLUMN `cancelled_at` DATETIME NULL AFTER `posted_at`;

-- the orders a transaction names move to posted_customer_orders: no foreign key to them, as for sales orders
ALTER TABLE `pos_transactions`
  DROP FOREIGN KEY `fk_pos_transactions_customer_order`,
  DROP FOREIGN KEY `fk_pos_transactions_deposit_order`,
  DROP FOREIGN KEY `fk_pos_transactions_pickup_order`;

ALTER TABLE `pos_transactions`
  -- a change cart: the order, why, who approved it (without pos.customerOrder.cancel), what its cancelled lines
  -- came to (taxes in)
  ADD COLUMN `change_order_id` BIGINT UNSIGNED NULL AFTER `deposit_applied`,
  ADD COLUMN `change_reason_code` VARCHAR(20) NULL AFTER `change_order_id`,
  ADD COLUMN `change_approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `change_reason_code`,
  ADD COLUMN `cancelled_total` DECIMAL(19, 4) NULL AFTER `change_approved_by_employee_id`,
  -- what the order's deposits gave back: refunded in tenders (the cart's total, below zero), or transferred
  ADD COLUMN `deposit_refund` DECIMAL(19, 4) NULL AFTER `cancelled_total`,
  ADD COLUMN `transfer_order_id` BIGINT UNSIGNED NULL AFTER `deposit_refund`,
  ADD COLUMN `transfer_amount` DECIMAL(19, 4) NULL AFTER `transfer_order_id`,
  ADD KEY `ix_pos_transactions_change_order` (`company_id`, `change_order_id`),
  ADD CONSTRAINT `fk_pos_transactions_change_approved_by` FOREIGN KEY (`company_id`,
    `change_approved_by_employee_id`) REFERENCES `employees`(`company_id`, `id`);

-- what the order's cancelled lines came to (taxes in), and what its deposits gave back (refunded or transferred)
ALTER TABLE `pos_customer_orders`
  ADD COLUMN `cancelled_total` DECIMAL(19, 4) NULL AFTER `deposit_applied`,
  ADD COLUMN `deposit_refunded` DECIMAL(19, 4) NULL AFTER `cancelled_total`;
UPDATE `pos_customer_orders` SET `cancelled_total` = 0, `deposit_refunded` = 0;
ALTER TABLE `pos_customer_orders`
  MODIFY `cancelled_total` DECIMAL(19, 4) NOT NULL,
  MODIFY `deposit_refunded` DECIMAL(19, 4) NOT NULL;

ALTER TABLE `pos_customer_order_lines`
  -- the open change cart cancelling it, then the one that did; the day and the reason
  ADD COLUMN `change_transaction_id` BIGINT UNSIGNED NULL AFTER `fulfilled_on`,
  ADD COLUMN `cancelled_on` DATE NULL AFTER `change_transaction_id`,
  ADD COLUMN `cancel_reason_code` VARCHAR(20) NULL AFTER `cancelled_on`,
  ADD KEY `ix_pos_customer_order_lines_change` (`company_id`, `change_transaction_id`),
  ADD CONSTRAINT `fk_pos_customer_order_lines_change` FOREIGN KEY (`company_id`, `change_transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`);

-- Done customer orders: FULFILLED or CANCELLED, nothing held. The posted tables take the active ids: their id is not
-- AUTO_INCREMENT. Never deleted: no deleted_at, live_key or is_enabled.
CREATE TABLE `posted_customer_orders` (
  `id` BIGINT UNSIGNED PRIMARY KEY,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `order_no` VARCHAR(50) NOT NULL,
  `status` VARCHAR(32) NOT NULL,
  `customer_id` BIGINT UNSIGNED NOT NULL,
  `store_id` BIGINT UNSIGNED NOT NULL,
  `transaction_id` BIGINT UNSIGNED NOT NULL,
  `taken_by_employee_id` BIGINT UNSIGNED NOT NULL,
  `sales_staff_id` BIGINT UNSIGNED NULL,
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
  `deposit_total` DECIMAL(19, 4) NOT NULL,
  `deposit_applied` DECIMAL(19, 4) NOT NULL,
  `cancelled_total` DECIMAL(19, 4) NOT NULL,
  `deposit_refunded` DECIMAL(19, 4) NOT NULL,
  -- when it moved here, and by whom
  `completed_at` DATETIME NOT NULL,
  `completed_by` BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_posted_customer_orders_no` (`company_id`, `order_no`),
  UNIQUE KEY `uq_posted_customer_orders_company_id_id` (`company_id`, `id`),
  KEY `ix_posted_customer_orders_customer` (`company_id`, `customer_id`, `order_date`),
  KEY `ix_posted_customer_orders_store` (`company_id`, `store_id`, `order_date`),
  CONSTRAINT `fk_posted_customer_orders_store` FOREIGN KEY (`company_id`, `store_id`)
    REFERENCES `pos_stores`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_orders_transaction` FOREIGN KEY (`company_id`, `transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_orders_taken_by` FOREIGN KEY (`company_id`, `taken_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_orders_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_orders_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `customer_id`) REFERENCES `customers`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `currency_id`) REFERENCES `currencies`(`company_id`, `id`),
  FOREIGN KEY (`completed_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

CREATE TABLE `posted_customer_order_lines` (
  `id` BIGINT UNSIGNED PRIMARY KEY,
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
  `pickup_transaction_id` BIGINT UNSIGNED NULL,
  `invoice_id` BIGINT UNSIGNED NULL,
  `invoice_no` VARCHAR(50) NULL,
  `fulfilled_on` DATE NULL,
  `change_transaction_id` BIGINT UNSIGNED NULL,
  `cancelled_on` DATE NULL,
  `cancel_reason_code` VARCHAR(20) NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,

  UNIQUE KEY `uq_posted_customer_order_lines_company_id_id` (`company_id`, `id`),
  KEY `ix_posted_customer_order_lines_order` (`order_id`, `line_no`),
  KEY `ix_posted_customer_order_lines_pickup` (`company_id`, `pickup_transaction_id`),
  KEY `ix_posted_customer_order_lines_change` (`company_id`, `change_transaction_id`),
  CONSTRAINT `fk_posted_customer_order_lines_order` FOREIGN KEY (`company_id`, `order_id`)
    REFERENCES `posted_customer_orders`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_order_lines_sales_staff` FOREIGN KEY (`company_id`, `sales_staff_id`)
    REFERENCES `employees`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_order_lines_source` FOREIGN KEY (`company_id`, `source_location_id`)
    REFERENCES `locations`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_order_lines_pickup` FOREIGN KEY (`company_id`, `pickup_transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`),
  CONSTRAINT `fk_posted_customer_order_lines_change` FOREIGN KEY (`company_id`, `change_transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `tax_category_code`) REFERENCES `tax_categories`(`company_id`, `code`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- a customer order changed at any store (the default), or only at the store that took it
ALTER TABLE `pos_setup` ADD COLUMN `order_changes_any_store` BOOLEAN NULL AFTER `deposits_account_id`;
UPDATE `pos_setup` SET `order_changes_any_store` = TRUE;
ALTER TABLE `pos_setup` MODIFY COLUMN `order_changes_any_store` BOOLEAN NOT NULL;
