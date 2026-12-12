# Employees, POS roles and POS sign-in

_Status: designed 2026-12-12 with the user. A1, A2 and B1 built and merged 2026-12-12 (ARCHITECTURE §37, §37.5, §36.6); B2 to do. Built in four sessions, each on its own branch and merged on its own (see "Sessions" below). Once built, the design moves into ARCHITECTURE.md (a new section 37 "Staff", and the sections named below), and this file is deleted._

### Sessions

Section 4 (A) and section 5 (B) are each split in two:

| Session | Branch | Scope |
|---|---|---|
| A1 | `feature/staff-schema-and-approvals` | The whole schema reset (section 3), B's tables and columns included, so the baseline resets once. Back-office approvals and the user PIN removed. `LoginThrottle.reserve`. `StaffModule` with employees (no PIN actions yet) and the commission plans moved; employees replace sales staff everywhere in sales. |
| A2 | `feature/pos-roles` | POS roles, the `pos.*` split (section 2), PIN set and clear on employees, `StaffApi.checkPin` and `posPermissions`. Section 4's docs and the CLIENT_UPDATES breaking entry. |
| B1 | `feature/store-accounts` | `devices`: a workstation's store, store accounts, the module order, `WorkstationKeys`. No migration: A1 made the tables. |
| B2 | `feature/pos-sign-in` | `PosModule`, sign-in and sign-out, the POS principal in `AuthFilter`, `EmployeeAccess`, the idle setting. |

### A1 as built (2026-12-12): what differs from this file

Read these before A2; ARCHITECTURE §37 has the rest.

- **`StaffApi.employees(uow, companyId, ids)`** (a batch, enabled or not) instead of `employee(uow, companyId, id)`: posting reads every line's employee at once.
- **`InventoryApi.sites(uow, companyId, ids)`** is new (`SiteInfo`: code, kind, `isStore`, `isEnabled`; ArchUnit keeps `SiteKind` inside inventory): staff checks `NOT_A_STORE` with it, and B1 can use it for a workstation's store and a store account's site.
- **`StaffModule` takes no `PasswordHasher` yet**: A2 adds it with the PIN actions. `employees.pos_role_id`, `pin_hash` and `pin_set_at` exist but are not fields yet.
- **`employee_sites` has `is_enabled`**, as `commission_plan_rates` does (the schema test wants it on a soft-deleted table). `checkPin` (A2) should honour it: a disabled line is not a store they may work at.
- **"What was saved stays"**: without approvers, `SalesDiscountRules` keeps the old "an approval stays while it doesn't grow" as: a line or the invoice discount that asks no more than when it was stored passes whoever saves. Otherwise a clerk couldn't touch a manager's discounted invoice at all.
- **`SALES_STAFF_DISABLED`** keeps its code; its `code` param is now the `employeeNo`.
- **The schema test** treats `user_sessions` as a SYSTEM-owned target (for `parent_session_id`) and pairs `pos_company_id`, not `company_id`, with the employee and workstation keys (`REFERENCING_COMPANY`). No ALLOWED entry.
- **`LoginThrottle.reserve`** is used by `/auth/login` and by the password change. `checkAllowed` and `recordFailure` stay for now; A2's `checkPin` uses `reserve`.
- **The audit labels `PIN_SET` / `PIN_CLEARED`** left `users.yaml` with the user PIN: A2 adds them to `staff.yaml`.
- **`pos_store_accounts`** has `is_enabled` and a unique `(company_id, user_id, live_key)`.

### A2 as built (2026-12-12): what differs from this file

Read these before B1 and B2; ARCHITECTURE §37.5 has the rest.

