-- Payments on account at the register (docs/ARCHITECTURE.md §33.15 step 7d): a cart that only takes money for the
-- customer's account, in the base currency; NULL for any other cart. It has no lines; at completion it becomes a
-- PAYMENT in the customer ledger, applied to the oldest open entries first.

ALTER TABLE `pos_transactions`
  ADD COLUMN `account_payment` DECIMAL(19, 4) NULL AFTER `account_balance`;
