-- Sales on account at the till (docs/ARCHITECTURE.md §33.15 step 7c1). tender_types.kind gains ON_ACCOUNT (no change
-- here: the column is a VARCHAR); such a tender type has no account, the invoice's receivable staying open.
-- A completed cart keeps what went on the customer's account, the invoice's due date and the customer's balance
-- just after it, so every print of its receipt, a copy later included, says what was true at the counter.

ALTER TABLE `pos_transactions`
  ADD COLUMN `on_account_amount` DECIMAL(19, 4) NULL AFTER `cash_rounding`,
  ADD COLUMN `account_due_date` DATE NULL AFTER `on_account_amount`,
  ADD COLUMN `account_balance` DECIMAL(19, 4) NULL AFTER `account_due_date`;