- **No `hasPin` field**: only the read-only `pinSetAt` (null: no PIN). A `hasPin` field would have needed a `has_pin` column, and V9 had just become the baseline.
- **POS role permissions**: `staff.posRole.read` and `staff.posRole.manage`, as user roles have, not the four entity permissions. The list a POS role can name is `GET /staff/pos-permissions`.
- **The PIN routes**: `POST /staff/employees/{id}/pin {pin}` (`setPin`) and `POST .../clear-pin` (`clearPin`, `409 NO_PIN` without one).
- **`checkPin(uow, companyId, employeeNo, char[] pin, siteId)`** gives `PosEmployee(id, employeeNo, name, permissions)`. Besides the checks above it requires a POS role that gives something, and past the limit it throws `429 LOGIN_RATE_LIMITED` rather than answering empty. It uses a throttle of the staff module's own with the login settings, keyed per company and staff ID.
- **A disabled POS role newly named** is the generic `422 posRoleId: DISABLED` (References), not a staff code.
- **No escalation check on POS roles**: they give nothing in the back office.
- **POS permission names need three segments** (`PermissionRegistry.NAME`): §33.12's `pos.sale` and `pos.return` can't be declared as written. B2 picks names such as `pos.sale.make`, and section 7's check uses one.

### B1 as built (2026-12-12): what differs from this file

Read these before B2; ARCHITECTURE §36.6 has the rest.

- **Store accounts' membership rule:** `422 userId: NOT_AN_ACTIVE_MEMBER`, checked through the new `UsersApi.isActiveMember(uow, companyId, userId)` (an enabled user, an enabled membership, an enabled company). It applies only while the store account is enabled. The sign-in must check it again: a membership can be disabled after the store account was saved.
- **For the sign-in:**
  - `DevicesApi.storeAccount(uow, companyId, userId)` gives `StoreAccountInfo(id, siteId, isEnabled)`. A disabled store account should count as `NOT_A_STORE_ACCOUNT`.
  - `DevicesApi.PairedWorkstation` has `siteId`.
- **`WorkstationKeys.workstationId(companyId, deviceKey)`** gives the id of a live, enabled workstation in its own transaction, and touches `lastSeenAt` at most every 5 minutes. B2 wires it into `AuthFilter` (`ModuleHost` passes it, as it does `SessionAuthenticator`).
- **Section numbering:** a workstation's store and store accounts are ARCHITECTURE §36.6 (the known gaps became §36.7).

### Decided after review (2026-12-12)
- **One employee per user per company:** the unique key is `(company_id, user_id, live_key)`, as `sales_staff` had.
- **`price_changes.approved_by` (V8) stays.** It records who approved a price change, a workflow step unrelated to PIN approvals.
- **For B2:** check what happens to an open POS session when the account session is restored (`feature/session-restore`). "Ends no later than its parent" must hold there too.

This replaces the desktop's "PIN sign-in" ask (`../stempy-erp-desktop/docs/ROADMAP.md`, Server asks). That ask had a user's PIN open a full user session; this design does not.

## 1. The model

**Users are app accounts, and user roles are the back office's.** Everything built so far (roles, memberships, overrides, route and field permissions) defines what can be done in the back office, and stays as it is.

- **Head office accounts** have no store.
- **Store accounts** (e.g. `MTL-STORE-1`) belong to one store in a company. They hold an ordinary back-office user role (e.g. `STORE`) that says what the store can do in the back office. That role is set up like any other, with no code for it.
- **Both sign in with a password**, as today.

**Employees are people, for the POS:**
- a staff ID (`employeeNo`) and a PIN;
- exactly one **POS role** (`CASHIER`, `SALES_PERSON`, `CUSTOMER_SERVICE_REP`, `MANAGER`...), which says what they can do in the POS. POS roles are not user roles: they are a separate list and grant only POS permissions;
- a main store, plus other stores they may also work at;
- optionally, the user account of the same person (a head office user who is also sales staff).

**The workflow in a store:**
1. The computer opens the app, and the store account signs in with its password. The back office is available as that account's role allows.
2. Launching the POS asks for a staff ID and PIN. They open a **POS session** for that employee on that workstation, under the account's session.
3. "Switch cashier" ends the POS session and asks again.

For head office accounts the first step is the end of it: they never open the POS.

### Decisions (2026-12-12)

