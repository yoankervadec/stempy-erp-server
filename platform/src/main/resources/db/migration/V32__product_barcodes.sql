-- Product barcodes (docs/ARCHITECTURE.md §32.8, §33.4): what a scanner reads for a product.
--
-- A product has any number; one is primary (printed on shelf labels). A barcode can stand for several units
-- (a case of 6 scans as 6). A barcode belongs to one live product of the company: the unique key is on
-- lookup_key, so the 12-digit UPC-A and its 13-digit EAN form (a leading 0) are the same barcode, as
-- scanners may send either. Soft-deleted rows leave live_key NULL, which the unique key ignores.

CREATE TABLE `product_barcodes` (
  `id` BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  `company_id` BIGINT UNSIGNED NOT NULL,
  `version` INT UNSIGNED NOT NULL DEFAULT 0,

  `product_id` BIGINT UNSIGNED NOT NULL,
  -- As entered: printable ASCII; 8, 12, 13 or 14 digits are GTINs with a valid check digit.
  `barcode` VARCHAR(48) NOT NULL,
  -- GTINs padded to 14 digits (UPC-A, EAN-13 and GTIN-14 of one item match), anything else as is.
  `lookup_key` VARCHAR(48) GENERATED ALWAYS AS (
    CASE WHEN `barcode` REGEXP '^([0-9]{8}|[0-9]{12,14})$' THEN LPAD(`barcode`, 14, '0') ELSE `barcode` END) STORED,
  -- Units of the product one scan stands for.
  `quantity` DECIMAL(19, 4) NOT NULL DEFAULT 1,
  `is_primary` BOOLEAN NOT NULL DEFAULT FALSE,

  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` BIGINT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` BIGINT UNSIGNED NOT NULL,
  `deleted_at` DATETIME NULL DEFAULT NULL,
  `live_key` TINYINT GENERATED ALWAYS AS (CASE WHEN `deleted_at` IS NULL THEN 1 END) STORED,

  CONSTRAINT `chk_product_barcodes_quantity` CHECK (`quantity` > 0),
  UNIQUE KEY `uq_product_barcodes_live` (`company_id`, `lookup_key`, `live_key`),
  KEY `ix_product_barcodes_product` (`product_id`, `is_primary`),
  FOREIGN KEY (`company_id`) REFERENCES `companies`(`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products`(`id`),
  FOREIGN KEY (`created_by`) REFERENCES `users`(`id`),
  FOREIGN KEY (`updated_by`) REFERENCES `users`(`id`)
);
