-- POS step 4f (docs/ARCHITECTURE.md §32.7, §33.12, §33.15 step 4f): approvals at the till. Discounts and price
-- overrides on the cart, limited per POS role; an employee's staff ID and PIN approve what the cashier's role doesn't
-- allow, and each approval is recorded with what it approved.

-- What a POS role may take off a price (§32.7), as discount_limits says it for a user role: percentages of the amount
-- before the discount, an override below the list price only with may_override_price. A role with all_permissions
-- has every limit. Existing roles start with none, as a user role without a discount_limits row.
ALTER TABLE `pos_roles`
  ADD COLUMN `max_line_discount_percent` DECIMAL(9, 6) NULL AFTER `all_permissions`,
  ADD COLUMN `max_document_discount_percent` DECIMAL(9, 6) NULL AFTER `max_line_discount_percent`,
  ADD COLUMN `may_override_price` BOOLEAN NULL AFTER `max_document_discount_percent`,
  -- how far below the list price an override may go
  ADD COLUMN `max_price_override_percent` DECIMAL(9, 6) NULL AFTER `may_override_price`,
  ADD COLUMN `may_sell_below_cost` BOOLEAN NULL AFTER `max_price_override_percent`;
UPDATE `pos_roles` SET max_line_discount_percent = 0, max_document_discount_percent = 0, may_override_price = FALSE,
  max_price_override_percent = 0, may_sell_below_cost = FALSE;
ALTER TABLE `pos_roles`
  MODIFY `max_line_discount_percent` DECIMAL(9, 6) NOT NULL,
  MODIFY `max_document_discount_percent` DECIMAL(9, 6) NOT NULL,
  MODIFY `may_override_price` BOOLEAN NOT NULL,
  MODIFY `max_price_override_percent` DECIMAL(9, 6) NOT NULL,
  MODIFY `may_sell_below_cost` BOOLEAN NOT NULL;

-- The cart's discount (§32.5): a percentage of the lines' amounts after their own discounts, or an amount, spread over
-- the lines. Who approved it when it was above the cashier's limits; who approved a void the cashier may not make.
ALTER TABLE `pos_transactions`
  ADD COLUMN `discount_percent` DECIMAL(9, 6) NULL AFTER `note`,
  ADD COLUMN `discount_amount` DECIMAL(19, 4) NULL AFTER `discount_percent`,
  ADD COLUMN `discount_reason_code` VARCHAR(20) NULL AFTER `discount_amount`,
  ADD COLUMN `discount_approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `discount_reason_code`,
  ADD COLUMN `line_discount_total` DECIMAL(19, 4) NULL AFTER `subtotal`,
  ADD COLUMN `order_discount_total` DECIMAL(19, 4) NULL AFTER `line_discount_total`,
  ADD COLUMN `void_approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `void_note`,
  ADD CONSTRAINT `fk_pos_transactions_discount_approved_by` FOREIGN KEY (`company_id`,
    `discount_approved_by_employee_id`) REFERENCES `employees`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_void_approved_by` FOREIGN KEY (`company_id`, `void_approved_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`);
UPDATE `pos_transactions` SET line_discount_total = 0, order_discount_total = 0;
ALTER TABLE `pos_transactions`
  MODIFY `line_discount_total` DECIMAL(19, 4) NOT NULL,
  MODIFY `order_discount_total` DECIMAL(19, 4) NOT NULL;

-- A line's price override and discount (§32.5), as a sales invoice line has them; its share of the cart's discount;
-- who approved what the line asks beyond the cashier's limits.
ALTER TABLE `pos_transaction_lines`
  ADD COLUMN `price_override_reason_code` VARCHAR(20) NULL AFTER `unit_price`,
  ADD COLUMN `discount_percent` DECIMAL(9, 6) NULL AFTER `price_override_reason_code`,
  ADD COLUMN `discount_amount` DECIMAL(19, 4) NULL AFTER `discount_percent`,
  ADD COLUMN `discount_reason_code` VARCHAR(20) NULL AFTER `discount_amount`,
  ADD COLUMN `order_discount_amount` DECIMAL(19, 4) NULL AFTER `discount_reason_code`,
  ADD COLUMN `approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `order_discount_amount`,
  ADD CONSTRAINT `fk_pos_transaction_lines_approved_by` FOREIGN KEY (`company_id`, `approved_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`);
UPDATE `pos_transaction_lines` SET order_discount_amount = 0;
ALTER TABLE `pos_transaction_lines`
  MODIFY `order_discount_amount` DECIMAL(19, 4) NOT NULL;

-- Who approved a drawer movement the cashier's role doesn't allow (a paid out, a no sale).
ALTER TABLE `pos_cash_movements`
  ADD COLUMN `approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `employee_id`,
  ADD CONSTRAINT `fk_pos_cash_movements_approved_by` FOREIGN KEY (`company_id`, `approved_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`);

-- Who approved a copy the cashier's role doesn't allow (pos.receipt.reprint).
ALTER TABLE `pos_receipt_prints`
  ADD COLUMN `approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `employee_id`,
  ADD CONSTRAINT `fk_pos_receipt_prints_approved_by` FOREIGN KEY (`company_id`, `approved_by_employee_id`)
    REFERENCES `employees`(`company_id`, `id`);