| Topic | Decision |
|---|---|
| Sales staff | Employees replace them. `salesStaffId` on sales documents keeps its name and now points at an employee. (`employeeId` would read too much like `staffId`, who posted, which stays a user.) |
| Module | A new `staff` module holds employees, POS roles and commission plans. |
| POS roles per employee | Exactly one. A `MANAGER` role includes what a cashier can do. |
| Rights in the POS | The employee's POS role decides. |
| Back-office approvals | No more PIN approvals in the back office. Above their limits a clerk is refused (`OVER_LIMIT`), and someone whose role allows it must save the document. The user PIN, `PUT /auth/me/pin` and the `approval` request body go away. |
| POS approvals | Come later, with the POS: an employee's staff ID and PIN, with limits per POS role. |
| A till's store | The store account and the workstation each name a store, and they must match. |
| Schema | Wiped and rewritten in place (section 3): the database holds nothing of value except the setup profiles, which are JSON and reapplied. |

## 2. The permission split

- **A permission is a POS permission when its name starts with `pos.`.** That one naming rule keeps the two worlds apart.
  - `PermissionRegistry.isPos(name)` says which.
  - POS roles grant only POS permissions (`422 NOT_A_POS_PERMISSION`).
  - User roles and user permission overrides never grant them: the role editor and the override routes refuse them (`422 NOT_A_BACK_OFFICE_PERMISSION`), and an `allPermissions` user role means every back-office permission (`EffectivePermissions` leaves `pos.*` out).
- **An account session** holds the account's back-office permissions in the request's company, as today.
- **A POS session** holds the account's back-office permissions (the POS needs product and customer lookups, which are back-office routes) plus the employee's POS role permissions.
- **Anything set up in the back office is a back-office permission,** even when it serves the POS: POS roles are `staff.posRole.*`, employees `staff.employee.*`, store accounts `devices.storeAccount.*`.

## 3. Schema reset (first, in session A)

The baseline froze at V9 on 2026-12-11 (ARCHITECTURE §35.7, `MigrationChecksumsTest`). It is reset once more, on purpose: the existing migrations are edited where their tables are defined, instead of being changed through new migrations.

- **Edited in place:**
  - **V1 `users`:** drop `pin_hash` and `pin_set_at`.
  - **V1 `user_sessions`:** add `parent_session_id` (the account session a POS session belongs to), `pos_company_id`, `employee_id` and `workstation_id`. All are NULL for an account session. Their foreign keys to tables created later are added in the migration that creates those tables, as V1 already does for `users` and `companies`.
  - **V9 sales:** `sales_staff` leaves V9. Its foreign keys from the sales tables point at `employees`. The approval columns go: `sales_invoices.discount_approved_by_user_id` and `sales_invoice_lines.approved_by_user_id`.
  - **V11 `workstations`:** add `site_id` (optional, foreign key `(company_id, site_id)` to `sites`).
- **New files:**
  - **`V9__staff.sql`:** `employees`, `employee_sites`, `pos_roles`, `pos_role_permissions`, and the commission plan tables moved with their module.
  - **`V13__pos.sql`:** `pos_store_accounts`.
- **Foreign-key order:** the sales tables reference `employees` and the commission plans, so the staff file runs before sales. Decided: option (a), the staff tables get their own file numbered before sales, and the files after it are renumbered (allowed, since everything is reset):

  | Before | After |
  |---|---|
  | V1 to V8 | unchanged |
  | (new) | `V9__staff.sql` |
  | `V9__sales.sql` | `V10__sales.sql` |
  | `V10__tax_admin.sql` | `V11__tax_admin.sql` |
  | `V11__workstations.sql` | `V12__workstations.sql` |
  | (new) | `V13__pos.sql` |

  The rest of this file says V9 for sales and V11 for workstations: read V10 and V12.
