-- The Canadian tax data, until setup profiles (docs/FOUNDATION.md F11) take it over. Loaded by
-- MySqlTestStack after the migrations; it was the seed of V4__tax.sql. Verify before production use.

INSERT INTO `tax_jurisdictions` (`code`, `name`, `created_at`, `created_by`, `is_enabled`)
VALUES ('CA', 'Canada', UTC_TIMESTAMP(), 1, TRUE);
INSERT INTO `tax_jurisdictions` (`code`, `name`, `parent_id`, `created_at`, `created_by`, `is_enabled`)
SELECT p.code, p.name, ca.id, UTC_TIMESTAMP(), 1, TRUE
FROM tax_jurisdictions ca
CROSS JOIN (
  SELECT 'CA-AB' AS code, 'Alberta' AS name UNION ALL
  SELECT 'CA-BC', 'British Columbia' UNION ALL
  SELECT 'CA-MB', 'Manitoba' UNION ALL
  SELECT 'CA-NB', 'New Brunswick' UNION ALL
  SELECT 'CA-NL', 'Newfoundland and Labrador' UNION ALL
  SELECT 'CA-NS', 'Nova Scotia' UNION ALL
  SELECT 'CA-NT', 'Northwest Territories' UNION ALL
  SELECT 'CA-NU', 'Nunavut' UNION ALL
  SELECT 'CA-ON', 'Ontario' UNION ALL
  SELECT 'CA-PE', 'Prince Edward Island' UNION ALL
  SELECT 'CA-QC', 'Quebec' UNION ALL
  SELECT 'CA-SK', 'Saskatchewan' UNION ALL
  SELECT 'CA-YT', 'Yukon') p
WHERE ca.code = 'CA';

INSERT INTO `tax_categories` (`code`, `description`, `created_at`, `created_by`, `is_enabled`) VALUES
  ('STANDARD', 'Taxable at the full rates of the place of supply', UTC_TIMESTAMP(), 1, TRUE),
  ('ZERO_RATED', 'Taxable at 0 % (e.g. basic groceries, exports): input tax credits allowed', UTC_TIMESTAMP(), 1, TRUE),
  ('EXEMPT', 'Not taxable (e.g. most residential rents): no input tax credits', UTC_TIMESTAMP(), 1, TRUE);

-- Rates. calculation_order only matters for compound rates (none today).
INSERT INTO `tax_rates` (`code`, `description`, `jurisdiction_id`, `tax_kind`, `rate`, `is_compound`,
    `recoverable_percent`, `calculation_order`, `valid_from_date`, `valid_to_date`, `is_enabled`, `created_at`, `created_by`)
SELECT r.code, r.description, j.id, r.kind, r.rate, FALSE, r.recoverable, r.calc_order, r.valid_from, r.valid_to, TRUE,
  UTC_TIMESTAMP(), 1
FROM (
  SELECT 'GST_5' AS code, 'Goods and Services Tax 5 %' AS description, 'CA' AS jurisdiction, 'GST' AS kind,
         5.000000 AS rate, 100 AS recoverable, 0 AS calc_order, DATE '2008-01-01' AS valid_from, NULL AS valid_to
  UNION ALL SELECT 'QST_9_975', 'Quebec Sales Tax 9.975 %', 'CA-QC', 'QST', 9.975000, 100, 1, DATE '2013-01-01', NULL
  UNION ALL SELECT 'ON_HST_13', 'Ontario Harmonized Sales Tax 13 %', 'CA-ON', 'HST', 13.000000, 100, 0, DATE '2010-07-01', NULL
  UNION ALL SELECT 'NB_HST_15', 'New Brunswick Harmonized Sales Tax 15 %', 'CA-NB', 'HST', 15.000000, 100, 0, DATE '2016-07-01', NULL
  UNION ALL SELECT 'NL_HST_15', 'Newfoundland and Labrador Harmonized Sales Tax 15 %', 'CA-NL', 'HST', 15.000000, 100, 0, DATE '2016-07-01', NULL
  UNION ALL SELECT 'NS_HST_15', 'Nova Scotia Harmonized Sales Tax 15 %', 'CA-NS', 'HST', 15.000000, 100, 0, DATE '2010-07-01', DATE '2025-03-31'
  UNION ALL SELECT 'NS_HST_14', 'Nova Scotia Harmonized Sales Tax 14 %', 'CA-NS', 'HST', 14.000000, 100, 0, DATE '2025-04-01', NULL
  UNION ALL SELECT 'PE_HST_15', 'Prince Edward Island Harmonized Sales Tax 15 %', 'CA-PE', 'HST', 15.000000, 100, 0, DATE '2016-10-01', NULL
  UNION ALL SELECT 'BC_PST_7', 'British Columbia Provincial Sales Tax 7 %', 'CA-BC', 'PST', 7.000000, 0, 1, DATE '2013-04-01', NULL
  UNION ALL SELECT 'MB_RST_7', 'Manitoba Retail Sales Tax 7 %', 'CA-MB', 'PST', 7.000000, 0, 1, DATE '2019-07-01', NULL
  UNION ALL SELECT 'SK_PST_6', 'Saskatchewan Provincial Sales Tax 6 %', 'CA-SK', 'PST', 6.000000, 0, 1, DATE '2017-03-23', NULL
) r
JOIN tax_jurisdictions j ON j.code = r.jurisdiction;

