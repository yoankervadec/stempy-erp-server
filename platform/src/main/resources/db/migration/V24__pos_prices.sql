-- POS step 5c (docs/ARCHITECTURE.md §33.10, §33.15 step 5c): price adjustments and past prices.

-- A past price (honouring an ad, a quote or a flyer): the historical price action on a sale line takes
-- PricingApi.price on price_date, with an enabled PAST_PRICE reason code. It is the line's list price, so not a price
-- override. Who approved it when the cashier lacks pos.price.historical is kept apart from approved_by_employee_id,
-- which is the limits' (a discount on the same line may be approved, or not, on its own).
ALTER TABLE `pos_transaction_lines`
  ADD COLUMN `price_date` DATE NULL AFTER `list_price`,
  ADD COLUMN `price_date_reason_code` VARCHAR(20) NULL AFTER `price_date`,
  ADD COLUMN `price_date_approved_by_employee_id` BIGINT UNSIGNED NULL AFTER `price_date_reason_code`,
  ADD CONSTRAINT `fk_pos_transaction_lines_price_date_approved_by` FOREIGN KEY (`company_id`,
    `price_date_approved_by_employee_id`) REFERENCES `employees`(`company_id`, `id`);

-- The invoice a cart posts keeps the past price's date and reason on its lines, read only.
ALTER TABLE `sales_invoice_lines`
  ADD COLUMN `price_date` DATE NULL AFTER `list_price`,
  ADD COLUMN `price_date_reason_code` VARCHAR(20) NULL AFTER `price_date`;
ALTER TABLE `posted_sales_invoice_lines`
  ADD COLUMN `price_date` DATE NULL AFTER `list_price`,
  ADD COLUMN `price_date_reason_code` VARCHAR(20) NULL AFTER `price_date`;

-- A price adjustment is a cart line of line_kind PRICE_ADJUSTMENT naming the sale line it credits in
-- return_of_line_id: no goods move, so no location. Posted as a PRICE credit (credit_kind) without stock. Nothing to
-- add: line_kind is a VARCHAR(32), reason_codes.kind too (PAST_PRICE).
