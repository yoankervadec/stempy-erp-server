-- Cheque limits per store (docs/ARCHITECTURE.md §33.5, §33.15 step 7c2): the most one cheque may pay at the store's
-- registers, in the base currency; NULL: no limit. Above it a cheque needs pos.cheque.overLimit or an approval.

ALTER TABLE `pos_stores`
  ADD COLUMN `cheque_limit` DECIMAL(19, 4) NULL AFTER `no_receipt_price_days`;
