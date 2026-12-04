-- What printed pages say about the company (docs/ARCHITECTURE.md §29, step 6): its legal name, its
-- address, how to reach it, its GST/HST and QST registration numbers, and its logo.
-- All optional: a page prints the description (else the code) until a legal name is given.

ALTER TABLE `companies`
  -- The name on invoices and reports ("Les Constructions Sapete inc."); NULL: the description.
  ADD COLUMN `legal_name` VARCHAR(255) NULL AFTER `description`,
  ADD COLUMN `email` VARCHAR(254) NULL,
  ADD COLUMN `phone` VARCHAR(30) NULL,
  -- The same address shape as customers (V18): country ISO 3166-1 alpha-2, province ISO 3166-2
  -- without its country; the server checks Canadian provinces and postal codes.
  ADD COLUMN `address_line1` VARCHAR(100) NULL,
  ADD COLUMN `address_line2` VARCHAR(100) NULL,
  ADD COLUMN `city` VARCHAR(50) NULL,
  ADD COLUMN `province_code` VARCHAR(3) NULL,
  ADD COLUMN `postal_code` VARCHAR(20) NULL,
  ADD COLUMN `country_code` CHAR(2) NOT NULL DEFAULT 'CA',
  -- Registration numbers printed on invoices: GST/HST "123456789 RT0001", QST "1234567890 TQ0001".
  ADD COLUMN `gst_number` VARCHAR(20) NULL,
  ADD COLUMN `qst_number` VARCHAR(20) NULL;

-- The company's logo, at most one. Its own table, so reading the company's settings never loads the
-- image. PNG or JPEG, at most 500 KB (the server checks it decodes, and its size in pixels).
CREATE TABLE `company_logos` (
  `company_id` BIGINT UNSIGNED NOT NULL,
  `content_type` VARCHAR(20) NOT NULL,
  `image` MEDIUMBLOB NOT NULL,
  `width` INT UNSIGNED NOT NULL,
  `height` INT UNSIGNED NOT NULL,
  `updated_at` DATETIME NOT NULL,
  `updated_by` BIGINT UNSIGNED NULL,

  PRIMARY KEY (`company_id`),
  CONSTRAINT `fk_company_logos_company` FOREIGN KEY (`company_id`) REFERENCES `companies` (`id`),
  CONSTRAINT `fk_company_logos_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`),
  CONSTRAINT `chk_company_logos_type` CHECK (`content_type` IN ('image/png', 'image/jpeg')),
  CONSTRAINT `chk_company_logos_size` CHECK (LENGTH(`image`) BETWEEN 1 AND 512000)
);
