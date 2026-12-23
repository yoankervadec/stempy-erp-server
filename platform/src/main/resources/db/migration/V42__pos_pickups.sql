-- Fulfilling customer orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9e). A pickup at the till is a cart of its
-- own: it picks ready lines of one customer order (fully reserved, not fulfilled yet), and completing it posts each
-- sales order concerned for its lines (an invoice each), applies the order's deposits, oldest first, and takes the
-- rest in any tender (on account for a customer who has one). A delivery is posted in the back office, which applies
-- the deposits the same way. Either way each line posted names its invoice.

ALTER TABLE `pos_transactions`
  -- a pickup: the order, what its invoices come to (taxes in), and what its deposits pay of that
  ADD COLUMN `pickup_order_id` BIGINT UNSIGNED NULL AFTER `deposit_approved_by_employee_id`,
  ADD COLUMN `pickup_total` DECIMAL(19, 4) NULL AFTER `pickup_order_id`,
  ADD COLUMN `deposit_applied` DECIMAL(19, 4) NULL AFTER `pickup_total`,
  ADD CONSTRAINT `fk_pos_transactions_pickup_order` FOREIGN KEY (`company_id`, `pickup_order_id`)
    REFERENCES `pos_customer_orders`(`company_id`, `id`);

-- what the order's deposits paid of its invoices so far
ALTER TABLE `pos_customer_orders` ADD COLUMN `deposit_applied` DECIMAL(19, 4) NULL AFTER `deposit_total`;
UPDATE `pos_customer_orders` SET `deposit_applied` = 0;
ALTER TABLE `pos_customer_orders` MODIFY `deposit_applied` DECIMAL(19, 4) NOT NULL;

ALTER TABLE `pos_customer_order_lines`
  -- the open pickup cart holding the line, then the one that took it (null: none, or delivered)
  ADD COLUMN `pickup_transaction_id` BIGINT UNSIGNED NULL AFTER `sales_order_line_id`,
  -- once posted: its invoice (no foreign key, as for the sales order) and the day it left
  ADD COLUMN `invoice_id` BIGINT UNSIGNED NULL AFTER `pickup_transaction_id`,
  ADD COLUMN `invoice_no` VARCHAR(50) NULL AFTER `invoice_id`,
  ADD COLUMN `fulfilled_on` DATE NULL AFTER `invoice_no`,
  ADD KEY `ix_pos_customer_order_lines_pickup` (`company_id`, `pickup_transaction_id`),
  ADD CONSTRAINT `fk_pos_customer_order_lines_pickup` FOREIGN KEY (`company_id`, `pickup_transaction_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`);
