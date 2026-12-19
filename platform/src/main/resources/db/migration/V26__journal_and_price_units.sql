-- Units with conversions, step 6c (docs/ARCHITECTURE.md §33.17, §33.15 step 6): inventory journal lines in any
-- unit of the product, and prices that say which unit they are per.

-- A journal line's unit and the conversion it was made with: "unit_quantity of the line's unit = stock_quantity of
-- the stock unit", 1 = 1 for the stock unit. quantity and unit_cost are in the line's unit; posting moves
-- quantity x stock_quantity / unit_quantity of the stock unit (rounded to 4 decimals) at the cost converted to it.
-- Lines made before it are in the stock unit.
ALTER TABLE `inventory_journal_lines`
  ADD COLUMN `unit_of_measure_id` BIGINT UNSIGNED NULL AFTER `location_id`,
  ADD COLUMN `unit_quantity` DECIMAL(19, 4) NULL AFTER `unit_of_measure_id`,
  ADD COLUMN `stock_quantity` DECIMAL(19, 4) NULL AFTER `unit_quantity`;
UPDATE `inventory_journal_lines` l JOIN `products` p ON p.id = l.product_id
  SET l.unit_of_measure_id = p.unit_of_measure_id, l.unit_quantity = 1, l.stock_quantity = 1;
ALTER TABLE `inventory_journal_lines`
  MODIFY `unit_of_measure_id` BIGINT UNSIGNED NOT NULL,
  MODIFY `unit_quantity` DECIMAL(19, 4) NOT NULL,
  MODIFY `stock_quantity` DECIMAL(19, 4) NOT NULL,
  ADD CONSTRAINT `fk_inventory_journal_lines_unit` FOREIGN KEY (`company_id`, `unit_of_measure_id`)
    REFERENCES `units_of_measure`(`company_id`, `id`);

-- The unit a price change line's prices are per: the product's price unit, which no longer changes once the
-- product exists. Read-only, set by calculate like currency_id.
ALTER TABLE `price_change_lines`
  ADD COLUMN `price_unit_id` BIGINT UNSIGNED NULL AFTER `currency_id`;
UPDATE `price_change_lines` l JOIN `products` p ON p.id = l.product_id SET l.price_unit_id = p.price_unit_id;
ALTER TABLE `price_change_lines`
  ADD CONSTRAINT `fk_price_change_lines_price_unit` FOREIGN KEY (`company_id`, `price_unit_id`)
    REFERENCES `units_of_measure`(`company_id`, `id`);

-- The unit a dated price is per, written with it: the product's price unit.
ALTER TABLE `product_prices`
  ADD COLUMN `price_unit_id` BIGINT UNSIGNED NULL AFTER `unit_price`;
UPDATE `product_prices` pp JOIN `products` p ON p.id = pp.product_id SET pp.price_unit_id = p.price_unit_id;
ALTER TABLE `product_prices`
  MODIFY `price_unit_id` BIGINT UNSIGNED NOT NULL,
  ADD CONSTRAINT `fk_product_prices_price_unit` FOREIGN KEY (`company_id`, `price_unit_id`)
    REFERENCES `units_of_measure`(`company_id`, `id`);