- **Conventions still hold** (§35): no column DEFAULTs, `live_key` last in every unique key, `(company_id, id)` unique keys for composite foreign keys. `SchemaConventionsMySqlTest` checks them.
- **New baseline:** regenerate every line of `MigrationChecksumsTest`, and record the reset date in its Javadoc, in ARCHITECTURE §35.7 and in the "Never edit an applied migration" rule.
- **Databases:**
  - The test stack recreates itself.
  - Drop and recreate the local dev database, then recreate the companies with `create-company ... profiles=...` (README).
  - Staging's database was already due to be dropped before its next deploy (ARCHITECTURE status block).
  - Check that no setup profile grants a renamed permission. None did on 2026-12-12.

## 4. Session A: the `staff` module, employees, POS roles; back-office approvals removed

### Module
`StaffModule` (`modules/staff/`) goes in `AllModules` after `PricingModule` and before `SalesModule`: it needs users (accounts), inventory (sites) and items (commission rates), and sales needs it. It takes the `PasswordHasher`, as `UsersModule` does. Menu group "Staff".

### POS roles (`PosRole`, `/staff/pos-roles`, `staff.posRole.*`)
- `code` (create-only, unique), `name`, `isEnabled`, and `allPermissions` (every POS permission).
- Its permissions are edited the way `RoleService` edits a user role's, and limited to POS permissions.
- None is seeded. A setup profile may add `CASHIER` and `MANAGER` once the POS declares its permissions.

### Employees (`Employee`, `/staff/employees`, `staff.employee.*`)
- **A document** like `CommissionPlan`, with lines `stores`.
- **Header fields:**
  - `employeeNo`: the former sales staff code's pattern `[A-Z0-9][A-Z0-9_-]{0,19}`, create-only, unique;
  - `name`;
  - `userId`: optional, at most one live employee per user;
  - `posRoleId`: optional; without one, no POS;
  - `homeSiteId`: required, a STORE site;
  - `commissionPlanId`;
  - `isEnabled`;
  - read-only `hasPin` and `pinSetAt`. The hash never leaves the server.
- **Lines `stores`:** `siteId`, the other stores they may work at.
- **Rules:**
  - `NOT_A_STORE`: a site that isn't of kind STORE;
  - `DUPLICATE_STORE`;
  - `HOME_STORE_LISTED`: the home store in the lines;
  - a disabled POS role refused when newly named. A role already saved stays.
- **PIN actions** under `staff.employee.pin`:
  - `setPin`: param `pin`, 4 to 8 digits, else `INVALID_PIN`;
  - `clearPin`: confirm.
  - The PIN is hashed with `PasswordHasher` and the action is audited (`PIN_SET`, `PIN_CLEARED`). A manager sets it; an employee changing their own comes with the POS screens.

### Commission plans
- `CommissionPlan`, `CommissionPlanRate`, `CommissionPlanRules`, `CommissionBasis`, `CommissionEarnedOn` and `LoadCommissionPlansOperation` move to `staff`, at `/staff/commission-plans` (`staff.commissionPlan.*`).
- Commission entries, posting (`CommissionPostingService`), the reports and reassigning (`sales.salesStaff.reassign`) stay in `sales` and read plans through `StaffApi`.

### `StaffApi`
- `employee(uow, companyId, id)` and `ownEmployee(uow, companyId, userId)`: the new invoice's default `salesStaffId`, as `FindOwnSalesStaffOperation` does today.
- `commissionPlans(...)`, for posting.
- `checkPin(uow, companyId, employeeNo, pin, siteId)`: the employee, with their POS permissions, when they are enabled, have a PIN that matches, and may work at that store (home or listed). Empty on any failure, so nothing says which. Throttled per employee number.
- `posPermissions(uow, companyId, employeeId)`: empty when the employee or their role is disabled.

### Removed
- **`users`:**
  - `PinService`, `SetPinOperation`, `PUT /auth/me/pin`;
  - `UsersApi.approver` and `Approver`, `UserAccountRepository.ApproverCandidate` and `setPin`;
  - the PIN case of `UpgradeHashOperation`.
