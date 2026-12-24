-- Card payments the server sends to a terminal (docs/ARCHITECTURE.md §33.5): pos_payments.status is also PENDING
-- (waiting for the terminal, created_at being when it was sent), DECLINED, CANCELLED and TIMED_OUT; none of these
-- counts as paid. terminal_message: why the terminal didn't take it, in its own words.
ALTER TABLE `pos_payments`
  ADD COLUMN `terminal_message` VARCHAR(100) NULL AFTER `status`;
