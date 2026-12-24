-- The GL account of a paid in's or a paid out's reason (docs/ARCHITECTURE.md §32.5, §33.15 step 9h): the cashier
-- picks a reason, the movement posts to its account. Null until the company sets it: the till refuses the reason
-- until then. Only the PAID_IN and PAID_OUT kinds take one (ReasonCodeRules).

ALTER TABLE `reason_codes`
  ADD COLUMN `gl_account_id` BIGINT UNSIGNED NULL AFTER `kind`,
  ADD FOREIGN KEY (`company_id`, `gl_account_id`) REFERENCES `gl_accounts`(`company_id`, `id`);
