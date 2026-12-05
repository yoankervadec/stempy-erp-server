-- Base-currency amounts of posted sales invoices and credit notes (docs/ARCHITECTURE.md §23.15 D16).
--
-- An invoice keeps its amounts in its own currency; one customer may be invoiced in several. To add
-- sales up (a customer's statistics, the month's sales on the Role Center), posting now also writes
-- them in the company's base currency, as its journal entry has them:
--   base_subtotal: the revenue (excluding tax),
--   base_total:    the receivables (the entry's total).
-- Both positive on a credit note too; reports subtract credit notes. NULL on a draft.

ALTER TABLE `sales_invoices`
  ADD COLUMN `base_subtotal` DECIMAL(19, 4) NULL DEFAULT NULL AFTER `exchange_rate`,
  ADD COLUMN `base_total` DECIMAL(19, 4) NULL DEFAULT NULL AFTER `base_subtotal`;

-- Posted ones from before: the receivables are round(total x rate) by construction (the entry's
-- amounts are rounded to keep that total; base currencies so far have 2 decimals), the revenue is
-- the entry's lines on revenue accounts.
UPDATE `sales_invoices` i
SET i.`base_total` = ROUND(i.`total` * i.`exchange_rate`, 2),
    i.`base_subtotal` = (
      SELECT COALESCE(SUM(CASE WHEN i.`kind` = 'CREDIT_NOTE' THEN l.`debit` - l.`credit`
                               ELSE l.`credit` - l.`debit` END), 0)
      FROM `gl_journal_lines` l
      JOIN `gl_accounts` a ON a.`id` = l.`account_id`
      WHERE l.`entry_id` = i.`journal_entry_id` AND a.`account_type` = 'REVENUE')
WHERE i.`journal_entry_id` IS NOT NULL;