- **`pricing`:** `PricingApi.approver` and `Approver`. Limits per user role (`PricingApi.limits`) stay.
- **`platform`:** `Approval`, `Draft.approval()`, and the parsing of `approval` in `DocumentEndpoints`. POS approvals will bring their own.
- **`sales`:**
  - `SalesStaff`, `SalesStaffRepository`, `FindSalesStaffOperation` and `FindOwnSalesStaffOperation`;
  - the fields `discountApprovedByUserId` and `approvedByUserId`.
  - `SalesDiscountRules` refuses what is above the caller's limits with `OVER_LIMIT` (was `APPROVAL_REQUIRED`), on the same field paths. `INVALID_APPROVAL` goes.

### Throttle gap
- **The gap:** today `LoginThrottle` records a failure only after the hash check, so parallel guesses run past the limit.
- **The fix:** add `reserve(key)`. It counts the attempt before the check, refuses when the count is at the limit, and a success clears it.
- **Used by** `/auth/login` and `StaffApi.checkPin`.

### Tests
- `EmployeesMySqlTest`: CRUD, home store and store rules, unique `employeeNo` and `userId`, PIN set and clear (audited, hash never shown), permissions.
- `PosRolesMySqlTest`: POS permissions only, `allPermissions`.
- User roles and overrides refuse `pos.*`, and an `allPermissions` user role doesn't hold it.
- `LoginThrottleTest`: parallel attempts stop at the limit.
- **Adapted:**
  - the sales tests that seed sales staff (they seed employees);
  - `SalesCommissionsMySqlTest`;
  - the discount tests, which expect `OVER_LIMIT` with no approval path;
  - `RoutePermissionsMySqlTest`.
- **Removed:** the `PUT /auth/me/pin` and approval tests.

### Docs
- ARCHITECTURE:
  - a new section 37 "Staff" (sections 1, 2 and 4 of this file);
  - §32.7 (back office: limits only; POS approvals later), §33.11 (employees as sales staff) and §33.12 rewritten;
  - the module list, migration table and Progress.
- API_GUIDE.
- CLIENT_UPDATES, a breaking entry:
  - the new paths and permissions;
  - `OVER_LIMIT`;
  - the `approval` body and the approved-by fields removed;
  - `PUT /auth/me/pin` removed.

## 5. Session B: store accounts, a workstation's store, POS sign-in

### `devices`
- **Workstation `siteId`:** optional, a STORE site (`NOT_A_STORE`). `DevicesApi.PairedWorkstation` carries it.
- **Store accounts** (`StoreAccount`, `/devices/store-accounts`, `devices.storeAccount.*`):
  - `userId`: an account with an enabled membership in the company, one per company;
  - `siteId`: a STORE site.
  - They live here rather than on the membership because `users` comes first in `AllModules` and can't check a site.
- **Module order:** `DevicesModule` moves after `InventoryModule`; nothing before it uses it.
- **`WorkstationKeys`:** it publishes this new platform interface (a device key to its workstation id, in a company) for `AuthFilter`.

### `pos` module
`PosModule` (`modules/pos/`), last before `CompaniesAdminModule`, declares `pos.sale`.

**`POST /pos/sign-in {employeeNo, pin}`** is called with the store account's Bearer token, `X-Device-Key` and the company. Refusals, checked in this order:

| Refusal | When |
|---|---|
| `403 POS_SESSION` | called with a POS session's token |
| `403 NOT_A_STORE_ACCOUNT` | the account is no store's account in this company |
| `403 DEVICE_NOT_PAIRED` | no key, or not a paired, enabled workstation of this company |
| `403 STORE_MISMATCH` | the workstation has no store, or another store than the account's |
| `401 INVALID_CREDENTIALS` | any of: unknown or disabled employee; no PIN or a wrong one; not allowed at that store; no enabled POS role granting `pos.sale`. Nothing says which. |
| `429 LOGIN_RATE_LIMITED` | 5 failures in 15 minutes for one employee number on one workstation, or 20 on one workstation, so one till can't try many PINs |

