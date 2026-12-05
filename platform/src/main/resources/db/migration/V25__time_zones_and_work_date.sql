-- Time zones and the work date (docs/ARCHITECTURE.md §23.15 C13).
--
-- A company's time zone says what day it is for its documents and postings (a new invoice is
-- dated the company's today, not UTC's). A user's own time zone says how moments are shown to
-- them ("printed at" on a PDF, timestamps in an export); NULL: the company's. IANA region ids
-- (America/Toronto), checked by the server: a fixed offset would ignore daylight saving time.
--
-- A session's work date is the date documents and postings default to; NULL: today. It belongs
-- to the session, so it ends at logout.

ALTER TABLE `companies`
  ADD COLUMN `time_zone` VARCHAR(50) NOT NULL DEFAULT 'America/Toronto' AFTER `default_language`;

ALTER TABLE `users`
  ADD COLUMN `time_zone` VARCHAR(50) NULL DEFAULT NULL AFTER `language`;

ALTER TABLE `user_sessions`
  ADD COLUMN `work_date` DATE NULL DEFAULT NULL;
