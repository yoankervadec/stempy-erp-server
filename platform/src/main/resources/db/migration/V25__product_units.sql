-- Units with conversions, step 6a (docs/ARCHITECTURE.md §33.17, §33.15 step 6): the master data any document line
-- reads its unit and conversion from. The POS and back-office lines use it from step 6b, inventory journals and price
-- changes from 6c.

-- The decimals a quantity in the unit may have: 0 for a piece or a bundle, 2 for a board foot, 3 for a kilogram.
-- Units made before it keep 4, what every quantity held so far; a company's setup profile gives its own. A create
-- that leaves it out gets the field's default, 0 (no column defaults, §35.1).
ALTER TABLE `units_of_measure`
  ADD COLUMN `decimals` TINYINT UNSIGNED NULL AFTER `description`;
UPDATE `units_of_measure` SET decimals = 4;
ALTER TABLE `units_of_measure`
  MODIFY `decimals` TINYINT UNSIGNED NOT NULL;

-- A product's other units: "unit_quantity of this unit = stock_quantity of the stock unit" (16 FBM = 3 PC for a
-- 2x4x8, 1 BDL = 208 PC). A ratio, not a factor, so a board foot count holds exactly. The stock unit
-- (products.unit_of_measure_id) has no row: its ratio is 1 = 1. One live row per product and unit. Lines copy the
-- ratio they were made with, so changing or removing a row never changes a document. Lines of the product: no
-- is_enabled (is_sellable and is_purchasable say where a unit is offered). Quantities above 0 and decimals up to 4
-- are the fields' checks (no CHECK constraints, §35.1).
CREATE TABLE `product_units` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL,
  `product_id` BIGINT UNSIGNED NOT NULL,
  `unit_of_measure_id` BIGINT UNSIGNED NOT NULL,
  `unit_quantity` DECIMAL(19, 4) NOT NULL,
  `stock_quantity` DECIMAL(19, 4) NOT NULL,
  -- Offered on sales lines (a cart, an invoice, a credit note) and barcodes.
  `is_sellable` BOOLEAN NOT NULL,
  -- Offered on purchase lines, once purchasing exists; inventory journals take any unit of the product.
  `is_purchasable` BOOLEAN NOT NULL,
  `created_at` DATETIME NOT NULL,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL,
  `live_key` TINYINT NULL,

  UNIQUE KEY `uq_product_units_unit` (`product_id`, `unit_of_measure_id`, `live_key`),
  KEY `ix_product_units_product` (`company_id`, `product_id`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`company_id`, `product_id`) REFERENCES `products`(`company_id`, `id`),
  FOREIGN KEY (`company_id`, `unit_of_measure_id`) REFERENCES `units_of_measure`(`company_id`, `id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);

-- Two defaults, each the stock unit or one of the product's units (ProductRules): the unit a search or a barcode
-- without a unit puts on a sales line, and the unit the product's prices are in (product_prices, price changes,
-- unit_amount), fixed once the product exists. Products made before them: the stock unit for both.
ALTER TABLE `products`
  ADD COLUMN `sales_unit_id` BIGINT UNSIGNED NULL AFTER `unit_of_measure_id`,
  ADD COLUMN `price_unit_id` BIGINT UNSIGNED NULL AFTER `sales_unit_id`;
UPDATE `products` SET sales_unit_id = unit_of_measure_id, price_unit_id = unit_of_measure_id;
ALTER TABLE `products`
  MODIFY `sales_unit_id` BIGINT UNSIGNED NOT NULL,
  MODIFY `price_unit_id` BIGINT UNSIGNED NOT NULL,
  ADD CONSTRAINT `fk_products_sales_unit` FOREIGN KEY (`company_id`, `sales_unit_id`)
    REFERENCES `units_of_measure`(`company_id`, `id`),
  ADD CONSTRAINT `fk_products_price_unit` FOREIGN KEY (`company_id`, `price_unit_id`)
    REFERENCES `units_of_measure`(`company_id`, `id`);

-- The unit a scan is in, with `quantity` of that unit per scan: a bundle's barcode scans as 1 BDL. NULL: the
-- product's sales unit. The stock unit or a sellable unit of the product (ProductBarcodeService).
ALTER TABLE `product_barcodes`
  ADD COLUMN `unit_of_measure_id` BIGINT UNSIGNED NULL AFTER `lookup_key`,
  ADD CONSTRAINT `fk_product_barcodes_unit` FOREIGN KEY (`company_id`, `unit_of_measure_id`)
    REFERENCES `units_of_measure`(`company_id`, `id`);
