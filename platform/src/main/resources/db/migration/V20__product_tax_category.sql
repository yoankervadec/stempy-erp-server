-- Products carry the tax category their sales lines start from (docs/ARCHITECTURE.md §28.3).
-- By code, like the tax rules name it; STANDARD (taxable at the general rate) for every existing product.
ALTER TABLE `products`
  ADD COLUMN `tax_category_code` VARCHAR(50) NOT NULL DEFAULT 'STANDARD' AFTER `product_category_id`,
  ADD CONSTRAINT `fk_products_tax_category` FOREIGN KEY (`tax_category_code`) REFERENCES `tax_categories` (`code`);
