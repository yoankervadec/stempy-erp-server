-- Sales on account, step 7a (docs/ARCHITECTURE.md §33.15 step 7): due dates for the receivables, and the terms
-- that set them.

-- A customer's payment terms in net days; NULL: the company's default (sales_setup.default_payment_days).
ALTER TABLE `customers`
  ADD COLUMN `payment_days` SMALLINT UNSIGNED NULL AFTER `credit_limit`;

-- The company's default net days, for a customer without their own: 30 for the setups there; the default for a new
-- setup is the entity's, as for pos_stores.return_days.
ALTER TABLE `sales_setup`
  ADD COLUMN `default_payment_days` SMALLINT UNSIGNED NOT NULL DEFAULT 30 AFTER `default_location_id`;
ALTER TABLE `sales_setup`
  ALTER COLUMN `default_payment_days` DROP DEFAULT;

-- When an entry falls due, for the ageing (by due date): an invoice's due date, the entry date for everything else
-- (a credit or payment left open ages from its own date).
ALTER TABLE `customer_ledger_entries`
  ADD COLUMN `due_date` DATE NULL AFTER `entry_date`;
UPDATE `customer_ledger_entries` e
  JOIN `posted_sales_invoices` i ON i.company_id = e.company_id AND i.id = e.source_id
  SET e.due_date = i.due_date
  WHERE e.source_type = 'SALES_INVOICE' AND e.entry_type = 'INVOICE';
UPDATE `customer_ledger_entries` SET `due_date` = `entry_date` WHERE `due_date` IS NULL;
ALTER TABLE `customer_ledger_entries`
  MODIFY `due_date` DATE NOT NULL,
  ADD KEY `ix_customer_ledger_entries_open` (`company_id`, `customer_id`, `due_date`);
