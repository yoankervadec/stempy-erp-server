# Foundation work

A pause in feature work (started 2026-12-09) to fix the schema and the framework underneath before the POS (§33) and the next modules are built on them. Nothing is deployed with real data, so the schema can be rebuilt from scratch and any data lost.

This is a work plan, not a reference. Each item stands alone so it can be taken up in its own session. When an item is done, the ARCHITECTURE.md sections it lists are updated and its entry here shrinks to a line under "Done". When every item is done, this file is deleted and ARCHITECTURE.md is the reference again.

Section numbers (`§16.5`) point into [ARCHITECTURE.md](ARCHITECTURE.md). Items here are numbered `F1`, `F2`... so they never collide with those.

---

## Status

| Item | Topic | State | Depends on |
| --- | --- | --- | --- |
| F1 | A new schema baseline (squash V1 to V36) | open | - |
| F2 | A schema convention test | open | F1 |
| F3 | No logic in the database | open | F1, F2 |
| F4 | Java enums, no `ENUM` and no `CHECK ... IN` | open | F1, F2 |
| F5 | Soft delete, `is_enabled` and `live_key` | open | F1, F2 |
| F6 | The SYSTEM user and company; `created_by` never null | open | F1, F2 |
| F7 | `company_id` on every table | open | F6 |
| F8 | Permissions per action and per field | open | F7 (roles' scope) |
| F9 | The event bus: how much to use it | open | - |
| F10 | Smaller items | open | - |
| F11 | Setup profiles for a new company | open | F7 |
| F12 | Freeze the baseline, update ARCHITECTURE.md | open | all |

F3, F4 and F5 rewrite the same `CREATE TABLE` statements, so they can be done in one session or three. F8 and F9 don't touch the schema much and can go in any order after F7. F11 needs F7's per-company reference data.

### Done

(Nothing yet.)

---

## Ground rules while this lasts

- **Data is disposable.** Reset the dev and test databases whenever the schema changes: `./dev deps reset`. The staging database (last deployed at V23, never used for real) is dropped before its next deploy, since the squashed history won't validate against it.
- **The baseline is edited in place** from F1 until F12. "Never edit an applied migration" (§12) is suspended until then: no `ALTER TABLE` migrations on top of a schema that has never shipped. F12 restores the rule.
- **No new features.** Fixing a bug found along the way is fine; log it in the session's commit.
- **Each session ends green and merged:** `./mvnw verify -Dtests.requireDb=true -Dtests.requirePdf=true`, then the usual branch merge.

---

## What stays in the database

The general rule (asked for on 2026-12-09): validation and logic live in Java; the database keeps as little as possible besides foreign keys. Where to draw the line:

| Kept | Why |
| --- | --- |
| Primary keys, foreign keys | Asked for. |
| `NOT NULL` | Part of the column's type, not a rule. Cheap, and it catches a forgotten column in a hand-written insert. |
| `UNIQUE` keys | **Push-back: kept.** Uniqueness can't be enforced in code alone: two transactions both check "no product with code X", both see none, both insert. Only a lock on every insert, or the database, prevents that. A duplicate is already mapped to a field error (1062, §5.3), so the code checks first for a friendly message and the key is the safety net. |
| Indexes | Performance only. |

| Removed | Moves to |
| --- | --- |
| `CHECK` constraints (55) | Field validation and each module's `*Rules` (F3) |
| `ENUM` columns (10) | Java enums in `VARCHAR` (F4) |
| Column `DEFAULT`s (93 besides `version` and the timestamps), `DEFAULT CURRENT_TIMESTAMP` | Values set by the entity framework or the repository |
| `ON UPDATE CURRENT_TIMESTAMP` (5 tables) | `updated_at` bound from Java, as §8.4 already says |
| `ON DELETE CASCADE` (`user_preferences`) | An explicit delete in the code that deletes the parent |
| Generated columns (`live_key`, `lookup_key`, `company_key`, `name_key`, `default_key`) | Plain columns written by the code (F5) |

---

## F1. A new schema baseline

**Why.** 36 migrations, several of which only repair earlier ones (V15 `TIMESTAMP` to `DATETIME`, V27 the schema audit, V35, V36). Every later item rewrites tables, and doing that as `ALTER`s on top of history is slower and harder to read than editing one `CREATE TABLE`.

**Steps.**
1. Dump the current schema with no data (`mysqldump --no-data` from the migrated test database) as the starting point.
2. Rewrite it as a few files in dependency order, one per area (platform, users and access, company and reference data, GL, items, inventory, pricing, sales...), each with a description: `V1__platform.sql`, `V2__users_and_access.sql`... This also ends the `V1__.sql` exception (ARCHITECTURE.md, "Rules to remember").
3. Carry over every seed (`INSERT`) from the old migrations: roles, the SYSTEM user, tax data, number series, scheduled jobs. List them first; a forgotten seed shows up only as a failing test. They stay in the migrations only until F11 moves the company data into setup profiles; after that, migrations seed only the SYSTEM company, the SYSTEM user and the install-wide jobs.
4. Rewrite the test-only migrations too (`test_orders`, `test_order_lines`, `test_payments`, `test_prices` still use `TIMESTAMP`).
5. Delete V1 to V36. `./dev deps reset`, then the full verify.

**Done when.** The new files produce a schema identical to the old one (compare the two `information_schema` dumps), and the full test run passes.

---

## F2. A schema convention test

**Why.** Principle 8 (§1): boundaries are enforced by tests, not by memory. Every convention below will drift back unless a test reads the real schema.

**Steps.** One MySQL test that reads `information_schema` and fails on any:
- table without `company_id BIGINT UNSIGNED NOT NULL` with a foreign key to `companies` (F7);
- `created_by` or `updated_by` that is nullable or has no foreign key to `users` (F6);
- `CHECK` constraint, `ENUM` column, `ON UPDATE`, `ON DELETE` / `ON UPDATE` action other than `RESTRICT` (F3, F4);
- generated column (F5);
- `TIMESTAMP` column (ARCHITECTURE.md, "Rules to remember");
- table with `deleted_at` but no `is_enabled`, or a unique key that doesn't end with `live_key` (F5);
- `DECIMAL` type outside the agreed list (F10).

Start it with an explicit allow-list of today's violations, one entry per table and rule; each later item deletes its entries. The list reaching zero is how F3 to F7 are known to be done.

---

## F3. No logic in the database

**Current state (2026-12-09).** 55 `CHECK` constraints across 20 migrations: ranges (`unit_price >= 0`), date orders (`ends_on >= starts_on`), allowed values (`status IN (...)`, see F4), and cross-column rules. A failing `CHECK` is MySQL error 3819, which `ErrorTranslator` doesn't map, so it's a 500 (Open gaps). ARCHITECTURE says "the rules catch what the checks guard"; nobody has checked that claim one by one.

**Steps.**
1. Make a table: each `CHECK`, the code rule that covers it (field validation or a `*Rules` class), and the test that proves it. Write the missing rules and tests **before** removing the checks.
2. Remove the checks, the defaults, `ON UPDATE`, the cascade (see the table above). For each default, confirm the entity framework or the repository sets the value; a missing one fails on `NOT NULL`, which is the point of keeping it.
3. Drop the 3819 line from Open gaps.

**Done when.** The F2 allow-list has no `CHECK`, default or `ON UPDATE` entries left.

---

## F4. Java enums

**Current state.** Two ways to store a fixed set of values: 10 `ENUM` columns (`scheduled_jobs.schedule_type`, `scheduled_job_runs.status`, `gl_accounts.account_type`, `outbox.status`, `number_series.mode`, `tax_rates.tax_kind`...) and `VARCHAR` with a `CHECK ... IN` (`product_prices.price_type`, `price_changes.status`...). The entity framework already has `EntityDefinition.enumeration(...)` and the translations use `enum.<Enum>.<CONSTANT>` (§23.5).

**Decision (proposed).** Every such column is `VARCHAR(32) NOT NULL` holding the Java enum constant's `name()`, never its ordinal. The Java enum is the only list of allowed values; the entity framework (or the repository, for hand-written SQL) rejects anything else. Renaming a constant needs a data migration that rewrites stored values, like renaming a permission (§16.3).

**Steps.** Make sure every one of these columns has a Java enum (some may be plain strings today), change the columns, remove the `CHECK ... IN`s, and check that hand-written repositories read them through `Enum.valueOf`.

---

## F5. Soft delete, `is_enabled` and `live_key`

**Decided (2026-12-09).** Soft deletes stay, and every table with `deleted_at` also has `is_enabled`. The two mean different things:

| | Disabled (`is_enabled = false`) | Deleted (`deleted_at` set) |
| --- | --- | --- |
| Lists and `QUERY` | Shown (filterable on `isEnabled`) | Gone |
| Pickers and lookups | Hidden | Gone |
| Chosen on a new row, or newly chosen on a changed one | Refused | Refused |
| Already on an existing row or a posted document | Still shown, still valid | Still shown in history |
| Can come back | Enable it again | No |
| Its unique code | Still taken | Free again (`live_key`) |

**`is_enabled` today.** 24 tables have it, and each module handles it its own way (scheduler and numbering repositories, field validation); the entity framework has no common rule. 17 soft-deleted tables don't have it: `commission_entries`, `commission_plan_rates`, `commission_plans`, `discount_limits`, `exchange_rates`, `inventory_category_accounts`, `inventory_journal_lines`, `inventory_journals`, `inventory_setup`, `price_change_lines`, `price_changes`, `product_barcodes`, `product_sites`, `sales_category_accounts`, `sales_invoice_lines`, `sales_invoices`, `sales_setup`.

**Steps for `is_enabled`.**
- `is_enabled BOOLEAN NOT NULL` on every table with `deleted_at`, set to true on create by the entity framework (no column default, F3).
- The framework owns the rule in the table above: `QueryTranslator` leaves disabled rows in lists, lookups and reference titles leave them out, and `WriteExecutor` refuses a reference to a disabled row unless the row being written already pointed at it. Hand-written writes (posting, journals) use the same check through one helper. Then the per-module handling goes away.
- F2 fails on a table with `deleted_at` and no `is_enabled`.
- **To confirm in that session:** documents and their lines (`sales_invoices`, `price_changes`, `inventory_journals` and their lines) and one-row setup tables (`sales_setup`, `inventory_setup`) already have a status or exist once per company, so "disabled" has no clear meaning there. The decision is "always"; if a meaning still can't be found for those, list them as the only exceptions.

**Why `live_key` exists.** A table with `deleted_at` usually wants "code is unique among live rows": a deleted product's code can be used again. PostgreSQL would use a partial index; MySQL has none. The trick: `live_key` is 1 while the row is live and `NULL` once deleted, every unique key ends with it, and MySQL ignores rows with a `NULL` in a unique key.

**Current state.** 13 tables use `live_key` (`exchange_rates`, `user_credentials`, `sales_setup`, `product_barcodes`, `reason_codes`, `discount_limits`, `commission_plan_rates`...). The same idea appears under other names: `scheduled_jobs.name_key` and `company_key`, `number_series.default_key` (one default series per document type). Other soft-deleted tables with a unique business key may have no protection at all, or a unique key that blocks reusing a deleted row's code; to be listed.

**Decision (proposed): standardize.**
- Every table with `deleted_at` has `live_key TINYINT NULL`.
- It is a **plain column written by the code**, not a generated one: `WriteExecutor` sets it to 1 on create and `NULL` on soft delete; hand-written deletes do the same (F2 can't check that; a test per repository can).
- Every unique business key on such a table ends with `live_key`. The entity declares its unique keys in Java (`DEF.unique(CODE)`), so the framework can check before writing and give a field error, and F2 can compare the declaration with the schema.
- `name_key` and `default_key` become `live_key` plus an ordinary unique key; `company_key` goes away with F7 (`company_id` no longer nullable). "One default per document type" becomes a code rule with a lock on the series being changed, or a `default_key` column written by the code; decide when doing it.

---

## F6. The SYSTEM user and company; `created_by` never null

**Current state.** `created_by` is nullable on `companies`, `currencies`, `units_of_measure`, `roles`, `number_series`, `scheduled_jobs`, `user_companies`, `user_company_roles`, `user_permission_overrides`: V4 seeds a role and the first company before any user exists (ARCHITECTURE.md, "Rules to remember"). 24 tables have no `created_by` at all (logs, link tables, seeded `tax_*` tables, `inventory_balances`...). `audit_log.user_id` is `NULL` for CLI commands. The SYSTEM user is inserted with `MAX(id)+1` (Open gaps).

**Decision (proposed).**
- The first migration seeds, at fixed ids, the **SYSTEM company** (id 1) and the **SYSTEM user** (id 1, disabled, no credentials). They point at each other (`created_by = 1`, `company_id = 1`), so that one insert pair runs with foreign key checks off; nothing else does.
- Every seed row after that has `created_by = updated_by = 1`.
- The CLI commands (`set-password`, `assign-role`) act as SYSTEM, so `audit_log.user_id` becomes `NOT NULL` too.
- `SystemActor` uses the fixed id; the `MAX(id)+1` insert goes away.
- **Every table gets `created_at` and `created_by`**, logs and link tables included: one rule with no exceptions is easier to keep than a list. Tables that are never updated (posted ledger, logs) don't get `updated_*` or `version`; that list stays in "Rules to remember". `audit_log.user_id` is renamed `created_by`.

**Done when.** F2 finds no nullable or missing `created_by`, and "Rules to remember" no longer has the install-wide exception.

---

## F7. `company_id` on every table

**Current state.** 18 tables have no `company_id`: `companies`, `currencies`, `units_of_measure`, `users`, `user_credentials`, `user_sessions`, `user_preferences`, `roles`, `role_permissions`, `discount_limits`, the six `tax_*` tables, `gl_account_dimension_rules`, `gl_dimension_set_entries`. It is nullable on `scheduled_jobs`, `scheduled_job_runs` and `audit_log` (`NULL` meaning install-wide). `idempotency_keys`, `outbox`, `user_company_roles` and `user_permission_overrides` have the column but no foreign key.

**Push-back: the SYSTEM company fits some of these tables, not all.** It is right for what is truly install-wide: users, their credentials, sessions and preferences, the companies themselves, install-wide jobs (`scheduler.prune-runs`, `audit.prune`, `outbox.prune`) and their runs, and what those write to `audit_log`. It is the wrong owner for **currencies, units of measure and tax data**. If they belong to SYSTEM and are shared by every company, any company's admin who edits the dollar's rounding changes it for all, and a company can't have its own. Shared rows also break the company-consistency foreign keys below. Recommended instead: they become ordinary per-company tables, filled when a company is created from the setup profiles it chooses (F11).

**Roles: per company (decided 2026-12-09).** This reverses §16.2, where roles were install-wide so that "Accountant" meant the same in every subsidiary. Each company owns its roles and can change them without affecting the others. An accountant working for several companies still works:
- **Identity and memberships don't change.** A user is install-wide (owned by SYSTEM) and has one membership per company, with that company's roles (§16.2). Picking the company per request (§16.7) stays as it is.
- **The same role code in every company.** Roles come from the setup profiles (F11), so every company created from them has an `ACCOUNTANT` role with the same code. "Accountant in companies 1, 2 and 3" is three assignments of the role with that code.
- **Assigning across companies in one action.** The access admin gets "give this user role `ACCOUNTANT` in companies 1, 2, 3" and "copy this user's roles and overrides from company 1 to company 2". It runs as one transaction and checks, for each target company, that the requester may manage access there (or is an install administrator, a member of the SYSTEM company). The result is ordinary per-company rows, audited in each company.
- **Keeping role definitions alike is not automatic.** A change to `ACCOUNTANT` in company 1 stays in company 1. If that becomes tedious: an action "copy this role's permissions to the same code in companies ...", run on purpose, never a silent sync.
- `roles`, `role_permissions` and the assignment tables get the company's `company_id` with composite foreign keys, so a membership in company 2 can't hold a role of company 1.

**Decision (proposed).**
- Every table has `company_id BIGINT UNSIGNED NOT NULL`, foreign key to `companies`. Child tables too (`role_permissions`, `gl_dimension_set_entries`, `tax_group_lines`, lines of documents): repeating the parent's company is what makes the next point possible.
- **Company-consistency foreign keys.** Each referenced table gets `UNIQUE (company_id, id)`, and references become composite: `FOREIGN KEY (company_id, customer_id) REFERENCES customers (company_id, id)`. The database then refuses an invoice of company 2 pointing at a customer of company 1, whatever the code does; this closes the Open gap on the GL link tables (V11, V13) and covers hand-written repositories. `WriteExecutor` keeps its own check, for a readable error. References to SYSTEM-owned tables (`created_by` to `users`) stay single-column.
- **The SYSTEM company in requests.** A membership in the SYSTEM company is what "install administrator" means. A request in the SYSTEM company reaches only system resources (users, companies, install-wide jobs); a request in any other company reaches only its own. That replaces today's special cases for install-wide rows (`scheduler.system.read`, V36). The SYSTEM company is never offered as a working company in the client, and it never has books.
- `companies.company_id` is 1 (SYSTEM) for every row, the SYSTEM row included. Odd but uniform; the alternative is the only exception to F2.
- Each entity declares its scope in Java (`COMPANY` or `SYSTEM`), so `QueryTranslator`, `WriteBuilder` and `/meta` pick the right `company_id` without special cases.

**Steps.** List every hand-written repository query on these tables and add the `company_id` filter. Make roles per company, with the cross-company assignment actions. Then the schema, then the request rule. Until F11 exists, the test stack and `./dev` fill a new company from the old seeds, moved into one Java seeding class.

**Done when.** F2 finds no table without a non-null `company_id` and no reference between company-scoped tables that isn't composite.

---

## F8. Permissions per action and per field

**What exists already.** More than it seems:
- **Per action:** every resource has `.read .create .update .delete`; business actions have their own (`sales.invoice.post`, `ResourceAction.permission`); so do reports, screens and job types; hand-written routes call `PermissionChecker.require`; per-record `_meta.can` tells the client what is allowed on each row (§16, §23.12).
- **Per field:** `Field.readPermission(...)` / `writePermission(...)`, declared like any permission (§16.3, §16.4), applied through `FieldAccess` by `QueryTranslator`, `WriteBuilder`, `EntityEndpoints`, `DocumentEndpoints`, `AuditHistory` (masked history), `/meta` and reference titles.

**What is missing.**
1. **Use.** Exactly one field in the codebase has a field permission (`RunColumns`, scheduler runs). Nothing sensitive is restricted: product cost, margins, commission rates and entries, discount limits, sales staff.
2. **Coverage outside the generic routes.** To check, each with a test: reports, report and list PDFs, document prints (an invoice template could print a hidden field), exports, sales statistics, FactBoxes, KPIs and Role Center cues, hand-written repositories (GL views, posting results). Also: filtering, sorting or grouping on a field the user can't read must be refused, or the values leak through the filter.
3. **A guarantee that every route checks a permission.** A test that enumerates the registered routes and fails on one that checks none (a short explicit list for `/auth/*` and `/health`).
4. **Administration.** Role editing in `/meta` should show field permissions next to their resource, not as a flat list.

**Push-back: field permissions stay opt-in.** Declaring `read` and `write` for every field of every entity would make thousands of permissions nobody can administer. Fields stay open unless restricted (§16.3). If many fields share a reason, a **field group** (`masterdata.product.fields.cost.read` covering unit cost, last cost and margin) may be easier to administer than one permission per field; decide with the list from step 1.

**Not in scope, but next:** record-level access (a cashier sees only their store's sessions, a salesperson only their own sales). The POS (§33.12) will need it. It is its own design.

---

## F9. The event bus: how much to use it

An observation, not a refactor (2026-12-09).

**Current state.**
- Published: `EntityChanged` (every generic write), `JournalEntryPosted`, `SalesInvoicePosted`. The two domain events have **no subscribers**.
- Subscribers: 4, all synchronous, all on `EntityChanged`: the audit trail, primary barcodes (items), initial prices (pricing), and the company cache invalidation. **No async subscriber**, so the outbox has never carried a message (§18.8).
- The three module subscribers filter by entity name and changed field names as strings (`u.entity().equals(Company.DEF.name()) && u.changes().containsKey(...)`), and run on every write of every entity.
- Posting calls the GL, inventory and commissions directly, on purpose (§9, §28.1): the caller needs the result and owns the rules.

**What to decide.**
1. **A rule, written into §9:** call directly when the caller needs the result or must control the order and the failure; publish an event when the publisher shouldn't know who reacts. By that rule today's direct calls are right.
2. **Typed subscriptions:** `eventBus.onChange(Product.DEF, handler)`, or typed events per entity, so a handler doesn't match strings and a rename breaks the compile instead of the behavior.
3. **Where events should be used next:** cache invalidation for roles, memberships and overrides (check how `CachedCompanyAccess` is emptied today); emailing documents (the first async subscriber, PDF step 9); in the POS, the effects that only follow a sale (loyalty, notifications, statistics) rather than those that make it valid.
4. **Whether `SalesInvoicePosted` and `JournalEntryPosted` are worth keeping** until something listens, or are added back with their first subscriber.

---

## F10. Smaller items

Take any of these when they fit.
- **Decimal types.** Nine precisions in use: `(19,4)` 43 columns, `(19,6)` 4, `(19,2)` 4, `(19,3)` 1, `(20,10)` 2, `(9,6)` 4, `(9,2)` 2, `(7,4)` 3, `(5,2)` 5. Agree on a short list (amount, unit price, quantity, percent, rate, exchange rate), map the entity field kinds to them, and have F2 check it.
- **Jackson 2.17** is old (Open gaps): upgrade while nothing depends on its quirks.
- **`PasswordHasher.needsRehash`** is never called, so raising the iteration count never upgrades existing hashes (Open gaps): call it after a successful login.
- **Migrations live in `platform`** although most tables belong to modules. One Flyway location per module is possible; probably not worth it while there is one baseline. Decide during F1.
- **Several instances** (Open gaps: in-memory login throttle, per-instance permission cache): not needed yet, but list what F7's SYSTEM company changes about them.

---

## F11. Setup profiles for a new company

**Decided (2026-12-09).** A new company starts from setup profiles it chooses, so each company can begin with what suits it, instead of one fixed set of seeds.

**Decision (proposed).**
- **A profile is data in the code base**, versioned with it: a folder under `app/src/main/resources/company-setup/<profile>/` holding one file per resource (currencies, units, tax, chart of accounts, number series, roles and their permissions, the sales and inventory setup...), in the same field names as the API.
- **Profiles are layers.** `base` is always applied (what every company needs to work: its currency, units, number series, setup rows, standard roles). Others add to it: `quebec-tax`, `canada-chart-of-accounts`, `retail-pos`, `demo-data`... A company chooses a list; later layers may add rows, never change ones from earlier layers, so the order doesn't matter beyond `base` first. Each profile states which others it needs.
- **Applied through the normal write paths** by a `CompanySetupService`, in the transaction that creates the company: field validation, audit, `created_by` = the person who created the company. A profile that fails validation fails the creation; nothing half-made is left.
- **Choosing.** The API to create a company takes the profile list; `GET` lists the available profiles with their descriptions and requirements, so the client can offer them. The CLI that creates the first company takes the same list.
- **Applying a profile later** (a company adds `retail-pos` when it opens a store) only adds rows whose code doesn't exist yet, and reports the ones it skipped. Possible from the start, or later; decide in the session.
- **Tests.** One test per profile applies it, with its requirements, to a fresh company and checks the company works (post an invoice, a journal). The MySQL test stack builds its companies from profiles, like production.

**Steps.** List what today's migrations seed and sort each row into a profile. Write the file format and the loader, then `CompanySetupService`, the create-company API and CLI, and move the test stack onto it. F1's seeds then leave the migrations.

**Open.** File format (JSON like the API, or YAML for comments; JSON keeps one parser). Whether permission grants in a profile name permissions that a module may not declare (a module not loaded): ignore with a warning, as for stored grants (§16.5).

---

## F12. Freeze

- Fold every decision above into ARCHITECTURE.md: "Rules to remember" (standard columns, the database line, enums, `live_key`), §5 (scope and unique keys on entities), §9 (when to use events), §16 (the SYSTEM company, roles per company and cross-company assignment, field groups), §17 (install-wide jobs), §24 (currencies and units per company), a new section for setup profiles (F11), soft delete and `is_enabled` in §5.3, and Open gaps (remove what was closed).
- Restore "never edit an applied migration", and say from which version.
- Deploy to staging on an empty database.
- Delete this file and its links.

---

## Decisions

- **2026-12-09: roles are per company** (F7), with cross-company assignment for users who work in several companies.
- **2026-12-09: soft delete stays, and every soft-deleted table also has `is_enabled`** (F5). Documents, their lines and one-row setup tables to confirm in F5.
- **2026-12-09: a new company starts from setup profiles it chooses** (F11).

## Open questions

- Setup profiles: file format, and applying a profile to an existing company (F11).
- One default number series per document type: a code rule with a lock, or a `default_key` written by the code (F5).
