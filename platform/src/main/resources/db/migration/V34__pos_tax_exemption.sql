-- Tax exemptions at the till (docs/ARCHITECTURE.md §19.7, §33.15 step 8b): the cart's exemption, taken from its
-- customer or entered by the cashier, carried to its invoice and its credit notes of returns without a receipt.
-- The holder is whose certificate it is, when not the customer's (a walk-in).

ALTER TABLE `pos_transactions`
  ADD COLUMN `tax_exemption_code` VARCHAR(20) NULL AFTER `place_of_supply`,
  ADD COLUMN `tax_exemption_number` VARCHAR(50) NULL AFTER `tax_exemption_code`,
  ADD COLUMN `tax_exemption_holder` VARCHAR(255) NULL AFTER `tax_exemption_number`,
  ADD CONSTRAINT `fk_pos_transactions_tax_exemption` FOREIGN KEY (`company_id`, `tax_exemption_code`)
    REFERENCES `tax_exemption_types`(`company_id`, `code`);