INSERT INTO `tax_groups` (`code`, `description`, `is_enabled`, `created_at`, `created_by`) VALUES
  ('CA_GST', 'GST only (AB, NT, NU, YT)', TRUE, UTC_TIMESTAMP(), 1),
  ('QC_GST_QST', 'Quebec: GST + QST', TRUE, UTC_TIMESTAMP(), 1),
  ('ON_HST', 'Ontario: HST', TRUE, UTC_TIMESTAMP(), 1),
  ('NB_HST', 'New Brunswick: HST', TRUE, UTC_TIMESTAMP(), 1),
  ('NL_HST', 'Newfoundland and Labrador: HST', TRUE, UTC_TIMESTAMP(), 1),
  ('NS_HST', 'Nova Scotia: HST', TRUE, UTC_TIMESTAMP(), 1),
  ('PE_HST', 'Prince Edward Island: HST', TRUE, UTC_TIMESTAMP(), 1),
  ('BC_GST_PST', 'British Columbia: GST + PST', TRUE, UTC_TIMESTAMP(), 1),
  ('MB_GST_RST', 'Manitoba: GST + RST', TRUE, UTC_TIMESTAMP(), 1),
  ('SK_GST_PST', 'Saskatchewan: GST + PST', TRUE, UTC_TIMESTAMP(), 1);

-- A group holds every version of its rates; the document date picks one.
INSERT INTO `tax_group_lines` (`tax_group_id`, `tax_rate_id`, `sort_order`, `created_at`, `created_by`)
SELECT g.id, r.id, l.sort_order, UTC_TIMESTAMP(), 1
FROM (
  SELECT 'CA_GST' AS grp, 'GST_5' AS rate, 0 AS sort_order
  UNION ALL SELECT 'QC_GST_QST', 'GST_5', 0
  UNION ALL SELECT 'QC_GST_QST', 'QST_9_975', 1
  UNION ALL SELECT 'ON_HST', 'ON_HST_13', 0
  UNION ALL SELECT 'NB_HST', 'NB_HST_15', 0
  UNION ALL SELECT 'NL_HST', 'NL_HST_15', 0
  UNION ALL SELECT 'NS_HST', 'NS_HST_15', 0
  UNION ALL SELECT 'NS_HST', 'NS_HST_14', 0
  UNION ALL SELECT 'PE_HST', 'PE_HST_15', 0
  UNION ALL SELECT 'BC_GST_PST', 'GST_5', 0
  UNION ALL SELECT 'BC_GST_PST', 'BC_PST_7', 1
  UNION ALL SELECT 'MB_GST_RST', 'GST_5', 0
  UNION ALL SELECT 'MB_GST_RST', 'MB_RST_7', 1
  UNION ALL SELECT 'SK_GST_PST', 'GST_5', 0
  UNION ALL SELECT 'SK_GST_PST', 'SK_PST_6', 1
) l
JOIN tax_groups g ON g.code = l.grp
JOIN tax_rates r ON r.code = l.rate;

-- STANDARD supplies: the group of the place of supply, from the date its
-- current rates start. ZERO_RATED and EXEMPT: no tax, everywhere.
INSERT INTO `tax_rules` (`jurisdiction_id`, `tax_category_id`, `tax_group_id`, `valid_from_date`, `created_at`, `created_by`, `is_enabled`)
SELECT j.id, c.id, g.id, s.valid_from, UTC_TIMESTAMP(), 1, TRUE
FROM (
  SELECT 'CA-AB' AS jurisdiction, 'CA_GST' AS grp, DATE '2008-01-01' AS valid_from
  UNION ALL SELECT 'CA-NT', 'CA_GST', DATE '2008-01-01'
  UNION ALL SELECT 'CA-NU', 'CA_GST', DATE '2008-01-01'
  UNION ALL SELECT 'CA-YT', 'CA_GST', DATE '2008-01-01'
  UNION ALL SELECT 'CA-QC', 'QC_GST_QST', DATE '2013-01-01'
  UNION ALL SELECT 'CA-ON', 'ON_HST', DATE '2010-07-01'
  UNION ALL SELECT 'CA-NB', 'NB_HST', DATE '2016-07-01'
  UNION ALL SELECT 'CA-NL', 'NL_HST', DATE '2016-07-01'
  UNION ALL SELECT 'CA-NS', 'NS_HST', DATE '2010-07-01'
  UNION ALL SELECT 'CA-PE', 'PE_HST', DATE '2016-10-01'
  UNION ALL SELECT 'CA-BC', 'BC_GST_PST', DATE '2013-04-01'
  UNION ALL SELECT 'CA-MB', 'MB_GST_RST', DATE '2019-07-01'
  UNION ALL SELECT 'CA-SK', 'SK_GST_PST', DATE '2017-03-23'
) s
JOIN tax_jurisdictions j ON j.code = s.jurisdiction
JOIN tax_groups g ON g.code = s.grp
JOIN tax_categories c ON c.code = 'STANDARD';

INSERT INTO `tax_rules` (`jurisdiction_id`, `tax_category_id`, `tax_group_id`, `valid_from_date`, `created_at`, `created_by`, `is_enabled`)
SELECT j.id, c.id, NULL, DATE '2008-01-01', UTC_TIMESTAMP(), 1, TRUE
FROM tax_jurisdictions j
JOIN tax_categories c ON c.code IN ('ZERO_RATED', 'EXEMPT')
WHERE j.code <> 'CA';
