-- A receipt printer on the computer itself (docs/ARCHITECTURE.md §36.2): the name of its print queue there, a raw
-- queue the client hands the server's ESC/POS bytes to. A workstation's receipt printer is either this or a
-- network address (receipt_printer_address), never both. receipt_printer_width gains MM_80_512 (no change here: the
-- column is a VARCHAR).

ALTER TABLE `workstations`
  ADD COLUMN `receipt_printer_queue` VARCHAR(127) NULL AFTER `receipt_printer_address`;
