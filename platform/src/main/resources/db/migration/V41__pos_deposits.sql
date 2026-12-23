-- Deposits on customer orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9d2). Paid at the till in any tender but on
-- account, up to the order's total: on the order's own cart before it completes (at least the store's minimum
-- deposit percent of its total, taxes in, unless approved), or later from a cart of its own that pays on the order.
-- Each is a DEPOSIT entry in the customer ledger (below zero, open on its order until its invoices apply it, step
-- 9e), credited to the POS setup's deposits account (a liability, untaxed), and counted on the X and Z reports.

ALTER TABLE `pos_transactions`
  -- a cart of its own paying on an existing order: the order, and how much (its total, like account_payment)
  ADD COLUMN `deposit_order_id` BIGINT UNSIGNED NULL AFTER `account_payment`,
  ADD COLUMN `order_payment` DECIMAL(19, 4) NULL AFTER `deposit_order_id`,
  -- what the cart left as a deposit when it completed (an order's cart, or a cart paying on an order)
  ADD COLUMN `deposit_amount` DECIMAL(19, 4) NULL AFTER `order_payment`,
  -- who approved an order's deposit below the store's minimum
  ADD COLUMN `deposit_approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `deposit_amount`,
  ADD CONSTRAINT `fk_pos_transactions_deposit_order` FOREIGN KEY (`company_id`, `deposit_order_id`)
    REFERENCES `pos_customer_orders`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_deposit_approved_by` FOREIGN KEY (`company_id`,
    `deposit_approved_by_employee_id`) REFERENCES `employees`(`company_id`, `id`);

-- what the order's deposits came to, kept as each is taken
ALTER TABLE `pos_customer_orders` ADD COLUMN `deposit_total` DECIMAL(19, 4) NULL AFTER `total`;
UPDATE `pos_customer_orders` SET `deposit_total` = 0;
ALTER TABLE `pos_customer_orders` MODIFY `deposit_total` DECIMAL(19, 4) NOT NULL;
