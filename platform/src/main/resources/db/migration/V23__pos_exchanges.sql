-- POS step 5b (docs/ARCHITECTURE.md §33.10, §33.15 step 5b): exchanges, post-voids and returns without a receipt.

-- A return without a receipt is credited at the lowest regular price of the store's last no_receipt_price_days
-- (PricingApi.lowestPrices). 90 for the stores there (§33.16: a placeholder to confirm); the default for a new store
-- is the entity's, as for return_days.
ALTER TABLE `pos_stores`
  ADD COLUMN `no_receipt_price_days` INT NOT NULL DEFAULT 90 AFTER `price_adjustment_days`;
ALTER TABLE `pos_stores`
  ALTER COLUMN `no_receipt_price_days` DROP DEFAULT;

-- A post-void (§33.10): a cart of returns of every line of a completed receipt, opened on that receipt's register
-- while its session is open, refunded exactly to its tenders. post_void_of_id names the receipt (NULL: not a
-- post-void); the VOID reason code it was given, and who approved it when the cashier lacks pos.transaction.postVoid.
-- A receipt is post-voided at most once: PosCartService refuses a second while any cart other than a voided one
-- brings back a line of it (ALREADY_RETURNED), under the receipt's lock.
ALTER TABLE `pos_transactions`
  ADD COLUMN `post_void_of_id` BIGINT UNSIGNED NULL AFTER `void_approved_by_employee_id`,
  ADD COLUMN `post_void_reason_code` VARCHAR(20) NULL AFTER `post_void_of_id`,
  ADD COLUMN `post_void_approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `post_void_reason_code`,
  ADD KEY `ix_pos_transactions_post_void_of` (`company_id`, `post_void_of_id`),
  ADD CONSTRAINT `fk_pos_transactions_post_void_of` FOREIGN KEY (`company_id`, `post_void_of_id`)
    REFERENCES `pos_transactions`(`company_id`, `id`),
  ADD CONSTRAINT `fk_pos_transactions_post_void_approved_by` FOREIGN KEY (`company_id`,
    `post_void_approved_by_employee_id`) REFERENCES `employees`(`company_id`, `id`);

-- A RETURN line without return_of_line_id is a return without a receipt (§33.10): its product is the one brought
-- back, its unit price the lowest price, its taxes today's. Nothing to add to pos_transaction_lines.