**On success** it opens a POS session (`UsersApi.openPosSession`), a `user_sessions` row:
- the account as `user_id`, the account session as `parent_session_id`, and the company, employee and workstation;
- it ends no later than its parent;
- its idle timeout is the new setting `auth.posIdleTimeoutMinutes`, default 30.

It also:
- answers `{token, expiresAt, idleTimeoutSeconds, employee{id, employeeNo, name, posRole{code, name}}, workstation{id, code}, store{id, code, name}, companyId}`;
- writes an audit entry on the employee, `POS_SIGNED_IN`, with the workstation;
- touches the workstation's `lastSeenAt`.

**Ending a POS session:**
- `POST /pos/sign-out` ends it; `/auth/logout` with the POS token does the same.
- `/auth/logout` with the account token ends the account session and its POS sessions.

### Requests with a POS session (`AuthFilter`)
- **`Principal`** gains `Pos(companyId, employeeId, workstationId)`, null for an account session.
- **Company:** the session's. Another `X-Company-Id` gets `403 COMPANY_ACCESS_DENIED`.
- **Device:** `X-Device-Key` must resolve (through `WorkstationKeys`) to the session's workstation, else `403 DEVICE_NOT_PAIRED`. A copied token is useless on another computer.
- **Permissions:** the account's back-office permissions plus the employee's POS ones, through the new platform interface `EmployeeAccess`, implemented by `staff`.
  - An account that lost its membership: `403 COMPANY_ACCESS_DENIED`.
  - An employee disabled, or who lost their POS role or that store: `401 SESSION_INVALID`.
- **`RequestContext`** gains `employeeId`, null outside the POS.
- **`RoutePermissionsMySqlTest`:** OPEN gains `POST /pos/sign-in` (any account; the route makes its own checks).

### Tests (`PosSignInMySqlTest`)
- A successful sign-in, and each refusal in the table.
- **What a POS token can do:**
  - it holds the account's back-office permissions plus `pos.sale`; an account token never holds `pos.sale`;
  - it fails without the device key, with another workstation's key, or with another company;
  - it stops when the employee is disabled, loses their POS role, or loses the store;
  - it stops after the idle timeout, and no later than its parent;
  - it stops when the account logs out, and at `POST /pos/sign-out`.
- The two throttles.
- Store account rules (member of the company, STORE site, one per account) and a workstation's `siteId`.

### Docs
- ARCHITECTURE:
  - §33.2 and §33.3: cashiers by employee PIN on a POS session, POS roles;
  - §36: the workstation's store, store accounts;
  - a new POS sign-in section in §37;
  - the status block.
- API_GUIDE.
- CLIENT_UPDATES: say that this replaces the "PIN sign-in" ask. The desktop repo updates its own ROADMAP: the ask leaves its table, and item 4's "cashiers switch by PIN" changes.

## 6. Later, with the POS (§33.15)
- POS approvals: an employee's staff ID and PIN, with limits per POS role (the POS version of §32.7's limits).
- An employee changing their own PIN at the till.
- Registers point at a workstation (§33.2). Sales, register sessions and approvals record the employee and the workstation.
- The rest of §33.12's permissions declared under `pos.`.

## 7. Verification
- **Each session:** targeted tests while building, then the full `./mvnw verify -Dtests.requireDb=true -Dtests.requirePdf=true` before the merge.
- **Session A, by hand:** the dev database recreated from the new baseline, and `create-company` with the usual profiles works.
- **Session B, by hand** on a dev server with curl:
  1. A store account (with a STORE user role) signs in.
  2. Pair a workstation, set its store, and make the account that store's account.
  3. Create a `CASHIER` POS role with `pos.sale`, and an employee holding it, with a PIN.
  4. Call `POST /pos/sign-in`.
  5. With the POS token, call `/meta`: it shows the back-office permissions plus `pos.sale`.
  6. Repeat a request without `X-Device-Key`: expect 403.
